package at.dbi.streamdb.store;

import at.dbi.streamdb.model.Actor;
import at.dbi.streamdb.model.CastMember;
import at.dbi.streamdb.model.Movie;
import at.dbi.streamdb.model.Results.ActorStat;
import at.dbi.streamdb.model.Results.GenreStat;
import at.dbi.streamdb.model.Results.MovieFilter;
import at.dbi.streamdb.model.Results.MovieSummary;
import at.dbi.streamdb.model.Results.MovieUpdate;
import at.dbi.streamdb.model.Results.Page;
import at.dbi.streamdb.model.Review;
import com.mongodb.ExplainVerbosity;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;

/**
 * MongoDB-Variante "optimiert auf Frontend" (EMBEDDED):
 * Ein Film = ein Dokument, mit eingebetteten Genres, Besetzung (inkl. Schauspielername) und Reviews.
 * Die Detailseite braucht genau EINEN Lesezugriff ohne Joins.
 */
public class MongoEmbeddedStore implements MovieStore {

    public static final String DATABASE = "streamdb_embedded";
    public static final String MOVIES = "movies";
    public static final String SCHEMA_FILE = "embedded-movie.schema.json";

    private final MongoDatabase db;
    private final StoreType type;
    private final Document schema = MongoSupport.schema(SCHEMA_FILE);

    public MongoEmbeddedStore(MongoClient client) {
        this(client, DATABASE);
    }

    /** Eigener Datenbankname, z. B. für die Tests. */
    public MongoEmbeddedStore(MongoClient client, String database) {
        this(client, database, StoreType.EMBEDDED);
    }

    /** Für die Cloud-Variante (MongoDB Atlas): eigener Client, eigener DB-Name, eigener Typ. */
    public MongoEmbeddedStore(MongoClient client, String database, StoreType type) {
        this.db = client.getDatabase(database);
        this.type = type;
    }

    private MongoCollection<Document> movies() {
        return db.getCollection(MOVIES);
    }

    @Override
    public StoreType type() {
        return type;
    }

    @Override
    public double ping() {
        return MongoSupport.ping(db);
    }

    // ===================================================================== Mapping

    /** Movie -> BSON-Dokument (genau das JSON-Modell aus docs/json-modell.md). */
    public static Document toDocument(Movie m) {
        List<Document> cast = new ArrayList<>(m.cast().size());
        for (CastMember c : m.cast()) {
            cast.add(new Document("actorId", c.actorId())
                    .append("name", c.name())
                    .append("role", c.role())
                    .append("billing", c.billing()));
        }
        List<Document> reviews = new ArrayList<>(m.reviews().size());
        for (Review r : m.reviews()) {
            reviews.add(new Document("user", r.user())
                    .append("stars", r.stars())
                    .append("comment", r.comment())
                    .append("createdAt", Date.from(r.createdAt())));
        }
        return new Document("_id", m.id())
                .append("title", m.title())
                .append("releaseYear", m.releaseYear())
                .append("durationMin", m.durationMin())
                .append("rating", m.rating())
                .append("price", m.price())
                .append("genres", m.genres())
                .append("cast", cast)
                .append("reviews", reviews);
    }

    static Movie fromDocument(Document d) {
        List<CastMember> cast = new ArrayList<>();
        for (Document c : d.getList("cast", Document.class, List.of())) {
            cast.add(new CastMember(c.getInteger("actorId"), c.getString("name"), c.getString("role"),
                    c.getInteger("billing")));
        }
        List<Review> reviews = new ArrayList<>();
        for (Document r : d.getList("reviews", Document.class, List.of())) {
            reviews.add(new Review(r.getString("user"), r.getInteger("stars"), r.getString("comment"),
                    r.getDate("createdAt").toInstant()));
        }
        return new Movie(((Number) d.get("_id")).longValue(), d.getString("title"), d.getInteger("releaseYear"),
                d.getInteger("durationMin"), MongoSupport.number(d, "rating"), MongoSupport.number(d, "price"),
                d.getList("genres", String.class, List.of()), cast, reviews);
    }

    private static MovieSummary toSummary(Document d) {
        return new MovieSummary(((Number) d.get("_id")).longValue(), d.getString("title"),
                d.getInteger("releaseYear"), MongoSupport.number(d, "rating"));
    }

    // ===================================================================== Struktur

    @Override
    public boolean exists() {
        return db.listCollectionNames().into(new ArrayList<>()).contains(MOVIES);
    }

    @Override
    public void setup(Variant variant, List<Actor> actors) {
        // Embedded braucht keine Stammdaten-Collection: Genres und Schauspielernamen stehen im Film-Dokument.
        db.drop();
        MongoSupport.createCollection(db, MOVIES, schema, variant.schema());
        if (variant.indexes()) {
            setIndexes(true);
        }
    }

