'use strict';

// =====================================================================================
// StreamDB Frontend – CRUD auf allen drei Datenbanken, Benchmark-Steuerung, Explain,
// JSON-Schema-Tests. Plain JS ohne Build-Schritt; spricht nur mit der REST-API (/api).
// =====================================================================================

/** Alle bekannten Varianten (für die Auswertung, auch wenn eine gerade nicht konfiguriert ist). */
const ALL_STORES = ['postgres', 'embedded', 'referenced', 'postgres-cloud', 'embedded-cloud', 'referenced-cloud'];
/** Die gerade konfigurierten Varianten – wird beim Start aus /api/meta gefüllt (Cloud nur mit cloud.properties). */
let STORES = ['postgres', 'embedded', 'referenced'];
const SHORT = {
  postgres: 'PostgreSQL', embedded: 'Mongo embedded', referenced: 'Mongo referencing',
  'postgres-cloud': 'PostgreSQL Cloud', 'embedded-cloud': 'Atlas embedded', 'referenced-cloud': 'Atlas referencing',
};
const LOCAL_OF = { 'postgres-cloud': 'postgres', 'embedded-cloud': 'embedded', 'referenced-cloud': 'referenced' };

const $ = (sel, el = document) => el.querySelector(sel);
const $$ = (sel, el = document) => [...el.querySelectorAll(sel)];
const nf = new Intl.NumberFormat('de-AT');
const money = new Intl.NumberFormat('de-AT', { style: 'currency', currency: 'EUR' });
const fmtMs = (ms) => (ms == null ? '–' : ms < 10 ? ms.toFixed(2) : ms < 1000 ? ms.toFixed(1) : nf.format(Math.round(ms)));
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const cssVar = (name) => getComputedStyle(document.documentElement).getPropertyValue(name).trim();
const dot = (store) => `<span class="dot" style="--c: var(--s-${store})"></span>`;

const state = {
  meta: null,
  store: 'postgres',
  page: 0,
  limit: 25,
  total: 0,
  filter: { sort: 'id' },
  selected: null,
  runs: [],        // Benchmark-Läufe (Frontend-Suites + k6)
  chart: null,
};

// ------------------------------------------------------------------------------ API & Toasts

async function api(path, opts = {}) {
  const init = { ...opts };
  if (opts.json !== undefined) {
    init.body = JSON.stringify(opts.json);
    init.headers = { 'Content-Type': 'application/json' };
  }
  const res = await fetch(`/api${path}`, init);
  if (res.status === 204) return null;
  const text = await res.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = { error: text }; }
  if (!res.ok) throw new Error(data?.error || `HTTP ${res.status}`);
  return data;
}

function toast(html, kind = 'info') {
  const el = document.createElement('div');
  el.className = `toast ${kind}`;
  el.innerHTML = html;
  $('#toasts').append(el);
  setTimeout(() => el.remove(), kind === 'error' ? 10000 : 5000);
}
const fail = (e) => toast(esc(e.message), 'error');

// ------------------------------------------------------------------------------ Tabs

function showTab(name) {
  $$('.tabs button').forEach((b) => b.setAttribute('aria-selected', String(b.dataset.tab === name)));
  $$('.tab').forEach((t) => { t.hidden = t.id !== `tab-${name}`; });
  history.replaceState(null, '', `#${name}`);
  if (name === 'bench') renderResults();
  if (name === 'schema' && !$('#schemaText').textContent) loadSchemas();
  if (name === 'models' && !$('#modelOut').innerHTML) showModels();
}
$$('.tabs button').forEach((b) => b.addEventListener('click', () => showTab(b.dataset.tab)));
window.addEventListener('hashchange', () => {
  const tab = location.hash.slice(1);
  if (tab && $(`#tab-${tab}`)) showTab(tab);
});

// ------------------------------------------------------------------------------ Store-Karten

