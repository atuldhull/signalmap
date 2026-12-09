// SignalMap core for the site: scale bands, floor geometry, heat raster, trust, insights.
// A port of web/app.js + web/quick.js as pure functions over a "walk": { profile, sessions, results, geo }.
// Thresholds come only from contracts/profiles_v1.json. Wi-Fi (RSSI) and mobile (RSRP) never share a scale.

export const COLORS = ['#2c7bb6', '#abd9e9', '#ffffbf', '#fdae61', '#d7191c'];   // colour-blind-safe RdYlBu
export const GREY = '#3a4366';
export const PROBLEM = { OUTAGE: 'No service', WEAK: 'Weak signal', POOR_QUALITY: 'Poor quality', PERF_SUSPECT: 'Slow or unreliable' };
export const kindOf = t => t.split(':')[0];
export const nameOf = t => (kindOf(t) === 'wifi' ? `Wi-Fi ${t.slice(5)}` : t.slice(5));
export const shortName = t => t.slice(5);

export async function getJson(url, opts) {
  const r = await fetch(url, opts);
  if (!r.ok) {
    let msg = `${r.status}`;
    try { const j = await r.json(); msg = j.detail || j.error || msg; } catch { /* not json */ }
    if (msg && typeof msg === 'object' && msg.message) {   // the server's {message, errors[]}: say the first few in words
      const errs = (msg.errors || []).slice(0, 3).map(e => String(e).replace(/^:\s*/, ''));
      msg = `${msg.message}${errs.length ? ` (${errs.join('; ')}${msg.errors.length > 3 ? `; and ${msg.errors.length - 3} more` : ''})` : ''}`;
    }
    throw new Error(typeof msg === 'string' ? msg : JSON.stringify(msg));
  }
  return r.json();
}

// ---------- scale ----------
export function bands(profile, target) {
  if (kindOf(target) === 'wifi') {
    const p = profile.wifi_rssi;
    return { kind: 'wifi', title: 'Wi-Fi signal strength (RSSI)', source: p.source, lo: p.unusable - 15, hi: p.excellent + 27, list: [
      { min: p.excellent, name: 'Excellent' }, { min: p.good, name: 'Good' }, { min: p.fair, name: 'Fair' },
      { min: p.unusable, name: 'Poor' }, { min: -Infinity, name: 'Unusable' }].map((b, i) => ({ ...b, color: COLORS[i] })) };
  }
  const p = profile.nr_ss_rsrp;   // same TRAI cut-offs as lte_rsrp
  return { kind: 'cell', title: 'Mobile signal strength (RSRP)', source: p.source, lo: p.fair - 20, hi: p.excellent + 25, list: [
    { min: p.excellent, name: 'Excellent' }, { min: p.good, name: 'Good' }, { min: p.fair, name: 'Fair' },
    { min: -Infinity, name: 'Limited or none' }].map((b, i) => ({ ...b, color: [COLORS[0], COLORS[1], COLORS[3], COLORS[4]][i] })) };
}
export const bandFor = (v, b) => b.list.find(x => v >= x.min);
export const colorFor = (v, b) => (v == null ? GREY : bandFor(v, b).color);
export const pct = (v, b) => Math.max(0, Math.min(100, (100 * (v - b.lo)) / (b.hi - b.lo)));
const hexRgb = h => [1, 3, 5].map(i => parseInt(h.slice(i, i + 2), 16));

