// SignalMap dashboard. Data base URL: ?data=<url>, default = shared fixtures.
// Floor metres (contracts/README.md) map to plan-image pixels through the inverse calibration affine,
// so the plan overlay is exact even for rotated plans. Leaflet lat = -py, lng = px.
const DATA = new URLSearchParams(location.search).get('data') || '../contracts/fixtures/';
const PROFILE_URL = '../contracts/profiles_v1.json';
const COLORS = ['#2c7bb6', '#abd9e9', '#ffffbf', '#fdae61', '#d7191c'];   // colour-blind-safe RdYlBu
const GREY = '#b8bec6';
const PROBLEM = { OUTAGE: 'No service', WEAK: 'Weak signal', POOR_QUALITY: 'Poor quality', PERF_SUSPECT: 'Slow or unreliable' };
const REPLAY_MS = 14000;   // a whole walk replays in 14 s, whatever its real length
const $ = id => document.getElementById(id);

let profile, sessions = [], results = [], floorGeo = null, terrain = null;
const kindOf = t => t.split(':')[0];
const nameOf = t => kindOf(t) === 'wifi' ? `Wi-Fi ${t.slice(5)}` : t.slice(5);
const getJson = async url => { const r = await fetch(url); if (!r.ok) throw new Error(`${url} (${r.status})`); return r.json(); };

// ---------- scale: bands come only from profiles_v1.json ----------
function bands(target) {
  if (kindOf(target) === 'wifi') {
    const p = profile.wifi_rssi;
    return { title: 'Wi-Fi signal strength (RSSI)', source: p.source, lo: p.unusable - 15, hi: p.excellent + 27, list: [
      { min: p.excellent, name: 'Excellent' }, { min: p.good, name: 'Good' }, { min: p.fair, name: 'Fair' },
      { min: p.unusable, name: 'Poor' }, { min: -Infinity, name: 'Unusable' }].map((b, i) => ({ ...b, color: COLORS[i] })) };
  }
  const p = profile.nr_ss_rsrp;   // same TRAI cut-offs as lte_rsrp
  return { title: 'Mobile signal strength (RSRP)', source: p.source, lo: p.fair - 20, hi: p.excellent + 25, list: [
    { min: p.excellent, name: 'Excellent' }, { min: p.good, name: 'Good' }, { min: p.fair, name: 'Fair' },
    { min: -Infinity, name: 'Limited or none' }].map((b, i) => ({ ...b, color: [COLORS[0], COLORS[1], COLORS[3], COLORS[4]][i] })) };
}
const bandFor = (v, b) => b.list.find(x => v >= x.min);
const colorFor = (v, b) => v == null ? GREY : bandFor(v, b).color;
const pct = (v, b) => Math.max(0, Math.min(100, 100 * (v - b.lo) / (b.hi - b.lo)));

function drawRibbon(b) {
  $('scaleTitle').textContent = b.title;
  $('scaleSource').textContent = `Thresholds: ${b.source}`;
  const edges = [b.hi, ...b.list.slice(0, -1).map(x => x.min), b.lo];          // high → low
  const segs = b.list.map((x, i) => ({ ...x, from: edges[i + 1], to: edges[i] })).reverse();   // low → high, left → right
  $('track').querySelectorAll('.seg').forEach(n => n.remove());
  segs.forEach(sg => $('track').insertAdjacentHTML('beforeend',
    `<div class="seg" style="width:${pct(sg.to, b) - pct(sg.from, b)}%;background:${sg.color}"></div>`));
  $('ticks').innerHTML = segs.slice(1).map(sg => `<span class="tick" style="left:${pct(sg.from, b)}%">${sg.from}</span>`).join('')
    + segs.map(sg => `<span class="band" style="left:${(pct(sg.from, b) + pct(sg.to, b)) / 2}%">${sg.name}</span>`).join('')
    + `<span class="tick" style="left:100%;transform:translateX(-100%)">dBm</span>`;
}

function setNeedle(id, v, b, label) {
  const n = $(id);
  if (v == null) { n.hidden = true; return; }
  n.hidden = false;
  n.style.left = pct(v, b) + '%';
  n.querySelector('span').textContent = label ? `${label} ${v}` : `${v} dBm`;
}