async function refreshStores() {
  const list = await api('/stores');
  $('#storeCards').innerHTML = list.map((s) => s.error ? `
    <div class="store-card" style="--c: var(--s-${s.store})">
      <div class="name"><span class="dot"></span>${esc(s.label)}${s.cloud ? ' <span class="chip">Cloud</span>' : ''}</div>
      <p class="small error-text">⚠ nicht erreichbar</p>
      <p class="small muted">${esc(s.error).slice(0, 160)}</p>
    </div>` : `
    <div class="store-card" style="--c: var(--s-${s.store})">
      <div class="name"><span class="dot"></span>${esc(s.label)}${s.cloud ? ' <span class="chip">Cloud</span>' : ''}</div>
      <div class="count">${nf.format(s.movies)} <span class="muted small">Filme</span>
        <span class="latency" title="Round-Trip eines leeren Kommandos (SELECT 1 bzw. ping) = Netzwerk-Latenz">Latenz ${fmtMs(s.pingMs)} ms</span></div>
      <div class="chips">
        <button class="chip ${s.indexes ? 'on' : 'off'}" data-act="indexes" data-store="${s.store}" data-on="${s.indexes}"
          title="Vorhandene Indizes:\n${esc(s.indexNames.join('\n'))}\n\nKlicken zum Umschalten">Zusatz-Indizes ${s.indexes ? 'an' : 'aus'}</button>
        ${s.schemaToggleable
          ? `<button class="chip ${s.schema ? 'on' : 'off'}" data-act="schema" data-store="${s.store}" data-on="${s.schema}"
               title="$jsonSchema-Validator ein-/ausschalten">JSON-Schema ${s.schema ? 'an' : 'aus'}</button>`
          : '<span class="chip on" title="Relational ist das Schema immer aktiv: DDL, NOT NULL, CHECK, FOREIGN KEY">Schema immer (DDL)</span>'}
      </div>
    </div>`).join('');
}

$('#storeCards').addEventListener('click', async (ev) => {
  const b = ev.target.closest('button[data-act]');
  if (!b) return;
  const enabled = b.dataset.on !== 'true';
  b.disabled = true;
  try {
    const r = await api(`/stores/${b.dataset.store}/${b.dataset.act}?enabled=${enabled}`, { method: 'POST' });
    const what = b.dataset.act === 'indexes' ? 'Zusatz-Indizes' : 'JSON-Schema';
    toast(`${dot(b.dataset.store)} ${SHORT[b.dataset.store]}: ${what} ${enabled ? 'aktiviert' : 'deaktiviert'} in <span class="ms">${fmtMs(r.ms)} ms</span>`);
    await refreshStores();
  } catch (e) { fail(e); } finally { b.disabled = false; }
});

// ------------------------------------------------------------------------------ Daten-Tab

function renderStorePicker() {
  $('#storePicker').innerHTML = STORES.map((s) =>
    `<button role="radio" aria-checked="${s === state.store}" data-store="${s}">${dot(s)}${SHORT[s]}</button>`).join('');
}
$('#storePicker').addEventListener('click', (ev) => {
  const b = ev.target.closest('button[data-store]');
  if (!b) return;
  state.store = b.dataset.store;
  state.page = 0;
  renderStorePicker();
  loadList();
  if (state.selected) showDetail(state.selected);
});

$('#filterForm').addEventListener('submit', (ev) => {
  ev.preventDefault();
  const fd = new FormData(ev.target);
  state.filter = Object.fromEntries([...fd.entries()].filter(([, v]) => v !== ''));
  state.page = 0;
  loadList();
});
$('#filterForm select[name="sort"]').addEventListener('change', () => $('#filterForm').requestSubmit());
$('#filterForm select[name="genre"]').addEventListener('change', () => $('#filterForm').requestSubmit());

async function loadList() {
  const p = new URLSearchParams({ skip: state.page * state.limit, limit: state.limit, sort: state.filter.sort || 'id' });
  for (const k of ['genre', 'minYear', 'q']) if (state.filter[k]) p.set(k, state.filter[k]);
  try {
    const r = await api(`/stores/${state.store}/movies?${p}`);
    const { items, total } = r.data;
    state.total = total;
    $('#listInfo').innerHTML = `${dot(state.store)} <b>${nf.format(total)}</b> Treffer · Seite + Count in <b>${fmtMs(r.ms)} ms</b>`;
    $('#movieTable tbody').innerHTML = items.length ? items.map((m) => `
      <tr data-id="${m.id}" class="${m.id === state.selected ? 'selected' : ''}">
        <td class="num">${m.id}</td><td>${esc(m.title)}</td><td class="num">${m.releaseYear}</td>
        <td>${esc(m.genres.join(', '))}</td><td class="num">${m.rating.toFixed(1)}</td>
        <td class="num">${money.format(m.price)}</td><td class="num">${m.cast.length}</td><td class="num">${m.reviews.length}</td>
      </tr>`).join('') : '<tr><td colspan="8" class="muted">Keine Filme gefunden.</td></tr>';
    const pages = Math.max(1, Math.ceil(total / state.limit));
    $('#pageInfo').textContent = `Seite ${state.page + 1} von ${nf.format(pages)}`;
    $('#prevPage').disabled = state.page === 0;
    $('#nextPage').disabled = state.page + 1 >= pages;
  } catch (e) { fail(e); }
}
$('#prevPage').addEventListener('click', () => { state.page = Math.max(0, state.page - 1); loadList(); });
$('#nextPage').addEventListener('click', () => { state.page += 1; loadList(); });
$('#movieTable tbody').addEventListener('click', (ev) => {
  const tr = ev.target.closest('tr[data-id]');
  if (!tr) return;
  $$('#movieTable tbody tr').forEach((r) => r.classList.toggle('selected', r === tr));
  showDetail(Number(tr.dataset.id));
});

