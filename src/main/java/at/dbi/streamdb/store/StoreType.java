package at.dbi.streamdb.store;

import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Arrays;

/**
 * Die Persistenzvarianten. Die drei lokalen laufen immer (docker compose),
 * die drei Cloud-Varianten nur, wenn in cloud.properties eine Verbindung eingetragen ist.
 */
public enum StoreType {
    POSTGRES("postgres", "PostgreSQL (relational)", false),
    EMBEDDED("embedded", "MongoDB (embedded)", false),
    REFERENCED("referenced", "MongoDB (referencing)", false),
    POSTGRES_CLOUD("postgres-cloud", "PostgreSQL Cloud", true),
    EMBEDDED_CLOUD("embedded-cloud", "MongoDB Atlas (embedded)", true),
    REFERENCED_CLOUD("referenced-cloud", "MongoDB Atlas (referencing)", true);

    private final String id;
    private final String label;
    private final boolean cloud;

    StoreType(String id, String label, boolean cloud) {
        this.id = id;
        this.label = label;
        this.cloud = cloud;
    }

    @JsonValue
    public String id() {
        return id;
    }

    public String label() {
        return label;
    }

    public boolean isCloud() {
        return cloud;
    }

    public boolean isMongo() {
        return this != POSTGRES && this != POSTGRES_CLOUD;
    }

    /** Lokales Gegenstück einer Cloud-Variante (für den Vergleich lokal ↔ Cloud). */
    public StoreType local() {
        return switch (this) {
            case POSTGRES_CLOUD -> POSTGRES;
            case EMBEDDED_CLOUD -> EMBEDDED;
            case REFERENCED_CLOUD -> REFERENCED;
            default -> this;
        };
    }

    public static StoreType of(String id) {
        return Arrays.stream(values())
                .filter(t -> t.id.equalsIgnoreCase(id) || t.name().equalsIgnoreCase(id))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unbekannter Store: " + id + " (erlaubt: "
                        + String.join(", ", Arrays.stream(values()).map(StoreType::id).toList()) + ")"));
    }
}
