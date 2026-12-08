// SignalMap dashboard. Data base URL: ?data=<url>, default = shared fixtures.
// Floor metres (contracts/README.md) map to plan-image pixels through the inverse calibration affine,
// so the plan overlay is exact even for rotated plans. Leaflet lat = -py, lng = px.
// Only same-origin data is accepted, so a shared link cannot pull a stranger's files into the page.
const DATA = (() => {
  const d = new URLSearchParams(location.search).get('data');
  try { if (d && new URL(d, location.href).origin === location.origin) return d.endsWith('/') ? d : d + '/'; } catch { /* fall through */ }
  return '../contracts/fixtures/';
})();
const PROFILE_URL = '../contracts/profiles_v1.json';
const COLORS = ['#2c7bb6', '#abd9e9', '#ffffbf', '#fdae61', '#d7191c'];   // colour-blind-safe RdYlBu
const GREY = '#b8bec6';
const PROBLEM = { OUTAGE: 'No service', WEAK: 'Weak signal', POOR_QUALITY: 'Poor quality', PERF_SUSPECT: 'Slow or unreliable' };
const REPLAY_MS = 14000;   // a whole walk replays in 14 s, whatever its real length
const $ = id => document.getElementById(id);

let profile, sessions = [], results = [], floorGeo = null, terrain = null;
let cut = null, cutKind = null, pinned = null;
let source = null;   // where the open walk came from: { label, url(name), load(), dispose?() }   // cut-off in dBm (null = off); pinned spot [x, y] in metres
const kindOf = t => t.split(':')[0];
const nameOf = t => kindOf(t) === 'wifi' ? `Wi-Fi ${t.slice(5)}` : t.slice(5);
const getJson = async url => { const r = await fetch(url); if (!r.ok) throw new Error(`${url} (${r.status})`); return r.json(); };

// A folder shaped like contracts/fixtures/ (index.json + files): the fixtures, or one walk on the laptop server.
function folderSource(base, label) {
  return {
    label, url: name => base + encodeURI(String(name)),
    async load() {
      const index = await getJson(base + 'index.json');
      const list = k => (Array.isArray(index[k]) ? index[k] : []).filter(n => typeof n === 'string');
      return { sessions: await Promise.all(list('sessions').map(f => getJson(base + encodeURI(f)))),
               results: await Promise.all(list('results').map(f => getJson(base + encodeURI(f)))) };
    },
  };
}

