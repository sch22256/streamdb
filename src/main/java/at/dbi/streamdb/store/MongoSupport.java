package at.dbi.streamdb.store;

import at.dbi.streamdb.model.Results.MovieFilter;
import com.mongodb.MongoCommandException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.CreateCollectionOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.ValidationAction;
import com.mongodb.client.model.ValidationLevel;
import com.mongodb.client.model.ValidationOptions;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.json.JsonMode;
import org.bson.json.JsonWriterSettings;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Gemeinsame Hilfsfunktionen der beiden Mongo-Varianten. */
final class MongoSupport {
    private MongoSupport() {
    }

    static final JsonWriterSettings PRETTY = JsonWriterSettings.builder()
            .outputMode(JsonMode.RELAXED).indent(true).build();

    /** Zusätzliche Indizes der Variante "index" auf der movies-Collection (Name -> Keys). */
    static final Map<String, Bson> MOVIE_INDEXES = Map.of(
            "ix_genres_releaseYear", new Document("genres", 1).append("releaseYear", 1),
            "ix_releaseYear", new Document("releaseYear", 1),
            "ix_rating", new Document("rating", 1),
            "ix_cast_actorId", new Document("cast.actorId", 1));

    static Bson filter(MovieFilter f) {
        if (f == null || f.isEmpty()) {
            return new Document();
        }
        List<Bson> parts = new ArrayList<>();
        if (f.genre() != null) {
            parts.add(Filters.eq("genres", f.genre()));       // trifft ein Element im Array
        }
        if (f.minYear() != null) {
            parts.add(Filters.gte("releaseYear", f.minYear()));
        }
        if (f.titleContains() != null && !f.titleContains().isBlank()) {
            parts.add(Filters.regex("title", Pattern.quote(f.titleContains()), "i"));
        }
        return parts.size() == 1 ? parts.getFirst() : Filters.and(parts);
    }

    static Bson sort(String sort) {
        return switch (sort == null ? "id" : sort) {
            case "rating" -> Sorts.orderBy(Sorts.descending("rating"), Sorts.ascending("_id"));
            case "year" -> Sorts.orderBy(Sorts.descending("releaseYear"), Sorts.ascending("_id"));
            case "title" -> Sorts.ascending("title", "_id");
            default -> Sorts.ascending("_id");
        };
    }

