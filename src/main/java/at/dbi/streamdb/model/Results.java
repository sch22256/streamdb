package at.dbi.streamdb.model;

import java.util.List;

/** Kleine Ergebnis-Typen für Projektionen, Aggregationen, Filter und Seiten. */
public final class Results {
    private Results() {
    }

    /** Projektion: nur Titel, Jahr und Rating (plus id). */
    public record MovieSummary(long id, String title, int releaseYear, double rating) {
    }

    /** Aggregation mit $unwind auf cast: Schauspieler mit den meisten Filmen. */
    public record ActorStat(int actorId, String name, long movies, double avgRating) {
    }

    /** Aggregation mit doppeltem $unwind (genres + reviews): Durchschnittssterne pro Genre. */
    public record GenreStat(String genre, long reviews, double avgStars) {
    }

    /** Filter für Finds und für die Liste im Frontend. Alle Felder optional. */
    public record MovieFilter(String genre, Integer minYear, String titleContains) {
        public static final MovieFilter NONE = new MovieFilter(null, null, null);

        public boolean isEmpty() {
            return genre == null && minYear == null && (titleContains == null || titleContains.isBlank());
        }
    }

    /** Eine Seite für das Frontend. */
    public record Page<T>(List<T> items, long total) {
    }

    /** Änderbare Felder für das Update im Frontend (null = unverändert). */
    public record MovieUpdate(String title, Integer releaseYear, Double rating, Double price) {
    }
}
