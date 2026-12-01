package at.dbi.streamdb.web;

import java.util.function.Supplier;

/** Antwort-Hülle: Daten + gemessene Laufzeit, damit das Frontend jede Operation mit ms anzeigen kann. */
public record ApiResult<T>(T data, double ms) {

    public static <T> ApiResult<T> timed(Supplier<T> action) {
        long t0 = System.nanoTime();
        T data = action.get();
        return new ApiResult<>(data, Math.round((System.nanoTime() - t0) / 1e4) / 100.0);
    }
}