async function showDetail(id) {
  state.selected = id;
  const box = $('#detail');
  try {
    const [r, raw] = await Promise.all([
      api(`/stores/${state.store}/movies/${id}`).catch((e) => ({ error: e })),
      api(`/stores/${state.store}/movies/${id}/raw`),
    ]);
    if (r.error) {
      box.innerHTML = `<p class="muted">Film ${id} gibt es in ${SHORT[state.store]} nicht (mehr).</p>`;
      return;
    }
    const m = r.data;
    box.innerHTML = `
      <h2>${esc(m.title)}</h2>
      <div class="meta">#${m.id} · ${m.releaseYear} · ${m.durationMin} min · ${esc(m.genres.join(', '))}</div>
      <div class="small">${dot(state.store)} Lesen (findById) <b>${fmtMs(r.ms)} ms</b> · Rohansicht ${fmtMs(raw.ms)} ms</div>
      <form class="edit" id="editForm">
        <label>Titel <input name="title" value="${esc(m.title)}" maxlength="200"></label>
        <label>Jahr <input name="releaseYear" type="number" value="${m.releaseYear}"></label>
        <label>Rating <input name="rating" type="number" step="0.1" value="${m.rating}"></label>
        <label>Preis <input name="price" type="number" step="0.01" value="${m.price}"></label>
        <div class="row" style="align-self:end">
          <button class="btn primary" type="submit">Speichern</button>
          <button class="btn danger" type="button" id="btnDelete">Löschen</button>
        </div>
      </form>
      <div class="subtabs" role="tablist">
        <button data-view="view" aria-selected="true">Ansicht</button>
        <button data-view="json" aria-selected="false">Objekt (JSON)</button>
        <button data-view="raw" aria-selected="false">So liegt es in der DB</button>
      </div>
      <div data-pane="view">
        <h3>Besetzung (${m.cast.length})</h3>
        <ol class="cast">${m.cast.map((c) => `<li>${esc(c.name)} <span class="muted">als ${esc(c.role)}</span></li>`).join('')}</ol>
        <h3>Reviews (${m.reviews.length})</h3>
        <ul class="reviews">${m.reviews.map((rv) => `<li><span class="stars" aria-label="${rv.stars} Sterne">${'★'.repeat(rv.stars)}${'☆'.repeat(5 - rv.stars)}</span>
          <b>${esc(rv.user)}</b> <span class="muted small">${new Date(rv.createdAt).toLocaleDateString('de-AT')}</span><br>${esc(rv.comment)}</li>`).join('') || '<li class="muted">keine</li>'}</ul>
      </div>
      <pre class="code" data-pane="json" hidden>${esc(JSON.stringify(m, null, 2))}</pre>
      <pre class="code" data-pane="raw" hidden>${esc(raw.data)}</pre>`;
    $$('.subtabs button', box).forEach((b) => b.addEventListener('click', () => {
      $$('.subtabs button', box).forEach((x) => x.setAttribute('aria-selected', String(x === b)));
      $$('[data-pane]', box).forEach((p) => { p.hidden = p.dataset.pane !== b.dataset.view; });
    }));
    $('#editForm').addEventListener('submit', async (ev) => {
      ev.preventDefault();
      const fd = new FormData(ev.target);
      const body = {};
      if (fd.get('title') !== m.title) body.title = fd.get('title');
      if (Number(fd.get('releaseYear')) !== m.releaseYear) body.releaseYear = Number(fd.get('releaseYear'));
      if (Number(fd.get('rating')) !== m.rating) body.rating = Number(fd.get('rating'));
      if (Number(fd.get('price')) !== m.price) body.price = Number(fd.get('price'));
      if (!Object.keys(body).length) { toast('Nichts geändert.'); return; }
      try {
        const u = await api(`/stores/${state.store}/movies/${id}`, { method: 'PUT', json: body });
        toast(`${dot(state.store)} Update #${id} (${Object.keys(body).join(', ')}) in <span class="ms">${fmtMs(u.ms)} ms</span>`);
        loadList();
        showDetail(id);
      } catch (e) { fail(e); }
    });
    $('#btnDelete').addEventListener('click', async () => {
      if (!confirm(`Film #${id} „${m.title}" in ${SHORT[state.store]} löschen?`)) return;
      try {
        const d = await api(`/stores/${state.store}/movies/${id}`, { method: 'DELETE' });
        toast(`${dot(state.store)} Delete #${id} in <span class="ms">${fmtMs(d.ms)} ms</span>`);
        state.selected = null;
        box.innerHTML = '<p class="muted">Gelöscht.</p>';
        loadList();
        refreshStores();
      } catch (e) { fail(e); }
    });
  } catch (e) { fail(e); }
}

