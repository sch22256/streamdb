// StreamDB – Lasttest (Zusatz): Wie verhalten sich die drei Modelle unter parallelen Frontend-Zugriffen?
//
// Je Datenbank 30 s lang 10 virtuelle User, nacheinander (nicht gleichzeitig):
//   70 % Detailseite eines Films   GET  /api/stores/{store}/movies/{id}
//   20 % Liste mit Filter          GET  /api/stores/{store}/movies?genre=..&minYear=..
//   10 % neuer Film                POST /api/stores/{store}/movies
// Gemessen wird hier die komplette HTTP-Antwortzeit (inkl. JSON) – also das, was ein Frontend sieht.
//
// Start:  docker compose run --rm k6 run /scripts/load.js
//         docker compose run --rm -e LOAD_SCALE=100000 -e VUS=20 k6 run /scripts/load.js
//         docker compose run --rm -e STORES=embedded,embedded-cloud -e LOAD_SCALE=1000 k6 run /scripts/load.js

import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const RESULTS_DIR = __ENV.RESULTS_DIR || 'results';
const LOAD_SCALE = Number(__ENV.LOAD_SCALE || 10000);
const VUS = Number(__ENV.VUS || 10);
const DURATION = __ENV.DURATION || '30s';
const VARIANT = __ENV.VARIANT || 'index';
const STORES = (__ENV.STORES || 'postgres,embedded,referenced').split(',').map((x) => x.trim());
const GENRES = ['Action', 'Comedy', 'Drama', 'Science Fiction', 'Thriller', 'Horror', 'Romance'];

const seconds = parseInt(DURATION, 10);
const scenarios = {};
const thresholds = { checks: ['rate>0.99'] };
STORES.forEach((store, i) => {
  scenarios[store] = {
    executor: 'constant-vus', vus: VUS, duration: DURATION,
    startTime: `${i * (seconds + 5)}s`, env: { STORE: store }, tags: { store },
  };
  // Thresholds auf Sub-Metriken -> k6 rechnet die Werte pro Store und pro Request-Typ aus
  thresholds[`http_req_duration{store:${store}}`] = ['p(95)<5000'];
  thresholds[`http_reqs{store:${store}}`] = ['count>0'];
  for (const name of ['detail', 'list', 'insert']) {
    thresholds[`http_req_duration{store:${store},name:${name}}`] = ['p(95)<5000'];
  }
});

export const options = { scenarios, thresholds, summaryTrendStats: ['avg', 'med', 'p(95)', 'max'] };

export function setup() {
  // Alle drei DBs mit denselben Daten befüllen (gleicher Seed)
  for (const s of STORES) {
    const r = http.post(`${BASE}/api/stores/${s}/reset?count=${LOAD_SCALE}&variant=${VARIANT}`, null, { timeout: '30m' });
    check(r, { 'reset ok': (x) => x.status === 200 });
  }
  return { maxId: LOAD_SCALE };
}

export default function (data) {
  const store = __ENV.STORE;
  const r = Math.random();
  if (r < 0.7) {
    const id = 1 + Math.floor(Math.random() * data.maxId);
    const res = http.get(`${BASE}/api/stores/${store}/movies/${id}`, { tags: { name: 'detail' } });
    check(res, { 'detail 200/404': (x) => x.status === 200 || x.status === 404 });
  } else if (r < 0.9) {
    const g = encodeURIComponent(GENRES[Math.floor(Math.random() * GENRES.length)]);
    const res = http.get(`${BASE}/api/stores/${store}/movies?genre=${g}&minYear=2000&limit=20&sort=rating`,
      { tags: { name: 'list' } });
    check(res, { 'list 200': (x) => x.status === 200 });
  } else {
    const res = http.post(`${BASE}/api/stores/${store}/movies`, null, { tags: { name: 'insert' } });
    check(res, { 'insert 200': (x) => x.status === 200 });
  }
}

export function handleSummary(data) {
  const m = data.metrics;
  const v = (name, stat) => (m[name] && m[name].values[stat] !== undefined ? m[name].values[stat] : undefined);
  const f = (x) => (x === undefined ? '–' : x.toFixed(1));
  let md = `# StreamDB Lasttest (k6)\n\n${VUS} VUs × ${DURATION} pro DB · ${LOAD_SCALE} Filme · Variante ${VARIANT}\n\n`;
  md += '| Store | Requests | Req/s | Ø ms | p95 ms | Detail p95 | Liste p95 | Insert p95 |\n|---|---:|---:|---:|---:|---:|---:|---:|\n';
  for (const s of STORES) {
    const count = v(`http_reqs{store:${s}}`, 'count');
    md += `| ${s} | ${count ?? '–'} | ${count ? (count / seconds).toFixed(0) : '–'} | ${f(v(`http_req_duration{store:${s}}`, 'avg'))} | ${f(v(`http_req_duration{store:${s}}`, 'p(95)'))}`
      + ` | ${f(v(`http_req_duration{store:${s},name:detail}`, 'p(95)'))} | ${f(v(`http_req_duration{store:${s},name:list}`, 'p(95)'))}`
      + ` | ${f(v(`http_req_duration{store:${s},name:insert}`, 'p(95)'))} |\n`;
  }
  return {
    stdout: `\n${md}\n`,
    [`${RESULTS_DIR}/k6-load-latest.md`]: md,
    [`${RESULTS_DIR}/k6-load-latest.json`]: JSON.stringify(data, null, 2),
  };
}
