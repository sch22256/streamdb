package at.dbi.streamdb.web;

import at.dbi.streamdb.bench.BenchOp;
import at.dbi.streamdb.bench.BenchmarkService;
import at.dbi.streamdb.model.Movie;
import at.dbi.streamdb.model.Results.MovieFilter;
import at.dbi.streamdb.model.Results.MovieUpdate;
import at.dbi.streamdb.model.Results.Page;
import at.dbi.streamdb.seed.DataGenerator;
import at.dbi.streamdb.store.BenchFilter;
import at.dbi.streamdb.store.MovieStore;
import at.dbi.streamdb.store.StoreState;
import at.dbi.streamdb.store.StoreType;
import at.dbi.streamdb.store.Stores;
import at.dbi.streamdb.store.Variant;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** CRUD-API für das Frontend – für jede der drei Varianten gleich. */
@RestController
@RequestMapping("/api")
public class StoreController {

    private final Stores stores;
    private final DataGenerator generator;
    private final BenchmarkService bench;

    public StoreController(Stores stores, DataGenerator generator, BenchmarkService bench) {
        this.stores = stores;
        this.generator = generator;
        this.bench = bench;
    }

    @GetMapping("/meta")
    public Map<String, Object> meta() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("genres", DataGenerator.GENRES);
        m.put("stores", stores.all().stream().map(MovieStore::type)
                .map(t -> Map.of("id", t.id(), "label", t.label(), "cloud", t.isCloud(),
                        "local", t.local().id())).toList());
        m.put("ops", Arrays.stream(BenchOp.values())
                .map(o -> Map.of("id", o.id(), "label", o.label(), "repeatable", o.repeatable())).toList());
        m.put("benchFilter", BenchFilter.FILTER);
        m.put("explainQueries", List.of(
                Map.of("id", "findFilter", "label", "Find mit Filter (vollständig)"),
                Map.of("id", "findFilterProjectionSort", "label", "Filter + Projektion + Sortierung"),
                Map.of("id", "aggTopActors", "label", "Aggregation Top-Schauspieler ($unwind)"),
                Map.of("id", "aggGenreStars", "label", "Aggregation Sterne pro Genre (2× $unwind)"),
                Map.of("id", "actorMovies", "label", "Filme eines Schauspielers (Filter des Rename-Updates)")));
        return m;
    }

    @GetMapping("/stores")
    public List<StoreState> states() {
        // parallel, damit eine langsame Cloud-Verbindung die Anzeige nicht blockiert
        return stores.all().parallelStream().map(s -> {
            try {
                return s.state();
            } catch (Exception e) {
                return StoreState.unreachable(s.type(), e);
            }
        }).toList();
    }

    @GetMapping("/stores/{store}/state")
    public StoreState state(@PathVariable String store) {
        return stores.get(store).state();
    }

    @GetMapping("/stores/{store}/movies")
    public ApiResult<Page<Movie>> list(@PathVariable String store,
                                       @RequestParam(required = false) String genre,
                                       @RequestParam(required = false) Integer minYear,
                                       @RequestParam(required = false) String q,
                                       @RequestParam(defaultValue = "id") String sort,
                                       @RequestParam(defaultValue = "0") int skip,
                                       @RequestParam(defaultValue = "25") int limit) {
        MovieStore s = stores.get(store);
        MovieFilter filter = new MovieFilter(blankToNull(genre), minYear, blankToNull(q));
        int lim = Math.max(1, Math.min(200, limit));
        return ApiResult.timed(() -> s.page(filter, sort, Math.max(0, skip), lim));
    }

    @GetMapping("/stores/{store}/movies/{id}")
    public ResponseEntity<ApiResult<Movie>> get(@PathVariable String store, @PathVariable long id) {
        MovieStore s = stores.get(store);
        ApiResult<Movie> r = ApiResult.timed(() -> s.findById(id).orElse(null));
        return r.data() == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(r);
    }

    @GetMapping("/stores/{store}/movies/{id}/raw")
    public ApiResult<String> raw(@PathVariable String store, @PathVariable long id) {
        MovieStore s = stores.get(store);
        return ApiResult.timed(() -> s.raw(id));
    }

    /** Ohne Body: zufälligen Film aus dem Generator anlegen. Mit Body: Film aus dem Formular. */
    @PostMapping("/stores/{store}/movies")
    public ApiResult<Movie> create(@PathVariable String store, @RequestBody(required = false) Movie body) {
        MovieStore s = stores.get(store);
        long id = s.maxId() + 1;
        Movie template = generator.movie(id);
        Movie movie = body == null ? template : new Movie(id,
                body.title(),
                body.releaseYear(),
                body.durationMin() > 0 ? body.durationMin() : template.durationMin(),
                body.rating(),
                body.price(),
                body.genres() == null || body.genres().isEmpty() ? template.genres() : body.genres(),
                body.cast() == null || body.cast().isEmpty() ? template.cast() : body.cast(),
                body.reviews() == null ? List.of() : body.reviews());
        ApiResult<Void> r = ApiResult.timed(() -> {
            s.insertSingle(List.of(movie));
            return null;
        });
        return new ApiResult<>(movie, r.ms());
    }

    @PutMapping("/stores/{store}/movies/{id}")
    public ApiResult<Boolean> update(@PathVariable String store, @PathVariable long id,
                                     @RequestBody MovieUpdate update) {
        MovieStore s = stores.get(store);
        return ApiResult.timed(() -> s.update(id, update));
    }

    @DeleteMapping("/stores/{store}/movies/{id}")
    public ApiResult<Boolean> delete(@PathVariable String store, @PathVariable long id) {
        MovieStore s = stores.get(store);
        return ApiResult.timed(() -> s.delete(id));
    }

    /** Alles löschen, Struktur in der gewünschten Variante neu anlegen und N Filme schreiben. */
    @PostMapping("/stores/{store}/reset")
    public BenchmarkService.Timed reset(@PathVariable String store,
                                        @RequestParam(defaultValue = "1000") int count,
                                        @RequestParam(defaultValue = "plain") String variant) {
        return bench.reset(StoreType.of(store), Variant.parse(variant), count);
    }

    /** N weitere Filme anhängen. */
    @PostMapping("/stores/{store}/seed")
    public BenchmarkService.Timed seed(@PathVariable String store,
                                       @RequestParam(defaultValue = "100") int count,
                                       @RequestParam(defaultValue = "bulk") String mode) {
        return bench.write(StoreType.of(store), count, mode);
    }

    @PostMapping("/stores/{store}/indexes")
    public ApiResult<StoreState> indexes(@PathVariable String store, @RequestParam boolean enabled) {
        MovieStore s = stores.get(store);
        return ApiResult.timed(() -> {
            s.setIndexes(enabled);
            return s.state();
        });
    }

    @PostMapping("/stores/{store}/schema")
    public ApiResult<StoreState> schema(@PathVariable String store, @RequestParam boolean enabled) {
        MovieStore s = stores.get(store);
        return ApiResult.timed(() -> {
            s.setSchema(enabled);
            return s.state();
        });
    }

    @GetMapping("/stores/{store}/explain/{query}")
    public ApiResult<String> explain(@PathVariable String store, @PathVariable String query) {
        MovieStore s = stores.get(store);
        return ApiResult.timed(() -> s.explain(query));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
