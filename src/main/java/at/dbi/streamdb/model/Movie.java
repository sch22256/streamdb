package at.dbi.streamdb.model;

import java.util.List;

/**
 * Der Film so, wie ihn das Frontend braucht (Detailseite): mit Genres, Besetzung und Reviews.
 * Genau diese Struktur wird im Embedded-Modell 1:1 als ein Mongo-Dokument gespeichert.
 * Relational wird sie auf 6 Tabellen verteilt und beim Lesen per Joins wieder zusammengesetzt.
 */
public record Movie(
        long id,
        String title,
        int releaseYear,
        int durationMin,
        double rating,
        double price,
        List<String> genres,
        List<CastMember> cast,
        List<Review> reviews
) {
    public Movie withId(long newId) {
        return new Movie(newId, title, releaseYear, durationMin, rating, price, genres, cast, reviews);
    }
}
