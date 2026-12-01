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
import at.dbi.streamdb.seed.DataGenerator;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Relationale Variante: 6 Tabellen, Zugriff über plain JDBC (JdbcTemplate).
 * Ein vollständiger Film wird aus 4 Abfragen zusammengesetzt (movie, movie_genre, movie_actor, review) –
 * genau das, was ein ORM mit Batch-Fetching auch machen würde.
 */
public class PostgresStore implements MovieStore {

    private static final int BATCH_SIZE = 1_000;

    /** Zusätzliche Indizes der Variante "index" (Name -> DDL). */
    static final Map<String, String> INDEXES = new LinkedHashMap<>();

    static {
        INDEXES.put("ix_movie_release_year", "CREATE INDEX ix_movie_release_year ON movie (release_year)");
        INDEXES.put("ix_movie_rating", "CREATE INDEX ix_movie_rating ON movie (rating)");
        INDEXES.put("ix_movie_genre_genre", "CREATE INDEX ix_movie_genre_genre ON movie_genre (genre_id, movie_id)");
        INDEXES.put("ix_movie_actor_actor", "CREATE INDEX ix_movie_actor_actor ON movie_actor (actor_id)");
    }

    private static final String MOVIE_COLS = "m.id, m.title, m.release_year, m.duration_min, m.rating, m.price";
    private static final String INSERT_MOVIE =
            "INSERT INTO movie (id, title, release_year, duration_min, rating, price) VALUES (?, ?, ?, ?, ?, ?)";
    private static final String INSERT_MOVIE_GENRE = "INSERT INTO movie_genre (movie_id, genre_id) VALUES (?, ?)";
    private static final String INSERT_MOVIE_ACTOR =
            "INSERT INTO movie_actor (movie_id, actor_id, role_name, billing) VALUES (?, ?, ?, ?)";
    private static final String INSERT_REVIEW =
            "INSERT INTO review (movie_id, user_name, stars, comment, created_at) VALUES (?, ?, ?, ?, ?)";

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final StoreType type;

    public PostgresStore(DataSource dataSource) {
        this(dataSource, StoreType.POSTGRES);
    }

    /** Für die Cloud-Variante: andere Verbindung, anderer Typ – gleicher Code. */
    public PostgresStore(DataSource dataSource, StoreType type) {
        this.dataSource = dataSource;
        this.jdbc = new JdbcTemplate(dataSource);
        this.type = type;
    }

    @Override
    public StoreType type() {
        return type;
    }

    @Override
    public double ping() {
        jdbc.queryForObject("SELECT 1", Integer.class);          // Verbindung aufwärmen
        long t0 = System.nanoTime();
        for (int i = 0; i < 3; i++) {
            jdbc.queryForObject("SELECT 1", Integer.class);
        }
        return Math.round((System.nanoTime() - t0) / 3 / 1e4) / 100.0;
    }

    // ===================================================================== Struktur