// ---------- geometry: floor metres <-> plan pixels through the calibration affine ----------
export function floorGeo(sess) {
  const f = sess.floor, aff = f?.calibration?.affine;
  if (!Array.isArray(aff) || aff.length !== 6 || !aff.every(Number.isFinite)) throw new Error('the walk has no valid floor calibration');
  const [a, b, c, d, e, g] = aff, det = a * e - b * d;
  if (Math.abs(det) < 1e-12) throw new Error('the floor calibration cannot be inverted');
  const geo = {
    f, toPx: (x, y) => [(e * (x - c) - b * (y - g)) / det, (a * (y - g) - d * (x - c)) / det],
    toM: (px, py) => [a * px + b * py + c, d * px + e * py + g],
    axisAligned: b === 0 && d === 0 && a > 0 && e > 0,
  };
  const corners = [[0, 0], [f.w_px, 0], [f.w_px, f.h_px], [0, f.h_px]].map(([px, py]) => geo.toM(px, py));
  geo.wM = Math.max(...corners.map(p => p[0])); geo.hM = Math.max(...corners.map(p => p[1]));
  return geo;
}

/** Raw readings of a target, each placed at the nearest-in-time position (≤ 1 s away). */
export function readings(sess, target) {
  const [kind, name] = target.split(/:(.*)/);
  const rows = kind === 'wifi'
    ? sess.wifi.filter(s => s.src === 'connected' && s.ssid === name).map(s => [s.t_ms, s.rssi])
    : sess.cell.filter(s => s.serving && s.operator === name).map(s => [s.t_ms, s.ss_rsrp ?? s.rsrp]);
  const pos = sess.positions.filter(p => p.x_m != null);
  return rows.filter(([, v]) => v != null).map(([t, v]) => {
    let best = pos[0];
    for (const p of pos) if (Math.abs(p.t_ms - t) < Math.abs(best.t_ms - t)) best = p;
    return best && Math.abs(best.t_ms - t) <= 1000 ? { x: best.x_m, y: best.y_m, v, t } : null;
  }).filter(Boolean);
}

export function cellAt(res, x, y) {
  if (!res._idx) res._idx = new Map(res.cells.map(c => [`${c.x},${c.y}`, c]));
  const g = res.cell_m;
  return res._idx.get(`${Math.floor(x / g) * g},${Math.floor(y / g) * g}`) || null;
}

// ---------- value grid + bilinear blend between visited squares ----------
function reachedAt(pos, cx, cy) {
  let best = Infinity, bd = Infinity;
  for (const p of pos) { const d = Math.hypot(p.x_m - cx, p.y_m - cy); if (d <= 4) return p.t_ms; if (d < bd) { bd = d; best = p.t_ms; } }
  return best;
}
export function valueGrid(walk, res) {
  if (res._grid) return res._grid;
  const { geo } = walk, g = res.cell_m;
  const nx = Math.max(1, Math.ceil(geo.wM / g - 1e-9)), ny = Math.max(1, Math.ceil(geo.hM / g - 1e-9));
  const v = new Float32Array(nx * ny).fill(NaN), visited = new Uint8Array(nx * ny), t = new Float32Array(nx * ny).fill(Infinity);
  const pos = walk.sessions[0].positions.filter(p => [p.x_m, p.y_m, p.t_ms].every(Number.isFinite));
  res.cells.forEach(c => {
    if (!Number.isFinite(c.value)) return;   // too few spots for a verdict is still an estimate: drawn, faded by trust
    const i = Math.round(c.x / g), j = Math.round(c.y / g), k = j * nx + i;
    if (i < 0 || j < 0 || i >= nx || j >= ny) return;
    v[k] = c.value; visited[k] = 1; t[k] = reachedAt(pos, (i + 0.5) * g, (j + 0.5) * g);
  });
  return (res._grid = { g, nx, ny, v, visited, t });
}
export function interp(G, x, y, own) {
  const { g, nx, ny, v } = G, ci = Math.floor(x / g), cj = Math.floor(y / g);
  if (own && (ci < 0 || cj < 0 || ci >= nx || cj >= ny || !G.visited[cj * nx + ci])) return NaN;
  const u = x / g - 0.5, w = y / g - 0.5, i0 = Math.floor(u), j0 = Math.floor(w), fx = u - i0, fy = w - j0;
  let s = 0, n = 0;
  for (const [di, dj, k] of [[0, 0, (1 - fx) * (1 - fy)], [1, 0, fx * (1 - fy)], [0, 1, (1 - fx) * fy], [1, 1, fx * fy]]) {
    const i = i0 + di, j = j0 + dj;
    if (k > 0 && i >= 0 && j >= 0 && i < nx && j < ny && G.visited[j * nx + i]) { s += k * v[j * nx + i]; n += k; }
  }
  return n > 0 ? s / n : NaN;
}

