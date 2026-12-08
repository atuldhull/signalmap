// SignalMap dashboard. Data base URL: ?data=<url>, default = shared fixtures.
// Floor metres (contracts/README.md) are mapped back to plan-image pixels with the inverse calibration
// affine, so the plan overlay is exact even for rotated plans. Leaflet lat = -py, lng = px.
const DATA = new URLSearchParams(location.search).get('data') || '../contracts/fixtures/';
const PROFILE_URL = '../contracts/profiles_v1.json';
const COLORS = ['#2c7bb6', '#abd9e9', '#ffffbf', '#fdae61', '#d7191c'];   // colour-blind-safe RdYlBu
const GREY = '#b8bec6';
const HATCH = 'url(#hatch)';   // INSUFFICIENT: grey diagonal hatch (pattern in index.html)
const CLASS_LABELS = { OUTAGE: 'Outage (no service)', WEAK: 'Weak signal', POOR_QUALITY: 'Poor quality', PERF_SUSPECT: 'Slow / unreliable' };

let toPx = (x, y) => [x, y];   // set from the floor's affine in drawFloor
const ll = (x, y) => { const [px, py] = toPx(x, y); return L.latLng(-py, px); };
const map = L.map('map', { crs: L.CRS.Simple, minZoom: -3, maxZoom: 4, zoomSnap: 0.25, attributionControl: false });
const layers = { floor: L.layerGroup().addTo(map), grid: L.layerGroup(), classes: L.layerGroup(), points: L.layerGroup() };
let profile, sessions = [], results = [];

const getJson = async url => { const r = await fetch(url); if (!r.ok) throw new Error(`${url}: ${r.status}`); return r.json(); };

// Bands come only from profiles_v1.json, never hard-coded dBm.
function bands(target) {
  if (target.startsWith('wifi:')) {
    const p = profile.wifi_rssi;
    return { title: 'Wi-Fi signal (RSSI)', source: p.source, list: [
      { min: p.excellent, label: `Excellent ≥ ${p.excellent}` }, { min: p.good, label: `Good ${p.good}…${p.excellent}` },
      { min: p.fair, label: `Fair ${p.fair}…${p.good}` }, { min: p.unusable, label: `Poor ${p.unusable}…${p.fair}` },
      { min: -Infinity, label: `Unusable < ${p.unusable}` }].map((b, i) => ({ ...b, color: COLORS[i] })) };
  }
  const p = profile.nr_ss_rsrp;   // same TRAI cut-offs as lte_rsrp
  return { title: 'Mobile signal (RSRP / SS-RSRP)', source: p.source, list: [
    { min: p.excellent, label: `Excellent ≥ ${p.excellent}` }, { min: p.good, label: `Good ${p.good}…${p.excellent}` },
    { min: p.fair, label: `Fair ${p.fair}…${p.good}` }, { min: -Infinity, label: `Limited / No < ${p.fair}` }]
    .map((b, i) => ({ ...b, color: [COLORS[0], COLORS[1], COLORS[3], COLORS[4]][i] })) };
}
const colorFor = (v, b) => v == null ? GREY : b.list.find(x => v >= x.min).color;

// Raw samples of the selected target, placed at the nearest-in-time position (≤ 1 s away).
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

function drawFloor(sess) {
  const f = sess.floor, [a, b, c, d, e, g] = f.calibration.affine;
  const det = a * e - b * d;
  toPx = (x, y) => [(e * (x - c) - b * (y - g)) / det, (a * (y - g) - d * (x - c)) / det];
  const corners = [L.latLng(-f.h_px, 0), L.latLng(0, f.w_px)];
  layers.floor.clearLayers();
  L.imageOverlay(DATA + f.image, corners).addTo(layers.floor);
  L.polygon(f.accessible_area.map(([x, y]) => ll(x, y)), { color: '#5b6b7d', weight: 1, fill: false }).addTo(layers.floor);
  (f.walls || []).forEach(w => L.polyline(w.map(([x, y]) => ll(x, y)), { color: '#3d4b5c', weight: 3 }).addTo(layers.floor));
  L.polyline(sess.positions.filter(p => p.x_m != null).map(p => ll(p.x_m, p.y_m)), { color: '#1d2733', weight: 2, dashArray: '4 4' }).addTo(layers.floor);
  sess.anchors.forEach(an => L.circleMarker(ll(an.x_m, an.y_m), { radius: 4, color: '#1d2733', fillOpacity: 1 })
    .bindTooltip(`tap @ ${(an.t_ms / 1000).toFixed(0)} s`).addTo(layers.floor));
  map.fitBounds(corners);
}

