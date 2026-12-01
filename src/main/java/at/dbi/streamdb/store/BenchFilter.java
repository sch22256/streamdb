package at.dbi.streamdb.store;

import at.dbi.streamdb.model.Results.MovieFilter;

/** Die fixen Parameter der Benchmark-Abfragen – für alle drei Varianten identisch. */
public final class BenchFilter {
    private BenchFilter() {
    }

    /** Find mit Filter: Science-Fiction-Filme ab 2000 (ca. 4–5 % der Filme). */
    public static final MovieFilter FILTER = new MovieFilter("Science Fiction", 2000, null);

    /** Update mit Filter: Klassiker-Rabatt, Preis −10 % für Filme vor 1970. */
    public static final int UPDATE_BEFORE_YEAR = 1970;
    public static final double UPDATE_FILTER_FACTOR = 0.9;

    /** Update ohne Filter: Preiserhöhung +5 % für alle Filme. */
    public static final double UPDATE_ALL_FACTOR = 1.05;

    /** Delete mit Filter: alle Filme mit Rating unter 3.0. */
    public static final double DELETE_RATING_BELOW = 3.0;

    /** Dieser Schauspieler wird beim Update "Schauspieler umbenennen" geändert. */
    public static final int RENAME_ACTOR_ID = 1;

    public static final int TOP_ACTORS = 10;
}