// ---------- trust: solid where measured, fading where estimated (pitch deck slide 5) ----------
export const TRUST = { measuredM: 1.5, estimatedM: 5, step: 0.5, faint: 0.18 };
function trustGrid(walk, res) {
  if (res._trust) return res._trust;
  const pts = walk.sessions.flatMap(s => readings(s, res.target)), st = TRUST.step, { geo } = walk;
  const nx = Math.max(1, Math.ceil(geo.wM / st)), ny = Math.max(1, Math.ceil(geo.hM / st)), dist = new Float32Array(nx * ny).fill(Infinity);
  for (let j = 0; j < ny; j++) for (let i = 0; i < nx; i++) {
    const x = (i + 0.5) * st, y = (j + 0.5) * st;
    let m = Infinity;
    for (const p of pts) { const q = (p.x - x) ** 2 + (p.y - y) ** 2; if (q < m) m = q; }
    dist[j * nx + i] = Math.sqrt(m);
  }
  return (res._trust = { nx, ny, dist });
}
export function distToReading(walk, res, x, y) {
  const T = trustGrid(walk, res), i = Math.max(0, Math.min(T.nx - 1, Math.floor(x / TRUST.step))), j = Math.max(0, Math.min(T.ny - 1, Math.floor(y / TRUST.step)));
  return T.dist[j * T.nx + i];
}
export function trustAlpha(m) {
  if (m <= TRUST.measuredM) return 1;
  if (m >= TRUST.estimatedM) return TRUST.faint;
  return 1 - ((1 - TRUST.faint) * (m - TRUST.measuredM)) / (TRUST.estimatedM - TRUST.measuredM);
}
export function trustLabel(walk, res, c) {
  const g = res.cell_m, m = distToReading(walk, res, c.x + g / 2, c.y + g / 2);
  if (m <= TRUST.measuredM) return { kind: 'measured', text: 'Measured here' };
  return { kind: m <= TRUST.estimatedM ? 'estimated' : 'rough', text: `${m <= TRUST.estimatedM ? 'Estimated' : 'Rough estimate'}: nearest reading ${m.toFixed(1)} m away` };
}

