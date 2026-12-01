package at.dbi.streamdb.store;

import at.dbi.streamdb.model.Movie;
import at.dbi.streamdb.seed.DataGenerator;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import org.bson.Document;
import org.bson.types.ObjectId;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;

/**
 * Testfälle, die das JSON-Schema absichtlich verletzen (und ein paar gültige als Gegenprobe).
 * Laufen in einer eigenen Datenbank, damit die Benchmark-Daten unberührt bleiben.
 * Werden vom JUnit-Test {@code SchemaValidationTest} und vom Frontend (Tab "JSON-Schema") verwendet.
 */
public class SchemaTests {

    public static final String DATABASE = "streamdb_schematests";

    /** Ein Testfall: Collection, Beschreibung, erwartetes Ergebnis und die Aktion. */
    public record Case(String id, String collection, String description, boolean expectAccepted,
                       String document, Consumer<MongoCollection<Document>> action) {
    }

    /** Ergebnis eines Testfalls. */
    public record Outcome(String id, String collection, String description, boolean expectAccepted,
                          boolean accepted, boolean passed, String document, String error, double ms) {
    }

    private final MongoDatabase db;
    private final DataGenerator generator;

    public SchemaTests(MongoClient client, DataGenerator generator) {
        this.db = client.getDatabase(DATABASE);
        this.generator = generator;
    }

    /** Gültiger Beispiel-Film als Basis für die Verletzungen. */
    private Document validMovie(long id) {
        Movie m = generator.movie(id);
        return MongoEmbeddedStore.toDocument(m.withId(id));
    }

    private Document validReview(long movieId) {
        return new Document("_id", new ObjectId()).append("movieId", movieId).append("user", "tester")
                .append("stars", 4).append("comment", "ok").append("createdAt", new Date());
    }

    public List<Case> cases() {
        List<Case> cases = new ArrayList<>();
        // ------------------------------------------------ Gegenproben (müssen durchgehen)
        cases.add(insert("valid-movie", "movies", "Gültiger Film aus dem Generator", true, validMovie(1)));
        cases.add(insert("valid-review", "reviews", "Gültige Review (Referencing-Modell)", true, validReview(1)));

        // ------------------------------------------------ Verletzungen embedded movies
        Document d;
        d = validMovie(2);
        d.remove("title");
        cases.add(insert("missing-title", "movies", "Pflichtfeld title fehlt", false, d));

        d = validMovie(3);
        d.put("releaseYear", "2014");
        cases.add(insert("year-as-string", "movies", "releaseYear als String statt int", false, d));

        d = validMovie(4);
        d.put("rating", 11.5);
        cases.add(insert("rating-too-high", "movies", "rating > 10 (maximum)", false, d));

        d = validMovie(5);
        d.put("genres", List.of("Drama", "Telenovela"));
        cases.add(insert("unknown-genre", "movies", "Genre nicht im enum", false, d));

        d = validMovie(6);
        d.put("genres", List.of());
        cases.add(insert("empty-genres", "movies", "genres leer (minItems: 1)", false, d));

        d = validMovie(7);
        d.put("genres", List.of("Drama", "Drama"));
        cases.add(insert("duplicate-genre", "movies", "Genre doppelt (uniqueItems)", false, d));

        d = validMovie(8);
        d.getList("cast", Document.class).getFirst().remove("actorId");
        cases.add(insert("cast-without-actor", "movies", "Cast-Eintrag ohne actorId (verschachteltes required)",
                false, d));

        d = validMovie(9);
        d.put("reviews", List.of(new Document("user", "troll").append("stars", 6)
                .append("comment", "zu viele Sterne").append("createdAt", new Date())));
        cases.add(insert("review-6-stars", "movies", "Review mit 6 Sternen (maximum 5) tief im Array", false, d));

        d = validMovie(10);
        d.put("director", "Unbekannt");
        cases.add(insert("unknown-field", "movies", "Unbekanntes Feld director (additionalProperties: false)",
                false, d));

        // ------------------------------------------------ Update, das das Schema verletzt
        Document base = validMovie(11);
        cases.add(new Case("update-violation", "movies",
                "Gültigen Film einfügen, dann rating auf \"super\" setzen (Update wird auch validiert)", false,
                "{ $set: { rating: \"super\" } }",
                c -> {
                    c.insertOne(base);
                    c.updateOne(Filters.eq("_id", 11L), Updates.set("rating", "super"));
                }));

        // ------------------------------------------------ Verletzung reviews (Referencing-Modell)
        Document r = validReview(1);
        r.put("stars", 0);
        cases.add(insert("ref-review-0-stars", "reviews", "Referencing: Review mit 0 Sternen", false, r));
        Document r2 = validReview(1);
        r2.remove("movieId");
        cases.add(insert("ref-review-no-movie", "reviews", "Referencing: Review ohne movieId-Referenz", false, r2));
        return cases;
    }

    private static Case insert(String id, String coll, String description, boolean expectAccepted, Document doc) {
        return new Case(id, coll, description, expectAccepted, doc.toJson(MongoSupport.PRETTY),
                c -> c.insertOne(doc));
    }

    /**
     * Führt alle Fälle aus.
     *
     * @param withSchema true = Validatoren aktiv; false = ohne Validator (zeigt, dass dann alles durchgeht)
     */
    public List<Outcome> run(boolean withSchema) {
        db.drop();
        MongoSupport.createCollection(db, "movies", MongoSupport.schema(MongoEmbeddedStore.SCHEMA_FILE), withSchema);
        MongoSupport.createCollection(db, "reviews", MongoSupport.schema("referenced-review.schema.json"), withSchema);
        List<Outcome> outcomes = new ArrayList<>();
        for (Case c : cases()) {
            boolean accepted;
            String error = null;
            long t0 = System.nanoTime();
            try {
                c.action().accept(db.getCollection(c.collection()));
                accepted = true;
            } catch (MongoWriteException e) {
                accepted = false;
                error = "Code " + e.getError().getCode() + " – " + e.getError().getMessage();
                if (e.getError().getDetails() != null && !e.getError().getDetails().isEmpty()) {
                    error += "\n" + e.getError().getDetails().toJson(MongoSupport.PRETTY);
                }
            }
            double ms = (System.nanoTime() - t0) / 1e6;
            boolean expected = withSchema ? c.expectAccepted() : true;
            outcomes.add(new Outcome(c.id(), c.collection(), c.description(), expected, accepted,
                    accepted == expected, c.document(), error, ms));
        }
        return outcomes;
    }
}
