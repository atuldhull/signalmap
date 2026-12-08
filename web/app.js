// SignalMap dashboard. Data base URL: ?data=<url>, default = shared fixtures.
// Floor metres (contracts/README.md) are mapped back to plan-image pixels with the inverse calibration
// affine, so the plan overlay is exact even for rotated plans. Leaflet lat = -py, lng = px.
const DATA = new URLSearchParams(location.search).get('data') || '../contracts/fixtures/';
const PROFILE_URL = '../contracts/profiles_v1.json';
const COLORS = ['#2c7bb6', '#abd9e9', '#ffffbf', '#fdae61', '#d7191c'];   // colour-blind-safe RdYlBu
const GREY = '#b8bec6';
const PROBLEM = { OUTAGE: 'Outage (no service)', WEAK: 'Weak signal', POOR_QUALITY: 'Poor quality', PERF_SUSPECT: 'Slow / unreliable' };
const $ = id => document.getElementById(id);

let profile, sessions = [], results = [];
let toPx = (x, y) => [x, y];   // set from the floor's affine in drawFloor
const ll = (x, y) => { const [px, py] = toPx(x, y); return L.latLng(-py, px); };
const getJson = async url => { const r = await fetch(url); if (!r.ok) throw new Error(`${url}: ${r.status}`); return r.json(); };
const kindOf = target => target.split(':')[0];
const targetName = t => kindOf(t) === 'wifi' ? `Wi-Fi · ${t.slice(5)}` : t.slice(5);

// Bands come only from profiles_v1.json, never hard-coded dBm.
function bands(target) {
  if (kindOf(target) === 'wifi') {
    const p = profile.wifi_rssi;
    return { title: 'Wi-Fi signal (RSSI)', source: p.source, list: [
      { min: p.excellent, name: 'Excellent', label: `≥ ${p.excellent}` }, { min: p.good, name: 'Good', label: `${p.good} … ${p.excellent}` },
      { min: p.fair, name: 'Fair', label: `${p.fair} … ${p.good}` }, { min: p.unusable, name: 'Poor', label: `${p.unusable} … ${p.fair}` },
      { min: -Infinity, name: 'Unusable', label: `< ${p.unusable}` }].map((b, i) => ({ ...b, color: COLORS[i] })) };
  }
  const p = profile.nr_ss_rsrp;   // same TRAI cut-offs as lte_rsrp
  return { title: 'Mobile signal (RSRP / SS-RSRP)', source: p.source, list: [
    { min: p.excellent, name: 'Excellent', label: `≥ ${p.excellent}` }, { min: p.good, name: 'Good', label: `${p.good} … ${p.excellent}` },
    { min: p.fair, name: 'Fair', label: `${p.fair} … ${p.good}` }, { min: -Infinity, name: 'Limited / No', label: `< ${p.fair}` }]
    .map((b, i) => ({ ...b, color: [COLORS[0], COLORS[1], COLORS[3], COLORS[4]][i] })) };
}
const bandFor = (v, b) => b.list.find(x => v >= x.min);
const colorFor = (v, b) => v == null ? GREY : bandFor(v, b).color;

// Raw samples of a target, placed at the nearest-in-time position (≤ 1 s away).
function samplePoints(sess, target) {
  const [kind, name] = target.split(/:(.*)/);
  const rows = kind === 'wifi'
    ? sess.wifi.filter(s => s.src === 'connected' && s.ssid === name).map(s => [s.t_ms, s.rssi])
    : sess.cell.filter(s => s.serving && s.operator === name).map(s => [s.t_ms, s.ss_rsrp ?? s.rsrp]);
  const pos = sess.positions.filter(p => p.x_m != null);
  return rows.filter(([, v]) => v != null).map(([t, v]) => {
    const p = pos.reduce((a, b) => Math.abs(b.t_ms - t) < Math.abs(a.t_ms - t) ? b : a, pos[0]);
    return p && Math.abs(p.t_ms - t) <= 1000 ? { x: p.x_m, y: p.y_m, v, t } : null;
  }).filter(Boolean);
}

// ---- one map view (two in compare mode) ----
function makeView(mapId, selectId) {
  const map = L.map(mapId, { crs: L.CRS.Simple, minZoom: -3, maxZoom: 4, zoomSnap: 0.25, attributionControl: false });
  const layers = { floor: L.layerGroup().addTo(map), grid: L.layerGroup(), classes: L.layerGroup(), points: L.layerGroup() };
  return { map, layers, select: $(selectId), label: null };
}
const views = [makeView('map', 'target'), makeView('map2', 'target2')];

