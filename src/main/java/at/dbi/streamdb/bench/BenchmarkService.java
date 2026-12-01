package at.dbi.streamdb.bench;

import at.dbi.streamdb.model.Actor;
import at.dbi.streamdb.model.Movie;
import at.dbi.streamdb.seed.DataGenerator;
import at.dbi.streamdb.store.BenchFilter;
import at.dbi.streamdb.store.MovieStore;
import at.dbi.streamdb.store.StoreType;
import at.dbi.streamdb.store.Stores;
import at.dbi.streamdb.store.Variant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Führt die Benchmark-Schritte aus und misst die Laufzeit.
 * <p>
 * Zwei Wege:
 * <ul>
 *   <li>Einzelschritte (setup / write / run) – werden von k6 aufgerufen.</li>
 *   <li>Komplette Suite als Hintergrund-Job – wird vom Frontend gestartet.</li>
 * </ul>
 * Gemessen wird nur die DB-Operation inkl. Mapping auf Java-Objekte. Datengenerierung, Setup und
 * ANALYZE sind nicht Teil der Messung.
 */
@Service
public class BenchmarkService {

    private static final Logger log = LoggerFactory.getLogger(BenchmarkService.class);

    /** Ergebnis eines einzelnen gemessenen Schritts. */
    public record Timed(double ms, long count) {
    }

    /** Konfiguration einer Suite aus dem Frontend. */
    public record SuiteConfig(List<String> stores, List<Integer> scales, List<String> variants,
                              String mode, Integer repeat, List<String> ops, Boolean warmup) {
    }

    /** Eine Zeile im Ergebnis: eine Operation in einer Variante/Skalierung/DB. */
    public record ResultRow(String variant, int scale, String store, String op, String label,
                            List<Double> runs, double avg, double min, double median, double max, long count) {
    }

    public enum JobStatus { RUNNING, DONE, CANCELLED, FAILED }

    /** Momentaufnahme eines Jobs für das Frontend. */
    public record JobSnapshot(String id, JobStatus status, SuiteConfig config, Instant startedAt, Instant finishedAt,
                              int totalSteps, int doneSteps, String currentStep, String error,
                              List<ResultRow> results, String resultFile) {
    }

    private static final class Job {
        final String id;
        final SuiteConfig config;
        final Instant startedAt = Instant.now();
        volatile Instant finishedAt;
        volatile JobStatus status = JobStatus.RUNNING;
        volatile int totalSteps;
        volatile int doneSteps;
        volatile String currentStep = "Start";
        volatile String error;
        volatile String resultFile;
        volatile boolean cancel;
        final List<ResultRow> results = new CopyOnWriteArrayList<>();

        Job(String id, SuiteConfig config) {
            this.id = id;
            this.config = config;
        }

        JobSnapshot snapshot() {
            return new JobSnapshot(id, status, config, startedAt, finishedAt, totalSteps, doneSteps, currentStep,
                    error, List.copyOf(results), resultFile);
        }
    }

    public static class BusyException extends RuntimeException {
        public BusyException(String message) {
            super(message);
        }
    }