// ---------- heat raster ----------
const RAMP_N = 256, MAX_RASTER_PX = 600000;
export function ramp(b, { cut = null, only = null } = {}) {
  const out = new Uint8ClampedArray(RAMP_N * 4), step = (b.hi - b.lo) / RAMP_N;
  for (let i = 0; i < RAMP_N; i++) {
    const v = b.lo + step * (i + 0.5), band = bandFor(v, b);
    let rgb = hexRgb(band.color), a = 200;
    if (only && band.name !== only) { rgb = rgb.map(x => Math.round(x * 0.25 + 40 * 0.75)); a = 120; }
    if (cut != null) a = v < cut ? 240 : 22;
    out.set([...rgb, a], i * 4);
  }
  return out;
}
/** The heatmap as a canvas in floor metres (origin top-left). until = only squares reached by then (replay). */
export function heatCanvas(walk, res, { until = Infinity, cut = null, only = null, contours = true } = {}) {
  const G = valueGrid(walk, res), b = bands(walk.profile, res.target), R = ramp(b, { cut, only });
  const wM = G.nx * G.g, hM = G.ny * G.g, k = Math.min(10, Math.sqrt(MAX_RASTER_PX / (wM * hM)));
  const W = Math.max(1, Math.round(wM * k)), H = Math.max(1, Math.round(hM * k));
  const cv = document.createElement('canvas'); cv.width = W; cv.height = H;
  const ctx = cv.getContext('2d'), img = ctx.createImageData(W, H), d = img.data, span = b.hi - b.lo;
  const bandOf = Int8Array.from({ length: RAMP_N }, (_, i) => b.list.indexOf(bandFor(b.lo + (span * (i + 0.5)) / RAMP_N, b)));
  const pxBand = new Int8Array(W * H).fill(-1);
  for (let py = 0; py < H; py++) for (let px = 0; px < W; px++) {
    const x = (px + 0.5) / k, y = (py + 0.5) / k;
    if (until < Infinity && !(G.t[Math.floor(y / G.g) * G.nx + Math.floor(x / G.g)] <= until)) continue;
    const val = interp(G, x, y, true);
    if (Number.isNaN(val)) continue;
    const qi = Math.max(0, Math.min(RAMP_N - 1, Math.floor(((val - b.lo) / span) * RAMP_N))), q = qi * 4, o = (py * W + px) * 4;
    d[o] = R[q]; d[o + 1] = R[q + 1]; d[o + 2] = R[q + 2]; d[o + 3] = R[q + 3] * trustAlpha(distToReading(walk, res, x, y));
    pxBand[py * W + px] = bandOf[qi];
  }
  if (contours) for (let i = 0; i < W * H; i++) {   // one pixel wherever the band changes: a threshold crossing
    const bb = pxBand[i];
    if (bb < 0) continue;
    const right = (i + 1) % W ? pxBand[i + 1] : -1, below = i + W < W * H ? pxBand[i + W] : -1;
    if ((right >= 0 && right !== bb) || (below >= 0 && below !== bb)) d.set([238, 233, 223, 150], i * 4);
  }
  ctx.putImageData(img, 0, 0);
  return { canvas: cv, wM, hM };
}

// ---------- summaries ----------
export function coverage(walk, res, cut = null) {
  const b = bands(walk.profile, res.target), area = res.cell_m ** 2, seen = res.cells.filter(c => c.value != null);
  const n = b.list.map(x => seen.filter(c => bandFor(c.value, b) === x).length);
  const good = seen.length ? Math.round((100 * (n[0] + n[1])) / seen.length) : 0;
  const problemM2 = res.cells.filter(c => PROBLEM[c.class]).length * area;
  const belowM2 = cut == null ? 0 : seen.filter(c => c.value < cut).length * area;
  const median = (() => { const v = seen.map(c => c.value).sort((a, z) => a - z); return v.length ? v[Math.floor(v.length / 2)] : null; })();
  return { b, area, surveyedM2: seen.length * area, good, problemM2, belowM2, split: b.list.map((x, i) => ({ ...x, n: n[i], frac: seen.length ? n[i] / seen.length : 0 })), median };
}

