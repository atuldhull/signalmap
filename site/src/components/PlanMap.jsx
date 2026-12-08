// The floor plan with its heatmap (Leaflet, plan pixels as coordinates: lat = -py, lng = px).
// The plan image is inverted so the walls read light on the dark page; the heat glows over it.
import { useEffect, useRef } from 'react';
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import { bands, colorFor, heatCanvas, PROBLEM, readings } from '../lib/signal.js';

export default function PlanMap({ walk, res, cut = null, only = null, until = Infinity, walker = null, pinned = null, focusCell = null,
  showPath = true, showPoints = true, showZones = true, interactive = true, fitZone = null, onHover, onPick, className = '' }) {
  const el = useRef(null), m = useRef(null);
  const cb = useRef({ onHover, onPick }); cb.current = { onHover, onPick };

  // map + floor (per walk)
  useEffect(() => {
    if (!walk) return;
    const { geo } = walk, f = geo.f;
    const map = L.map(el.current, { crs: L.CRS.Simple, minZoom: -4, maxZoom: 4, zoomSnap: 0.25, attributionControl: false,
      zoomControl: interactive, dragging: interactive, scrollWheelZoom: interactive, doubleClickZoom: interactive, boxZoom: false, keyboard: interactive, touchZoom: interactive });
    const ll = (x, y) => { const [px, py] = geo.toPx(x, y); return L.latLng(-py, px); };
    const bounds = L.latLngBounds(L.latLng(-f.h_px, 0), L.latLng(0, f.w_px));
    const floor = L.layerGroup().addTo(map);
    L.imageOverlay(walk.imageUrl, bounds, { className: 'plan-img' }).addTo(floor);
    (f.walls || []).forEach(w => L.polyline(w.map(([x, y]) => ll(x, y)), { color: '#eee9df', opacity: 0.55, weight: 2.5, interactive: false }).addTo(floor));
    const path = L.polyline(walk.sessions[0].positions.filter(p => p.x_m != null).map(p => ll(p.x_m, p.y_m)),
      { color: '#62e3b5', opacity: 0.55, weight: 1.6, dashArray: '2 6', interactive: false });
    const heat = L.layerGroup().addTo(map), zones = L.layerGroup().addTo(map), pts = L.layerGroup().addTo(map), top = L.layerGroup().addTo(map);
    const fit = () => { map.invalidateSize(); map.fitBounds(bounds, { padding: [16, 16] }); };
    fit();
    let touched = false;   // once the user pans or zooms, a resize keeps their view
    el.current.addEventListener('pointerdown', () => { touched = true; }, { once: true });
    el.current.addEventListener('wheel', () => { touched = true; }, { once: true, passive: true });
    const ro = new ResizeObserver(() => { map.invalidateSize(); if (m.current?.refit) m.current.refit(); else if (!touched) fit(); });
    ro.observe(el.current);
    const toM = e => geo.toM(e.latlng.lng, -e.latlng.lat);
    const inside = ([x, y]) => x >= 0 && y >= 0 && x <= geo.wM && y <= geo.hM;
    map.on('mousemove', e => { const xy = toM(e); cb.current.onHover?.(inside(xy) ? xy : null); });
    map.on('mouseout', () => cb.current.onHover?.(null));
    map.on('click', e => { const xy = toM(e); if (inside(xy)) cb.current.onPick?.(xy); });
    m.current = { map, ll, path, heat, zones, pts, top, fit, bounds };
    return () => { ro.disconnect(); map.remove(); m.current = null; };
  }, [walk, interactive]);

  useEffect(() => { const s = m.current; if (!s) return; if (showPath) s.path.addTo(s.map); else s.path.remove(); }, [walk, showPath]);

  // heat raster (+ a blurred copy under it for the glow)
  useEffect(() => {
    const s = m.current; if (!s || !res) return;
    s.heat.clearLayers();
    if (!walk.geo.axisAligned) {   // rotated plan: draw squares
      const b = bands(walk.profile, res.target), g = res.cell_m;
      res.cells.forEach(c => { if (c.value == null) return;
        L.polygon([s.ll(c.x, c.y), s.ll(c.x + g, c.y), s.ll(c.x + g, c.y + g), s.ll(c.x, c.y + g)], { stroke: false, fillColor: colorFor(c.value, b), fillOpacity: 0.7, interactive: false }).addTo(s.heat); });
      return;
    }
    const h = heatCanvas(walk, res, { until, cut, only }), url = h.canvas.toDataURL();
    const bb = L.latLngBounds(s.ll(0, 0), s.ll(h.wM, h.hM));
    L.imageOverlay(url, bb, { className: 'heat-glow', interactive: false }).addTo(s.heat);
    L.imageOverlay(url, bb, { className: 'heat-img', interactive: false }).addTo(s.heat);
  }, [walk, res, until, cut, only]);

  // zones
  useEffect(() => {
    const s = m.current; if (!s || !res) return;
    s.zones.clearLayers();
    if (!showZones || until < Infinity) return;
    res.zones.forEach(z => L.polygon(z.polygon.map(([x, y]) => s.ll(x, y)), { color: '#eee9df', weight: 1.6, dashArray: '6 5', fill: false, interactive: false })
      .bindTooltip(`${z.id} ${PROBLEM[z.class] || z.class}`, { permanent: true, direction: 'center', className: 'zone-tag' }).addTo(s.zones));
  }, [walk, res, showZones, until]);

  // reading dots (only those taken by `until` during a replay)
  useEffect(() => {
    const s = m.current; if (!s || !res) return;
    s.pts.clearLayers();
    if (!showPoints) return;
    const b = bands(walk.profile, res.target);
    walk.sessions.forEach(ss => readings(ss, res.target).filter(p => p.t <= until).forEach(p => L.circleMarker(s.ll(p.x, p.y),
      { radius: 3.6, color: '#0d1220', weight: 1, fillColor: colorFor(p.v, b), fillOpacity: 1, interactive: false }).addTo(s.pts)));
  }, [walk, res, showPoints, until]);

  // walker, focus square, pin
  useEffect(() => {
    const s = m.current; if (!s) return;
    s.top.clearLayers();
    if (walker) L.marker(s.ll(...walker), { icon: L.divIcon({ className: '', html: '<div class="walker"></div>', iconSize: [18, 18] }), interactive: false }).addTo(s.top);
    if (focusCell && res) { const g = res.cell_m;
      L.rectangle([s.ll(focusCell.x, focusCell.y + g), s.ll(focusCell.x + g, focusCell.y)], { color: '#62e3b5', weight: pinned ? 2.5 : 1.5, fill: false, interactive: false }).addTo(s.top); }
  }, [walker, focusCell, pinned, res]);

  useEffect(() => {
    const s = m.current; if (!s) return;
    if (!fitZone) return;
    const zb = L.latLngBounds(fitZone.map(([x, y]) => s.ll(x, y)));
    if (interactive) s.map.flyToBounds(zb, { maxZoom: 1.5, padding: [60, 60], duration: 0.6 });
    else { s.refit = () => s.map.fitBounds(zb.pad(0.6), { animate: false }); s.refit(); }   // a still card: keep the zone framed on resize
  }, [fitZone, walk, interactive]);

  return <div ref={el} className={`planmap ${className}`} role="img" aria-label={res ? `Signal map of ${res.target.slice(5)} over the floor plan` : 'Floor plan'} />;
}

