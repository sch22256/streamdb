package at.dbi.streamdb.store;

import at.dbi.streamdb.model.Actor;
import at.dbi.streamdb.model.Movie;
import at.dbi.streamdb.model.Results.ActorStat;
import at.dbi.streamdb.model.Results.GenreStat;
import at.dbi.streamdb.model.Results.MovieFilter;
import at.dbi.streamdb.model.Results.MovieSummary;
import at.dbi.streamdb.model.Results.MovieUpdate;
import at.dbi.streamdb.model.Results.Page;

import java.util.List;
import java.util.Optional;

/**
 * Gemeinsame Schnittstelle der drei Persistenzvarianten:
 * PostgreSQL (relational), MongoDB embedded und MongoDB referencing.
 * Benchmark, Frontend und Tests arbeiten nur gegen dieses Interface.
 */
public interface MovieStore {

    StoreType type();

    // ---------------------------------------------------------------- Struktur
    /** true, wenn Tabellen bzw. Collections schon existieren. */
    boolean exists();

    /** Löscht alles, legt die Struktur neu an, schreibt Stammdaten (Genres, Schauspieler) und setzt die Variante. */
    void setup(Variant variant, List<Actor> actors);

    /** Wird nach einem Massen-Insert (nicht gemessen) aufgerufen, z. B. ANALYZE in PostgreSQL. */
    default void afterBulkLoad() {
    }

    void setIndexes(boolean enabled);

    /** JSON-Schema-Validierung ein/aus. Relational ist das Schema immer aktiv (DDL + CHECK-Constraints). */
    void setSchema(boolean enabled);

    StoreState state();

    /** Round-Trip-Zeit eines leeren Kommandos in ms (Netzwerk-Latenz – wichtig für den Cloud-Vergleich). */
    double ping();

    // ---------------------------------------------------------------- Writes
    /** Massen-Insert: JDBC-Batch in einer Transaktion bzw. insertMany. */
    void insertBulk(List<Movie> movies);

    /** Einzel-Inserts: ein Commit bzw. insertOne pro Film. */
    void insertSingle(List<Movie> movies);

    long count();

    long maxId();

    // ---------------------------------------------------------------- Reads (Benchmark)
    List<Movie> findAll();

    List<Movie> find(MovieFilter filter);

    List<MovieSummary> findProjected(MovieFilter filter);

    List<MovieSummary> findProjectedSorted(MovieFilter filter);

    /** "Umgedrehte" Abfrage: Schauspieler mit den meisten Filmen (Mongo: $unwind auf cast). */
    List<ActorStat> topActors(int limit);

    /** Tiefe Abfrage: durchschnittliche Review-Sterne pro Genre (Mongo: $unwind auf genres und reviews). */
    List<GenreStat> genreStars();

    // ---------------------------------------------------------------- Updates / Deletes (Benchmark)
    /** price = round(price * factor, 2) für alle Filme mit releaseYear < year. Liefert Anzahl geänderter Filme. */
    long updatePriceWhereYearBefore(int year, double factor);

    /** price = round(price * factor, 2) für alle Filme. */
    long updatePriceAll(double factor);

    /** Schauspieler umbenennen. Relational/Referencing: 1 Datensatz. Embedded: jeder Film, in dem er spielt! */
    long renameActor(Actor renamed);

    /** Löscht alle Filme mit rating < value inkl. Genres, Besetzung und Reviews. */
    long deleteWhereRatingBelow(double value);

    // ---------------------------------------------------------------- Frontend-CRUD
    Optional<Movie> findById(long id);

    Page<Movie> page(MovieFilter filter, String sort, int skip, int limit);

    boolean update(long id, MovieUpdate update);

    boolean delete(long id);

    /** Wie der Film physisch gespeichert ist (Tabellenzeilen bzw. Dokument/e), als Text. */
    String raw(long id);

    /** Ausführungsplan (EXPLAIN) einer Benchmark-Abfrage, als Text. */
    String explain(String query);
}