async function createMovie(body) {
  try {
    const r = await api(`/stores/${state.store}/movies`, { method: 'POST', json: body });
    toast(`${dot(state.store)} Insert #${r.data.id} „${esc(r.data.title)}" in <span class="ms">${fmtMs(r.ms)} ms</span>`);
    refreshStores();
    loadList();
    showDetail(r.data.id);
  } catch (e) { fail(e); }
}
$('#btnRandom').addEventListener('click', () => createMovie(undefined));
$('#btnNew').addEventListener('click', () => $('#movieDialog').showModal());
$('#movieDialog').addEventListener('close', () => {
  if ($('#movieDialog').returnValue !== 'ok') return;
  const f = $('#movieForm');
  const fd = new FormData(f);
  createMovie({
    title: fd.get('title'), releaseYear: Number(fd.get('releaseYear')), durationMin: Number(fd.get('durationMin')),
    rating: Number(fd.get('rating')), price: Number(fd.get('price')), genres: fd.getAll('genres'),
  });
});

$('#btnReset').addEventListener('click', () => $('#resetDialog').showModal());
$('#resetDialog').addEventListener('close', async () => {
  if ($('#resetDialog').returnValue !== 'ok') return;
  const fd = new FormData($('#resetForm'));
  const targets = fd.get('all') ? STORES : [state.store];
  for (const s of targets) {
    try {
      toast(`${dot(s)} ${SHORT[s]}: erzeuge ${nf.format(Number(fd.get('count')))} Filme …`);
      const r = await api(`/stores/${s}/reset?count=${fd.get('count')}&variant=${encodeURIComponent(fd.get('variant'))}`, { method: 'POST' });
      toast(`${dot(s)} ${SHORT[s]}: ${nf.format(r.count)} Filme geschrieben (Insert <span class="ms">${fmtMs(r.ms)} ms</span>)`);
    } catch (e) { fail(e); }
  }
  state.page = 0;
  refreshStores();
  loadList();
});

// ------------------------------------------------------------------------------ Benchmark

/** Kurze Namen für die Diagramm-Achse (die Tabelle zeigt die langen). */
const CHART_LABEL = {
  write: 'Insert',
  findAll: 'Find alle',
  findFilter: 'Find Filter',
  findFilterProjection: 'Find + Projektion',
  findFilterProjectionSort: 'Find + Proj. + Sort',
  aggTopActors: '$unwind Schauspieler',
  aggGenreStars: '2× $unwind Genre',
  updateFilter: 'Update Filter',
  updateAll: 'Update alle',
  updateActor: 'Update Schauspieler',
  deleteFilter: 'Delete Filter',
};

function opLabel(op) {
  if (op === 'write') return 'Insert';
  return state.meta.ops.find((o) => o.id === op)?.label ?? op;
}

$('#benchForm').addEventListener('submit', async (ev) => {
  ev.preventDefault();
  const scales = $$('#benchScales input[type=checkbox]:checked').map((i) => Number(i.value));
  const custom = Number($('#customScale').value);
  if (custom > 0) scales.push(custom);
  const cfg = {
    stores: $$('#benchStores input:checked').map((i) => i.value),
    scales: [...new Set(scales)].sort((a, b) => a - b),
    variants: $$('#benchVariants input:checked').map((i) => i.value),
    ops: $$('#benchOps input:checked').map((i) => i.value),
    repeat: Number($('#benchRepeat').value),
    mode: $('#benchMode').value,
    warmup: $('#benchWarmup').checked,
  };
  if (!cfg.stores.length || !cfg.scales.length || !cfg.variants.length || !cfg.ops.length) {
    toast('Bitte mindestens eine Datenbank, Skalierung, Variante und Operation wählen.', 'error');
    return;
  }
  try {
    await api('/bench/jobs', { method: 'POST', json: cfg });
    toast('Benchmark gestartet.');
    sawRunning = true;
    pollJob();
  } catch (e) { fail(e); }
});
$('#benchCancel').addEventListener('click', () => api('/bench/jobs/current/cancel', { method: 'POST' }).catch(fail));