function drawFloor(view, sess) {
  const f = sess.floor, [a, b, c, d, e, g] = f.calibration.affine;
  const det = a * e - b * d;
  toPx = (x, y) => [(e * (x - c) - b * (y - g)) / det, (a * (y - g) - d * (x - c)) / det];
  const corners = [L.latLng(-f.h_px, 0), L.latLng(0, f.w_px)];
  view.layers.floor.clearLayers();
  L.imageOverlay(DATA + f.image, corners).addTo(view.layers.floor);
  L.polygon(f.accessible_area.map(([x, y]) => ll(x, y)), { color: '#5b6b7d', weight: 1, fill: false }).addTo(view.layers.floor);
  (f.walls || []).forEach(w => L.polyline(w.map(([x, y]) => ll(x, y)), { color: '#3d4b5c', weight: 3 }).addTo(view.layers.floor));
  L.polyline(sess.positions.filter(p => p.x_m != null).map(p => ll(p.x_m, p.y_m)), { color: '#14213D', weight: 2, dashArray: '4 4' }).addTo(view.layers.floor);
  view.corners = corners;
  view.map.fitBounds(corners);
}

function renderView(view, res) {
  const b = bands(res.target), g = res.cell_m, ly = view.layers;
  ly.grid.clearLayers(); ly.classes.clearLayers(); ly.points.clearLayers();
  res.cells.forEach(c => {
    const shape = [ll(c.x, c.y), ll(c.x + g, c.y), ll(c.x + g, c.y + g), ll(c.x, c.y + g)];
    const tip = `<b>${PROBLEM[c.class] || c.class}</b>${c.value == null ? '' : ` · ${c.value} dBm`}<br>${c.reason ?? ''}`
      + (c.n_spots ? `<br>${c.n_spots} spot(s), ${c.n_sessions} session(s)${c.confidence ? `, confidence ${c.confidence}` : ''}` : '');
    const insufficient = c.class === 'INSUFFICIENT' || c.value == null;
    L.polygon(shape, { stroke: false, fillColor: insufficient ? GREY : colorFor(c.value, b), fillOpacity: insufficient ? 0.5 : 0.62,
      className: insufficient ? 'insufficient' : '' }).bindTooltip(tip).addTo(ly.grid);
  });
  // Problem areas are labelled dashed outlines, so they never compete with the signal colours.
  res.zones.forEach(z => L.polygon(z.polygon.map(([x, y]) => ll(x, y)), { color: '#14213D', weight: 3, dashArray: '8 6', fill: false })
    .bindTooltip(`${z.id} · ${PROBLEM[z.class] || z.class}`, { permanent: true, direction: 'center', className: 'zone-label' })
    .addTo(ly.classes));
  sessions.forEach(s => samplePoints(s, res.target).forEach(p => L.circleMarker(ll(p.x, p.y), {
    radius: 5, color: '#14213D', weight: 1, fillColor: colorFor(p.v, b), fillOpacity: 1,
  }).bindTooltip(`${p.v} dBm @ ${(p.t / 1000).toFixed(0)} s`).addTo(ly.points)));
  if (view.label) view.label.remove();
  view.label = L.control({ position: 'topright' });
  view.label.onAdd = () => Object.assign(L.DomUtil.create('div', 'map-title'), { textContent: targetName(res.target) });
  view.label.addTo(view.map);
}

// ---- summary numbers (computed from the result grid; nothing hand-typed) ----
function summarise(res) {
  const b = bands(res.target), area = res.cell_m * res.cell_m;
  const visited = res.cells.filter(c => c.value != null);
  const byBand = b.list.map(x => ({ ...x, n: visited.filter(c => bandFor(c.value, b) === x).length }));
  const problem = res.cells.filter(c => PROBLEM[c.class]).length;
  const okShare = visited.length ? (byBand[0].n + byBand[1].n) / visited.length : 0;
  return { visitedM2: visited.length * area, problemM2: problem * area, byBand, total: visited.length, okShare };
}

function summaryHtml(res) {
  const s = summarise(res);
  const bar = s.byBand.filter(x => x.n).map(x =>
    `<span style="width:${(100 * x.n / s.total).toFixed(1)}%;background:${x.color}" title="${x.name}: ${(100 * x.n / s.total).toFixed(0)}%"></span>`).join('');
  return `<div class="sum-head">${targetName(res.target)}</div>
    <div class="stats">
      <div><b>${Math.round(100 * s.okShare)}%</b><small>Good or better</small></div>
      <div><b>${s.problemM2} m²</b><small>Problem area</small></div>
      <div><b>${s.visitedM2} m²</b><small>Surveyed</small></div>
    </div>
    <div class="bar">${bar}</div>`;
}