// ---------- geometry ----------
function setFloor(sess) {
  const f = sess.floor, [a, b, c, d, e, g] = f.calibration.affine, det = a * e - b * d;
  floorGeo = {
    f, toPx: (x, y) => [(e * (x - c) - b * (y - g)) / det, (a * (y - g) - d * (x - c)) / det],
    toM: (px, py) => [a * px + b * py + c, d * px + e * py + g],
  };
  const corners = [[0, 0], [f.w_px, 0], [f.w_px, f.h_px], [0, f.h_px]].map(([px, py]) => floorGeo.toM(px, py));
  floorGeo.wM = Math.max(...corners.map(p => p[0])); floorGeo.hM = Math.max(...corners.map(p => p[1]));
}
const ll = (x, y) => { const [px, py] = floorGeo.toPx(x, y); return L.latLng(-py, px); };
const fromLatLng = e => floorGeo.toM(e.latlng.lng, -e.latlng.lat);

function cellAt(res, x, y) {
  if (!res._idx) res._idx = new Map(res.cells.map(c => [`${c.x},${c.y}`, c]));
  const g = res.cell_m;
  return res._idx.get(`${Math.floor(x / g) * g},${Math.floor(y / g) * g}`) || null;
}

// Raw readings of a target, each placed at the nearest-in-time position (≤ 1 s away).
function readings(sess, target) {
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

// ---------- map views (two in compare mode) ----------
function makeView(mapId, selectId) {
  const map = L.map(mapId, { crs: L.CRS.Simple, minZoom: -3, maxZoom: 4, zoomSnap: 0.25, attributionControl: false });
  const layers = { floor: L.layerGroup().addTo(map), grid: L.layerGroup(), classes: L.layerGroup(), points: L.layerGroup(), top: L.layerGroup().addTo(map) };
  return { map, layers, select: $(selectId), title: null, focus: null };
}
const views = [makeView('map', 'target'), makeView('map2', 'target2')];
const comparing = () => $('compare').checked && !threeD && !!views[1].select.value;
const shown = () => (comparing() ? views : views.slice(0, 1)).map(v => results.find(r => r.target === v.select.value));

function drawFloor(view, sess) {
  const f = floorGeo.f, bounds = [L.latLng(-f.h_px, 0), L.latLng(0, f.w_px)];
  view.layers.floor.clearLayers();
  L.imageOverlay(DATA + f.image, bounds).addTo(view.layers.floor);
  (f.walls || []).forEach(w => L.polyline(w.map(([x, y]) => ll(x, y)), { color: '#4B5170', weight: 3, interactive: false }).addTo(view.layers.floor));
  L.polyline(sess.positions.filter(p => p.x_m != null).map(p => ll(p.x_m, p.y_m)),
    { color: '#1B1F3B', weight: 2, dashArray: '3 5', interactive: false }).addTo(view.layers.floor);
  view.bounds = bounds;
  view.map.fitBounds(bounds, { padding: [20, 20] });
}

function renderView(view, res) {
  const b = bands(res.target), g = res.cell_m, ly = view.layers;
  ly.grid.clearLayers(); ly.classes.clearLayers();
  res.cells.forEach(c => {
    const shape = [ll(c.x, c.y), ll(c.x + g, c.y), ll(c.x + g, c.y + g), ll(c.x, c.y + g)];
    const none = c.class === 'INSUFFICIENT' || c.value == null;
    L.polygon(shape, { stroke: false, interactive: false, fillColor: none ? GREY : colorFor(c.value, b), fillOpacity: none ? 1 : 0.66,
      className: none ? 'insufficient' : '' }).addTo(ly.grid);
  });
  // 2 m analysis grid: faint lines over the floor, so the map's real resolution is visible
  for (let x = 0; x <= floorGeo.wM; x += g) L.polyline([ll(x, 0), ll(x, floorGeo.hM)], { color: '#1B1F3B', opacity: .07, weight: 1, interactive: false }).addTo(ly.grid);
  for (let y = 0; y <= floorGeo.hM; y += g) L.polyline([ll(0, y), ll(floorGeo.wM, y)], { color: '#1B1F3B', opacity: .07, weight: 1, interactive: false }).addTo(ly.grid);
  res.zones.forEach(z => L.polygon(z.polygon.map(([x, y]) => ll(x, y)), { color: '#1B1F3B', weight: 2.5, dashArray: '7 5', fill: false, interactive: false })
    .bindTooltip(`${z.id} ${PROBLEM[z.class] || z.class}`, { permanent: true, direction: 'center', className: 'zone-label' }).addTo(ly.classes));
  drawPoints(view, res, Infinity);
  if (view.title) view.title.remove();
  view.title = L.control({ position: 'topright' });
  view.title.onAdd = () => Object.assign(L.DomUtil.create('div', 'sheet-name'), { textContent: nameOf(res.target) });
  view.title.addTo(view.map);
}

function drawPoints(view, res, upTo) {
  const b = bands(res.target);
  view.layers.points.clearLayers();
  sessions.forEach(s => readings(s, res.target).filter(p => p.t <= upTo).forEach(p => L.circleMarker(ll(p.x, p.y), {
    radius: 5, color: '#1B1F3B', weight: 1.2, fillColor: colorFor(p.v, b), fillOpacity: 1, interactive: false,
  }).addTo(view.layers.points)));
}

// ---------- inspector: read one 2 m square (in every shown map) ----------
function readSpot(xy) {
  const rs = shown(), b = bands(rs[0].target);
  views.forEach(v => { if (v.focus) { v.focus.remove(); v.focus = null; } });
  if (!xy) { setNeedle('needle', null); setNeedle('needle2', null); $('spot').innerHTML = '<p class="hint">Point at the plan to read any 2 m square, or press play to replay the walk.</p>'; return; }
  const cells = rs.map(r => cellAt(r, xy[0], xy[1]));
  if (cells.every(c => !c)) return readSpot(null);
  const g = rs[0].cell_m;
  cells.forEach((c, i) => { if (c && !threeD) views[i].focus = L.rectangle([ll(c.x, c.y + g), ll(c.x + g, c.y)], { color: '#1B1F3B', weight: 2, fill: false, interactive: false }).addTo(views[i].layers.top); });
  $('spot').innerHTML = rs.map((r, i) => {
    const c = cells[i];
    const v = c?.value;
    const band = v != null ? bandFor(v, b) : null;
    return `<div class="reading"><span class="who">${nameOf(r.target)}</span>
      <span class="big ${v == null ? 'none' : ''}">${v == null ? 'Not visited' : `${Math.round(v)}<small>dBm</small>`}</span>
      ${band ? `<span class="lvl"><i style="background:${band.color}"></i>${band.name}</span>` : '<span></span>'}
      <span class="why">${c ? (PROBLEM[c.class] ? `<b>${PROBLEM[c.class]}.</b> ` : '') + (c.n_spots ? `${c.reason}. Based on ${c.n_spots} reading spot${c.n_spots > 1 ? 's' : ''}.` : 'No reading within 6 m, so no verdict here.') : ''}</span></div>`;
  }).join('') + (rs.length === 2 && cells[0]?.value != null && cells[1]?.value != null ? deltaLine(rs, cells) : '');
  setNeedle('needle', cells[0]?.value != null ? Math.round(cells[0].value) : null, b, rs.length === 2 ? nameOf(rs[0].target) : '');
  setNeedle('needle2', rs.length === 2 && cells[1]?.value != null ? Math.round(cells[1].value) : null, b, rs.length === 2 ? nameOf(rs[1].target) : '');
}
function deltaLine(rs, cells) {
  const d = Math.round(cells[0].value - cells[1].value);
  if (Math.abs(d) < 3) return `<div class="delta">About the same here.</div>`;
  const [win, lose] = d > 0 ? [rs[0], rs[1]] : [rs[1], rs[0]];
  return `<div class="delta">${nameOf(win.target)} is ${Math.abs(d)} dB stronger than ${nameOf(lose.target)} here.</div>`;
}

// ---------- coverage + zones ----------
function coverageHtml(res) {
  const b = bands(res.target), area = res.cell_m ** 2, seen = res.cells.filter(c => c.value != null);
  const n = b.list.map(x => seen.filter(c => bandFor(c.value, b) === x).length);
  const good = seen.length ? Math.round(100 * (n[0] + n[1]) / seen.length) : 0;
  const problem = res.cells.filter(c => PROBLEM[c.class]).length * area;
  return `<div class="cov"><div class="cov-head"><span class="who">${nameOf(res.target)}</span><b>${good}%</b></div>
    <p>of the ${seen.length * area} m² surveyed is good or better. ${problem ? `${problem} m² needs attention.` : 'No problem areas.'}</p>
    <div class="split">${b.list.map((x, i) => n[i] ? `<span style="width:${100 * n[i] / seen.length}%;background:${x.color}" title="${x.name}: ${Math.round(100 * n[i] / seen.length)}%"></span>` : '').join('')}</div></div>`;
}

function renderSide() {
  const rs = shown();
  $('summary').innerHTML = rs.map(coverageHtml).join('');
  $('zones').innerHTML = '';
  rs.forEach((r, i) => r.zones.forEach(z => {
    const li = document.createElement('li');
    li.innerHTML = `<span class="z-title">${z.id} ${PROBLEM[z.class] || z.class}</span>${rs.length === 2 ? `<span class="z-tag">${nameOf(r.target)}</span>` : ''}
      <p>${z.reason}.</p><p>Evidence: ${z.n_spots ?? '?'} spots. Severity ${z.severity ?? 'not rated'}, confidence ${(z.confidence ?? 'not rated').toLowerCase()}.</p>`;
    li.onclick = () => { if (!threeD) views[i].map.fitBounds(z.polygon.map(([x, y]) => ll(x, y)), { maxZoom: 2, padding: [40, 40] }); };
    $('zones').appendChild(li);
  }));
  if (!$('zones').children.length) $('zones').innerHTML = '<li class="empty">No problem zones on this map.</li>';
}

// ---------- replay: re-run the walk with its real readings ----------
let tEnd = 0, playing = false, lastFrame = 0, walker = null;
function replayTo(frac) {
  const res = shown()[0], sess = sessions[0], t = frac * tEnd, b = bands(res.target);
  const done = frac >= 1;
  views.forEach((v, i) => {
    if (i && !comparing()) return;
    const r = shown()[i];
    if (done) { syncLayers(); drawPoints(v, r, Infinity); }
    else { v.layers.grid.remove(); v.layers.classes.remove(); v.layers.points.addTo(v.map); drawPoints(v, r, t); }
  });
  if (walker) { walker.forEach(w => w.remove()); walker = null; }
  if (!done) {
    const pos = sess.positions.filter(p => p.x_m != null);
    const i = Math.max(0, pos.findIndex(p => p.t_ms > t) - 1), p0 = pos[i], p1 = pos[Math.min(i + 1, pos.length - 1)];
    const k = p1.t_ms > p0.t_ms ? Math.min(1, (t - p0.t_ms) / (p1.t_ms - p0.t_ms)) : 0;
    const at = ll(p0.x_m + k * (p1.x_m - p0.x_m), p0.y_m + k * (p1.y_m - p0.y_m));
    walker = (comparing() ? views : views.slice(0, 1)).map(v => L.marker(at, { icon: L.divIcon({ className: '', html: '<div class="walker"></div>', iconSize: [18, 18] }), interactive: false }).addTo(v.map));
    const last = rs => readings(sess, rs.target).filter(r => r.t <= t).pop();
    const l0 = last(res); setNeedle('needle', l0?.v ?? null, b, comparing() ? nameOf(res.target) : '');
    if (comparing()) { const l1 = last(shown()[1]); setNeedle('needle2', l1?.v ?? null, b, nameOf(shown()[1].target)); }
  } else { setNeedle('needle', null); setNeedle('needle2', null); }
  const s = Math.round(t / 1000);
  $('clock').textContent = `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')} / ${Math.floor(tEnd / 60000)}:${String(Math.round(tEnd / 1000) % 60).padStart(2, '0')}`;
}
function play(on) {
  playing = on; $('play').classList.toggle('on', on);
  $('play').setAttribute('aria-label', on ? 'Pause the replay' : 'Replay the walk');
  if (on) { if (+$('scrub').value >= 1000) $('scrub').value = 0; lastFrame = performance.now(); requestAnimationFrame(tick); }
}
function tick(now) {
  if (!playing) return;
  const v = Math.min(1000, +$('scrub').value + 1000 * (now - lastFrame) / REPLAY_MS);
  lastFrame = now; $('scrub').value = v; replayTo(v / 1000);
  if (v >= 1000) play(false); else requestAnimationFrame(tick);
}

// ---------- 3D terrain ----------
let threeD = false;
async function setThreeD(on) {
  threeD = on;
  $('v2d').setAttribute('aria-pressed', String(!on)); $('v3d').setAttribute('aria-pressed', String(on));
  document.body.classList.toggle('three', on);
  ['play', 'scrub'].forEach(id => $(id).disabled = on);
  if (on && !terrain) { const m = await import('./terrain.js'); terrain = m.createTerrain($('terrain')); }
  render();
}
function showTerrain(res) {
  const b = bands(res.target), g = res.cell_m;
  terrain.show({
    imageUrl: DATA + floorGeo.f.image, w: floorGeo.wM, h: floorGeo.hM,
    cells: res.cells.filter(c => c.value != null).map(c => ({ x: c.x, y: c.y, g, value: c.value, color: colorFor(c.value, b) })),
    zones: res.zones.map(z => z.polygon), heightOf: v => Math.max(0.03, pct(v, b) / 100), hoverCb: readSpot,
  });
}

// ---------- wiring ----------
function fillCompare() {
  const kind = kindOf(views[0].select.value);
  const others = results.filter(r => kindOf(r.target) === kind && r.target !== views[0].select.value);
  const keep = views[1].select.value;
  views[1].select.innerHTML = others.map(r => `<option value="${r.target}">${nameOf(r.target)}</option>`).join('');
  if (others.some(r => r.target === keep)) views[1].select.value = keep;
  $('compare').disabled = !others.length || threeD;
  if (!others.length) $('compare').checked = false;
  $('compareWrap').title = threeD ? 'Compare works on the plan view' : others.length ? '' : 'Nothing comparable here: Wi-Fi compares with Wi-Fi, operators with operators';
}

let wasComparing = false;
function render() {
  play(false); $('scrub').value = 1000;
  fillCompare();
  document.body.classList.toggle('comparing', comparing());
  const rs = shown();
  drawRibbon(bands(rs[0].target));
  if (threeD) showTerrain(rs[0]);
  else {
    views.forEach(v => v.map.invalidateSize());
    if (comparing() !== wasComparing) { wasComparing = comparing(); views.forEach(v => v.bounds && v.map.fitBounds(v.bounds, { padding: [20, 20], animate: false })); }
    rs.forEach((r, i) => renderView(views[i], r));
    syncLayers();
  }
  renderSide(); readSpot(null); replayTo(1);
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
    if (!sessions.length || !results.length) throw new Error('no walks or maps yet: run an analysis first');
    setFloor(sessions[0]);
    tEnd = Math.max(...sessions[0].positions.map(p => p.t_ms));
    const group = (kind, label) => { const rs = results.filter(r => kindOf(r.target) === kind);
      return rs.length ? `<optgroup label="${label}">${rs.map(r => `<option value="${r.target}">${nameOf(r.target)}</option>`).join('')}</optgroup>` : ''; };
    views[0].select.innerHTML = group('wifi', 'Wi-Fi networks') + group('cell', 'Mobile operators');
    views.forEach(v => drawFloor(v, sessions[0]));
    views.forEach(v => { v.map.on('mousemove', e => readSpot(fromLatLng(e))); v.map.on('mouseout', () => readSpot(null)); });
    link(views[0], views[1]); link(views[1], views[0]);
    $('status').textContent = `${sessions.length} walk${sessions.length > 1 ? 's' : ''}, ${results.length} maps`;
    render();
  } catch (e) { $('status').textContent = `Could not load data: ${e.message}`; console.error(e); }
}
['target', 'target2', 'compare'].forEach(id => $(id).onchange = render);
['showGrid', 'showClasses', 'showPoints'].forEach(id => $(id).onchange = syncLayers);
$('play').onclick = () => play(!playing);
$('scrub').oninput = () => { play(false); replayTo(+$('scrub').value / 1000); };
$('v2d').onclick = () => setThreeD(false);
$('v3d').onclick = () => setThreeD(true);
main();