    static Document schema(String resource) {
        try {
            return Document.parse(new ClassPathResource("mongo/" + resource)
                    .getContentAsString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Legt eine Collection an – optional mit $jsonSchema-Validator. */
    static void createCollection(MongoDatabase db, String name, Document schema, boolean withSchema) {
        CreateCollectionOptions options = new CreateCollectionOptions();
        if (withSchema) {
            options.validationOptions(new ValidationOptions()
                    .validator(schema)
                    .validationLevel(ValidationLevel.STRICT)
                    .validationAction(ValidationAction.ERROR));
        }
        db.createCollection(name, options);
    }

    /** Validator nachträglich setzen oder entfernen (collMod). */
    static void setValidator(MongoDatabase db, String collection, Document schema, boolean enabled) {
        db.runCommand(new Document("collMod", collection)
                .append("validator", enabled ? schema : new Document())
                .append("validationLevel", enabled ? "strict" : "off"));
    }

    static boolean hasValidator(MongoDatabase db, String collection) {
        Document info = db.listCollections().filter(Filters.eq("name", collection)).first();
        if (info == null) {
            return false;
        }
        Document options = info.get("options", Document.class);
        Document validator = options == null ? null : options.get("validator", Document.class);
        return validator != null && !validator.isEmpty();
    }

    static void setIndexes(MongoCollection<Document> coll, boolean enabled) {
        for (var e : MOVIE_INDEXES.entrySet()) {
            try {
                coll.dropIndex(e.getKey());
            } catch (MongoCommandException ignored) {
                // Index existiert nicht
            }
            if (enabled) {
                coll.createIndex(e.getValue(), new IndexOptions().name(e.getKey()));
            }
        }
    }

    static List<String> indexNames(MongoCollection<Document> coll) {
        List<String> names = new ArrayList<>();
        for (Document d : coll.listIndexes()) {
            names.add(coll.getNamespace().getCollectionName() + "." + d.getString("name"));
        }
        return names;
    }

    /** Round-Trip-Zeit zum Server (Mittel aus 3 ping-Kommandos) – zeigt die Netzwerk-Latenz, z. B. zur Cloud. */
    static double ping(MongoDatabase db) {
        Document ping = new Document("ping", 1);
        db.runCommand(ping);                                      // Verbindung aufwärmen
        long t0 = System.nanoTime();
        for (int i = 0; i < 3; i++) {
            db.runCommand(ping);
        }
        return Math.round((System.nanoTime() - t0) / 3 / 1e4) / 100.0;
    }

    static double number(Document d, String key) {
        Object v = d.get(key);
        return v instanceof Number n ? n.doubleValue() : 0.0;
    }

    /**
     * Fasst ein explain()-Ergebnis zusammen: welche Stages (COLLSCAN, IXSCAN, …), welche Indizes,
     * wie viele Dokumente/Keys untersucht wurden – danach folgt das vollständige explain-JSON.
     */
    static String summarizeExplain(String title, Document explain) {
        Set<String> stages = new LinkedHashSet<>();
        Set<String> indexes = new LinkedHashSet<>();
        collect(explain, stages, indexes);
        Document stats = findStats(explain);
        StringBuilder sb = new StringBuilder(title).append("\n\n");
        sb.append("Stages:        ").append(String.join(" → ", stages)).append('\n');
        sb.append("Indizes:       ").append(indexes.isEmpty() ? "– (kein Index verwendet)" : String.join(", ", indexes))
                .append('\n');
        if (stats != null) {
            sb.append("nReturned:     ").append(stats.get("nReturned")).append('\n');
            sb.append("Keys geprüft:  ").append(stats.get("totalKeysExamined")).append('\n');
            sb.append("Docs geprüft:  ").append(stats.get("totalDocsExamined")).append('\n');
            sb.append("Zeit (Server): ").append(stats.get("executionTimeMillis")).append(" ms\n");
        }
        sb.append("\n── vollständiges explain() ──\n").append(explain.toJson(PRETTY));
        return sb.toString();
    }

    private static void collect(Object node, Set<String> stages, Set<String> indexes) {
        if (node instanceof Document d) {
            for (var e : d.entrySet()) {
                if (e.getKey().equals("stage") && e.getValue() instanceof String s) {
                    // nur die klassischen Stage-Namen (COLLSCAN, IXSCAN, FETCH, EQ_LOOKUP, …),
                    // nicht die internen Slot-Based-Engine-Stages (mkbson, nlj, …)
                    if (s.matches("[A-Z_]+")) {
                        stages.add(s);
                    }
                } else if (e.getKey().equals("indexName") && e.getValue() instanceof String s) {
                    indexes.add(s);
                } else if (e.getKey().equals("$lookup")) {
                    stages.add("$lookup");
                    collect(e.getValue(), stages, indexes);
                } else if (!e.getKey().equals("slotBasedPlan") && !e.getKey().equals("rejectedPlans")) {
                    collect(e.getValue(), stages, indexes);
                }
            }
        } else if (node instanceof List<?> list) {
            for (Object o : list) {
                collect(o, stages, indexes);
            }
        }
    }

    private static Document findStats(Object node) {
        if (node instanceof Document d) {
            if (d.containsKey("executionStats") && d.get("executionStats") instanceof Document s
                    && s.containsKey("totalDocsExamined")) {
                return s;
            }
            for (Object v : d.values()) {
                Document found = findStats(v);
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof List<?> list) {
            for (Object o : list) {
                Document found = findStats(o);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