/** Open a walk from any source. On failure the walk already shown stays. */
async function loadFrom(src) {
  $('status').textContent = `Opening ${src.label}…`;
  try {
    const got = await src.load();
    const ss = (got.sessions || []).filter(x => x && typeof x === 'object');
    if (!ss.length) throw new Error('no walk found in it');
    const floorId = ss[0].floor?.floor_id;
    const rs = (got.results || []).filter(r => r && typeof r.target === 'string' && Array.isArray(r.cells) && Array.isArray(r.zones) && r.cell_m > 0
      && (!r.floor_id || !floorId || r.floor_id === floorId));   // never draw another floor's map on this plan
    if (!rs.length) throw new Error('this walk has no maps for its floor yet: run an analysis first');
    ss.forEach(x => ['positions', 'wifi', 'cell'].forEach(k => { if (!Array.isArray(x[k])) x[k] = []; }));
    setFloor(ss[0]);   // throws on a bad calibration, before anything is replaced
    play(false);
    if (source && source !== src) source.dispose?.();
    sessions = ss; results = rs; source = src;
    tEnd = Math.max(0, ...sessions[0].positions.map(p => p.t_ms).filter(Number.isFinite));
    const group = (kind, label) => { const g = results.filter(r => kindOf(r.target) === kind);
      return g.length ? `<optgroup label="${label}">${g.map(r => `<option value="${esc(r.target)}">${esc(nameOf(r.target))}</option>`).join('')}</optgroup>` : ''; };
    views[0].select.innerHTML = group('wifi', 'Wi-Fi networks') + group('cell', 'Mobile operators');
    views.forEach(v => drawFloor(v, sessions[0]));
    $('status').textContent = `${src.label}: ${sessions.length} walk${sessions.length > 1 ? 's' : ''}, ${results.length} map${results.length > 1 ? 's' : ''}`;
    render();
    return true;
  } catch (e) {
    $('status').textContent = `Could not open ${src.label}: ${e.message}`; console.error(e);
    return false;
  }
}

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
const heightOf = (v, b) => Math.max(0.03, pct(v, b) / 100);
const esc = s => String(s ?? '').replace(/[&<>"']/g, ch => `&#${ch.charCodeAt(0)};`);   // data text → safe HTML
const curBands = () => bands(shown()[0].target);

// ---------- cut-off: drag along the scale; squares below it stay lit, the rest fade ----------
function setCut(v) {
  const b = curBands();
  cut = v == null || !Number.isFinite(v) ? null : Math.round(Math.max(b.lo, Math.min(b.hi, v)));
  const n = $('cut');
  n.hidden = cut == null; $('cutClear').hidden = cut == null; $('cutHint').hidden = cut != null;
  if (cut != null) {
    n.style.left = pct(cut, b) + '%';
    n.querySelector('span').textContent = `Below ${cut}`;
    n.setAttribute('aria-valuenow', cut); n.setAttribute('aria-valuetext', `${cut} dBm`);
  }
  views.forEach(applyCut);
  if (threeD && terrain) terrain.setCut(cut == null ? null : heightOf(cut, b));
  renderSide();
}
function cutFromPointer(e) {
  const r = $('track').getBoundingClientRect(), b = curBands();
  const v = b.lo + (b.hi - b.lo) * Math.min(1, Math.max(0, (e.clientX - r.left) / r.width));
  const edge = b.list.slice(0, -1).map(x => x.min).find(m => Math.abs(m - v) < 1.5);   // snap to thresholds
  setCut(edge ?? v);
}
function applyCut(view) {
  (view.cells || []).forEach(({ c, poly }) => {
    if (c.value == null || c.class === 'INSUFFICIENT') return;
    poly.setStyle({ fillOpacity: cut == null ? 0.66 : c.value < cut ? 0.92 : 0.1 });
  });
}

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
  const f = sess.floor, aff = f?.calibration?.affine;
  if (!Array.isArray(aff) || aff.length !== 6 || !aff.every(Number.isFinite)) throw new Error('the walk has no valid floor calibration');
  const [a, b, c, d, e, g] = aff, det = a * e - b * d;
  if (Math.abs(det) < 1e-12) throw new Error('the floor calibration cannot be inverted');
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
  L.imageOverlay(source.url(f.image), bounds).addTo(view.layers.floor);
  (f.walls || []).forEach(w => L.polyline(w.map(([x, y]) => ll(x, y)), { color: '#4B5170', weight: 3, interactive: false }).addTo(view.layers.floor));
  L.polyline(sess.positions.filter(p => p.x_m != null).map(p => ll(p.x_m, p.y_m)),
    { color: '#1B1F3B', weight: 2, dashArray: '3 5', interactive: false }).addTo(view.layers.floor);
  view.bounds = bounds;
  view.map.fitBounds(bounds, { padding: [20, 20] });
}

function renderView(view, res) {
  const b = bands(res.target), g = res.cell_m, ly = view.layers;
  ly.grid.clearLayers(); ly.classes.clearLayers();
  view.cells = [];
  res.cells.forEach(c => {
    const shape = [ll(c.x, c.y), ll(c.x + g, c.y), ll(c.x + g, c.y + g), ll(c.x, c.y + g)];
    const none = c.class === 'INSUFFICIENT' || c.value == null;
    view.cells.push({ c, poly: L.polygon(shape, { stroke: false, interactive: false, fillColor: none ? GREY : colorFor(c.value, b), fillOpacity: none ? 1 : 0.66,
      className: none ? 'insufficient' : '' }).addTo(ly.grid) });
  });
  // 2 m analysis grid: faint lines over the floor, so the map's real resolution is visible
  for (let x = 0; x <= floorGeo.wM; x += g) L.polyline([ll(x, 0), ll(x, floorGeo.hM)], { color: '#1B1F3B', opacity: .07, weight: 1, interactive: false }).addTo(ly.grid);
  for (let y = 0; y <= floorGeo.hM; y += g) L.polyline([ll(0, y), ll(floorGeo.wM, y)], { color: '#1B1F3B', opacity: .07, weight: 1, interactive: false }).addTo(ly.grid);
  res.zones.forEach(z => L.polygon(z.polygon.map(([x, y]) => ll(x, y)), { color: '#1B1F3B', weight: 2.5, dashArray: '7 5', fill: false, interactive: false })
    .bindTooltip(esc(`${z.id} ${PROBLEM[z.class] || z.class}`), { permanent: true, direction: 'center', className: 'zone-label' }).addTo(ly.classes));
  drawPoints(view, res, Infinity);
  if (view.title) view.title.remove();
  view.title = L.control({ position: 'topright' });
  view.title.onAdd = () => Object.assign(L.DomUtil.create('div', 'sheet-name'), { textContent: nameOf(res.target) });
  view.title.addTo(view.map);
  applyCut(view);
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
  if (terrain) terrain.mark(null);
  if (!xy) { setNeedle('needle', null); setNeedle('needle2', null); $('spot').innerHTML = `<p class="hint">${threeD
    ? 'Point at a column to read it. Click to pin it and fly closer; double-click to go back.'
    : 'Point at the plan to read any 2 m square. Click to pin it.'} Press play to replay the walk.</p>`; return; }
  const cells = rs.map(r => cellAt(r, xy[0], xy[1]));
  if (cells.every(c => !c)) return readSpot(null);
  const g = rs[0].cell_m;
  cells.forEach((c, i) => { if (c && !threeD) views[i].focus = L.rectangle([ll(c.x, c.y + g), ll(c.x + g, c.y)], { color: '#1B1F3B', weight: pinned ? 3 : 2, fill: false, interactive: false }).addTo(views[i].layers.top); });
  if (threeD && terrain && cells[0]) terrain.mark([cells[0].x + g / 2, cells[0].y + g / 2]);
  $('spot').innerHTML = rs.map((r, i) => {
    const c = cells[i];
    const v = c?.value;
    const band = v != null ? bandFor(v, b) : null;
    return `<div class="reading"><span class="who">${esc(nameOf(r.target))}</span>
      <span class="big ${v == null ? 'none' : ''}">${v == null ? 'Not visited' : `${Math.round(v)}<small>dBm</small>`}</span>
      ${band ? `<span class="lvl"><i style="background:${band.color}"></i>${band.name}</span>` : '<span></span>'}
      <span class="why">${c ? (PROBLEM[c.class] ? `<b>${PROBLEM[c.class]}.</b> ` : '') + (c.n_spots ? `${esc(c.reason)}. Based on ${esc(c.n_spots)} reading spot${c.n_spots > 1 ? 's' : ''}.` : 'No reading within 6 m, so no verdict here.') : ''}</span></div>`;
  }).join('') + (rs.length === 2 && cells[0]?.value != null && cells[1]?.value != null ? deltaLine(rs, cells) : '')
    + (pinned ? `<p class="pinned">Pinned at ${pinned[0].toFixed(1)}, ${pinned[1].toFixed(1)} m. Click again or press Esc to let go.</p>` : '');
  setNeedle('needle', cells[0]?.value != null ? Math.round(cells[0].value) : null, b, rs.length === 2 ? nameOf(rs[0].target) : '');
  setNeedle('needle2', rs.length === 2 && cells[1]?.value != null ? Math.round(cells[1].value) : null, b, rs.length === 2 ? nameOf(rs[1].target) : '');
}
function deltaLine(rs, cells) {
  const d = Math.round(cells[0].value - cells[1].value);
  if (Math.abs(d) < 3) return `<div class="delta">About the same here.</div>`;
  const [win, lose] = d > 0 ? [rs[0], rs[1]] : [rs[1], rs[0]];
  return `<div class="delta">${esc(nameOf(win.target))} is ${Math.abs(d)} dB stronger than ${esc(nameOf(lose.target))} here.</div>`;
}
function pin(xy) { pinned = xy; readSpot(xy); }
function hover(xy) { if (!pinned) readSpot(xy); }
function clickAt(xy) {
  if (pinned) return pin(null);
  pin(xy);
  if (threeD && terrain) terrain.focus(xy);
}

// ---------- coverage + zones ----------
function coverageHtml(res) {
  const b = bands(res.target), area = res.cell_m ** 2, seen = res.cells.filter(c => c.value != null);
  const n = b.list.map(x => seen.filter(c => bandFor(c.value, b) === x).length);
  const good = seen.length ? Math.round(100 * (n[0] + n[1]) / seen.length) : 0;
  const problem = res.cells.filter(c => PROBLEM[c.class]).length * area;
  const below = cut == null ? 0 : seen.filter(c => c.value < cut).length;
  return `<div class="cov"><div class="cov-head"><span class="who">${esc(nameOf(res.target))}</span><b>${good}%</b></div>
    <p>of the ${seen.length * area} m² surveyed is good or better. ${problem ? `${problem} m² needs attention.` : 'No problem areas.'}</p>
    ${cut == null ? '' : `<p class="cutline"><b>${below * area} m²</b> (${seen.length ? Math.round(100 * below / seen.length) : 0}%) is below ${cut} dBm.</p>`}
    <div class="split">${b.list.map((x, i) => n[i] ? `<span style="width:${100 * n[i] / seen.length}%;background:${x.color}" title="${x.name}: ${Math.round(100 * n[i] / seen.length)}%"></span>` : '').join('')}</div></div>`;
}

function renderSide() {
  const rs = shown();
  $('summary').innerHTML = rs.map(coverageHtml).join('');
  $('zones').innerHTML = '';
  rs.forEach((r, i) => r.zones.forEach(z => {
    const li = document.createElement('li');
    li.innerHTML = `<span class="z-title">${esc(z.id)} ${esc(PROBLEM[z.class] || z.class)}</span>${rs.length === 2 ? `<span class="z-tag">${esc(nameOf(r.target))}</span>` : ''}
      <p>${esc(z.reason)}.</p><p>Evidence: ${esc(z.n_spots ?? '?')} spots. Severity ${esc(z.severity ?? 'not rated')}, confidence ${esc(String(z.confidence ?? 'not rated').toLowerCase())}.</p>`;
    li.tabIndex = 0;
    li.onclick = () => {
      if (!threeD) return views[i].map.fitBounds(z.polygon.map(([x, y]) => ll(x, y)), { maxZoom: 2, padding: [40, 40] });
      const n = z.polygon.length;
      terrain.focus([z.polygon.reduce((a, q) => a + q[0], 0) / n, z.polygon.reduce((a, q) => a + q[1], 0) / n]);
    };
    li.onkeydown = e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); li.onclick(); } };
    $('zones').appendChild(li);
  }));
  if (!$('zones').children.length) $('zones').innerHTML = '<li class="empty">No problem zones on this map.</li>';
}

