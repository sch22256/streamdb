// StreamDB – CRUD-Benchmark PostgreSQL vs. MongoDB (embedded / referencing) mit k6
//
// Ablauf je Variante × Skalierung × Datenbank:
//   1. setup   – Struktur neu anlegen (Tabellen/Collections, Indizes, Validator), Stammdaten schreiben
//   2. write   – N Filme schreiben (gemessen)
//   3. 10 Ops  – 4 Finds, 2 Aggregationen, 3 Updates, 1 Delete (gemessen, REPEAT-mal; Delete 1×)
//
// Gemessen wird serverseitig (nur DB-Zugriff + Mapping, ohne HTTP/JSON-Overhead). Der Server liefert
// {ms, count}; k6 sammelt die Werte in Trend-Metriken und schreibt am Ende eine Tabelle.
//
// Start (App muss laufen):
//   docker compose run --rm k6 run /scripts/benchmark.js
//   docker compose run --rm -e SCALES=100,1000 -e VARIANTS=plain k6 run /scripts/benchmark.js
//   k6 run k6/benchmark.js            (wenn k6 lokal installiert ist)
//
// Parameter (Umgebungsvariablen):
//   STORES    postgres,embedded,referenced   (Cloud: embedded-cloud, referenced-cloud, postgres-cloud)
//   SCALES    100,1000,100000
//   VARIANTS  plain,index,schema           (auch index+schema)
//   OPS       alle                         (Kommaliste, z. B. findAll,findFilter)
//   REPEAT    5                            Wiederholungen pro Read/Update
//   MODE      bulk                         bulk = JDBC-Batch/insertMany, single = 1 Insert/Commit pro Film
//   WARMUP    true                         JIT/Caches vorwärmen (nicht gemessen)

import http from 'k6/http';
import { check, fail } from 'k6';
import { Trend } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const RESULTS_DIR = __ENV.RESULTS_DIR || 'results';
const list = (v, def) => (v || def).split(',').map((s) => s.trim()).filter(Boolean);

const STORES = list(__ENV.STORES, 'postgres,embedded,referenced');
const SCALES = list(__ENV.SCALES, '100,1000,100000').map(Number);
const VARIANTS = list(__ENV.VARIANTS, 'plain,index,schema');
const ALL_OPS = ['findAll', 'findFilter', 'findFilterProjection', 'findFilterProjectionSort',
  'aggTopActors', 'aggGenreStars', 'updateFilter', 'updateAll', 'updateActor', 'deleteFilter'];
const OPS = list(__ENV.OPS, ALL_OPS.join(','));
const REPEAT = Number(__ENV.REPEAT || 5);
const MODE = __ENV.MODE || 'bulk';
const WARMUP = (__ENV.WARMUP || 'true') === 'true';
const RUN_ONCE = ['deleteFilter'];

const LABELS = {
  write: `Insert (${MODE})`,
  findAll: 'Find ohne Filter',
  findFilter: 'Find mit Filter',
  findFilterProjection: 'Find + Projektion',
  findFilterProjectionSort: 'Find + Projektion + Sort',
  aggTopActors: 'Aggregation $unwind (Top-Schauspieler)',
  aggGenreStars: 'Aggregation 2× $unwind (Sterne/Genre)',
  updateFilter: 'Update mit Filter',
  updateAll: 'Update ohne Filter',
  updateActor: 'Update Schauspieler-Name',
  deleteFilter: 'Delete mit Filter',
};

// Relational gibt es kein optionales JSON-Schema: "schema" == "plain" → nicht doppelt messen.
const withoutSchema = (v) => v.replace(/\+?schema/, '') || 'plain';
const isPostgres = (store) => store.startsWith('postgres');
const skipStore = (store, variant) =>
  isPostgres(store) && variant.includes('schema') && VARIANTS.includes(withoutSchema(variant));

// Trend-Metriken müssen im init-Kontext angelegt werden: eine pro Kombination.
const META = {};    // Metrikname -> {variant, scale, store, op, kind}
const TIME = {};
const COUNT = {};
// k6-Metriknamen dürfen nur Buchstaben, Ziffern und _ enthalten
const key = (v, sc, st, op) => `${v.replace('+', '_')}_${sc}_${st.replace('-', '_')}_${op}`;
for (const v of VARIANTS) {
  for (const sc of SCALES) {
    for (const st of STORES) {
      if (skipStore(st, v)) continue;
      for (const op of ['write', ...OPS]) {
        const k = key(v, sc, st, op);
        TIME[k] = new Trend(`ms_${k}`, true);
        COUNT[k] = new Trend(`n_${k}`);
        META[`ms_${k}`] = { variant: v, scale: sc, store: st, op, kind: 'ms' };
        META[`n_${k}`] = { variant: v, scale: sc, store: st, op, kind: 'n' };
      }
    }
  }
}

