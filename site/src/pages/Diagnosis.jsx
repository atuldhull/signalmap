// Diagnosis: one card per problem zone (likely cause, evidence, next step), then before/after:
// two analysed runs of the same network on the same floor, compared square by square on the server (POST /compare).
import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import PlanMap from '../components/PlanMap.jsx';
import { Empty, Evidence } from '../components/ui.jsx';
import { getJson, insight, METRIC_NAME, minus, nameOf, otherSims, PROBLEM, zoneStats, sentence } from '../lib/signal.js';
import { useStore } from '../lib/store.jsx';

const STATUS = { improved: ['Better', '#62e3b5'], deteriorated: ['Worse', '#d7191c'], unchanged: ['No real change', '#5b6488'], not_comparable: ['Not comparable', 'transparent'] };

function BeforeAfter() {
  const { online } = useStore();
  const [runs, setRuns] = useState(null), [a, setA] = useState(''), [b, setB] = useState(''), [out, setOut] = useState(null), [err, setErr] = useState(null);
  useEffect(() => { if (online) getJson('/runs').then(setRuns).catch(e => setErr(e.message)); }, [online]);
  const ra = runs?.find(r => r.run_id === a);
  const okB = r => ra && r.run_id !== a && r.target === ra.target && r.metric === ra.metric && r.floor_id === ra.floor_id;
  const compare = async () => {
    setErr(null); setOut(null);
    try { setOut(await getJson('/compare', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ run_a: a, run_b: b }) })); }
    catch (e) { setErr(e.message); }
  };
  const label = r => {   // run ids are run-YYYYMMDD-HHMMSS-xxxxxx in UTC
    const m = /^run-(\d{4})(\d\d)(\d\d)-(\d\d)(\d\d)(\d\d)/.exec(r.run_id);
    const when = m ? new Date(Date.UTC(+m[1], m[2] - 1, +m[3], +m[4], +m[5], +m[6])).toLocaleString([], { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', second: '2-digit' }) : r.run_id;
    return `${nameOf(r.target)}, analysed ${when}`;
  };
  if (online === false) return <Empty title="Before and after needs the laptop server">Start the server, analyse a walk before and after a change, and compare them here.</Empty>;
  const xs = out?.cells || [], g = out?.cell_m || 2;
  const W = xs.length ? Math.max(...xs.map(c => c.x)) + g : 0, H = xs.length ? Math.max(...xs.map(c => c.y)) + g : 0;
  const m2 = k => (out?.summary[k] || 0) * g * g;
  const meanDelta = (() => { const d = xs.filter(c => c.delta != null && c.status !== 'not_comparable').map(c => c.delta); return d.length ? (d.reduce((s, x) => s + x, 0) / d.length) : null; })();
  return (
    <section className="beforeafter">
      <h2>Before and after</h2>
      <p className="muted">Pick the walk before a change (router moved, mesh node added) and the walk after it. Only the same network, measure and floor can be compared. A square counts as better or worse only when the change is larger than its measurement noise.</p>
      <div className="ba-form">
        <label>Before<select value={a} onChange={e => { setA(e.target.value); setB(''); setOut(null); }}>
          <option value="">Choose a run</option>{(runs || []).map(r => <option key={r.run_id} value={r.run_id}>{label(r)}</option>)}</select></label>
        <label>After<select value={b} disabled={!ra} onChange={e => { setB(e.target.value); setOut(null); }}>
          <option value="">{ra ? 'Choose a run' : 'Choose “before” first'}</option>{(runs || []).filter(okB).map(r => <option key={r.run_id} value={r.run_id}>{label(r)}</option>)}</select></label>
        <button className="btn primary" disabled={!a || !b} onClick={compare}>Compare</button>
      </div>
      {ra && runs && !runs.some(okB) && <p className="muted small">No other run of {ra.target.slice(5)} on this floor yet. Walk the same floor again after the change and analyse it.</p>}
      {err && <div className="banner bad">{err}</div>}
      {out && !(xs.some(c => c.status !== 'not_comparable')) && <p className="muted">These two runs share no walked squares, so nothing can be compared. Walk the same route after the change.</p>}
      {out && xs.some(c => c.status !== 'not_comparable') && (
        <div className="ba-result">
          <dl className="facts">
            <div><dt>Better</dt><dd className="num" style={{ color: STATUS.improved[1] }}>{m2('improved')} m²</dd></div>
            <div><dt>Worse</dt><dd className="num" style={{ color: STATUS.deteriorated[1] }}>{m2('deteriorated')} m²</dd></div>
            <div><dt>No real change</dt><dd className="num">{m2('unchanged')} m²</dd></div>
            <div><dt>Average change</dt><dd className="num">{meanDelta == null ? 'n/a' : `${meanDelta > 0 ? '+' : ''}${meanDelta.toFixed(1)} dB`}</dd></div>
          </dl>
          <svg className="ba-grid" viewBox={`0 0 ${W} ${H}`} role="img" aria-label="Change per 2 m square">
            {xs.map(c => c.status !== 'not_comparable' && (
              <rect key={`${c.x},${c.y}`} x={c.x + 0.08} y={c.y + 0.08} width={g - 0.16} height={g - 0.16} rx="0.3" fill={STATUS[c.status][1]} opacity={c.status === 'unchanged' ? 0.5 : 0.9}>
                <title>{`${STATUS[c.status][0]}: ${c.a} → ${c.b} dBm`}</title></rect>
            ))}
          </svg>
          <p className="legend-row">{['improved', 'deteriorated', 'unchanged'].map(k => <span key={k}><i style={{ background: STATUS[k][1] }} />{STATUS[k][0]}</span>)}</p>
        </div>
      )}
    </section>
  );
}

export default function Diagnosis() {
  const { walk } = useStore();
  const list = useMemo(() => walk.results.flatMap(r => r.zones.map(z => ({ r, z, s: zoneStats(r, z), why: insight(z, r.target) })))
    .sort((x, y) => (y.z.class === 'OUTAGE') - (x.z.class === 'OUTAGE') || y.s.areaM2 - x.s.areaM2), [walk]);
  return (
    <div className="page diagnosis">
      <header className="page-head">
        <h1>Diagnosis</h1>
        <p className="lede">Each problem zone with its likely cause, how strong the evidence is, and what to do next. One bad reading is noise: a zone needs several spots, and repeat walks, before it counts as confirmed.</p>
      </header>
      {!list.length && <Empty title="No problem zones in this walk">Every square that was walked has usable signal. Squares that were not walked are not judged.</Empty>}
      <div className="zcards">
        {list.map(({ r, z, s, why }) => (
          <article key={r.target + z.id} className={`zcard c-${z.class.toLowerCase()}`}>
            <div className="zmap"><PlanMap walk={walk} res={r} interactive={false} showPoints={false} showPath={false} fitZone={z.polygon} /></div>
            <div className="zbody">
              <p className="kicker"><span className="z">{z.id}</span>{nameOf(r.target)}, {PROBLEM[z.class] || z.class}</p>
              <h2>{why[0]}</h2>
              <dl className="zfacts">
                <div><dt>Typical signal</dt><dd className="num">{s.median != null ? `${s.median} dBm` : 'n/a'}</dd></div>
                <div><dt>Area</dt><dd className="num">{s.areaM2} m²</dd></div>
                <div><dt>Spots</dt><dd className="num">{z.n_spots ?? 0}</dd></div>
              </dl>
              {otherSims(walk, r, z).map(o => (
                <p key={o.name} className="othersim">
                  <b>{o.name} here:</b> {o.median == null ? 'not measured in this zone.' : <>
                    <span className="num">{minus(o.median)} dBm</span> <span className="lvl"><i style={{ background: o.band.color }} />{o.band.name}</span>
                    {o.delta == null ? ` (${METRIC_NAME[o.metric]}; a different measure from ${r.target.slice(5)}, so no dB difference is given).`
                      : Math.abs(o.delta) < 3 ? ', about the same.' : `, ${Math.abs(o.delta)} dB ${o.delta > 0 ? 'stronger' : 'weaker'} (both ${METRIC_NAME[o.metric]}).`}</>}
                </p>
              ))}
              <p className="small muted">{sentence(z.reason)}</p>
              <Evidence z={z} />
              <p className="next"><b>Next step.</b> {why[1]}</p>
            </div>
          </article>
        ))}
      </div>
      <BeforeAfter />
      <p className="muted small">Want to check a single spot instead? <Link to="/live">Live readings</Link> show the phone's signal second by second.</p>
    </div>
  );
}
