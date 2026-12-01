package at.dbi.streamdb.store;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Zugriff auf die konfigurierten Persistenzvarianten über ihren Typ bzw. ihre ID
 * ("postgres", "embedded", "referenced" und – falls eingerichtet – "postgres-cloud", "embedded-cloud", …).
 * Hält außerdem die Cloud-Verbindungen und schließt sie beim Beenden der App.
 */
public class Stores implements AutoCloseable {
    private final Map<StoreType, MovieStore> map = new EnumMap<>(StoreType.class);
    private final List<AutoCloseable> resources = new ArrayList<>();

    public Stores(MovieStore... stores) {
        for (MovieStore s : stores) {
            add(s);
        }
    }

    public final void add(MovieStore store) {
        map.put(store.type(), store);
    }

    /** Verbindung, die beim Beenden geschlossen werden soll (z. B. der Atlas-Client). */
    public void closeOnShutdown(AutoCloseable resource) {
        resources.add(resource);
    }

    public MovieStore get(StoreType type) {
        MovieStore s = map.get(type);
        if (s == null) {
            throw new IllegalArgumentException(type.label() + " ist nicht konfiguriert"
                    + (type.isCloud() ? " – Verbindung in cloud.properties eintragen (siehe docs/cloud.md)." : "."));
        }
        return s;
    }

    public MovieStore get(String id) {
        return get(StoreType.of(id));
    }

    public boolean has(StoreType type) {
        return map.containsKey(type);
    }

    /** Alle konfigurierten Stores, in der Reihenfolge der Enum-Konstanten (lokal zuerst). */
    public Collection<MovieStore> all() {
        return map.values();
    }

    @Override
    public void close() throws Exception {
        for (AutoCloseable r : resources) {
            r.close();
        }
    }
}
