package at.dbi.streamdb.model;

/** Eine Rolle in einem Film (Auflösung der m:n-Beziehung Film–Schauspieler, mit Attributen). */
public record CastMember(int actorId, String name, String role, int billing) {
}