    @Override
    public boolean exists() {
        Boolean exists = jdbc.queryForObject("SELECT to_regclass('movie') IS NOT NULL", Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public void setup(Variant variant, List<Actor> actors) {
        jdbc.execute(readResource("sql/schema.sql"));
        List<Object[]> genres = new ArrayList<>();
        for (int i = 0; i < DataGenerator.GENRES.size(); i++) {
            genres.add(new Object[]{i + 1, DataGenerator.GENRES.get(i)});
        }
        jdbc.batchUpdate("INSERT INTO genre (id, name) VALUES (?, ?)", genres);
        jdbc.batchUpdate("INSERT INTO actor (id, first_name, last_name, birth_year) VALUES (?, ?, ?, ?)",
                actors.stream().map(a -> new Object[]{a.id(), a.firstName(), a.lastName(), a.birthYear()}).toList());
        if (variant.indexes()) {
            setIndexes(true);
        }
        jdbc.execute("ANALYZE genre; ANALYZE actor");
    }

    @Override
    public void afterBulkLoad() {
        // Statistiken für den Query-Planer aktualisieren (Mongo braucht das nicht). Wird nicht gemessen.
        jdbc.execute("ANALYZE");
    }

    @Override
    public void setIndexes(boolean enabled) {
        for (var e : INDEXES.entrySet()) {
            jdbc.execute("DROP INDEX IF EXISTS " + e.getKey());
            if (enabled) {
                jdbc.execute(e.getValue());
            }
        }
        jdbc.execute("ANALYZE");
    }

    @Override
    public void setSchema(boolean enabled) {
        // Relational ist das Schema immer aktiv (DDL, NOT NULL, CHECK, FK) – nichts zu tun.
    }

    @Override
    public StoreState state() {
        List<String> names = jdbc.queryForList(
                "SELECT indexname FROM pg_indexes WHERE schemaname = current_schema() ORDER BY tablename, indexname",
                String.class);
        boolean idx = names.containsAll(INDEXES.keySet());
        return new StoreState(type(), type().label(), count(), idx, true, false, names, type().isCloud(), ping(), null);
    }

    // ===================================================================== Writes

    @Override
    public void insertBulk(List<Movie> movies) {
        try (Connection con = dataSource.getConnection()) {
            con.setAutoCommit(false);
            try (PreparedStatement pm = con.prepareStatement(INSERT_MOVIE);
                 PreparedStatement pg = con.prepareStatement(INSERT_MOVIE_GENRE);
                 PreparedStatement pa = con.prepareStatement(INSERT_MOVIE_ACTOR);
                 PreparedStatement pr = con.prepareStatement(INSERT_REVIEW)) {
                int n = 0;
                for (Movie m : movies) {
                    addMovie(m, pm, pg, pa, pr);
                    if (++n % BATCH_SIZE == 0) {
                        executeBatches(pm, pg, pa, pr);
                    }
                }
                executeBatches(pm, pg, pa, pr);
                con.commit();
            } catch (SQLException e) {
                con.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Bulk-Insert fehlgeschlagen: " + e.getMessage(), e);
        }
    }

    @Override
    public void insertSingle(List<Movie> movies) {
        try (Connection con = dataSource.getConnection()) {
            con.setAutoCommit(false);
            try (PreparedStatement pm = con.prepareStatement(INSERT_MOVIE);
                 PreparedStatement pg = con.prepareStatement(INSERT_MOVIE_GENRE);
                 PreparedStatement pa = con.prepareStatement(INSERT_MOVIE_ACTOR);
                 PreparedStatement pr = con.prepareStatement(INSERT_REVIEW)) {
                for (Movie m : movies) {
                    // Eine Transaktion pro Film (entspricht insertOne in Mongo)
                    addMovie(m, pm, pg, pa, pr);
                    executeBatches(pm, pg, pa, pr);
                    con.commit();
                }
            } catch (SQLException e) {
                con.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Insert fehlgeschlagen: " + e.getMessage(), e);
        }
    }

    private void addMovie(Movie m, PreparedStatement pm, PreparedStatement pg,
                          PreparedStatement pa, PreparedStatement pr) throws SQLException {
        pm.setLong(1, m.id());
        pm.setString(2, m.title());
        pm.setInt(3, m.releaseYear());
        pm.setInt(4, m.durationMin());
        pm.setBigDecimal(5, BigDecimal.valueOf(m.rating()));
        pm.setBigDecimal(6, BigDecimal.valueOf(m.price()));
        pm.addBatch();
        for (String g : m.genres()) {
            pg.setLong(1, m.id());
            pg.setInt(2, genreId(g));
            pg.addBatch();
        }
        for (CastMember c : m.cast()) {
            pa.setLong(1, m.id());
            pa.setInt(2, c.actorId());
            pa.setString(3, c.role());
            pa.setInt(4, c.billing());
            pa.addBatch();
        }
        for (Review r : m.reviews()) {
            pr.setLong(1, m.id());
            pr.setString(2, r.user());
            pr.setInt(3, r.stars());
            pr.setString(4, r.comment());
            pr.setObject(5, OffsetDateTime.ofInstant(r.createdAt(), ZoneOffset.UTC));
            pr.addBatch();
        }
    }

    private static void executeBatches(PreparedStatement... statements) throws SQLException {
        // Reihenfolge wichtig: zuerst movie, dann die Kindtabellen (Fremdschlüssel)
        for (PreparedStatement ps : statements) {
            ps.executeBatch();
        }
    }

    private static int genreId(String name) {
        int idx = DataGenerator.GENRES.indexOf(name);
        if (idx < 0) {
            throw new IllegalArgumentException("Unbekanntes Genre: " + name);
        }
        return idx + 1;
    }

    @Override
    public long count() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM movie", Long.class);
    }

    @Override
    public long maxId() {
        return jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) FROM movie", Long.class);
    }

    // ===================================================================== Reads

    @Override
    public List<Movie> findAll() {
        return loadFull(Where.NONE, "", null, 0);
    }

    @Override
    public List<Movie> find(MovieFilter filter) {
        return loadFull(where(filter), "", null, 0);
    }

    @Override
    public List<MovieSummary> findProjected(MovieFilter filter) {
        Where w = where(filter);
        return jdbc.query("SELECT m.id, m.title, m.release_year, m.rating FROM movie m" + w.sql(),
                (rs, i) -> new MovieSummary(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getDouble(4)),
                w.params());
    }

    @Override
    public List<MovieSummary> findProjectedSorted(MovieFilter filter) {
        Where w = where(filter);
        return jdbc.query("SELECT m.id, m.title, m.release_year, m.rating FROM movie m" + w.sql()
                        + " ORDER BY m.rating DESC, m.id",
                (rs, i) -> new MovieSummary(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getDouble(4)),
                w.params());
    }

    static final String SQL_TOP_ACTORS = """
            SELECT a.id, a.first_name || ' ' || a.last_name AS name,
                   COUNT(*) AS movies, AVG(m.rating) AS avg_rating
            FROM movie_actor ma
                JOIN actor a ON a.id = ma.actor_id
                JOIN movie m ON m.id = ma.movie_id
            GROUP BY a.id, a.first_name, a.last_name
            ORDER BY movies DESC, a.id
            LIMIT ?""";

    @Override
    public List<ActorStat> topActors(int limit) {
        return jdbc.query(SQL_TOP_ACTORS,
                (rs, i) -> new ActorStat(rs.getInt(1), rs.getString(2), rs.getLong(3), rs.getDouble(4)), limit);
    }

    static final String SQL_GENRE_STARS = """
            SELECT g.name, COUNT(*) AS reviews, AVG(r.stars) AS avg_stars
            FROM movie_genre mg
                JOIN genre g ON g.id = mg.genre_id
                JOIN review r ON r.movie_id = mg.movie_id
            GROUP BY g.name
            ORDER BY g.name""";

    @Override
    public List<GenreStat> genreStars() {
        return jdbc.query(SQL_GENRE_STARS,
                (rs, i) -> new GenreStat(rs.getString(1), rs.getLong(2), rs.getDouble(3)));
    }

    // ===================================================================== Updates / Deletes

    @Override
    public long updatePriceWhereYearBefore(int year, double factor) {
        return jdbc.update("UPDATE movie SET price = ROUND(price * ?, 2) WHERE release_year < ?",
                BigDecimal.valueOf(factor), year);
    }

    @Override
    public long updatePriceAll(double factor) {
        return jdbc.update("UPDATE movie SET price = ROUND(price * ?, 2)", BigDecimal.valueOf(factor));
    }

    @Override
    public long renameActor(Actor renamed) {
        // Normalisiert: der Name steht genau einmal in der DB
        return jdbc.update("UPDATE actor SET first_name = ?, last_name = ? WHERE id = ?",
                renamed.firstName(), renamed.lastName(), renamed.id());
    }

    @Override
    public long deleteWhereRatingBelow(double value) {
        // ON DELETE CASCADE löscht movie_genre, movie_actor und review mit
        return jdbc.update("DELETE FROM movie WHERE rating < ?", BigDecimal.valueOf(value));
    }

    // ===================================================================== Frontend-CRUD

    @Override
    public Optional<Movie> findById(long id) {
        return loadFull(new Where(" WHERE m.id = ?", new Object[]{id}), "", null, 0).stream().findFirst();
    }

    @Override
    public Page<Movie> page(MovieFilter filter, String sort, int skip, int limit) {
        Where w = where(filter);
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM movie m" + w.sql(), Long.class, w.params());
        String order = switch (sort == null ? "id" : sort) {
            case "rating" -> " ORDER BY m.rating DESC, m.id";
            case "year" -> " ORDER BY m.release_year DESC, m.id";
            case "title" -> " ORDER BY m.title, m.id";
            default -> " ORDER BY m.id";
        };
        return new Page<>(loadFull(w, order, limit, skip), total);
    }

    @Override
    public boolean update(long id, MovieUpdate u) {
        List<String> sets = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        if (u.title() != null) {
            sets.add("title = ?");
            params.add(u.title());
        }
        if (u.releaseYear() != null) {
            sets.add("release_year = ?");
            params.add(u.releaseYear());
        }
        if (u.rating() != null) {
            sets.add("rating = ?");
            params.add(BigDecimal.valueOf(u.rating()));
        }
        if (u.price() != null) {
            sets.add("price = ?");
            params.add(BigDecimal.valueOf(u.price()));
        }
        if (sets.isEmpty()) {
            return false;
        }
        params.add(id);
        return jdbc.update("UPDATE movie SET " + String.join(", ", sets) + " WHERE id = ?", params.toArray()) > 0;
    }

    @Override
    public boolean delete(long id) {
        return jdbc.update("DELETE FROM movie WHERE id = ?", id) > 0;
    }

    @Override
    public String raw(long id) {
        StringBuilder sb = new StringBuilder();
        appendTable(sb, "movie", "SELECT * FROM movie WHERE id = ?", id);
        appendTable(sb, "movie_genre  (m:n)", "SELECT * FROM movie_genre WHERE movie_id = ? ORDER BY genre_id", id);
        appendTable(sb, "genre", "SELECT g.* FROM genre g JOIN movie_genre mg ON mg.genre_id = g.id "
                + "WHERE mg.movie_id = ? ORDER BY g.id", id);
        appendTable(sb, "movie_actor  (m:n)", "SELECT * FROM movie_actor WHERE movie_id = ? ORDER BY billing", id);
        appendTable(sb, "actor", "SELECT a.* FROM actor a JOIN movie_actor ma ON ma.actor_id = a.id "
                + "WHERE ma.movie_id = ? ORDER BY ma.billing", id);
        appendTable(sb, "review  (1:n)", "SELECT * FROM review WHERE movie_id = ? ORDER BY id", id);
        return sb.toString();
    }

    private void appendTable(StringBuilder sb, String title, String sql, Object... params) {
        List<Map<String, Object>> rows = jdbc.queryForList(sql, params);
        sb.append("── ").append(title).append(" (").append(rows.size()).append(rows.size() == 1 ? " Zeile" : " Zeilen")
                .append(")\n");
        if (rows.isEmpty()) {
            sb.append("   –\n\n");
            return;
        }
        List<String> cols = new ArrayList<>(rows.getFirst().keySet());
        int[] width = new int[cols.size()];
        for (int c = 0; c < cols.size(); c++) {
            width[c] = cols.get(c).length();
            for (var row : rows) {
                width[c] = Math.max(width[c], Math.min(40, String.valueOf(row.get(cols.get(c))).length()));
            }
        }
        for (int c = 0; c < cols.size(); c++) {
            sb.append(pad(cols.get(c), width[c])).append(" │ ");
        }
        sb.append('\n');
        for (var row : rows) {
            for (int c = 0; c < cols.size(); c++) {
                String v = String.valueOf(row.get(cols.get(c)));
                sb.append(pad(v.length() > 40 ? v.substring(0, 39) + "…" : v, width[c])).append(" │ ");
            }
            sb.append('\n');
        }
        sb.append('\n');
    }

    private static String pad(String s, int w) {
        return s.length() >= w ? s : s + " ".repeat(w - s.length());
    }

    @Override
    public String explain(String query) {
        MovieFilter f = BenchFilter.FILTER;
        Where w = where(f);
        return switch (query) {
            case "findFilter" -> {
                String sub = " WHERE x.movie_id IN (SELECT m.id FROM movie m" + w.sql() + ")";
                yield "-- Ein vollständiger Film braucht 4 Abfragen:\n\n"
                        + explainSql("SELECT " + MOVIE_COLS + " FROM movie m" + w.sql(), w.params())
                        + explainSql("SELECT x.movie_id, g.name FROM movie_genre x JOIN genre g ON g.id = x.genre_id"
                        + sub, w.params())
                        + explainSql("SELECT x.movie_id, x.actor_id, a.first_name, a.last_name, x.role_name, x.billing "
                        + "FROM movie_actor x JOIN actor a ON a.id = x.actor_id" + sub, w.params())
                        + explainSql("SELECT x.movie_id, x.user_name, x.stars, x.comment, x.created_at FROM review x"
                        + sub, w.params());
            }
            case "findFilterProjectionSort" -> explainSql("SELECT m.id, m.title, m.release_year, m.rating FROM movie m"
                    + w.sql() + " ORDER BY m.rating DESC, m.id", w.params());
            case "aggTopActors" -> explainSql(SQL_TOP_ACTORS, new Object[]{10});
            case "aggGenreStars" -> explainSql(SQL_GENRE_STARS, new Object[0]);
            case "actorMovies" -> explainSql("SELECT m.id, m.title FROM movie m JOIN movie_actor ma ON ma.movie_id = m.id "
                    + "WHERE ma.actor_id = ?", new Object[]{BenchFilter.RENAME_ACTOR_ID});
            default -> throw new IllegalArgumentException("Unbekannte Abfrage: " + query);
        };
    }

    private String explainSql(String sql, Object[] params) {
        List<String> lines = jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + sql, String.class, params);
        return sql.strip() + "\n" + lines.stream().map(l -> "  " + l).collect(Collectors.joining("\n")) + "\n\n";
    }

    // ===================================================================== Hilfsfunktionen

    private record Where(String sql, Object[] params) {
        static final Where NONE = new Where("", new Object[0]);
    }

    private static Where where(MovieFilter f) {
        if (f == null || f.isEmpty()) {
            return Where.NONE;
        }
        List<String> cond = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        if (f.genre() != null) {
            cond.add("EXISTS (SELECT 1 FROM movie_genre fg JOIN genre fgn ON fgn.id = fg.genre_id "
                    + "WHERE fg.movie_id = m.id AND fgn.name = ?)");
            params.add(f.genre());
        }
        if (f.minYear() != null) {
            cond.add("m.release_year >= ?");
            params.add(f.minYear());
        }
        if (f.titleContains() != null && !f.titleContains().isBlank()) {
            cond.add("m.title ILIKE ?");
            params.add("%" + f.titleContains().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        return new Where(" WHERE " + String.join(" AND ", cond), params.toArray());
    }

    /** Mutable Hilfsklasse zum Zusammensetzen eines Films aus mehreren Tabellen. */
    private static final class MovieRow {
        final long id;
        final String title;
        final int year;
        final int duration;
        final double rating;
        final double price;
        final List<String> genres = new ArrayList<>(3);
        final List<CastMember> cast = new ArrayList<>(8);
        final List<Review> reviews = new ArrayList<>(6);

        MovieRow(long id, String title, int year, int duration, double rating, double price) {
            this.id = id;
            this.title = title;
            this.year = year;
            this.duration = duration;
            this.rating = rating;
            this.price = price;
        }

        Movie toMovie() {
            return new Movie(id, title, year, duration, rating, price, genres, cast, reviews);
        }
    }

    /**
     * Lädt vollständige Filme: 1 Abfrage für die Filme + je 1 Abfrage für Genres, Besetzung und Reviews.
     * Die Kindabfragen werden mit derselben Bedingung (Subquery) bzw. mit der ID-Liste der Seite eingeschränkt.
     */
    private List<Movie> loadFull(Where w, String orderBy, Integer limit, int offset) {
        String paging = limit == null ? "" : " LIMIT " + limit + " OFFSET " + offset;
        Map<Long, MovieRow> rows = new LinkedHashMap<>();
        jdbc.query("SELECT " + MOVIE_COLS + " FROM movie m" + w.sql() + orderBy + paging, rs -> {
            long id = rs.getLong(1);
            rows.put(id, new MovieRow(id, rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getDouble(5),
                    rs.getDouble(6)));
        }, w.params());
        if (rows.isEmpty()) {
            return List.of();
        }

        String childWhere;
        Object[] childParams;
        if (limit != null) {
            childWhere = " WHERE x.movie_id = ANY(?)";
            childParams = new Object[]{rows.keySet().stream().mapToLong(Long::longValue).toArray()};
        } else if (w.sql().isEmpty()) {
            childWhere = "";
            childParams = new Object[0];
        } else {
            childWhere = " WHERE x.movie_id IN (SELECT m.id FROM movie m" + w.sql() + ")";
            childParams = w.params();
        }

        jdbc.query("SELECT x.movie_id, g.name FROM movie_genre x JOIN genre g ON g.id = x.genre_id"
                + childWhere + " ORDER BY x.movie_id, g.id", rs -> {
            MovieRow r = rows.get(rs.getLong(1));
            if (r != null) {
                r.genres.add(rs.getString(2));
            }
        }, childParams);

        jdbc.query("SELECT x.movie_id, x.actor_id, a.first_name, a.last_name, x.role_name, x.billing "
                + "FROM movie_actor x JOIN actor a ON a.id = x.actor_id"
                + childWhere + " ORDER BY x.movie_id, x.billing", rs -> {
            MovieRow r = rows.get(rs.getLong(1));
            if (r != null) {
                r.cast.add(new CastMember(rs.getInt(2), rs.getString(3) + " " + rs.getString(4),
                        rs.getString(5), rs.getInt(6)));
            }
        }, childParams);

        jdbc.query("SELECT x.movie_id, x.user_name, x.stars, x.comment, x.created_at FROM review x"
                + childWhere + " ORDER BY x.movie_id, x.created_at, x.id", rs -> {
            MovieRow r = rows.get(rs.getLong(1));
            if (r != null) {
                r.reviews.add(new Review(rs.getString(2), rs.getInt(3), rs.getString(4),
                        rs.getObject(5, OffsetDateTime.class).toInstant()));
            }
        }, childParams);

        List<Movie> result = new ArrayList<>(rows.size());
        for (MovieRow r : rows.values()) {
            result.add(r.toMovie());
        }
        return result;
    }

    private static String readResource(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
