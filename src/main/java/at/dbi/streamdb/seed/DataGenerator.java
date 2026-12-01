package at.dbi.streamdb.seed;

import at.dbi.streamdb.model.Actor;
import at.dbi.streamdb.model.CastMember;
import at.dbi.streamdb.model.Movie;
import at.dbi.streamdb.model.Review;
import net.datafaker.Faker;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.stream.LongStream;

/**
 * Skalierbarer, deterministischer Seed.
 * <p>
 * Film Nr. i wird immer aus {@code Random(seed, i)} erzeugt. Dadurch gilt:
 * <ul>
 *   <li>Beliebig skalierbar: {@code movies(1, 100_000)} oder {@code movies(1, 10)}.</li>
 *   <li>Alle Datenbanken bekommen exakt dieselben Daten (fairer Vergleich).</li>
 *   <li>Film 17 ist bei 100 Filmen derselbe wie bei 100.000.</li>
 * </ul>
 * Genres und Schauspieler sind Stammdaten und werden einmal pro Setup geschrieben.
 */
public class DataGenerator {

    public static final List<String> GENRES = List.of(
            "Action", "Adventure", "Animation", "Comedy", "Crime",
            "Documentary", "Drama", "Family", "Fantasy", "Horror",
            "Mystery", "Romance", "Science Fiction", "Thriller", "Western");

    public static final int ACTOR_COUNT = 5_000;

    private static final String[] ADJECTIVES = {
            "Silent", "Last", "Broken", "Hidden", "Golden", "Dark", "Lost", "Eternal", "Crimson", "Frozen",
            "Wild", "Secret", "Burning", "Final", "Midnight", "Electric", "Distant", "Fallen", "Iron", "Blue",
            "Savage", "Quiet", "Endless", "Shattered", "Velvet", "Hollow", "Neon", "Ancient", "Restless", "Northern"};
    private static final String[] NOUNS = {
            "Horizon", "Kingdom", "River", "Echo", "Empire", "Shadow", "Garden", "Signal", "Storm", "Machine",
            "Promise", "Frontier", "Mirror", "Harbor", "Legacy", "Station", "Island", "Planet", "Witness", "Voyage",
            "Heart", "City", "Code", "Winter", "Memory", "Galaxy", "Desert", "Night", "Protocol", "Summit",
            "Orchard", "Highway", "Cathedral", "Lighthouse", "Equation", "Paradox", "Circus", "Forest", "Dynasty", "Tide"};
    private static final String[] COMMENT_START = {
            "Großartige Kameraarbeit", "Etwas zu lang geraten", "Die Schauspieler tragen den Film",
            "Spannend bis zur letzten Minute", "Der Soundtrack ist der Hammer", "Leider sehr vorhersehbar",
            "Ein echter Klassiker", "Hat mich total überrascht", "Solide Unterhaltung", "Die Story ist dünn",
            "Optisch beeindruckend", "Für einen Filmabend perfekt"};
    private static final String[] COMMENT_END = {
            "würde ich wieder schauen.", "nur für Fans.", "klare Empfehlung!", "aber das Ende ist schwach.",
            "mit tollen Dialogen.", "einmal reicht.", "mit Freunden noch besser.", "der Hype ist berechtigt.",
            "trotzdem unterhaltsam.", "unbedingt im Original schauen."};
    private static final double[] PRICES = {1.99, 2.49, 2.99, 3.49, 3.99, 4.99, 5.99};
    private static final Instant REVIEW_END = LocalDate.of(2026, 6, 30).atStartOfDay().toInstant(ZoneOffset.UTC);

    private final long seed;
    private final List<Actor> actors;
    // Ein Faker mit einem Random, das pro Film neu geseedet wird (Faker-Konstruktion ist teuer)
    private final Random random = new Random();
    private final Faker faker = new Faker(Locale.GERMAN, random);

    public DataGenerator(long seed) {
        this.seed = seed;
        this.actors = generateActors();
    }