let pollCount = 0;
let sawRunning = false;
async function pollJob() {
  let j;
  try { j = await api('/bench/jobs/current'); } catch (e) { fail(e); return; }
  if (!j) return;
  const running = j.status === 'RUNNING';
  $('#benchProgress').hidden = false;
  $('#benchStart').disabled = running;
  $('#benchCancel').disabled = !running;
  const pct = j.totalSteps ? Math.round((j.doneSteps / j.totalSteps) * 100) : 0;
  $('#benchProgress .bar span').style.width = `${pct}%`;
  const secs = Math.round(((j.finishedAt ? new Date(j.finishedAt) : new Date()) - new Date(j.startedAt)) / 1000);
  $('#benchStep').textContent = `${j.status === 'RUNNING' ? '⏳' : j.status === 'DONE' ? '✓' : '⚠'} ${j.currentStep} · ${pct} % · ${secs} s`
    + (j.error ? ` · Fehler: ${j.error}` : '');
  if (running) {
    sawRunning = true;
    if (++pollCount % 3 === 0) { await loadRuns(j.id); }
    setTimeout(pollJob, 1000);
  } else if (sawRunning) {
    // nur melden, wenn der Lauf in dieser Sitzung fertig geworden ist
    sawRunning = false;
    await loadRuns(j.id);
    refreshStores();
    loadList();
    if (j.status === 'DONE') toast(`Benchmark fertig (${secs} s). Ergebnisse gespeichert unter <code>${esc(j.resultFile ?? 'results/')}</code>`);
  }
}

/** Läufe laden: Suites aus dem Frontend + k6-Ergebnisdateien aus results/. */
async function loadRuns(selectId) {
  const [jobs, k6] = await Promise.all([api('/bench/jobs'), api('/bench/k6').catch(() => [])]);
  state.runs = [
    ...jobs.filter((j) => j.results.length).map((j) => ({
      id: `job:${j.id}`, label: `Frontend · ${j.id}${j.status === 'RUNNING' ? ' (läuft)' : ''}`, rows: j.results,
    })),
    ...k6.map((k) => ({ id: `k6:${k.id}`, label: `k6 · ${k.id}`, rows: k.rows })),
  ];
  const sel = $('#resJob');
  const prev = selectId ? `job:${selectId}` : sel.value;
  sel.innerHTML = state.runs.map((r) => `<option value="${esc(r.id)}">${esc(r.label)}</option>`).join('')
    || '<option value="">–</option>';
  if (state.runs.some((r) => r.id === prev)) sel.value = prev;
  fillResultSelectors();
}

function currentRun() { return state.runs.find((r) => r.id === $('#resJob').value); }

function fillResultSelectors() {
  const run = currentRun();
  const rows = run?.rows ?? [];
  const variants = [...new Set(rows.map((r) => r.variant))];
  const scales = [...new Set(rows.map((r) => r.scale))].sort((a, b) => a - b);
  const keep = (sel, values, fmt, fallback) => {
    const prev = sel.value;
    sel.innerHTML = values.map((v) => `<option value="${v}">${fmt(v)}</option>`).join('');
    if (values.map(String).includes(prev)) sel.value = prev;
    else if (values.length) sel.value = String(fallback);
  };
  keep($('#resVariant'), variants, (v) => v, variants.includes('plain') ? 'plain' : variants[0]);
  keep($('#resScale'), scales, (v) => `${nf.format(v)} Filme`, scales[scales.length - 1]);
  renderResults();
}
$('#resJob').addEventListener('change', fillResultSelectors);
$('#resVariant').addEventListener('change', renderResults);
$('#resScale').addEventListener('change', renderResults);
$('#resLog').addEventListener('change', renderResults);