function render() {
  const res = results.find(r => r.target === document.getElementById('target').value);
  if (!res) return;
  const b = bands(res.target), g = res.cell_m;
  layers.grid.clearLayers(); layers.classes.clearLayers(); layers.points.clearLayers();
  res.cells.forEach(c => {
    const shape = [ll(c.x, c.y), ll(c.x + g, c.y), ll(c.x + g, c.y + g), ll(c.x, c.y + g)];
    const tip = `<b>${c.class}</b>${c.value == null ? '' : ` · ${c.value} dBm`}<br>${c.reason ?? ''}`
      + (c.n_spots ? `<br>${c.n_spots} spot(s), ${c.n_sessions} session(s)${c.confidence ? `, confidence ${c.confidence}` : ''}` : '');
    const insufficient = c.class === 'INSUFFICIENT' || c.value == null;
    L.polygon(shape, { stroke: false, fillColor: insufficient ? GREY : colorFor(c.value, b), fillOpacity: insufficient ? 0.5 : 0.6,
      className: insufficient ? 'insufficient' : '' }).bindTooltip(tip).addTo(layers.grid);
  });
  sessions.forEach(s => samplePoints(s, res.target).forEach(p => L.circleMarker(ll(p.x, p.y), {
    radius: 5, color: '#1d2733', weight: 1, fillColor: colorFor(p.v, b), fillOpacity: 1,
  }).bindTooltip(`${p.v} dBm @ ${(p.t / 1000).toFixed(0)} s`).addTo(layers.points)));

  document.getElementById('legendTitle').textContent = b.title;
  document.getElementById('legendSource').textContent = `Thresholds: ${b.source}`;
  document.getElementById('legend').innerHTML = b.list.map(x => `<li><span class="swatch" style="background:${x.color}"></span>${x.label} dBm</li>`).join('')
    + `<li><span class="swatch hatch"></span>Insufficient data (not visited)</li>`;
  // Problem areas are labelled dashed outlines, so they never compete with the signal colours.
  res.zones.forEach(z => L.polygon(z.polygon.map(([x, y]) => ll(x, y)), { color: '#1d2733', weight: 3, dashArray: '8 6', fill: false })
    .bindTooltip(`${z.id} · ${CLASS_LABELS[z.class] || z.class}`, { permanent: true, direction: 'center', className: 'zone-label' })
    .addTo(layers.classes));
  const zl = document.getElementById('zones');
  zl.innerHTML = res.zones.length ? '' : '<li>No zones</li>';
  res.zones.forEach(z => {
    const li = document.createElement('li');
    const period = (z.period || []).map(t => t.replace('T', ' ').replace('Z', '')).join(' → ');
    li.innerHTML = `<span class="cls" >${z.id} · ${CLASS_LABELS[z.class] || z.class}</span>`
      + `<br>${z.reason}<br><small>Evidence: ${z.n_spots ?? '?'} spot(s) · Severity: ${z.severity ?? '—'} · Confidence: ${z.confidence ?? '—'}<br>Period: ${period || '—'}</small>`;
    li.onclick = () => map.fitBounds(z.polygon.map(([x, y]) => ll(x, y)), { maxZoom: 3 });
    zl.appendChild(li);
  });
  syncLayers();
}

function syncLayers() {
  for (const [id, layer] of [['showGrid', layers.grid], ['showClasses', layers.classes], ['showPoints', layers.points]])
    document.getElementById(id).checked ? layer.addTo(map) : layer.remove();
}

async function main() {
  const status = document.getElementById('status');
  try {
    profile = await getJson(PROFILE_URL);
    const index = await getJson(DATA + 'index.json');
    sessions = await Promise.all(index.sessions.map(f => getJson(DATA + f)));
    results = await Promise.all(index.results.map(f => getJson(DATA + f)));
    const group = (kind, label) => { const rs = results.filter(r => r.target.startsWith(kind));
      return rs.length ? `<optgroup label="${label}">${rs.map(r => `<option value="${r.target}">${r.target.slice(kind.length)}</option>`).join('')}</optgroup>` : ''; };
    document.getElementById('target').innerHTML = group('wifi:', 'Wi-Fi network') + group('cell:', 'Cellular operator');
    if (sessions.length) drawFloor(sessions[0]);
    status.textContent = `${sessions.length} session(s), ${results.length} result(s) from ${DATA}`;
    render();
  } catch (e) { status.textContent = `Load failed: ${e.message}`; console.error(e); }
}
document.getElementById('target').onchange = render;
document.getElementById('showGrid').onchange = syncLayers;
document.getElementById('showPoints').onchange = syncLayers;
document.getElementById('showClasses').onchange = syncLayers;
main();