function renderSidebar() {
  const shown = [views[0], ...(comparing() ? [views[1]] : [])].map(v => results.find(r => r.target === v.select.value));
  const b = bands(shown[0].target);
  $('legendTitle').textContent = b.title;
  $('legendSource').textContent = `Thresholds: ${b.source}`;
  $('legend').innerHTML = b.list.map(x => `<li><span class="swatch" style="background:${x.color}"></span><b>${x.name}</b><span class="rng">${x.label} dBm</span></li>`).join('')
    + `<li><span class="swatch hatch"></span><b>Not enough data</b><span class="rng">not visited</span></li>`;
  $('summary').innerHTML = shown.map(summaryHtml).join('<hr>');
  $('zones').innerHTML = '';
  shown.forEach((r, i) => r.zones.forEach(z => {
    const li = document.createElement('li');
    const period = (z.period || []).map(t => t.replace('T', ' ').replace('Z', '')).join(' → ');
    li.innerHTML = `<span class="cls">${z.id} · ${PROBLEM[z.class] || z.class}</span>${comparing() ? ` <span class="who">${targetName(r.target)}</span>` : ''}`
      + `<br>${z.reason}<br><small>Evidence: ${z.n_spots ?? '?'} spot(s) · Severity: ${z.severity ?? '—'} · Confidence: ${z.confidence ?? '—'}<br>Period: ${period || '—'}</small>`;
    li.onclick = () => views[i].map.fitBounds(z.polygon.map(([x, y]) => ll(x, y)), { maxZoom: 3 });
    $('zones').appendChild(li);
  }));
  if (!$('zones').children.length) $('zones').innerHTML = '<li class="empty">No problem zones</li>';
}

// ---- compare mode: two linked maps, like with like only (Wi-Fi vs Wi-Fi, operator vs operator) ----
const comparing = () => $('compare').checked;
function fillCompareSelect() {
  const kind = kindOf(views[0].select.value);
  const others = results.filter(r => kindOf(r.target) === kind && r.target !== views[0].select.value);
  const keep = views[1].select.value;
  views[1].select.innerHTML = others.map(r => `<option value="${r.target}">${targetName(r.target)}</option>`).join('');
  if (others.some(r => r.target === keep)) views[1].select.value = keep;
  $('compare').disabled = !others.length;
  $('compareWrap').title = others.length ? '' : 'Nothing comparable: compare Wi-Fi with Wi-Fi, operator with operator';
  if (!others.length) $('compare').checked = false;
}

let wasComparing = false;
function render() {
  fillCompareSelect();
  document.body.classList.toggle('comparing', comparing());
  views.forEach(v => v.map.invalidateSize());
  if (comparing() !== wasComparing) { wasComparing = comparing(); views.forEach(v => v.corners && v.map.fitBounds(v.corners, { animate: false })); }
  renderView(views[0], results.find(r => r.target === views[0].select.value));
  if (comparing()) renderView(views[1], results.find(r => r.target === views[1].select.value));
  syncLayers();
  renderSidebar();
}

function syncLayers() {
  for (const v of views) for (const [id, layer] of [['showGrid', v.layers.grid], ['showClasses', v.layers.classes], ['showPoints', v.layers.points]])
    $(id).checked ? layer.addTo(v.map) : layer.remove();
}

let syncing = false;
function link(a, b) {
  a.map.on('move', () => { if (syncing || !comparing()) return; syncing = true; b.map.setView(a.map.getCenter(), a.map.getZoom(), { animate: false }); syncing = false; });
}

async function main() {
  try {
    profile = await getJson(PROFILE_URL);
    const index = await getJson(DATA + 'index.json');
    sessions = await Promise.all(index.sessions.map(f => getJson(DATA + f)));
    results = await Promise.all(index.results.map(f => getJson(DATA + f)));
    const group = (kind, label) => { const rs = results.filter(r => kindOf(r.target) === kind);
      return rs.length ? `<optgroup label="${label}">${rs.map(r => `<option value="${r.target}">${targetName(r.target)}</option>`).join('')}</optgroup>` : ''; };
    views[0].select.innerHTML = group('wifi', 'Wi-Fi network') + group('cell', 'Mobile operator');
    if (sessions.length) views.forEach(v => drawFloor(v, sessions[0]));
    link(views[0], views[1]); link(views[1], views[0]);
    $('status').textContent = `${sessions.length} walk(s) · ${results.length} map(s)`;
    render();
  } catch (e) { $('status').textContent = `Load failed: ${e.message}`; console.error(e); }
}
['target', 'target2', 'compare'].forEach(id => $(id).onchange = render);
['showGrid', 'showClasses', 'showPoints'].forEach(id => $(id).onchange = syncLayers);
main();
