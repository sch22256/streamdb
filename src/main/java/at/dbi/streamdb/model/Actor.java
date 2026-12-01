package at.dbi.streamdb.model;

/** Stammdaten eines Schauspielers (eigene Tabelle bzw. Collection im Referencing-Modell). */
public record Actor(int id, String firstName, String lastName, int birthYear) {
    public String fullName() {
        return firstName + " " + lastName;
    }
}
