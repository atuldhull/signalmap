// Quick maps in the browser for a walk that has no analysis yet: a stand-in until B's engine runs.
// The same plain IDW as contracts/fixtures/make_fixtures.py, with every number from profiles_v1.json.
// It only ever marks WEAK with LOW confidence, never OUTAGE: one walk is not enough evidence for a dead zone.
// Uses readings() from app.js (each sample placed at the nearest-in-time position).
function quickResults(sessions, profile) {
  const { indoor_m: g, idw_R_indoor_m: R, idw_k: K, idw_p: P } = profile.grid;
  const s0 = sessions[0], floorId = s0.floor?.floor_id ?? null;
  const targets = new Set();
  sessions.forEach(s => {
    s.wifi.forEach(w => { if (w.src === 'connected' && w.ssid) targets.add(`wifi:${w.ssid}`); });
    s.cell.forEach(c => { if (c.serving && c.operator) targets.add(`cell:${c.operator}`); });
  });
  // Grid over the walkable area, else over the walked positions.
  const area = s0.floor?.accessible_area;
  const xy = Array.isArray(area) && area.length >= 3 ? area : sessions.flatMap(s => s.positions.filter(p => p.x_m != null).map(p => [p.x_m, p.y_m]));
  if (!xy.length) return [];
  const xs = xy.map(p => p[0]), ys = xy.map(p => p[1]);
  const x0 = Math.floor(Math.min(...xs) / g) * g, y0 = Math.floor(Math.min(...ys) / g) * g;
  const x1 = Math.max(...xs), y1 = Math.max(...ys);

  return [...targets].sort().map(target => {
    const pts = sessions.flatMap((s, si) => readings(s, target).map(p => ({ ...p, si })));
    if (!pts.length) return null;
    const { limit, label } = weakLimit(sessions, target, profile);
    const cells = [];
    for (let gx = x0; gx < x1; gx += g) for (let gy = y0; gy < y1; gy += g) {
      const cx = gx + g / 2, cy = gy + g / 2;
      const near = pts.map(p => ({ d: Math.hypot(p.x - cx, p.y - cy), v: p.v, si: p.si })).sort((a, b) => a.d - b.d).slice(0, K);
      if (!near.length || near[0].d > R) {
        cells.push({ x: gx, y: gy, value: null, sd: null, n_spots: 0, n_sessions: 0, class: 'INSUFFICIENT',
          severity: null, confidence: null, reason: `Not visited (no reading within ${R} m)` });
        continue;
      }
      const w = near.map(n => 1 / Math.max(n.d, 0.5) ** P), ws = w.reduce((a, b) => a + b, 0);
      const value = Math.round(near.reduce((a, n, i) => a + n.v * w[i], 0) / ws * 10) / 10;
      const inR = near.filter(n => n.d <= R), weak = value < limit;
      cells.push({ x: gx, y: gy, value, sd: null, n_spots: inR.length, n_sessions: new Set(inR.map(n => n.si)).size,
        class: weak ? 'WEAK' : 'OK', severity: weak ? 'minor' : null, confidence: weak ? 'LOW' : null,
        reason: weak ? `Quick map: ${value} dBm, below ${limit} dBm (${label})` : `Quick map: ${value} dBm` });
    }
    return { run_id: `quick-${target.replace(':', '-')}`, floor_id: floorId, target, algorithm: 'idw-quick', cell_m: g,
      cells, zones: weakZones(cells, g, limit, label), validation: { scheme: null, rmse_db: null, ci95: null } };
  }).filter(Boolean);
}

// Wi-Fi: below "unusable". Mobile: below TRAI "fair", on NR if the phone reported NR, else on the LTE anchor.
function weakLimit(sessions, target, profile) {
  const name = target.slice(5);
  if (target.startsWith('wifi:')) return { limit: profile.wifi_rssi.unusable, label: 'Wi-Fi unusable' };
  const s = sessions.flatMap(x => x.cell).filter(c => c.serving && c.operator === name);
  const nr = s.filter(c => c.ss_rsrp != null).length > s.length / 2;
  const hidden = !nr && s.some(c => c.mode === 'NR_NSA' && c.nr_reported === false);
  return nr ? { limit: profile.nr_ss_rsrp.fair, label: 'TRAI Limited/No, 5G SS-RSRP' }
    : { limit: profile.lte_rsrp.fair, label: hidden ? 'TRAI Limited/No, LTE anchor; NR not reported by the phone' : 'TRAI Limited/No, LTE RSRP' };
}

// One zone per patch of touching WEAK squares, drawn as the patch's bounding box.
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
    zones.push({ id: `Z${zones.length + 1}`, class: 'WEAK', polygon: [[zx0, zy0], [zx1, zy0], [zx1, zy1], [zx0, zy1]],
      n_spots: patch.length, period: null,
      reason: `${patch.length} squares below ${limit} dBm (${label}); quick map from one walk, low confidence` });
  }
  return zones;
}
