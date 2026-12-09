// 3D: the open walk's map raised into a model (web/terrain.js, shared with the old dashboard),
// or the example two-floor house you can walk through (web/house.html).
import { useEffect, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { createTerrain } from '../../../web/terrain.js';
import { Scale, TargetPicker } from '../components/ui.jsx';
import { bandFor, bands, cellAt, heatCanvas, interp, nameOf, pct, PROBLEM, ramp, valueGrid } from '../lib/signal.js';
import { useResult, useStore } from '../lib/store.jsx';

function WalkModel() {
  const { walk, setTarget } = useStore();
  const res = useResult();
  const el = useRef(null), T = useRef(null);
  const [shape, setShape] = useState('house'), [hover, setHover] = useState(null), [err, setErr] = useState(null);
  useEffect(() => {
    try { T.current = createTerrain(el.current); } catch (e) { setErr('This browser does not offer WebGL, which the 3D view needs.'); console.error(e); }
    const ro = new ResizeObserver(() => T.current?.resize());
    ro.observe(el.current);
    return () => { ro.disconnect(); el.current?.replaceChildren(); T.current = null; };
  }, []);
  useEffect(() => {
    const t = T.current; if (!t) return;
    const b = bands(walk.profile, res.target), G = valueGrid(walk, res), h = heatCanvas(walk, res);
    t.show({ imageUrl: walk.imageUrl, w: walk.geo.wM, h: walk.geo.hM, walls: walk.geo.f.walls, outline: walk.geo.f.accessible_area,
      zones: res.zones.map(z => ({ poly: z.polygon, label: `${z.id} ${PROBLEM[z.class] || z.class}` })),
      grid: { g: G.g, nx: G.nx, ny: G.ny, visited: G.visited, t: G.t },
      sample: (x, y) => { const v = interp(G, x, y, false); return Number.isNaN(v) ? NaN : pct(v, b) / 100; },
      heat: h.canvas, heatSize: [h.wM, h.hM], ramp: ramp(b),
      hoverCb: xy => { setHover(xy); t.mark(xy ? (() => { const c = cellAt(res, xy[0], xy[1]); return c ? [c.x + res.cell_m / 2, c.y + res.cell_m / 2] : null; })() : null); },
      clickCb: xy => xy && t.focus(xy) });
    t.setMode(shape);
  }, [walk, res]);   // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { T.current?.setMode(shape); }, [shape]);
  const c = hover ? cellAt(res, hover[0], hover[1]) : null, b = bands(walk.profile, res.target);
  return (
    <div className="three-wrap">
      <div className="three-bar">
        <TargetPicker results={walk.results} value={res.target} onChange={setTarget} />
        <div className="seg-btns" role="radiogroup" aria-label="3D look">
          {[['house', 'Rooms'], ['terrain', 'Terrain'], ['blocks', 'Blocks']].map(([k, n]) => <button key={k} role="radio" aria-checked={shape === k} className={shape === k ? 'on' : ''} onClick={() => setShape(k)}>{n}</button>)}
        </div>
        <button className="btn ghost" onClick={() => T.current?.resetView()}>Reset view</button>
      </div>
      {err ? <div className="banner bad">{err}</div> : <div className="three" ref={el} />}
      <div className="three-read">
        <Scale target={res.target} compact needle={[{ v: c?.value ?? null }]} />
        <p>{c?.value != null ? <><b className="num">{Math.round(c.value)} dBm</b> {bandFor(c.value, b).name} on {nameOf(res.target)}. Click to fly closer.</> : 'Point at the floor to read a square. Drag to turn, scroll to zoom. Height and colour both show signal strength.'}</p>
      </div>
    </div>
  );
}

export default function ThreeD() {
  const [params] = useSearchParams();
  const [mode, setMode] = useState(params.get('view') === 'house' ? 'house' : 'walk');   // #/3d?view=house opens the example house
  return (
    <div className="page threed">
      <header className="page-head row">
        <div><h1>3D</h1><p className="lede">Strong signal stands tall, weak signal sinks. Turn the model to see where the floor drops away.</p></div>
        <div className="seg-btns lg" role="radiogroup" aria-label="Model">
          <button role="radio" aria-checked={mode === 'walk'} className={mode === 'walk' ? 'on' : ''} onClick={() => setMode('walk')}>This walk</button>
          <button role="radio" aria-checked={mode === 'house'} className={mode === 'house' ? 'on' : ''} onClick={() => setMode('house')}>Example house</button>
        </div>
      </header>
      {mode === 'walk' ? <WalkModel /> : (
        <iframe className="house" src="/web/house.html" title="Example two-floor house: walk through it and watch the map build" />
      )}
    </div>
  );
}
