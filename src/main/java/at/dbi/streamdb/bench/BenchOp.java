package at.dbi.streamdb.bench;

import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Arrays;

/** Alle gemessenen Operationen (außer dem Write, der eine eigene Methode hat). */
public enum BenchOp {
    FIND_ALL("findAll", "Find ohne Filter (alle Filme, vollständig)", true),
    FIND_FILTER("findFilter", "Find mit Filter (Sci-Fi ab 2000, vollständig)", true),
    FIND_FILTER_PROJECTION("findFilterProjection", "Find mit Filter + Projektion", true),
    FIND_FILTER_PROJECTION_SORT("findFilterProjectionSort", "Find mit Filter + Projektion + Sortierung", true),
    AGG_TOP_ACTORS("aggTopActors", "Aggregation $unwind cast: Top-10-Schauspieler", true),
    AGG_GENRE_STARS("aggGenreStars", "Aggregation 2× $unwind: Ø Sterne pro Genre", true),
    UPDATE_FILTER("updateFilter", "Update mit Filter (Preis −10 % vor 1970)", true),
    UPDATE_ALL("updateAll", "Update ohne Filter (Preis +5 %)", true),
    UPDATE_ACTOR("updateActor", "Update Schauspieler-Name (Denormalisierung)", true),
    DELETE_FILTER("deleteFilter", "Delete mit Filter (Rating < 3.0)", false);

    private final String id;
    private final String label;
    /** false = nach dem ersten Lauf ist nichts mehr zu tun (Delete) -> nur einmal messen. */
    private final boolean repeatable;

    BenchOp(String id, String label, boolean repeatable) {
        this.id = id;
        this.label = label;
        this.repeatable = repeatable;
    }

    @JsonValue
    public String id() {
        return id;
    }

    public String label() {
        return label;
    }

    public boolean repeatable() {
        return repeatable;
    }

    public static BenchOp of(String id) {
        return Arrays.stream(values()).filter(o -> o.id.equalsIgnoreCase(id) || o.name().equalsIgnoreCase(id))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Unbekannte Operation: " + id));
    }
}