export const options = {
  scenarios: {
    benchmark: { executor: 'per-vu-iterations', vus: 1, iterations: 1, maxDuration: '4h' },
  },
  summaryTrendStats: ['avg', 'min', 'med', 'max', 'count'],
  thresholds: { checks: ['rate==1.0'] },   // jeder Request muss 200 liefern
};

function post(path, name) {
  const res = http.post(`${BASE}${path}`, null, { timeout: '60m', tags: { name } });
  const ok = check(res, { 'HTTP 200': (r) => r.status === 200 });
  if (!ok) fail(`${path} -> ${res.status}: ${res.body}`);
  return res.json();
}

export default function () {
  if (WARMUP) {
    for (const st of STORES) {
      console.log(`Warm-up ${st}`);
      post(`/api/bench/setup?store=${st}&variant=plain`, 'setup');
      post(`/api/bench/write?store=${st}&count=500&mode=bulk`, 'write');
      for (const op of OPS) post(`/api/bench/run?store=${st}&op=${op}`, `run:${op}`);
    }
  }

  for (const v of VARIANTS) {
    for (const sc of SCALES) {
      for (const st of STORES) {
        if (skipStore(st, v)) continue;
        const storeVariant = isPostgres(st) ? withoutSchema(v) : v;
        post(`/api/bench/setup?store=${st}&variant=${encodeURIComponent(storeVariant)}`, 'setup');

        const w = post(`/api/bench/write?store=${st}&count=${sc}&mode=${MODE}`, 'write');
        TIME[key(v, sc, st, 'write')].add(w.ms);
        COUNT[key(v, sc, st, 'write')].add(w.count);
        console.log(`${v} | ${sc} | ${st} | write: ${w.ms} ms`);

        for (const op of OPS) {
          const runs = RUN_ONCE.includes(op) ? 1 : REPEAT;
          for (let i = 0; i < runs; i++) {
            const r = post(`/api/bench/run?store=${st}&op=${op}`, `run:${op}`);
            TIME[key(v, sc, st, op)].add(r.ms);
            COUNT[key(v, sc, st, op)].add(r.count);
          }
        }
      }
    }
  }
}

// ---------------------------------------------------------------- Auswertung

// Tausenderpunkt selbst setzen (toLocaleString mit Locale gibt es in der k6-JS-Engine nicht)
const num = (n) => String(n).replace(/\B(?=(\d{3})+(?!\d))/g, '\u2009');   // schmales Leerzeichen, damit 5 849 nicht wie 5.849 aussieht
const fmt = (x) => (x === undefined ? '–' : x < 10 ? x.toFixed(2) : x < 1000 ? x.toFixed(1) : num(Math.round(x)));