// ---------- replay: re-run the walk with its real readings ----------
let tEnd = 0, playing = false, lastFrame = 0, walker = null;
function replayTo(frac) {
  const res = shown()[0], sess = sessions[0];
  if (!sess || !res) return;
  const t = frac * tEnd, b = bands(res.target), done = frac >= 1;
  if (!threeD) views.forEach((v, i) => {
    if (i && !comparing()) return;
    const r = shown()[i];
    if (done) { syncLayers(); drawPoints(v, r, Infinity); }
    else { v.layers.grid.remove(); v.layers.classes.remove(); v.layers.points.addTo(v.map); drawPoints(v, r, t); }
  });
  if (walker) { walker.forEach(w => w.remove()); walker = null; }
  const pos = sess.positions.filter(p => p.x_m != null);
  if (!done && pos.length) {
    let i = pos.findIndex(p => p.t_ms > t); i = i < 0 ? pos.length - 1 : Math.max(0, i - 1);
    const p0 = pos[i], p1 = pos[Math.min(i + 1, pos.length - 1)];
    const k = p1.t_ms > p0.t_ms ? Math.min(1, (t - p0.t_ms) / (p1.t_ms - p0.t_ms)) : 0;
    const xy = [p0.x_m + k * (p1.x_m - p0.x_m), p0.y_m + k * (p1.y_m - p0.y_m)], at = ll(...xy);
    if (threeD && terrain) terrain.setTime(t, xy);
    else walker = (comparing() ? views : views.slice(0, 1)).map(v => L.marker(at, { icon: L.divIcon({ className: '', html: '<div class="walker"></div>', iconSize: [18, 18] }), interactive: false }).addTo(v.map));
    const last = rs => readings(sess, rs.target).filter(r => r.t <= t).pop();
    const l0 = last(res); setNeedle('needle', l0?.v ?? null, b, comparing() ? nameOf(res.target) : '');
    if (comparing()) { const l1 = last(shown()[1]); setNeedle('needle2', l1?.v ?? null, b, nameOf(shown()[1].target)); }
  } else { setNeedle('needle', null); setNeedle('needle2', null); if (threeD && terrain) terrain.setTime(null); }
  const mmss = ms => { const s = Math.round(ms / 1000); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; };
  $('clock').textContent = `${mmss(t)} / ${mmss(tEnd)}`;
}
function play(on) {
  if (!results.length) on = false;
  playing = on; $('play').classList.toggle('on', on);
  if (on) pin(null);
  $('play').setAttribute('aria-label', on ? 'Pause the replay' : 'Replay the walk');
  if (on && tEnd <= 0) { playing = false; $('play').classList.remove('on'); return; }   // nothing to replay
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
  if (on && !terrain) {
    try { const m = await import('./terrain.js'); terrain = m.createTerrain($('terrain')); }
    catch (e) { $('status').textContent = '3D view needs WebGL, which this browser does not offer'; console.error(e); return setThreeD(false); }
  }
  render();
}
function showTerrain(res) {
  const b = bands(res.target), g = res.cell_m, pos = sessions[0].positions.filter(p => p.x_m != null);
  // When the walk first came within 4 m of a square (else its closest pass): replay raises it then
  const reached = (cx, cy) => {
    let best = Infinity, bd = Infinity;
    for (const p of pos) { const d = Math.hypot(p.x_m - cx, p.y_m - cy); if (d <= 4) return p.t_ms; if (d < bd) { bd = d; best = p.t_ms; } }
    return best;
  };
  terrain.show({
    imageUrl: source.url(floorGeo.f.image), w: floorGeo.wM, h: floorGeo.hM, walls: floorGeo.f.walls,
    cells: res.cells.filter(c => c.value != null).map(c => ({ x: c.x, y: c.y, g, value: c.value, color: colorFor(c.value, b), t: reached(c.x + g / 2, c.y + g / 2) })),
    zones: res.zones.map(z => z.polygon), heightOf: v => heightOf(v, b), hoverCb: hover, clickCb: clickAt,
  });
}