function renderResults() {
  const run = currentRun();
  if (!run || !state.meta) return;
  const variant = $('#resVariant').value;
  const scale = Number($('#resScale').value);
  const rows = run.rows.filter((r) => r.variant === variant && r.scale === scale);
  const stores = ALL_STORES.filter((s) => rows.some((r) => r.store === s));
  const ops = ['write', ...state.meta.ops.map((o) => o.id)].filter((op) => rows.some((r) => r.op === op));
  const get = (s, op, rs = rows) => rs.find((r) => r.store === s && r.op === op);
  $('#resInfo').textContent = rows.length
    ? `${run.label} · Variante „${variant}" · ${nf.format(scale)} Filme · Mittelwert in ms (serverseitig gemessen)`
    : 'Für diese Auswahl gibt es keine Ergebnisse.';

  // ---- Diagramm: horizontale gruppierte Balken, eine Farbe pro Datenbank
  const surface = cssVar('--surface-1');
  const textPrimary = cssVar('--text-primary');
  const textSecondary = cssVar('--text-secondary');
  const grid = cssVar('--grid');
  if (state.chart) state.chart.destroy();
  if (window.Chart && rows.length) {
    state.chart = new Chart($('#resChart'), {
      type: 'bar',
      data: {
        labels: ops.map((op) => CHART_LABEL[op] ?? opLabel(op)),
        datasets: stores.map((s) => ({
          label: SHORT[s],
          data: ops.map((op) => get(s, op)?.avg ?? null),
          backgroundColor: cssVar(`--s-${s}`),
          borderColor: surface,
          borderWidth: { top: 1, bottom: 1, right: 0, left: 0 },
          borderRadius: { topRight: 4, bottomRight: 4 },
          borderSkipped: false,
          barPercentage: 0.9,
          categoryPercentage: 0.78,
          maxBarThickness: 12,
        })),
      },
      options: {
        indexAxis: 'y',
        responsive: true,
        maintainAspectRatio: false,
        animation: false,
        interaction: { mode: 'nearest', axis: 'y', intersect: false },
        scales: {
          x: {
            type: $('#resLog').checked ? 'logarithmic' : 'linear',
            title: { display: true, text: 'Laufzeit in ms (Mittelwert)', color: textSecondary },
            grid: { color: grid }, border: { display: false },
            ticks: { color: textSecondary, maxRotation: 0, autoSkip: true, callback: (v) => (Number.isInteger(Math.log10(v)) || !$('#resLog').checked ? fmtMs(v) : '') },
          },
          y: { grid: { display: false }, ticks: { color: textPrimary, font: { size: 12 } } },
        },
        plugins: {
          legend: { position: 'top', align: 'start', labels: { color: textPrimary, boxWidth: 12, boxHeight: 12, useBorderRadius: true, borderRadius: 3 } },
          tooltip: {
            callbacks: {
              title: (items) => opLabel(ops[items[0].dataIndex]),
              label: (ctx) => {
                const r = get(stores[ctx.datasetIndex], ops[ctx.dataIndex]);
                if (!r) return '';
                return `${SHORT[r.store]}: Ø ${fmtMs(r.avg)} ms (min ${fmtMs(r.min)} · max ${fmtMs(r.max)}) · ${r.count} Treffer`;
              },
            },
          },
        },
      },
    });
  }

  // ---- Tabelle (auch als zugängliche Alternative zum Diagramm)
  const pgName = stores.includes('postgres');
  const vsPg = stores.filter((s) => s === 'embedded' || s === 'referenced');
  $('#resTable').innerHTML = rows.length ? `
    <thead><tr><th>Operation</th>${stores.map((s) => `<th class="num">${dot(s)} ${SHORT[s]}</th>`).join('')}
      ${pgName ? vsPg.map((s) => `<th class="num">${SHORT[s]} / PG</th>`).join('') : ''}
      <th class="num">Treffer</th></tr></thead>
    <tbody>${ops.map((op) => {
      const cells = stores.map((s) => get(s, op));
      const best = Math.min(...cells.filter(Boolean).map((c) => c.avg));
      const pg = get('postgres', op);
      const counts = [...new Set(cells.filter(Boolean).map((c) => c.count))].join(' / ');
      return `<tr><td>${esc(opLabel(op))}</td>
        ${cells.map((c) => (c ? `<td class="num"><span class="${c.avg === best ? 'best' : ''}">${fmtMs(c.avg)}</span>
          <span class="range">${fmtMs(c.min)} – ${fmtMs(c.max)}</span></td>` : '<td class="num">–</td>')).join('')}
        ${pgName ? vsPg.map((s) => {
          const c = get(s, op);
          if (!c || !pg) return '<td class="num">–</td>';
          const f = c.avg / pg.avg;
          return `<td class="num ${f < 1 ? 'faster' : 'slower'}">${f < 1 ? '▼' : '▲'} ${f.toFixed(2)}×</td>`;
        }).join('') : ''}
        <td class="num">${esc(counts)}</td></tr>`;
    }).join('')}</tbody>` : '';

  renderCloudComparison(rows, scale);

  // ---- Index-Vergleich
  const plain = run.rows.filter((r) => r.variant === 'plain' && r.scale === scale);
  const index = run.rows.filter((r) => r.variant === 'index' && r.scale === scale);
  if (plain.length && index.length) {
    const st = ALL_STORES.filter((s) => plain.some((r) => r.store === s) && index.some((r) => r.store === s));
    const allOps = ['write', ...state.meta.ops.map((o) => o.id)].filter((op) => plain.some((r) => r.op === op));
    $('#idxTable').innerHTML = `<thead><tr><th>Operation (${nf.format(scale)} Filme)</th>${st.map((s) => `<th class="num">${dot(s)} ${SHORT[s]}</th>`).join('')}</tr></thead>
      <tbody>${allOps.map((op) => `<tr><td>${esc(opLabel(op))}</td>${st.map((s) => {
        const a = get(s, op, plain);
        const b = get(s, op, index);
        if (!a || !b) return '<td class="num">–</td>';
        const f = b.avg / a.avg;
        return `<td class="num">${fmtMs(a.avg)} → ${fmtMs(b.avg)} <span class="${f < 1 ? 'faster' : 'slower'}">${f < 1 ? '▼' : '▲'} ${f.toFixed(2)}×</span></td>`;
      }).join('')}</tr>`).join('')}</tbody>`;
  } else {
    $('#idxTable').innerHTML = '<tbody><tr><td class="muted">Für einen Index-Vergleich im selben Lauf die Varianten „ohne Index" und „mit Index" auswählen.</td></tr></tbody>';
  }

  // ---- Schema-Vergleich (Insert mit/ohne Validator)
  const scales = [...new Set(run.rows.map((r) => r.scale))].sort((a, b) => a - b);
  const cmp = [];
  for (const sc of scales) {
    for (const s of ['embedded', 'referenced', 'embedded-cloud', 'referenced-cloud']) {
      const a = run.rows.find((r) => r.variant === 'plain' && r.scale === sc && r.store === s && r.op === 'write');
      const b = run.rows.find((r) => r.variant === 'schema' && r.scale === sc && r.store === s && r.op === 'write');
      if (a && b) cmp.push({ sc, s, a, b });
    }
  }
  $('#schemaCmpTable').innerHTML = cmp.length
    ? `<thead><tr><th class="num">Filme</th><th>Datenbank</th><th class="num">ohne Schema</th><th class="num">mit Schema</th><th class="num">Faktor</th></tr></thead>
      <tbody>${cmp.map(({ sc, s, a, b }) => `<tr><td class="num">${nf.format(sc)}</td><td>${dot(s)} ${SHORT[s]}</td>
        <td class="num">${fmtMs(a.avg)} ms</td><td class="num">${fmtMs(b.avg)} ms</td><td class="num">${(b.avg / a.avg).toFixed(2)}×</td></tr>`).join('')}</tbody>`
    : '<tbody><tr><td class="muted">Varianten „ohne Index" und „mit JSON-Schema" im selben Lauf messen.</td></tr></tbody>';
}

