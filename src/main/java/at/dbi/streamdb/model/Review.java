package at.dbi.streamdb.model;

import java.time.Instant;

/** Eine Bewertung eines Users (1:n zum Film). */
public record Review(String user, int stars, String comment, Instant createdAt) {
}