// ---------- wiring ----------
function fillCompare() {
  const kind = kindOf(views[0].select.value);
  const others = results.filter(r => kindOf(r.target) === kind && r.target !== views[0].select.value);
  const keep = views[1].select.value;
  views[1].select.innerHTML = others.map(r => `<option value="${esc(r.target)}">${esc(nameOf(r.target))}</option>`).join('');
  if (others.some(r => r.target === keep)) views[1].select.value = keep;
  $('compare').disabled = !others.length || threeD;
  if (!others.length) $('compare').checked = false;
  $('compareWrap').title = threeD ? 'Compare works on the plan view' : others.length ? '' : 'Nothing comparable here: Wi-Fi compares with Wi-Fi, operators with operators';
}

let wasComparing = false;
function render() {
  play(false); $('scrub').value = 1000; pinned = null;
  fillCompare();
  if (kindOf(views[0].select.value) !== cutKind) { cutKind = kindOf(views[0].select.value); cut = null; }   // dBm scales differ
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
  setCut(cut); readSpot(null); replayTo(1);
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
  try { profile = await getJson(PROFILE_URL); }
  catch (e) { $('status').textContent = `Could not load the signal thresholds: ${e.message}`; console.error(e); return; }
  views.forEach(v => { v.map.on('mousemove', e => results.length && hover(fromLatLng(e))); v.map.on('mouseout', () => results.length && hover(null));
    v.map.on('click', e => results.length && clickAt(fromLatLng(e))); });
  link(views[0], views[1]); link(views[1], views[0]);
  await loadFrom(folderSource(DATA, DATA === '../contracts/fixtures/' ? 'Demo walk' : 'Shared walk'));
}
['target', 'target2', 'compare'].forEach(id => $(id).onchange = render);
['showGrid', 'showClasses', 'showPoints'].forEach(id => $(id).onchange = syncLayers);
$('play').onclick = () => play(!playing);
$('scrub').oninput = () => { play(false); replayTo(+$('scrub').value / 1000); };
$('v2d').onclick = () => setThreeD(false);
$('v3d').onclick = () => setThreeD(true);
$('track').addEventListener('pointerdown', e => {
  if (!results.length) return;
  $('track').setPointerCapture(e.pointerId); cutFromPointer(e); $('cut').focus();
  $('track').onpointermove = cutFromPointer;
});
['pointerup', 'pointercancel'].forEach(ev => $('track').addEventListener(ev, () => { $('track').onpointermove = null; }));
$('cut').onkeydown = e => {
  const step = { ArrowLeft: -1, ArrowDown: -1, ArrowRight: 1, ArrowUp: 1 }[e.key];
  if (step) { e.preventDefault(); setCut(cut + step * (e.shiftKey ? 5 : 1)); }
  if (e.key === 'Delete' || e.key === 'Backspace') setCut(null);
};
$('cutClear').onclick = () => setCut(null);
document.addEventListener('keydown', e => { if (e.key === 'Escape') { if (pinned) pin(null); else if (cut != null) setCut(null); } });
main();