    private final Stores stores;
    private final DataGenerator generator;
    private final Path resultsDir;
    private final ReentrantLock lock = new ReentrantLock();
    private final AtomicInteger renameCounter = new AtomicInteger();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "benchmark");
        t.setDaemon(true);
        return t;
    });
    private final Deque<Job> history = new ConcurrentLinkedDeque<>();
    private volatile Job current;

    public BenchmarkService(Stores stores, DataGenerator generator,
                            @Value("${streamdb.results-dir:results}") String resultsDir) {
        this.stores = stores;
        this.generator = generator;
        this.resultsDir = Path.of(resultsDir);
    }

    // ===================================================================== Einzelschritte (k6)

    public Timed setup(StoreType type, Variant variant) {
        return locked(() -> doSetup(type, variant));
    }

    public Timed write(StoreType type, int count, String mode) {
        return locked(() -> doWrite(type, count, mode));
    }

    public Timed run(StoreType type, BenchOp op) {
        return locked(() -> doRun(type, op));
    }

    /** Für das Frontend: Struktur neu anlegen und gleich N Filme schreiben. */
    public Timed reset(StoreType type, Variant variant, int count) {
        return locked(() -> {
            doSetup(type, variant);
            return count > 0 ? doWrite(type, count, "bulk") : new Timed(0, 0);
        });
    }

    private <T> T locked(Supplier<T> action) {
        if (!lock.tryLock()) {
            throw new BusyException("Es läuft gerade ein Benchmark – bitte warten oder abbrechen.");
        }
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }

    private Timed doSetup(StoreType type, Variant variant) {
        MovieStore store = stores.get(type);
        long t0 = System.nanoTime();
        store.setup(variant, generator.actors());
        return new Timed(ms(t0), 0);
    }

    private Timed doWrite(StoreType type, int count, String mode) {
        if (count < 1 || count > 1_000_000) {
            throw new IllegalArgumentException("count muss zwischen 1 und 1.000.000 liegen");
        }
        MovieStore store = stores.get(type);
        List<Movie> movies = generator.movies(store.maxId() + 1, count);   // nicht gemessen
        System.gc();
        long t0 = System.nanoTime();
        if ("single".equalsIgnoreCase(mode)) {
            store.insertSingle(movies);
        } else {
            store.insertBulk(movies);
        }
        double ms = ms(t0);
        store.afterBulkLoad();                                             // nicht gemessen
        return new Timed(ms, count);
    }

    private Timed doRun(StoreType type, BenchOp op) {
        MovieStore s = stores.get(type);
        System.gc();   // GC-Pausen aus vorherigen Läufen sollen die Messung nicht verfälschen
        long t0 = System.nanoTime();
        long count = switch (op) {
            case FIND_ALL -> s.findAll().size();
            case FIND_FILTER -> s.find(BenchFilter.FILTER).size();
            case FIND_FILTER_PROJECTION -> s.findProjected(BenchFilter.FILTER).size();
            case FIND_FILTER_PROJECTION_SORT -> s.findProjectedSorted(BenchFilter.FILTER).size();
            case AGG_TOP_ACTORS -> s.topActors(BenchFilter.TOP_ACTORS).size();
            case AGG_GENRE_STARS -> s.genreStars().size();
            case UPDATE_FILTER -> s.updatePriceWhereYearBefore(BenchFilter.UPDATE_BEFORE_YEAR,
                    BenchFilter.UPDATE_FILTER_FACTOR);
            case UPDATE_ALL -> s.updatePriceAll(BenchFilter.UPDATE_ALL_FACTOR);
            case UPDATE_ACTOR -> s.renameActor(renamedActor());
            case DELETE_FILTER -> s.deleteWhereRatingBelow(BenchFilter.DELETE_RATING_BELOW);
        };
        return new Timed(ms(t0), count);
    }

    /** Jeder Lauf vergibt einen neuen Nachnamen, damit sich wirklich etwas ändert. */
    private Actor renamedActor() {
        Actor a = generator.actor(BenchFilter.RENAME_ACTOR_ID);
        return new Actor(a.id(), a.firstName(), a.lastName() + "-" + renameCounter.incrementAndGet(), a.birthYear());
    }

    private static double ms(long t0) {
        return Math.round((System.nanoTime() - t0) / 1e4) / 100.0;   // ms mit 2 Nachkommastellen
    }

    // ===================================================================== Suite (Frontend)

    public synchronized JobSnapshot startSuite(SuiteConfig cfg) {
        if (current != null && current.status == JobStatus.RUNNING) {
            throw new BusyException("Es läuft bereits ein Benchmark.");
        }
        SuiteConfig config = normalize(cfg);
        Job job = new Job(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")), config);
        current = job;
        history.addFirst(job);
        while (history.size() > 20) {
            history.removeLast();
        }
        executor.submit(() -> runSuite(job));
        return job.snapshot();
    }

    public JobSnapshot currentJob() {
        Job j = current;
        return j == null ? null : j.snapshot();
    }

    public List<JobSnapshot> history() {
        return history.stream().map(Job::snapshot).toList();
    }

    public void cancel() {
        Job j = current;
        if (j != null) {
            j.cancel = true;
        }
    }

    private static SuiteConfig normalize(SuiteConfig c) {
        List<String> st = c.stores() == null || c.stores().isEmpty()
                ? List.of("postgres", "embedded", "referenced") : c.stores();
        List<Integer> sc = c.scales() == null || c.scales().isEmpty() ? List.of(100, 1000, 100_000) : c.scales();
        List<String> va = c.variants() == null || c.variants().isEmpty() ? List.of("plain") : c.variants();
        List<String> ops = c.ops() == null || c.ops().isEmpty()
                ? java.util.Arrays.stream(BenchOp.values()).map(BenchOp::id).toList() : c.ops();
        int repeat = c.repeat() == null ? 3 : Math.max(1, Math.min(20, c.repeat()));
        String mode = "single".equalsIgnoreCase(c.mode()) ? "single" : "bulk";
        st.forEach(StoreType::of);           // validieren
        va.forEach(Variant::parse);
        ops.forEach(BenchOp::of);
        return new SuiteConfig(st, sc, va, mode, repeat, ops, c.warmup() == null || c.warmup());
    }

    private record Step(Variant variant, int scale, StoreType store) {
    }

    private void runSuite(Job job) {
        lock.lock();
        try {
            SuiteConfig c = job.config;
            List<BenchOp> ops = c.ops().stream().map(BenchOp::of).sorted().toList();
            Set<String> variantNames = new HashSet<>();
            c.variants().forEach(v -> variantNames.add(Variant.parse(v).name()));
            List<Step> steps = new ArrayList<>();
            for (String v : c.variants()) {
                Variant variant = Variant.parse(v);
                for (int scale : c.scales()) {
                    for (String s : c.stores()) {
                        StoreType type = StoreType.of(s);
                        // Relational gibt es kein optionales JSON-Schema -> "schema" ist dort gleich "plain".
                        // Ist die Variante ohne Schema ohnehin dabei, wird PostgreSQL nicht doppelt gemessen.
                        Variant effective = type.isMongo() ? variant : new Variant(variant.indexes(), false);
                        if (!type.isMongo() && variant.schema() && variantNames.contains(effective.name())) {
                            continue;
                        }
                        steps.add(new Step(effective, scale, type));
                    }
                }
            }
            int perStep = 2 + ops.stream().mapToInt(o -> o.repeatable() ? c.repeat() : 1).sum();
            job.totalSteps = steps.size() * perStep + (c.warmup() ? c.stores().size() : 0);

            if (c.warmup()) {
                for (String s : c.stores()) {
                    checkCancel(job);
                    StoreType type = StoreType.of(s);
                    job.currentStep = "Warm-up " + type.label();
                    doSetup(type, Variant.PLAIN);
                    doWrite(type, 500, "bulk");
                    for (BenchOp op : ops) {
                        doRun(type, op);
                    }
                    job.doneSteps++;
                }
            }

            for (Step step : steps) {
                String prefix = step.variant() + " · " + String.format(Locale.GERMAN, "%,d", step.scale()) + " · "
                        + step.store().label() + " · ";
                checkCancel(job);
                job.currentStep = prefix + "Setup";
                doSetup(step.store(), step.variant());
                job.doneSteps++;

                checkCancel(job);
                job.currentStep = prefix + "Insert " + step.scale() + " (" + c.mode() + ")";
                Timed w = doWrite(step.store(), step.scale(), c.mode());
                job.results.add(row(step, "write", "Insert " + c.mode() + " (" + step.scale() + " Filme)",
                        List.of(w.ms()), w.count()));
                job.doneSteps++;

                for (BenchOp op : ops) {
                    int runs = op.repeatable() ? c.repeat() : 1;
                    List<Double> times = new ArrayList<>();
                    long count = 0;
                    for (int i = 0; i < runs; i++) {
                        checkCancel(job);
                        job.currentStep = prefix + op.label() + " (" + (i + 1) + "/" + runs + ")";
                        Timed t = doRun(step.store(), op);
                        times.add(t.ms());
                        count = t.count();
                        job.doneSteps++;
                    }
                    job.results.add(row(step, op.id(), op.label(), times, count));
                }
            }
            job.status = JobStatus.DONE;
            job.currentStep = "Fertig";
        } catch (CancelledException e) {
            job.status = JobStatus.CANCELLED;
            job.currentStep = "Abgebrochen";
        } catch (Exception e) {
            log.error("Benchmark fehlgeschlagen", e);
            job.status = JobStatus.FAILED;
            job.error = e.getClass().getSimpleName() + ": " + e.getMessage();
        } finally {
            job.finishedAt = Instant.now();
            lock.unlock();
            saveResults(job);
        }
    }

    private static ResultRow row(Step s, String op, String label, List<Double> runs, long count) {
        List<Double> sorted = new ArrayList<>(runs);
        Collections.sort(sorted);
        double avg = sorted.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double median = sorted.size() % 2 == 1 ? sorted.get(sorted.size() / 2)
                : (sorted.get(sorted.size() / 2 - 1) + sorted.get(sorted.size() / 2)) / 2;
        return new ResultRow(s.variant().name(), s.scale(), s.store().id(), op, label, List.copyOf(runs),
                Math.round(avg * 100) / 100.0, sorted.getFirst(), median, sorted.getLast(), count);
    }

    private static final class CancelledException extends RuntimeException {
    }

    private static void checkCancel(Job job) {
        if (job.cancel) {
            throw new CancelledException();
        }
    }

    private void saveResults(Job job) {
        if (job.results.isEmpty()) {
            return;
        }
        try {
            Files.createDirectories(resultsDir);
            Path json = resultsDir.resolve("suite-" + job.id + ".json");
            ObjectMapper mapper = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
            Files.writeString(json, mapper.writeValueAsString(job.snapshot()));
            StringBuilder csv = new StringBuilder("variant;scale;store;op;label;avg_ms;min_ms;median_ms;max_ms;count;runs\n");
            for (ResultRow r : job.results) {
                csv.append(String.join(";", r.variant(), String.valueOf(r.scale()), r.store(), r.op(), r.label(),
                        fmt(r.avg()), fmt(r.min()), fmt(r.median()), fmt(r.max()), String.valueOf(r.count()),
                        r.runs().stream().map(BenchmarkService::fmt).reduce((a, b) -> a + " " + b).orElse("")))
                        .append('\n');
            }
            Files.writeString(resultsDir.resolve("suite-" + job.id + ".csv"), csv.toString());
            job.resultFile = json.toString();
        } catch (IOException | RuntimeException e) {
            log.warn("Ergebnisse konnten nicht gespeichert werden: {}", e.getMessage());
        }
    }

    private static String fmt(double d) {
        return String.format(Locale.GERMAN, "%.2f", d);
    }
}