// Likely cause and the next step per zone class (pitch deck slides 4 and 6), separately for Wi-Fi and mobile.
const INSIGHT = {
  WEAK: { wifi: ['Likely coverage limitation', 'Move the router, or add a mesh node closer to this area, then walk the same spots again to confirm the fix.'],
          cell: ['Weak mobile coverage indoors', 'Walls and floors block the tower here. Compare the other SIM in this spot, use Wi-Fi calling, or take calls near a window.'] },
  OUTAGE: { wifi: ['No Wi-Fi here', 'This area is out of the router\'s reach: add an access point or a mesh node that covers it.'],
            cell: ['No mobile service here', 'Use Wi-Fi calling in this area, and share this map with the operator as evidence.'] },
  POOR_QUALITY: { wifi: ['Likely interference', 'The signal is strong but the channel is crowded: move the router to a quieter channel (1, 6 or 11) or to 5 GHz, then re-survey.'],
                  cell: ['Poor signal quality', 'The signal arrives but with interference: compare the other SIM here before calling it a coverage gap.'] },
  PERF_SUSPECT: { wifi: ['Signal fine, connection slow', 'Moving closer will not help: the Wi-Fi network itself is slow here (busy channel or an overloaded router). Check what else is using it.'],
                  cell: ['Signal fine, data slow', 'Likely congestion on the operator\'s side: test again at a quieter hour before calling it a coverage gap.'] },
};
export const insight = (z, target) => (INSIGHT[z.class] || {})[kindOf(target)] || [PROBLEM[z.class] || z.class, 'Walk this area again to collect more evidence.'];
export function evidence(profile, z) {
  const ev = profile.evidence, spots = z.n_spots ?? 0, runs = z.n_sessions ?? 0;
  return {
    steps: [
      { ok: spots > 0, text: `Observed at ${spots} spot${spots === 1 ? '' : 's'}` },
      { ok: spots >= ev.min_spots, text: `Spatially consistent: ${ev.min_spots}+ spots` },
      { ok: runs >= ev.outage_min_sessions, text: runs >= ev.outage_min_sessions ? `Repeated on ${runs} walks` : `Repeated: walk it again (${runs} of ${ev.outage_min_sessions})` },
    ],
    confidence: String(z.confidence || 'LOW').toUpperCase(),
  };
}
/** Stats for a zone from the map's own squares: median value and area. */
export function zoneStats(res, z) {
  const xs = z.polygon.map(p => p[0]), ys = z.polygon.map(p => p[1]);
  const [x0, x1, y0, y1] = [Math.min(...xs), Math.max(...xs), Math.min(...ys), Math.max(...ys)];
  const inside = res.cells.filter(c => c.value != null && c.x >= x0 && c.x < x1 && c.y >= y0 && c.y < y1);
  const v = inside.map(c => c.value).sort((a, b) => a - b);
  return { median: v.length ? Math.round(v[Math.floor(v.length / 2)]) : null, areaM2: inside.filter(c => PROBLEM[c.class]).length * res.cell_m ** 2, centre: [(x0 + x1) / 2, (y0 + y1) / 2] };
}

/** Which measure a mobile map is on: 5G SS-RSRP if most serving rows carry it, else LTE RSRP (same rule as the quick maps). */
export function cellMetric(walk, res) {
  if (res.metric) return res.metric;
  const name = res.target.slice(5), rows = walk.sessions.flatMap(x => x.cell).filter(c => c.serving && c.operator === name);
  return rows.filter(c => c.ss_rsrp != null).length > rows.length / 2 ? 'nr_ss_rsrp' : 'lte_rsrp';
}
export const METRIC_NAME = { nr_ss_rsrp: '5G SS-RSRP', lte_rsrp: 'LTE RSRP', wifi_rssi: 'Wi-Fi RSSI' };
/** The other operators in a mobile zone: their typical signal there, and a dB difference only when both use the same measure. */
export function otherSims(walk, res, z) {
  if (kindOf(res.target) !== 'cell') return [];
  const mine = zoneStats(res, z), m = cellMetric(walk, res), b = bands(walk.profile, res.target);
  return walk.results.filter(r => kindOf(r.target) === 'cell' && r.target !== res.target).map(r => {
    const o = zoneStats(r, z), om = cellMetric(walk, r);
    return { name: r.target.slice(5), median: o.median, band: o.median != null ? bandFor(o.median, b) : null, metric: om,
             delta: o.median != null && mine.median != null && om === m ? o.median - mine.median : null };
  });
}

