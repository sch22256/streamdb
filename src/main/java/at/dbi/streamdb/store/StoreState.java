package at.dbi.streamdb.store;

import java.util.List;

/** Aktueller Zustand einer Datenbank für das Frontend. */
public record StoreState(
        StoreType store,
        String label,
        long movies,
        boolean indexes,
        boolean schema,
        boolean schemaToggleable,
        List<String> indexNames,
        boolean cloud,
        /* Round-Trip-Zeit eines leeren Kommandos (SELECT 1 / ping) in ms = Netzwerk-Latenz */
        double pingMs,
        /* gesetzt, wenn die DB nicht erreichbar ist (z. B. Cloud falsch konfiguriert) */
        String error
) {
    public static StoreState unreachable(StoreType type, Exception e) {
        return new StoreState(type, type.label(), -1, false, false, type.isMongo(), List.of(), type.isCloud(), -1,
                e.getClass().getSimpleName() + ": " + e.getMessage());
    }
}