    @Override
    public void setIndexes(boolean enabled) {
        MongoSupport.setIndexes(movies(), enabled);
    }

    @Override
    public void setSchema(boolean enabled) {
        MongoSupport.setValidator(db, MOVIES, schema, enabled);
    }

    @Override
    public StoreState state() {
        List<String> names = MongoSupport.indexNames(movies());
        boolean idx = MongoSupport.MOVIE_INDEXES.keySet().stream().allMatch(n -> names.contains(MOVIES + "." + n));
        return new StoreState(type(), type().label(), count(), idx, MongoSupport.hasValidator(db, MOVIES), true, names,
                type().isCloud(), ping(), null);
    }

    // ===================================================================== Writes

    @Override
    public void insertBulk(List<Movie> list) {
        List<Document> docs = new ArrayList<>(list.size());
        for (Movie m : list) {
            docs.add(toDocument(m));
        }
        movies().insertMany(docs);
    }

    @Override
    public void insertSingle(List<Movie> list) {
        MongoCollection<Document> coll = movies();
        for (Movie m : list) {
            coll.insertOne(toDocument(m));
        }
    }

    @Override
    public long count() {
        return movies().countDocuments();
    }

    @Override
    public long maxId() {
        Document d = movies().find().sort(Sorts.descending("_id")).projection(Projections.include("_id")).first();
        return d == null ? 0 : ((Number) d.get("_id")).longValue();
    }

    // ===================================================================== Reads

    @Override
    public List<Movie> findAll() {
        return movies().find().map(MongoEmbeddedStore::fromDocument).into(new ArrayList<>());
    }

    @Override
    public List<Movie> find(MovieFilter filter) {
        return movies().find(MongoSupport.filter(filter)).map(MongoEmbeddedStore::fromDocument)
                .into(new ArrayList<>());
    }

    static final Bson SUMMARY_PROJECTION = Projections.include("title", "releaseYear", "rating");
    static final Bson SUMMARY_SORT = Sorts.orderBy(Sorts.descending("rating"), Sorts.ascending("_id"));

    @Override
    public List<MovieSummary> findProjected(MovieFilter filter) {
        return movies().find(MongoSupport.filter(filter)).projection(SUMMARY_PROJECTION)
                .map(MongoEmbeddedStore::toSummary).into(new ArrayList<>());
    }

    @Override
    public List<MovieSummary> findProjectedSorted(MovieFilter filter) {
        return movies().find(MongoSupport.filter(filter)).projection(SUMMARY_PROJECTION).sort(SUMMARY_SORT)
                .map(MongoEmbeddedStore::toSummary).into(new ArrayList<>());
    }

    /** $unwind auf cast "dreht" das Modell um: aus Film-Dokumenten werden Schauspieler-Gruppen. */
    static List<Document> topActorsPipeline(int limit) {
        return List.of(
                new Document("$unwind", "$cast"),
                new Document("$group", new Document("_id", "$cast.actorId")
                        .append("name", new Document("$first", "$cast.name"))
                        .append("movies", new Document("$sum", 1))
                        .append("avgRating", new Document("$avg", "$rating"))),
                new Document("$sort", new Document("movies", -1).append("_id", 1)),
                new Document("$limit", limit));
    }

    @Override
    public List<ActorStat> topActors(int limit) {
        return movies().aggregate(topActorsPipeline(limit))
                .map(d -> new ActorStat(d.getInteger("_id"), d.getString("name"),
                        ((Number) d.get("movies")).longValue(), MongoSupport.number(d, "avgRating")))
                .into(new ArrayList<>());
    }

    /** Zwei $unwind hintereinander: genres × reviews, dann nach Genre gruppieren. */
    static final List<Document> GENRE_STARS_PIPELINE = List.of(
            new Document("$project", new Document("genres", 1).append("reviews.stars", 1)),
            new Document("$unwind", "$genres"),
            new Document("$unwind", "$reviews"),
            new Document("$group", new Document("_id", "$genres")
                    .append("reviews", new Document("$sum", 1))
                    .append("avgStars", new Document("$avg", "$reviews.stars"))),
            new Document("$sort", new Document("_id", 1)));

    @Override
    public List<GenreStat> genreStars() {
        return movies().aggregate(GENRE_STARS_PIPELINE)
                .map(d -> new GenreStat(d.getString("_id"), ((Number) d.get("reviews")).longValue(),
                        MongoSupport.number(d, "avgStars")))
                .into(new ArrayList<>());
    }

    // ===================================================================== Updates / Deletes

    static List<Bson> priceTimes(double factor) {
        // Pipeline-Update, damit der neue Preis aus dem alten berechnet werden kann
        return List.of(Updates.set("price",
                new Document("$round", List.of(new Document("$multiply", List.of("$price", factor)), 2))));
    }