// ---------- quick maps for a walk with no analysis yet (port of web/quick.js) ----------
// The same plain IDW as contracts/fixtures/make_fixtures.py. Only ever WEAK with LOW confidence, never OUTAGE.
export function quickResults(sessions, profile) {
  const { indoor_m: g, idw_R_indoor_m: R, idw_k: K, idw_p: P } = profile.grid;
  const s0 = sessions[0], floorId = s0.floor?.floor_id ?? null, targets = new Set();
  sessions.forEach(s => {
    s.wifi.forEach(w => { if (w.src === 'connected' && w.ssid) targets.add(`wifi:${w.ssid}`); });
    s.cell.forEach(c => { if (c.serving && c.operator) targets.add(`cell:${c.operator}`); });
  });
  const area = s0.floor?.accessible_area;
  const xy = Array.isArray(area) && area.length >= 3 ? area : sessions.flatMap(s => s.positions.filter(p => p.x_m != null).map(p => [p.x_m, p.y_m]));
  if (!xy.length) return [];
  const xs = xy.map(p => p[0]), ys = xy.map(p => p[1]);
  const x0 = Math.floor(Math.min(...xs) / g) * g, y0 = Math.floor(Math.min(...ys) / g) * g, x1 = Math.max(...xs), y1 = Math.max(...ys);
  return [...targets].sort().map(target => {
    const pts = sessions.flatMap((s, si) => readings(s, target).map(p => ({ ...p, si })));
    if (!pts.length) return null;
    const { limit, label } = weakLimit(sessions, target, profile), cells = [];
    for (let gx = x0; gx < x1; gx += g) for (let gy = y0; gy < y1; gy += g) {
      const cx = gx + g / 2, cy = gy + g / 2;
      const near = pts.map(p => ({ d: Math.hypot(p.x - cx, p.y - cy), v: p.v, si: p.si })).sort((a, b) => a.d - b.d).slice(0, K);
      if (!near.length || near[0].d > R) {
        cells.push({ x: gx, y: gy, value: null, sd: null, n_spots: 0, n_sessions: 0, class: 'INSUFFICIENT', severity: null, confidence: null, reason: `Not visited (no reading within ${R} m)` });
        continue;
      }
      const w = near.map(n => 1 / Math.max(n.d, 0.5) ** P), ws = w.reduce((a, b) => a + b, 0);
      const value = Math.round((near.reduce((a, n, i) => a + n.v * w[i], 0) / ws) * 10) / 10;
      const inR = near.filter(n => n.d <= R), weak = value < limit;
      cells.push({ x: gx, y: gy, value, sd: null, n_spots: inR.length, n_sessions: new Set(inR.map(n => n.si)).size,
        class: weak ? 'WEAK' : 'OK', severity: weak ? 'minor' : null, confidence: weak ? 'LOW' : null,
        reason: weak ? `Quick map: ${value} dBm, below ${limit} dBm (${label})` : `Quick map: ${value} dBm` });
    }
    return { run_id: `quick-${target.replace(':', '-')}`, floor_id: floorId, target, algorithm: 'idw-quick', cell_m: g,
      cells, zones: weakZones(cells, g, limit, label), validation: { scheme: null, rmse_db: null, ci95: null } };
  }).filter(Boolean);
}
function weakLimit(sessions, target, profile) {
  const name = target.slice(5);
  if (target.startsWith('wifi:')) return { limit: profile.wifi_rssi.unusable, label: 'Wi-Fi unusable' };
  const s = sessions.flatMap(x => x.cell).filter(c => c.serving && c.operator === name);
  const nr = s.filter(c => c.ss_rsrp != null).length > s.length / 2;
  const hidden = !nr && s.some(c => c.mode === 'NR_NSA' && c.nr_reported === false);
  return nr ? { limit: profile.nr_ss_rsrp.fair, label: 'TRAI Limited/No, 5G SS-RSRP' }
    : { limit: profile.lte_rsrp.fair, label: hidden ? 'TRAI Limited/No, LTE anchor; NR not reported by the phone' : 'TRAI Limited/No, LTE RSRP' };
}
function weakZones(cells, g, limit, label) {
  const key = c => `${c.x},${c.y}`, weak = new Map(cells.filter(c => c.class === 'WEAK').map(c => [key(c), c]));
  const seen = new Set(), zones = [];
  for (const c of weak.values()) {
    if (seen.has(key(c))) continue;
    const patch = [], stack = [c]; seen.add(key(c));
    while (stack.length) {
      const p = stack.pop(); patch.push(p);
      [[g, 0], [-g, 0], [0, g], [0, -g]].forEach(([dx, dy]) => {
        const k = `${p.x + dx},${p.y + dy}`;
        if (weak.has(k) && !seen.has(k)) { seen.add(k); stack.push(weak.get(k)); }
      });
    }
    const zx0 = Math.min(...patch.map(p => p.x)), zy0 = Math.min(...patch.map(p => p.y));
    const zx1 = Math.max(...patch.map(p => p.x)) + g, zy1 = Math.max(...patch.map(p => p.y)) + g;
    zones.push({ id: `Z${zones.length + 1}`, class: 'WEAK', polygon: [[zx0, zy0], [zx1, zy0], [zx1, zy1], [zx0, zy1]], n_spots: patch.length, period: null,
      reason: `${patch.length} squares below ${limit} dBm (${label}); quick map from one walk, low confidence` });
  }
  return zones;
}

