// Map: the heatmap workspace. Point to read a 2 m square, click to pin, drag the scale for a cut-off,
// replay the walk, or compare two networks of the same kind side by side (Jio vs Airtel).
import { useEffect, useMemo, useState } from 'react';
import PlanMap from '../components/PlanMap.jsx';
import { Evidence, ReplayBar, Scale, TargetPicker, useReplay } from '../components/ui.jsx';
import { bandFor, bands, cellAt, minus, coverage, insight, kindOf, nameOf, PROBLEM, readings, trustLabel, valueGrid, walkerAt, sentence } from '../lib/signal.js';
import { useResult, useStore } from '../lib/store.jsx';

function Reading({ walk, res, c }) {
  const b = bands(walk.profile, res.target), v = c?.value, band = v != null ? bandFor(v, b) : null, tr = c && v != null ? trustLabel(walk, res, c) : null;
  return (
    <div className="reading">
      <span className="who">{nameOf(res.target)}</span>
      <span className={`big num ${v == null ? 'none' : ''}`}>{v == null ? 'Not visited' : <>{minus(Math.round(v))}<small>dBm</small></>}</span>
      {band && <span className="lvl"><i style={{ background: band.color }} />{band.name}</span>}
      {tr && <span className={`trust ${tr.kind}`}>{tr.text}</span>}
      <p className="why">{c ? (PROBLEM[c.class] ? <b>{PROBLEM[c.class]}. </b> : null) : null}
        {c ? (c.n_spots ? `${sentence(c.reason)} Based on ${c.n_spots} reading spot${c.n_spots > 1 ? 's' : ''}.` : 'No reading within 6 m, so no verdict here.') : ''}</p>
    </div>
  );
}