    @Override
    public long updatePriceWhereYearBefore(int year, double factor) {
        return movies().updateMany(Filters.lt("releaseYear", year), priceTimes(factor)).getModifiedCount();
    }

    @Override
    public long updatePriceAll(double factor) {
        return movies().updateMany(new Document(), priceTimes(factor)).getModifiedCount();
    }

    @Override
    public long renameActor(Actor renamed) {
        // Nachteil der Denormalisierung: Der Name steht in JEDEM Film, in dem der Schauspieler mitspielt.
        return movies().updateMany(
                Filters.eq("cast.actorId", renamed.id()),
                Updates.set("cast.$[c].name", renamed.fullName()),
                new UpdateOptions().arrayFilters(List.of(Filters.eq("c.actorId", renamed.id()))))
                .getModifiedCount();
    }

    @Override
    public long deleteWhereRatingBelow(double value) {
        // Kein Cascade nötig: Besetzung und Reviews sind Teil des Dokuments
        return movies().deleteMany(Filters.lt("rating", value)).getDeletedCount();
    }

    // ===================================================================== Frontend-CRUD

    @Override
    public Optional<Movie> findById(long id) {
        return Optional.ofNullable(movies().find(Filters.eq("_id", id)).first()).map(MongoEmbeddedStore::fromDocument);
    }

    @Override
    public Page<Movie> page(MovieFilter filter, String sort, int skip, int limit) {
        Bson f = MongoSupport.filter(filter);
        long total = movies().countDocuments(f);
        List<Movie> items = movies().find(f).sort(MongoSupport.sort(sort)).skip(skip).limit(limit)
                .map(MongoEmbeddedStore::fromDocument).into(new ArrayList<>());
        return new Page<>(items, total);
    }

    @Override
    public boolean update(long id, MovieUpdate u) {
        List<Bson> sets = new ArrayList<>();
        if (u.title() != null) {
            sets.add(Updates.set("title", u.title()));
        }
        if (u.releaseYear() != null) {
            sets.add(Updates.set("releaseYear", u.releaseYear()));
        }
        if (u.rating() != null) {
            sets.add(Updates.set("rating", u.rating()));
        }
        if (u.price() != null) {
            sets.add(Updates.set("price", u.price()));
        }
        if (sets.isEmpty()) {
            return false;
        }
        return movies().updateOne(Filters.eq("_id", id), Updates.combine(sets)).getMatchedCount() > 0;
    }

    @Override
    public boolean delete(long id) {
        return movies().deleteOne(Filters.eq("_id", id)).getDeletedCount() > 0;
    }

    @Override
    public String raw(long id) {
        Document d = movies().find(Filters.eq("_id", id)).first();
        return d == null ? "nicht gefunden"
                : "// db." + MOVIES + " – 1 Dokument, alles eingebettet\n" + d.toJson(MongoSupport.PRETTY);
    }

    @Override
    public String explain(String query) {
        Bson f = MongoSupport.filter(BenchFilter.FILTER);
        return switch (query) {
            case "findFilter" -> MongoSupport.summarizeExplain("db.movies.find(" + json(f) + ")",
                    movies().find(f).explain(ExplainVerbosity.EXECUTION_STATS));
            case "findFilterProjectionSort" -> MongoSupport.summarizeExplain(
                    "db.movies.find(" + json(f) + ", {title, releaseYear, rating}).sort({rating: -1, _id: 1})",
                    movies().find(f).projection(SUMMARY_PROJECTION).sort(SUMMARY_SORT)
                            .explain(ExplainVerbosity.EXECUTION_STATS));
            case "aggTopActors" -> MongoSupport.summarizeExplain("db.movies.aggregate(topActors)",
                    movies().aggregate(topActorsPipeline(BenchFilter.TOP_ACTORS))
                            .explain(ExplainVerbosity.EXECUTION_STATS));
            case "aggGenreStars" -> MongoSupport.summarizeExplain("db.movies.aggregate(genreStars)",
                    movies().aggregate(GENRE_STARS_PIPELINE).explain(ExplainVerbosity.EXECUTION_STATS));
            case "actorMovies" -> MongoSupport.summarizeExplain(
                    "db.movies.find({\"cast.actorId\": " + BenchFilter.RENAME_ACTOR_ID + "})  – Filter des Rename-Updates",
                    movies().find(Filters.eq("cast.actorId", BenchFilter.RENAME_ACTOR_ID))
                            .explain(ExplainVerbosity.EXECUTION_STATS));
            default -> throw new IllegalArgumentException("Unbekannte Abfrage: " + query);
        };
    }

    private static String json(Bson b) {
        return b.toBsonDocument().toJson();
    }
}