function renderCloudComparison(rows, scale) {
  const pairs = Object.entries(LOCAL_OF).filter(([cloud, local]) =>
    rows.some((r) => r.store === cloud) && rows.some((r) => r.store === local));
  if (!pairs.length) {
    $('#cloudTable').innerHTML = '<tbody><tr><td class="muted">Für einen Cloud-Vergleich im selben Lauf eine lokale und die passende Cloud-Datenbank messen (Anleitung: docs/cloud.md).</td></tr></tbody>';
    return;
  }
  const ops = ['write', ...state.meta.ops.map((o) => o.id)].filter((op) => rows.some((r) => r.op === op));
  const get = (s, op) => rows.find((r) => r.store === s && r.op === op);
  $('#cloudTable').innerHTML = `<thead><tr><th>Operation (${nf.format(scale)} Filme)</th>${pairs.map(([cloud, local]) =>
    `<th class="num">${dot(local)} lokal → ${dot(cloud)} ${SHORT[cloud]}</th>`).join('')}</tr></thead>
    <tbody>${ops.map((op) => `<tr><td>${esc(opLabel(op))}</td>${pairs.map(([cloud, local]) => {
      const a = get(local, op);
      const b = get(cloud, op);
      if (!a || !b) return '<td class="num">–</td>';
      const f = b.avg / a.avg;
      return `<td class="num">${fmtMs(a.avg)} → ${fmtMs(b.avg)} <span class="${f < 1 ? 'faster' : 'slower'}">${f < 1 ? '▼' : '▲'} ${f.toFixed(1)}×</span></td>`;
    }).join('')}</tr>`).join('')}</tbody>`;
}

$('#resCsv').addEventListener('click', () => {
  const run = currentRun();
  if (!run) return;
  const head = 'variant;scale;store;op;label;avg_ms;min_ms;max_ms;count';
  const lines = run.rows.map((r) => [r.variant, r.scale, r.store, r.op, r.label, r.avg, r.min, r.max, r.count]
    .map((v) => String(v).replace('.', ',')).join(';'));
  const blob = new Blob([`${head}\n${lines.join('\n')}\n`], { type: 'text/csv' });
  const a = Object.assign(document.createElement('a'), { href: URL.createObjectURL(blob), download: `${run.id.replace(':', '-')}.csv` });
  a.click();
  URL.revokeObjectURL(a.href);
});

matchMedia('(prefers-color-scheme: dark)').addEventListener('change', renderResults);

// ------------------------------------------------------------------------------ Explain

$('#explainRun').addEventListener('click', async () => {
  const q = $('#explainQuery').value;
  $('#explainOut').innerHTML = STORES.map((s) => `<div><h3>${dot(s)} ${SHORT[s]}</h3><pre class="code">…</pre></div>`).join('');
  const results = await Promise.all(STORES.map((s) => api(`/stores/${s}/explain/${q}`).catch((e) => ({ data: `Fehler: ${e.message}` }))));
  $('#explainOut').innerHTML = STORES.map((s, i) => `<div><h3>${dot(s)} ${SHORT[s]}<span class="ms">${results[i].ms != null ? `${fmtMs(results[i].ms)} ms` : ''}</span></h3>
    <pre class="code">${esc(results[i].data)}</pre></div>`).join('');
});