export function handleSummary(data) {
  const rows = [];
  for (const [name, m] of Object.entries(data.metrics)) {
    const meta = META[name];
    if (!meta || meta.kind !== 'ms' || !m.values) continue;
    const n = data.metrics[name.replace(/^ms_/, 'n_')];
    rows.push({
      variant: meta.variant, scale: meta.scale, store: meta.store, op: meta.op, label: LABELS[meta.op],
      avg: m.values.avg, min: m.values.min, med: m.values.med, max: m.values.max, runs: m.values.count,
      count: n ? n.values.max : null,
    });
  }

  // Markdown: pro Variante und Skalierung eine Tabelle (Ops × Datenbanken, Mittelwert in ms)
  let md = `# StreamDB Benchmark (k6)\n\n`;
  md += `Mode: **${MODE}** · Wiederholungen: **${REPEAT}** · ${new Date().toISOString()}\n\n`;
  md += `Werte = Mittelwert in ms (serverseitig gemessen). In Klammern: Faktor gegenüber PostgreSQL.\n\n`;
  for (const v of VARIANTS) {
    for (const sc of SCALES) {
      const sub = rows.filter((r) => r.variant === v && r.scale === sc);
      if (!sub.length) continue;
      const stores = STORES.filter((s) => sub.some((r) => r.store === s));
      md += `## Variante \`${v}\` – ${num(sc)} Filme\n\n`;
      md += `| Operation | ${stores.join(' | ')} | Treffer |\n|---|${stores.map(() => '---:').join('|')}|---:|\n`;
      for (const op of ['write', ...OPS]) {
        const cells = stores.map((s) => sub.find((r) => r.store === s && r.op === op));
        const pg = sub.find((r) => r.store === 'postgres' && r.op === op);
        const best = Math.min(...cells.filter(Boolean).map((c) => c.avg));
        const txt = cells.map((c) => {
          if (!c) return '–';
          const f = pg && c.store !== 'postgres' ? ` (${(c.avg / pg.avg).toFixed(1)}×)` : '';
          const s = `${fmt(c.avg)}${f}`;
          return c.avg === best ? `**${s}**` : s;
        });
        const counts = [...new Set(cells.filter(Boolean).map((c) => c.count))].join(' / ');
        md += `| ${LABELS[op]} | ${txt.join(' | ')} | ${counts} |\n`;
      }
      md += '\n';
    }
  }

  // Index-Vergleich (wenn plain und index gemessen wurden)
  if (VARIANTS.includes('plain') && VARIANTS.includes('index')) {
    md += `## Index-Vergleich: plain → index (Faktor < 1 = schneller mit Index)\n\n`;
    for (const sc of SCALES) {
      md += `### ${num(sc)} Filme\n\n| Operation | ${STORES.join(' | ')} |\n|---|${STORES.map(() => '---:').join('|')}|\n`;
      for (const op of ['write', ...OPS]) {
        const cells = STORES.map((s) => {
          const a = rows.find((r) => r.variant === 'plain' && r.scale === sc && r.store === s && r.op === op);
          const b = rows.find((r) => r.variant === 'index' && r.scale === sc && r.store === s && r.op === op);
          return a && b ? `${fmt(a.avg)} → ${fmt(b.avg)} (${(b.avg / a.avg).toFixed(2)}×)` : '–';
        });
        md += `| ${LABELS[op]} | ${cells.join(' | ')} |\n`;
      }
      md += '\n';
    }
  }

  // Schema-Vergleich (Mongo mit/ohne $jsonSchema)
  if (VARIANTS.includes('plain') && VARIANTS.includes('schema')) {
    md += `## JSON-Schema-Vergleich: plain → schema (nur MongoDB)\n\n| Skalierung | Store | Insert ohne Schema | Insert mit Schema | Faktor |\n|---:|---|---:|---:|---:|\n`;
    for (const sc of SCALES) {
      for (const s of STORES.filter((x) => !isPostgres(x))) {
        const a = rows.find((r) => r.variant === 'plain' && r.scale === sc && r.store === s && r.op === 'write');
        const b = rows.find((r) => r.variant === 'schema' && r.scale === sc && r.store === s && r.op === 'write');
        if (a && b) md += `| ${sc} | ${s} | ${fmt(a.avg)} | ${fmt(b.avg)} | ${(b.avg / a.avg).toFixed(2)}× |\n`;
      }
    }
    md += '\n';
  }

  // Cloud-Vergleich (lokal -> Cloud, wenn beide im selben Lauf gemessen wurden)
  const cloudPairs = STORES.filter((s) => s.endsWith('-cloud') && STORES.includes(s.replace('-cloud', '')));
  if (cloudPairs.length) {
    md += `## Cloud-Vergleich: lokal → Cloud (Faktor > 1 = Cloud langsamer)\n\n`;
    for (const v of VARIANTS) {
      for (const sc of SCALES) {
        if (!rows.some((r) => r.variant === v && r.scale === sc && cloudPairs.includes(r.store))) continue;
        md += `### Variante \`${v}\` – ${num(sc)} Filme\n\n| Operation | ${cloudPairs.map((c) => `${c.replace('-cloud', '')} → ${c}`).join(' | ')} |\n|---|${cloudPairs.map(() => '---:').join('|')}|\n`;
        for (const op of ['write', ...OPS]) {
          const cells = cloudPairs.map((c) => {
            const a = rows.find((r) => r.variant === v && r.scale === sc && r.store === c.replace('-cloud', '') && r.op === op);
            const b = rows.find((r) => r.variant === v && r.scale === sc && r.store === c && r.op === op);
            return a && b ? `${fmt(a.avg)} → ${fmt(b.avg)} (${(b.avg / a.avg).toFixed(1)}×)` : '–';
          });
          md += `| ${LABELS[op]} | ${cells.join(' | ')} |\n`;
        }
        md += '\n';
      }
    }
  }

  const stamp = new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19);
  return {
    stdout: `\n${md}\n✔ checks: ${data.metrics.checks ? (data.metrics.checks.values.rate * 100).toFixed(0) : '?'} %\n`,
    [`${RESULTS_DIR}/k6-benchmark-${stamp}.md`]: md,
    [`${RESULTS_DIR}/k6-benchmark-${stamp}.json`]: JSON.stringify({ config: { STORES, SCALES, VARIANTS, OPS, REPEAT, MODE }, rows }, null, 2),
    [`${RESULTS_DIR}/k6-benchmark-latest.md`]: md,
    [`${RESULTS_DIR}/k6-benchmark-latest.json`]: JSON.stringify({ config: { STORES, SCALES, VARIANTS, OPS, REPEAT, MODE }, rows }, null, 2),
  };
}
