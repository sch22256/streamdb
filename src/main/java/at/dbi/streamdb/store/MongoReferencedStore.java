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
import com.mongodb.client.model.Aggregates;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * MongoDB-Variante mit REFERENCING (Bonus):
 * <pre>
 *   movies  { _id, title, …, genres: [..], cast: [{ actorId, role, billing }] }   – ohne Namen, ohne Reviews
 *   actors  { _id, firstName, lastName, birthYear }
 *   reviews { _id, movieId, user, stars, comment, createdAt }
 * </pre>
 * Für die Detailansicht müssen Schauspieler und Reviews per $lookup dazugeholt werden.
 */
public class MongoReferencedStore implements MovieStore {

    public static final String DATABASE = "streamdb_referenced";
    public static final String MOVIES = "movies";
    public static final String ACTORS = "actors";
    public static final String REVIEWS = "reviews";

    private final MongoDatabase db;
    private final StoreType type;
    private final Document movieSchema = MongoSupport.schema("referenced-movie.schema.json");
    private final Document actorSchema = MongoSupport.schema("referenced-actor.schema.json");
    private final Document reviewSchema = MongoSupport.schema("referenced-review.schema.json");

    public MongoReferencedStore(MongoClient client) {
        this(client, DATABASE);
    }

    /** Eigener Datenbankname, z. B. für die Tests. */
    public MongoReferencedStore(MongoClient client, String database) {
        this(client, database, StoreType.REFERENCED);
    }

    /** Für die Cloud-Variante (MongoDB Atlas): eigener Client, eigener DB-Name, eigener Typ. */
    public MongoReferencedStore(MongoClient client, String database, StoreType type) {
        this.db = client.getDatabase(database);
        this.type = type;
    }

    private MongoCollection<Document> movies() {
        return db.getCollection(MOVIES);
    }

    private MongoCollection<Document> actors() {
        return db.getCollection(ACTORS);
    }