// ------------------------------------------------------------------------------ JSON-Schema

let schemas = {};
async function loadSchemas() {
  schemas = await api('/schema');
  $('#schemaPick').innerHTML = Object.keys(schemas).map((k) => `<option>${k}</option>`).join('');
  $('#schemaText').textContent = Object.values(schemas)[0] ?? '';
}
$('#schemaPick').addEventListener('change', () => { $('#schemaText').textContent = schemas[$('#schemaPick').value]; });

async function runSchemaTests(withSchema) {
  try {
    const r = await api(`/schema/tests?withSchema=${withSchema}`, { method: 'POST' });
    const list = r.data;
    const passed = list.filter((o) => o.passed).length;
    const rejected = list.filter((o) => !o.accepted).length;
    $('#schemaSummary').innerHTML = `<b>${passed} / ${list.length}</b> Tests wie erwartet · ${withSchema ? 'mit' : 'ohne'} Schema:
      ${rejected} abgelehnt, ${list.length - rejected} akzeptiert · gesamt ${fmtMs(r.ms)} ms`;
    $('#schemaTable').innerHTML = `<thead><tr><th></th><th>Fall</th><th>Beschreibung</th><th>erwartet</th><th>Ergebnis</th><th class="num">ms</th></tr></thead>
      <tbody>${list.map((o) => `<tr>
        <td>${o.passed ? '<span class="ok-icon" title="wie erwartet">✓</span>' : '<span class="fail-icon" title="nicht wie erwartet">✗</span>'}</td>
        <td><code>${esc(o.id)}</code><br><span class="muted small">${esc(o.collection)}</span></td>
        <td>${esc(o.description)}
          <details><summary>Dokument${o.error ? ' &amp; Fehlermeldung' : ''}</summary>
            ${o.error ? `<pre class="code">${esc(o.error)}</pre>` : ''}<pre class="code">${esc(o.document)}</pre></details></td>
        <td>${o.expectAccepted ? 'akzeptiert' : 'abgelehnt'}</td>
        <td>${o.accepted ? 'akzeptiert' : '<b>abgelehnt</b>'}</td>
        <td class="num">${fmtMs(o.ms)}</td></tr>`).join('')}</tbody>`;
  } catch (e) { fail(e); }
}
$('#schemaRunOn').addEventListener('click', () => runSchemaTests(true));
$('#schemaRunOff').addEventListener('click', () => runSchemaTests(false));

// ------------------------------------------------------------------------------ Modelle

async function showModels() {
  const id = Number($('#modelId').value);
  const results = await Promise.all(STORES.map((s) => api(`/stores/${s}/movies/${id}/raw`).catch((e) => ({ data: e.message }))));
  $('#modelOut').innerHTML = STORES.map((s, i) => `<div><h3>${dot(s)} ${SHORT[s]}<span class="ms">${results[i].ms != null ? `${fmtMs(results[i].ms)} ms` : ''}</span></h3>
    <pre class="code">${esc(results[i].data)}</pre></div>`).join('');
}
$('#modelShow').addEventListener('click', showModels);

// ------------------------------------------------------------------------------ Start

(async function init() {
  try {
    state.meta = await api('/meta');
  } catch (e) { fail(e); return; }
  STORES = state.meta.stores.map((s) => s.id);
  const genreOpts = state.meta.genres.map((g) => `<option>${esc(g)}</option>`).join('');
  $('#filterForm select[name="genre"]').insertAdjacentHTML('beforeend', genreOpts);
  $('#movieForm select[name="genres"]').innerHTML = genreOpts;
  $('#benchStores').innerHTML = state.meta.stores.map((s) =>
    `<label><input type="checkbox" value="${s.id}" ${s.cloud ? '' : 'checked'}> ${dot(s.id)} ${esc(s.label)}</label>`).join('')
    + (state.meta.stores.some((s) => s.cloud) ? '' : '<p class="small muted">Cloud-Datenbanken: siehe docs/cloud.md</p>');
  $('#benchOps').innerHTML = state.meta.ops.map((o) =>
    `<label><input type="checkbox" value="${o.id}" checked> ${esc(o.label)}</label>`).join('');
  $('#explainQuery').innerHTML = state.meta.explainQueries.map((q) => `<option value="${q.id}">${esc(q.label)}</option>`).join('');

  renderStorePicker();
  await Promise.all([refreshStores().catch(fail), loadList(), loadRuns().catch(fail)]);
  pollJob();
  const tab = location.hash.slice(1);
  if (tab && $(`#tab-${tab}`)) showTab(tab);
}());