    public List<Actor> actors() {
        return actors;
    }

    public Actor actor(int id) {
        return actors.get(id - 1);
    }

    /** Erzeugt die Filme mit den IDs firstId .. firstId+count-1. */
    public synchronized List<Movie> movies(long firstId, int count) {
        return LongStream.range(firstId, firstId + count).mapToObj(this::movieInternal).toList();
    }

    public synchronized Movie movie(long id) {
        return movieInternal(id);
    }

    private Movie movieInternal(long id) {
        random.setSeed(seed * 1_000_003L + id);

        String title = title();
        int year = 1950 + random.nextInt(76);                       // 1950..2025
        int duration = 75 + random.nextInt(106);                     // 75..180 min
        double rating = clamp(round1(6.0 + random.nextGaussian() * 1.8), 1.0, 10.0);
        double price = PRICES[random.nextInt(PRICES.length)];

        // 1..3 Genres, in fixer Reihenfolge (wie ORDER BY genre.id relational)
        Set<String> genreSet = new LinkedHashSet<>();
        int genreCount = 1 + random.nextInt(3);
        while (genreSet.size() < genreCount) {
            genreSet.add(GENRES.get(random.nextInt(GENRES.size())));
        }
        List<String> genres = genreSet.stream().sorted(Comparator.comparingInt(GENRES::indexOf)).toList();

        // 2..8 verschiedene Schauspieler
        Set<Integer> actorIds = new LinkedHashSet<>();
        int castCount = 2 + random.nextInt(7);
        while (actorIds.size() < castCount) {
            actorIds.add(1 + random.nextInt(ACTOR_COUNT));
        }
        List<CastMember> cast = new ArrayList<>(castCount);
        int billing = 1;
        for (int actorId : actorIds) {
            String role = faker.name().firstName() + " " + faker.name().lastName();
            cast.add(new CastMember(actorId, actor(actorId).fullName(), role, billing++));
        }

        // 0..6 Reviews; Sterne hängen grob am Rating
        int reviewCount = random.nextInt(7);
        List<Review> reviews = new ArrayList<>(reviewCount);
        Instant reviewStart = LocalDate.of(Math.max(year, 2000), 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        long span = REVIEW_END.toEpochMilli() - reviewStart.toEpochMilli();
        for (int i = 0; i < reviewCount; i++) {
            int stars = (int) clamp(Math.round(rating / 2 + random.nextGaussian() * 0.8), 1, 5);
            String comment = COMMENT_START[random.nextInt(COMMENT_START.length)] + ", "
                    + COMMENT_END[random.nextInt(COMMENT_END.length)];
            Instant createdAt = Instant.ofEpochMilli(reviewStart.toEpochMilli() + (long) (random.nextDouble() * span));
            reviews.add(new Review(faker.internet().username(), stars, comment, createdAt));
        }
        reviews.sort(Comparator.comparing(Review::createdAt));

        return new Movie(id, title, year, duration, rating, price, genres, List.copyOf(cast), List.copyOf(reviews));
    }

    private String title() {
        String adj = ADJECTIVES[random.nextInt(ADJECTIVES.length)];
        String noun = NOUNS[random.nextInt(NOUNS.length)];
        String other = NOUNS[random.nextInt(NOUNS.length)];
        return switch (random.nextInt(5)) {
            case 0 -> "The " + adj + " " + noun;
            case 1 -> noun + " of the " + adj + " " + other;
            case 2 -> adj + " " + noun + " " + (2 + random.nextInt(4));
            case 3 -> noun + " & " + other;
            default -> adj + " " + noun;
        };
    }

    private List<Actor> generateActors() {
        random.setSeed(seed);
        List<Actor> list = new ArrayList<>(ACTOR_COUNT);
        for (int id = 1; id <= ACTOR_COUNT; id++) {
            list.add(new Actor(id, faker.name().firstName(), faker.name().lastName(), 1930 + random.nextInt(76)));
        }
        return List.copyOf(list);
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}