    private MongoCollection<Document> reviews() {
        return db.getCollection(REVIEWS);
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

    static Document toMovieDocument(Movie m) {
        List<Document> cast = new ArrayList<>(m.cast().size());
        for (CastMember c : m.cast()) {
            cast.add(new Document("actorId", c.actorId()).append("role", c.role()).append("billing", c.billing()));
        }
        return new Document("_id", m.id())
                .append("title", m.title())
                .append("releaseYear", m.releaseYear())
                .append("durationMin", m.durationMin())
                .append("rating", m.rating())
                .append("price", m.price())
                .append("genres", m.genres())
                .append("cast", cast);
    }

    static List<Document> toReviewDocuments(Movie m) {
        List<Document> list = new ArrayList<>(m.reviews().size());
        for (Review r : m.reviews()) {
            list.add(new Document("movieId", m.id())
                    .append("user", r.user())
                    .append("stars", r.stars())
                    .append("comment", r.comment())
                    .append("createdAt", Date.from(r.createdAt())));
        }
        return list;
    }

    /** Ergebnis der $lookup-Pipeline -> Movie (Schauspielernamen werden aus actorDocs eingesetzt). */
    private static Movie fromLookup(Document d) {
        Map<Integer, String> names = new HashMap<>();
        for (Document a : d.getList("actorDocs", Document.class, List.of())) {
            names.put(a.getInteger("_id"), a.getString("firstName") + " " + a.getString("lastName"));
        }
        List<CastMember> cast = new ArrayList<>();
        for (Document c : d.getList("cast", Document.class, List.of())) {
            int actorId = c.getInteger("actorId");
            cast.add(new CastMember(actorId, names.get(actorId), c.getString("role"), c.getInteger("billing")));
        }
        cast.sort(Comparator.comparingInt(CastMember::billing));
        List<Review> reviews = new ArrayList<>();
        for (Document r : d.getList("reviews", Document.class, List.of())) {
            reviews.add(new Review(r.getString("user"), r.getInteger("stars"), r.getString("comment"),
                    r.getDate("createdAt").toInstant()));
        }
        reviews.sort(Comparator.comparing(Review::createdAt));
        return new Movie(((Number) d.get("_id")).longValue(), d.getString("title"), d.getInteger("releaseYear"),
                d.getInteger("durationMin"), MongoSupport.number(d, "rating"), MongoSupport.number(d, "price"),
                d.getList("genres", String.class, List.of()), cast, reviews);
    }

    /** Die beiden $lookup-Stages, die aus den Referenzen wieder den vollständigen Film machen. */
    private static List<Bson> lookups() {
        return List.of(
                Aggregates.lookup(REVIEWS, "_id", "movieId", "reviews"),
                Aggregates.lookup(ACTORS, "cast.actorId", "_id", "actorDocs"));
    }

    private List<Movie> aggregateFull(List<Bson> before) {
        List<Bson> pipeline = new ArrayList<>(before);
        pipeline.addAll(lookups());
        return movies().aggregate(pipeline).map(MongoReferencedStore::fromLookup)
                .into(new ArrayList<>());
    }

    // ===================================================================== Struktur

    @Override
    public boolean exists() {
        return db.listCollectionNames().into(new ArrayList<>()).contains(MOVIES);
    }

    @Override
    public void setup(Variant variant, List<Actor> actorList) {
        db.drop();
        MongoSupport.createCollection(db, MOVIES, movieSchema, variant.schema());
        MongoSupport.createCollection(db, ACTORS, actorSchema, variant.schema());
        MongoSupport.createCollection(db, REVIEWS, reviewSchema, variant.schema());
        // "Fremdschlüssel"-Index: gehört zum Modell, existiert in jeder Variante (sonst wäre $lookup O(n·m))
        reviews().createIndex(new Document("movieId", 1), new IndexOptions().name("ix_movieId"));
        List<Document> docs = new ArrayList<>(actorList.size());
        for (Actor a : actorList) {
            docs.add(new Document("_id", a.id()).append("firstName", a.firstName())
                    .append("lastName", a.lastName()).append("birthYear", a.birthYear()));
        }
        actors().insertMany(docs);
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
        MongoSupport.setValidator(db, MOVIES, movieSchema, enabled);
        MongoSupport.setValidator(db, ACTORS, actorSchema, enabled);
        MongoSupport.setValidator(db, REVIEWS, reviewSchema, enabled);
    }

    @Override
    public StoreState state() {
        List<String> names = new ArrayList<>(MongoSupport.indexNames(movies()));
        names.addAll(MongoSupport.indexNames(actors()));
        names.addAll(MongoSupport.indexNames(reviews()));
        boolean idx = MongoSupport.MOVIE_INDEXES.keySet().stream().allMatch(n -> names.contains(MOVIES + "." + n));
        return new StoreState(type(), type().label(), count(), idx, MongoSupport.hasValidator(db, MOVIES), true, names,
                type().isCloud(), ping(), null);
    }

    // ===================================================================== Writes

    @Override
    public void insertBulk(List<Movie> list) {
        List<Document> movieDocs = new ArrayList<>(list.size());
        List<Document> reviewDocs = new ArrayList<>(list.size() * 3);
        for (Movie m : list) {
            movieDocs.add(toMovieDocument(m));
            reviewDocs.addAll(toReviewDocuments(m));
        }
        movies().insertMany(movieDocs);
        if (!reviewDocs.isEmpty()) {
            reviews().insertMany(reviewDocs);
        }
    }

    @Override
    public void insertSingle(List<Movie> list) {
        for (Movie m : list) {
            movies().insertOne(toMovieDocument(m));
            List<Document> r = toReviewDocuments(m);
            if (!r.isEmpty()) {
                reviews().insertMany(r);
            }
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
        return aggregateFull(List.of());
    }

    @Override
    public List<Movie> find(MovieFilter filter) {
        return aggregateFull(List.of(Aggregates.match(MongoSupport.filter(filter))));
    }

    @Override
    public List<MovieSummary> findProjected(MovieFilter filter) {
        // Projektion braucht keine Referenzen -> gleich schnell wie embedded
        return movies().find(MongoSupport.filter(filter)).projection(MongoEmbeddedStore.SUMMARY_PROJECTION)
                .map(MongoReferencedStore::toSummary).into(new ArrayList<>());
    }

    @Override
    public List<MovieSummary> findProjectedSorted(MovieFilter filter) {
        return movies().find(MongoSupport.filter(filter)).projection(MongoEmbeddedStore.SUMMARY_PROJECTION)
                .sort(MongoEmbeddedStore.SUMMARY_SORT).map(MongoReferencedStore::toSummary).into(new ArrayList<>());
    }

    private static MovieSummary toSummary(Document d) {
        return new MovieSummary(((Number) d.get("_id")).longValue(), d.getString("title"),
                d.getInteger("releaseYear"), MongoSupport.number(d, "rating"));
    }

    static List<Document> topActorsPipeline(int limit) {
        return List.of(
                new Document("$unwind", "$cast"),
                new Document("$group", new Document("_id", "$cast.actorId")
                        .append("movies", new Document("$sum", 1))
                        .append("avgRating", new Document("$avg", "$rating"))),
                new Document("$sort", new Document("movies", -1).append("_id", 1)),
                new Document("$limit", limit),
                // Namen erst NACH dem Limit dazuholen: nur 10 Lookups statt hunderttausender
                new Document("$lookup", new Document("from", ACTORS).append("localField", "_id")
                        .append("foreignField", "_id").append("as", "actor")),
                new Document("$unwind", "$actor"));
    }

    @Override
    public List<ActorStat> topActors(int limit) {
        return movies().aggregate(topActorsPipeline(limit))
                .map(d -> {
                    Document a = d.get("actor", Document.class);
                    return new ActorStat(d.getInteger("_id"), a.getString("firstName") + " " + a.getString("lastName"),
                            ((Number) d.get("movies")).longValue(), MongoSupport.number(d, "avgRating"));
                })
                .into(new ArrayList<>());
    }

    /** Reviews kennen das Genre nicht -> von movies aus per $lookup die Reviews holen, dann 2× $unwind. */
    static final List<Document> GENRE_STARS_PIPELINE = List.of(
            new Document("$project", new Document("genres", 1)),
            new Document("$lookup", new Document("from", REVIEWS).append("localField", "_id")
                    .append("foreignField", "movieId").append("as", "reviews")
                    .append("pipeline", List.of(new Document("$project", new Document("stars", 1).append("_id", 0))))),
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

    @Override
    public long updatePriceWhereYearBefore(int year, double factor) {
        return movies().updateMany(Filters.lt("releaseYear", year), MongoEmbeddedStore.priceTimes(factor))
                .getModifiedCount();
    }

    @Override
    public long updatePriceAll(double factor) {
        return movies().updateMany(new Document(), MongoEmbeddedStore.priceTimes(factor)).getModifiedCount();
    }

    @Override
    public long renameActor(Actor renamed) {
        // Wie relational: genau ein Dokument
        return actors().updateOne(Filters.eq("_id", renamed.id()),
                Updates.combine(Updates.set("firstName", renamed.firstName()),
                        Updates.set("lastName", renamed.lastName()))).getModifiedCount();
    }

    @Override
    public long deleteWhereRatingBelow(double value) {
        // Kein ON DELETE CASCADE in Mongo: die Anwendung muss die Reviews selbst löschen
        List<Object> ids = movies().find(Filters.lt("rating", value)).projection(Projections.include("_id"))
                .map(d -> d.get("_id")).into(new ArrayList<>());
        if (ids.isEmpty()) {
            return 0;
        }
        reviews().deleteMany(Filters.in("movieId", ids));
        return movies().deleteMany(Filters.in("_id", ids)).getDeletedCount();
    }

    // ===================================================================== Frontend-CRUD

    @Override
    public Optional<Movie> findById(long id) {
        return aggregateFull(List.of(Aggregates.match(Filters.eq("_id", id)))).stream().findFirst();
    }

    @Override
    public Page<Movie> page(MovieFilter filter, String sort, int skip, int limit) {
        Bson f = MongoSupport.filter(filter);
        long total = movies().countDocuments(f);
        List<Movie> items = aggregateFull(List.of(Aggregates.match(f), Aggregates.sort(MongoSupport.sort(sort)),
                Aggregates.skip(skip), Aggregates.limit(limit)));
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
        reviews().deleteMany(Filters.eq("movieId", id));
        return movies().deleteOne(Filters.eq("_id", id)).getDeletedCount() > 0;
    }

    @Override
    public String raw(long id) {
        Document m = movies().find(Filters.eq("_id", id)).first();
        if (m == null) {
            return "nicht gefunden";
        }
        List<Object> actorIds = m.getList("cast", Document.class, List.of()).stream()
                .map(c -> (Object) c.getInteger("actorId")).toList();
        StringBuilder sb = new StringBuilder();
        sb.append("// db.movies – 1 Dokument (cast enthält nur actorId-Referenzen)\n")
                .append(m.toJson(MongoSupport.PRETTY)).append("\n\n");
        List<Document> a = actors().find(Filters.in("_id", actorIds)).into(new ArrayList<>());
        sb.append("// db.actors – ").append(a.size()).append(" referenzierte Dokumente\n");
        a.forEach(d -> sb.append(d.toJson()).append('\n'));
        List<Document> r = reviews().find(Filters.eq("movieId", id)).into(new ArrayList<>());
        sb.append("\n// db.reviews – ").append(r.size()).append(" Dokumente mit movieId = ").append(id).append('\n');
        r.forEach(d -> sb.append(d.toJson()).append('\n'));
        return sb.toString();
    }

    @Override
    public String explain(String query) {
        Bson f = MongoSupport.filter(BenchFilter.FILTER);
        return switch (query) {
            case "findFilter" -> {
                List<Bson> pipeline = new ArrayList<>(List.of(Aggregates.match(f)));
                pipeline.addAll(lookups());
                yield MongoSupport.summarizeExplain("db.movies.aggregate([$match, $lookup reviews, $lookup actors])",
                        movies().aggregate(pipeline).explain(ExplainVerbosity.EXECUTION_STATS));
            }
            case "findFilterProjectionSort" -> MongoSupport.summarizeExplain(
                    "db.movies.find(filter, {title, releaseYear, rating}).sort({rating: -1, _id: 1})",
                    movies().find(f).projection(MongoEmbeddedStore.SUMMARY_PROJECTION)
                            .sort(MongoEmbeddedStore.SUMMARY_SORT).explain(ExplainVerbosity.EXECUTION_STATS));
            case "aggTopActors" -> MongoSupport.summarizeExplain("db.movies.aggregate(topActors)",
                    movies().aggregate(topActorsPipeline(BenchFilter.TOP_ACTORS))
                            .explain(ExplainVerbosity.EXECUTION_STATS));
            case "aggGenreStars" -> MongoSupport.summarizeExplain("db.movies.aggregate(genreStars)",
                    movies().aggregate(GENRE_STARS_PIPELINE).explain(ExplainVerbosity.EXECUTION_STATS));
            case "actorMovies" -> MongoSupport.summarizeExplain(
                    "db.movies.find({\"cast.actorId\": " + BenchFilter.RENAME_ACTOR_ID + "})",
                    movies().find(Filters.eq("cast.actorId", BenchFilter.RENAME_ACTOR_ID))
                            .explain(ExplainVerbosity.EXECUTION_STATS));
            default -> throw new IllegalArgumentException("Unbekannte Abfrage: " + query);
        };
    }
}