export default function MapPage() {
  const { walk, setTarget } = useStore();
  const res = useResult();
  const [cut, setCut] = useState(null), [only, setOnly] = useState(null);
  const [hover, setHover] = useState(null), [pin, setPin] = useState(null), [fitZone, setFitZone] = useState(null);
  const others = walk.results.filter(r => kindOf(r.target) === kindOf(res.target) && r.target !== res.target);
  const [cmpT, setCmpT] = useState(null), [cmpOn, setComparing] = useState(false);
  const comparing = cmpOn && others.length > 0;
  const res2 = comparing ? (others.find(r => r.target === cmpT) || others[0]) : null;
  useEffect(() => { setCut(null); setOnly(null); }, [kindOf(res.target)]);   // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { const k = e => { if (e.key === 'Escape') setPin(null); }; addEventListener('keydown', k); return () => removeEventListener('keydown', k); }, []);

  const r = useReplay(walk.tEnd);
  const s0 = walk.sessions[0];
  const quant = rr => { if (r.t == null || !rr) return Infinity; const G = valueGrid(walk, rr); let m = -1; for (const x of G.t) if (x <= r.t && x > m) m = x; return m; };
  const until1 = quant(res), until2 = quant(res2);
  const walker = r.t == null ? null : walkerAt(s0, r.t);
  const xy = pin || hover;
  const shown = [res, res2].filter(Boolean);
  const cells = xy ? shown.map(rr => cellAt(rr, xy[0], xy[1])) : [];
  const lastAt = rr => (r.t == null ? null : readings(s0, rr.target).filter(p => p.t <= r.t).pop()?.v ?? null);
  const needle = r.t != null ? shown.map(rr => ({ v: lastAt(rr), label: res2 ? rr.target.slice(5) : '' }))
    : cells.map((c, i) => ({ v: c?.value ?? null, label: res2 ? shown[i].target.slice(5) : '' }));
  const covs = useMemo(() => shown.map(rr => coverage(walk, rr, cut)), [walk, res, res2, cut]);   // eslint-disable-line react-hooks/exhaustive-deps
  const delta = res2 && cells[0]?.value != null && cells[1]?.value != null ? Math.round(cells[0].value - cells[1].value) : null;
  const pick = p => { if (pin) setPin(null); else { setPin(p); r.setFrac(1); } };

  return (
    <div className="mappage">
      <div className="map-col">
        <div className="map-toolbar">
          <TargetPicker results={walk.results} value={res.target} onChange={t => { setTarget(t); setPin(null); }} />
          <label className={`toggle ${others.length ? '' : 'disabled'}`} title={others.length ? '' : `Only one ${kindOf(res.target) === 'wifi' ? 'Wi-Fi network' : 'operator'} in this walk`}>
            <input type="checkbox" checked={comparing} disabled={!others.length} onChange={e => setComparing(e.target.checked)} />
            <span>Compare with</span>
            {others.length > 1 ? (
              <select value={res2?.target || cmpT || others[0].target} onChange={e => { setCmpT(e.target.value); setComparing(true); }}>
                {others.map(o => <option key={o.target} value={o.target}>{o.target.slice(5)}</option>)}
              </select>
            ) : <b>{others[0] ? others[0].target.slice(5) : 'another network'}</b>}
          </label>
        </div>
        <div className={`maps ${res2 ? 'two' : ''}`}>
          {shown.map((rr, i) => (
            <div className="map-frame" key={i}>
              <span className="sheet">{nameOf(rr.target)}</span>
              <PlanMap walk={walk} res={rr} cut={cut} only={only} until={i ? until2 : until1} walker={walker} pinned={pin}
                focusCell={cells[i] || null} showZones fitZone={fitZone} onHover={setHover} onPick={pick} />
            </div>
          ))}
        </div>
        <ReplayBar r={r} tEnd={walk.tEnd} />
      </div>

      <aside className="side">
        <Scale target={res.target} cut={cut} onCut={setCut} needle={needle} onBand={setOnly} />
        <section className="inspector" aria-live="polite">
          {xy && cells.some(Boolean) ? (
            <>
              {shown.map((rr, i) => <Reading key={rr.target} walk={walk} res={rr} c={cells[i]} />)}
              {delta != null && <p className="delta">{Math.abs(delta) < 3 ? 'About the same here.' : `${(delta > 0 ? res : res2).target.slice(5)} is ${Math.abs(delta)} dB stronger here.`}</p>}
              {pin && <p className="muted small">Pinned at {pin[0].toFixed(1)}, {pin[1].toFixed(1)} m. Click the map or press Esc to let go.</p>}
            </>
          ) : <p className="hint">Point at the plan to read any 2 m square. Click to pin it. Solid colour was measured; fading colour is an estimate from nearby readings.</p>}
        </section>
        <section className="cov">
          {covs.map((c, i) => (
            <div key={shown[i].target} className="cov-row">
              <div className="cov-head"><span>{nameOf(shown[i].target)}</span><b className="num">{c.good}%</b></div>
              <p>of the {c.surveyedM2} m² surveyed is good or better. {c.problemM2 ? `${c.problemM2} m² needs attention.` : 'No problem areas.'}</p>
              {cut != null && <p className="cutline"><b className="num">{c.belowM2} m²</b> is below {cut} dBm.</p>}
              <div className="split">{c.split.map(x => x.n ? <i key={x.name} style={{ width: `${x.frac * 100}%`, background: x.color }} title={`${x.name}: ${Math.round(x.frac * 100)}%`} /> : null)}</div>
            </div>
          ))}
        </section>
        <section className="zones">
          <h3>Problem zones</h3>
          {shown.every(rr => !rr.zones.length) ? <p className="muted">No problem zones on this map.</p> : (
            <ul>
              {shown.flatMap(rr => rr.zones.map(z => {
                const [cause, next] = insight(z, rr.target);
                return (
                  <li key={rr.target + z.id}>
                    <button className="zone-btn" onClick={() => setFitZone(z.polygon.slice())}>
                      <span className="z">{z.id}</span><span className="z-title">{cause}</span>{res2 && <span className="tag">{rr.target.slice(5)}</span>}
                    </button>
                    <p className="small">{sentence(z.reason)}</p>
                    <Evidence z={z} />
                    <p className="next"><b>Next:</b> {next}</p>
                  </li>
                );
              }))}
            </ul>
          )}
        </section>
      </aside>
    </div>
  );
}
