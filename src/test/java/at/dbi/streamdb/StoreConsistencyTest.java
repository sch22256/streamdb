package at.dbi.streamdb;

import at.dbi.streamdb.model.Actor;
import at.dbi.streamdb.model.CastMember;
import at.dbi.streamdb.model.Movie;
import at.dbi.streamdb.model.Results.ActorStat;
import at.dbi.streamdb.model.Results.GenreStat;
import at.dbi.streamdb.model.Results.MovieSummary;
import at.dbi.streamdb.seed.DataGenerator;
import at.dbi.streamdb.store.BenchFilter;
import at.dbi.streamdb.store.MongoEmbeddedStore;
import at.dbi.streamdb.store.MongoReferencedStore;
import at.dbi.streamdb.store.MovieStore;
import at.dbi.streamdb.store.PostgresStore;
import at.dbi.streamdb.store.Variant;
import com.mongodb.client.MongoClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Die drei Implementierungen müssen fachlich DASSELBE liefern – sonst wären die Laufzeiten nicht vergleichbar.
 * Jeder Test schreibt dieselben 300 Filme in alle drei DBs und vergleicht die Ergebnisse.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StoreConsistencyTest {

    private static final int N = 300;

    private final DataGenerator generator = new DataGenerator(42);
    private MongoClient mongo;
    private List<MovieStore> stores;
    private MovieStore postgres;

    @BeforeAll
    void connect() {
        mongo = TestDatabases.mongo();
        postgres = new PostgresStore(TestDatabases.postgres());
        stores = List.of(postgres,
                new MongoEmbeddedStore(mongo, "streamdb_test_embedded"),
                new MongoReferencedStore(mongo, "streamdb_test_referenced"));
    }

    @AfterAll
    void close() {
        if (mongo != null) {
            mongo.close();
        }
    }

    @BeforeEach
    void seed() {
        for (MovieStore s : stores) {
            s.setup(Variant.PLAIN, generator.actors());
            s.insertBulk(generator.movies(1, N));
            s.afterBulkLoad();
        }
    }

    private static <T> List<T> sortedById(List<T> list, Function<T, Long> id) {
        return list.stream().sorted(Comparator.comparing(id)).toList();
    }

    @Test
    void findAll_returnsExactlyTheGeneratedMovies_inEveryStore() {
        List<Movie> expected = generator.movies(1, N);
        for (MovieStore s : stores) {
            assertThat(sortedById(s.findAll(), Movie::id)).as(s.type().label()).isEqualTo(expected);
        }
    }

    @Test
    void findWithFilter_sameMoviesEverywhere() {
        List<Movie> expected = sortedById(postgres.find(BenchFilter.FILTER), Movie::id);
        assertThat(expected).isNotEmpty()
                .allMatch(m -> m.genres().contains("Science Fiction") && m.releaseYear() >= 2000);
        for (MovieStore s : stores) {
            assertThat(sortedById(s.find(BenchFilter.FILTER), Movie::id)).as(s.type().label()).isEqualTo(expected);
        }
    }

    @Test
    void projectionAndSort_sameResultAndOrderEverywhere() {
        List<MovieSummary> expected = postgres.findProjectedSorted(BenchFilter.FILTER);
        assertThat(expected).isSortedAccordingTo(
                Comparator.comparingDouble(MovieSummary::rating).reversed().thenComparingLong(MovieSummary::id));
        for (MovieStore s : stores) {
            assertThat(s.findProjectedSorted(BenchFilter.FILTER)).as(s.type().label()).isEqualTo(expected);
            assertThat(sortedById(s.findProjected(BenchFilter.FILTER), MovieSummary::id))
                    .isEqualTo(sortedById(expected, MovieSummary::id));
        }
    }

    @Test
    void unwindAggregations_matchSqlGroupBy() {
        List<ActorStat> actors = postgres.topActors(10);
        List<GenreStat> genres = postgres.genreStars();
        assertThat(actors).hasSize(10);
        assertThat(genres).hasSize(DataGenerator.GENRES.size());
        for (MovieStore s : stores) {
            List<ActorStat> a = s.topActors(10);
            for (int i = 0; i < actors.size(); i++) {
                assertThat(a.get(i).actorId()).isEqualTo(actors.get(i).actorId());
                assertThat(a.get(i).name()).isEqualTo(actors.get(i).name());
                assertThat(a.get(i).movies()).isEqualTo(actors.get(i).movies());
                assertThat(a.get(i).avgRating()).isCloseTo(actors.get(i).avgRating(), within(1e-9));
            }
            List<GenreStat> g = s.genreStars();
            for (int i = 0; i < genres.size(); i++) {
                assertThat(g.get(i).genre()).isEqualTo(genres.get(i).genre());
                assertThat(g.get(i).reviews()).isEqualTo(genres.get(i).reviews());
                assertThat(g.get(i).avgStars()).isCloseTo(genres.get(i).avgStars(), within(1e-9));
            }
        }
    }

    @ParameterizedTest(name = "Update/Delete betreffen gleich viele Filme: {0}")
    @ValueSource(strings = {"updateFilter", "updateAll", "deleteFilter"})
    void updatesAndDeletes_affectTheSameRows(String op) {
        long expected = switch (op) {
            case "updateFilter" -> generator.movies(1, N).stream()
                    .filter(m -> m.releaseYear() < BenchFilter.UPDATE_BEFORE_YEAR).count();
            case "updateAll" -> N;
            default -> generator.movies(1, N).stream()
                    .filter(m -> m.rating() < BenchFilter.DELETE_RATING_BELOW).count();
        };
        for (MovieStore s : stores) {
            long n = switch (op) {
                case "updateFilter" -> s.updatePriceWhereYearBefore(BenchFilter.UPDATE_BEFORE_YEAR,
                        BenchFilter.UPDATE_FILTER_FACTOR);
                case "updateAll" -> s.updatePriceAll(BenchFilter.UPDATE_ALL_FACTOR);
                default -> s.deleteWhereRatingBelow(BenchFilter.DELETE_RATING_BELOW);
            };
            assertThat(n).as(s.type().label()).isEqualTo(expected);
        }
        // danach müssen alle DBs wieder dieselben Filme mit (bis auf Rundung) denselben Preisen haben
        List<Movie> pg = sortedById(postgres.findAll(), Movie::id);
        for (MovieStore s : stores) {
            List<Movie> other = sortedById(s.findAll(), Movie::id);
            assertThat(other).extracting(Movie::id).isEqualTo(pg.stream().map(Movie::id).toList());
            for (int i = 0; i < pg.size(); i++) {
                assertThat(other.get(i).price()).isCloseTo(pg.get(i).price(), within(0.011));
            }
        }
        if (op.equals("deleteFilter")) {
            // Kein Waisen-Review: relational per ON DELETE CASCADE, referenced per Code
            assertThat(postgres.genreStars().stream().mapToLong(GenreStat::reviews).sum())
                    .isEqualTo(stores.get(2).genreStars().stream().mapToLong(GenreStat::reviews).sum());
        }
    }

    @Test
    void renameActor_isVisibleEverywhere_butCostsOneWritePerMovieWhenEmbedded() {
        // Den Schauspieler mit den meisten Filmen umbenennen
        ActorStat top = postgres.topActors(1).getFirst();
        Actor original = generator.actor(top.actorId());
        Actor renamed = new Actor(original.id(), original.firstName(), "Umbenannt", original.birthYear());

        assertThat(stores.get(0).renameActor(renamed)).as("relational: 1 Zeile").isEqualTo(1);
        assertThat(stores.get(1).renameActor(renamed)).as("embedded: jeder Film").isEqualTo(top.movies());
        assertThat(stores.get(2).renameActor(renamed)).as("referenced: 1 Dokument").isEqualTo(1);

        for (MovieStore s : stores) {
            List<CastMember> roles = s.findAll().stream().flatMap(m -> m.cast().stream())
                    .filter(c -> c.actorId() == renamed.id()).toList();
            assertThat(roles).as(s.type().label()).hasSize((int) top.movies())
                    .allMatch(c -> c.name().equals(renamed.fullName()));
        }
    }

    @Test
    void indexVariant_doesNotChangeResults() {
        List<MovieSummary> before = postgres.findProjectedSorted(BenchFilter.FILTER);
        for (MovieStore s : stores) {
            s.setIndexes(true);
            assertThat(s.state().indexes()).as(s.type().label()).isTrue();
            assertThat(s.findProjectedSorted(BenchFilter.FILTER)).isEqualTo(before);
            s.setIndexes(false);
            assertThat(s.state().indexes()).isFalse();
        }
    }
}
