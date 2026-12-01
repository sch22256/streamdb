package at.dbi.streamdb;

import at.dbi.streamdb.model.Movie;
import at.dbi.streamdb.seed.DataGenerator;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Der Seed muss skalierbar und deterministisch sein – sonst wäre der DB-Vergleich nicht fair. */
class DataGeneratorTest {

    private final DataGenerator generator = new DataGenerator(42);

    @Test
    void sameSeedAndIdGivesSameMovie_regardlessOfScale() {
        List<Movie> small = generator.movies(1, 10);
        List<Movie> large = new DataGenerator(42).movies(1, 1_000);
        assertThat(large.subList(0, 10)).isEqualTo(small);
        assertThat(generator.movie(17)).isEqualTo(large.get(16));
    }

    @Test
    void differentSeedGivesDifferentData() {
        assertThat(new DataGenerator(7).movie(1)).isNotEqualTo(generator.movie(1));
    }

    @Test
    void scalesFrom10To100000() {
        assertThat(generator.movies(1, 10)).hasSize(10);
        List<Movie> big = generator.movies(1, 100_000);
        assertThat(big).hasSize(100_000);
        assertThat(big.getLast().id()).isEqualTo(100_000);
    }

    @Test
    void moviesRespectTheModelRules() {
        for (Movie m : generator.movies(1, 2_000)) {
            assertThat(m.genres()).hasSizeBetween(1, 3).doesNotHaveDuplicates()
                    .allMatch(DataGenerator.GENRES::contains);
            assertThat(m.cast()).hasSizeBetween(2, 8);
            assertThat(new HashSet<>(m.cast().stream().map(c -> c.actorId()).toList())).hasSameSizeAs(m.cast());
            assertThat(m.reviews()).hasSizeLessThanOrEqualTo(6).allMatch(r -> r.stars() >= 1 && r.stars() <= 5);
            assertThat(m.rating()).isBetween(1.0, 10.0);
            assertThat(m.releaseYear()).isBetween(1950, 2025);
            // Schauspielername im Cast = Name aus den Stammdaten (Denormalisierung muss stimmen)
            m.cast().forEach(c -> assertThat(c.name()).isEqualTo(generator.actor(c.actorId()).fullName()));
        }
    }
}
