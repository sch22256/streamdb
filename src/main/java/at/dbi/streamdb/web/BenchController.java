package at.dbi.streamdb.web;

import at.dbi.streamdb.bench.BenchOp;
import at.dbi.streamdb.bench.BenchmarkService;
import at.dbi.streamdb.bench.BenchmarkService.JobSnapshot;
import at.dbi.streamdb.bench.BenchmarkService.SuiteConfig;
import at.dbi.streamdb.bench.BenchmarkService.Timed;
import at.dbi.streamdb.store.SchemaTests;
import at.dbi.streamdb.store.StoreType;
import at.dbi.streamdb.store.Variant;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.beans.factory.annotation.Value;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Benchmark-API.
 * <ul>
 *   <li>Einzelschritte für k6: {@code POST /api/bench/setup|write|run}</li>
 *   <li>Suite-Jobs für das Frontend: {@code /api/bench/jobs}</li>
 *   <li>JSON-Schema-Tests: {@code /api/schema}</li>
 * </ul>
 */
@RestController
@RequestMapping("/api")
public class BenchController {

    private final BenchmarkService bench;
    private final SchemaTests schemaTests;
    private final Path resultsDir;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public BenchController(BenchmarkService bench, SchemaTests schemaTests,
                           @Value("${streamdb.results-dir:results}") String resultsDir) {
        this.bench = bench;
        this.schemaTests = schemaTests;
        this.resultsDir = Path.of(resultsDir);
    }

    // ------------------------------------------------------------------ Einzelschritte (k6)

    @PostMapping("/bench/setup")
    public Timed setup(@RequestParam String store, @RequestParam(defaultValue = "plain") String variant) {
        return bench.setup(StoreType.of(store), Variant.parse(variant));
    }

    @PostMapping("/bench/write")
    public Timed write(@RequestParam String store, @RequestParam int count,
                       @RequestParam(defaultValue = "bulk") String mode) {
        return bench.write(StoreType.of(store), count, mode);
    }

    @PostMapping("/bench/run")
    public Timed run(@RequestParam String store, @RequestParam String op) {
        return bench.run(StoreType.of(store), BenchOp.of(op));
    }

    // ------------------------------------------------------------------ Suite (Frontend)

    @PostMapping("/bench/jobs")
    public JobSnapshot start(@RequestBody SuiteConfig config) {
        return bench.startSuite(config);
    }

    @GetMapping("/bench/jobs/current")
    public ResponseEntity<JobSnapshot> current() {
        JobSnapshot s = bench.currentJob();
        return s == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(s);
    }

    @PostMapping("/bench/jobs/current/cancel")
    public ResponseEntity<Void> cancel() {
        bench.cancel();
        return ResponseEntity.accepted().build();
    }

    @GetMapping("/bench/jobs")
    public List<JobSnapshot> history() {
        return bench.history();
    }

    /** Ergebnisse der k6-Läufe (results/k6-benchmark-*.json), damit das Frontend sie ebenfalls anzeigt. */
    @GetMapping("/bench/k6")
    public List<Map<String, Object>> k6Results() throws IOException {
        if (!Files.isDirectory(resultsDir)) {
            return List.of();
        }
        List<Map<String, Object>> runs = new ArrayList<>();
        try (Stream<Path> files = Files.list(resultsDir)) {
            for (Path p : files.filter(f -> f.getFileName().toString().matches("k6-benchmark-\\d.*\\.json"))
                    .sorted(Comparator.reverseOrder()).limit(20).toList()) {
                Map<?, ?> content = mapper.readValue(Files.readString(p), Map.class);
                String id = p.getFileName().toString().replace("k6-benchmark-", "").replace(".json", "");
                runs.add(Map.of("id", id, "config", content.get("config"), "rows", content.get("rows")));
            }
        }
        return runs;
    }

    // ------------------------------------------------------------------ JSON-Schema

    @GetMapping("/schema")
    public Map<String, String> schemas() throws IOException {
        Map<String, String> m = new LinkedHashMap<>();
        for (String f : List.of("embedded-movie", "referenced-movie", "referenced-actor", "referenced-review")) {
            m.put(f, new ClassPathResource("mongo/" + f + ".schema.json").getContentAsString(StandardCharsets.UTF_8));
        }
        return m;
    }

    @PostMapping("/schema/tests")
    public ApiResult<List<SchemaTests.Outcome>> runSchemaTests(@RequestParam(defaultValue = "true") boolean withSchema) {
        return ApiResult.timed(() -> schemaTests.run(withSchema));
    }
}