// ---------- open a walk ----------
/** A folder shaped like contracts/fixtures/ (index.json + files): the fixtures, or one walk on the laptop server. */
export function folderSource(base, label, id) {
  return {
    id, label, base, url: name => base + encodeURI(String(name)),
    async load() {
      const index = await getJson(base + 'index.json');
      const list = k => (Array.isArray(index[k]) ? index[k] : []).filter(n => typeof n === 'string');
      return { sessions: await Promise.all(list('sessions').map(f => getJson(base + encodeURI(f)))),
               results: await Promise.all(list('results').map(f => getJson(base + encodeURI(f)))) };
    },
  };
}
export async function openWalk(src, profile) {
  const got = await src.load();
  const ss = (got.sessions || []).filter(x => x && typeof x === 'object');
  if (!ss.length) throw new Error('no walk found in it');
  const floorId = ss[0].floor?.floor_id;
  ss.forEach(x => ['positions', 'wifi', 'cell', 'anchors', 'probes'].forEach(k => { if (!Array.isArray(x[k])) x[k] = []; }));
  let rs = (got.results || []).filter(r => r && typeof r.target === 'string' && Array.isArray(r.cells) && Array.isArray(r.zones) && r.cell_m > 0
    && (!r.floor_id || !floorId || r.floor_id === floorId));   // never draw another floor's map on this plan
  const quick = !rs.length;
  if (quick) rs = quickResults(ss.filter(x => !floorId || x.floor?.floor_id === floorId), profile);
  if (!rs.length) throw new Error('this walk has no Wi-Fi or mobile readings with a position');
  rs.sort((a, b) => (kindOf(a.target) === kindOf(b.target) ? a.target.localeCompare(b.target) : kindOf(a.target) === 'wifi' ? -1 : 1));
  const geo = floorGeo(ss[0]);
  const pos = ss[0].positions.map(p => p.t_ms).filter(Number.isFinite);
  return { id: src.id, label: src.label, src, profile, sessions: ss, results: rs, quick, geo, tEnd: pos.length ? Math.max(0, ...pos) : 0,
           imageUrl: src.url(ss[0].floor.image) };
}

/** Position along the walk at time t (linear between fixes). */
export function walkerAt(sess, t) {
  const pos = sess.positions.filter(p => p.x_m != null);
  if (!pos.length) return null;
  let i = pos.findIndex(p => p.t_ms > t); i = i < 0 ? pos.length - 1 : Math.max(0, i - 1);
  const p0 = pos[i], p1 = pos[Math.min(i + 1, pos.length - 1)];
  const k = p1.t_ms > p0.t_ms ? Math.min(1, (t - p0.t_ms) / (p1.t_ms - p0.t_ms)) : 0;
  return [p0.x_m + k * (p1.x_m - p0.x_m), p0.y_m + k * (p1.y_m - p0.y_m)];
}
/** A number with a real minus sign, for display. */
export const minus = v => String(v).replace('-', '−');
/** End a backend reason with exactly one full stop. */
export const sentence = t => `${String(t ?? '').trim().replace(/[.\s]+$/, '')}.`;
export const mmss = ms => { const s = Math.round(ms / 1000); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; };
