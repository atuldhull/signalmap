// Overview: the open walk's floor fills with signal as the walk replays once, beside what it found.
import { useEffect, useMemo } from 'react';
import { Link } from 'react-router-dom';
import PlanMap from '../components/PlanMap.jsx';
import Thumb from '../components/Thumb.jsx';
import { useReplay } from '../components/ui.jsx';
import { bandFor, bands, coverage, insight, kindOf, nameOf, pct, readings, valueGrid, walkerAt, zoneStats } from '../lib/signal.js';
import { useResult, useStore } from '../lib/store.jsx';

const VERB = { WEAK: 'is weak', OUTAGE: 'has no service', POOR_QUALITY: 'has poor quality', PERF_SUSPECT: 'is slow' };
const dbm = v => `${String(v).replace('-', '−')} dBm`;   // a real minus sign

/** The worst zone over all maps of the walk (largest problem area, outages first). */
function findings(walk) {
  return walk.results.flatMap(r => r.zones.map(z => ({ r, z, s: zoneStats(r, z), why: insight(z, r.target) })))
    .sort((a, b) => (b.z.class === 'OUTAGE') - (a.z.class === 'OUTAGE') || b.s.areaM2 - a.s.areaM2);
}

/** The phone's meter, on the laptop: the reading at the walker while the walk replays, else the floor's median. */
function Readout({ walk, res, t }) {
  const b = bands(walk.profile, res.target);
  const rs = useMemo(() => walk.sessions.flatMap(s => readings(s, res.target)).sort((a, z) => a.t - z.t), [walk, res]);
  const now = t == null ? null : rs.filter(x => x.t <= t).pop();
  const v = now ? now.v : coverage(walk, res).median;
  if (v == null) return null;
  const band = bandFor(v, b);
  return (
    <div className="readout" aria-live="off">
      <span className="lbl">{now ? 'At the walker' : 'Median on this floor'}</span>
      <span className="val num">{dbm(Math.round(v))}</span>
      <span className="band"><i style={{ background: band.color }} />{band.name}</span>
      <span className="track" style={{ background: `linear-gradient(90deg, ${[...b.list].reverse().map(x => x.color).join(', ')})` }}>
        <i style={{ left: `${pct(v, b)}%` }} />
      </span>
    </div>
  );
}

export default function Overview() {
  const { walk, setTarget } = useStore();
  const res = useResult();
  const found = useMemo(() => findings(walk), [walk]);
  const top = found[0];
  const shown = top?.r || res;
  const r = useReplay(walk.tEnd, 7000);
  useEffect(() => {
    if (matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    const id = setTimeout(() => r.play(true), 400);
    return () => clearTimeout(id);
  }, [walk]);   // eslint-disable-line react-hooks/exhaustive-deps
  const G = valueGrid(walk, shown);
  const until = r.t == null ? Infinity : Math.max(-1, ...Array.from(G.t).filter(x => x <= r.t));   // changes only when a new square is reached
  const s0 = walk.sessions[0], dev = s0.session?.device, mins = Math.max(1, Math.round(walk.tEnd / 60000));
  const spots = walk.sessions.reduce((n, s) => n + s.positions.length, 0);

  return (
    <div className="overview">
      <section className="hero">
        <div className="hero-copy">
          <p className="kicker">{walk.label}{dev?.model ? `, ${dev.manufacturer || ''} ${dev.model}`.replace(' ,', ',') : ''}</p>
          {top ? (
            <h1>{nameOf(top.r.target)} {VERB[top.z.class] || 'has a problem'} across <span className="nowrap">{top.s.areaM2}&nbsp;m²</span>{top.s.median != null ? <> of this floor, around <span className="num">{dbm(top.s.median)}</span></> : ' of this floor'}.</h1>
          ) : (() => { const c = coverage(walk, shown); return (
            <h1>{nameOf(shown.target)} is usable across all <span className="nowrap">{c.surveyedM2}&nbsp;m²</span> walked{c.median != null ? <>, around <span className="num">{dbm(Math.round(c.median))}</span></> : ''}.</h1>); })()}
          {top && <p className="lede"><b>{top.why[0]}.</b> {top.why[1]}</p>}
          <div className="hero-actions">
            <Link className="btn primary" to="/map" onClick={() => setTarget(shown.target)}>Open the map</Link>
            {top && <Link className="btn" to="/diagnosis">See every problem zone</Link>}
          </div>
          <dl className="facts">
            <div><dt>Walked</dt><dd>{mins} min</dd></div>
            <div><dt>Positions</dt><dd>{spots}</dd></div>
            <div><dt>Maps</dt><dd>{walk.results.length}</dd></div>
            <div><dt>Problem zones</dt><dd>{found.length}</dd></div>
          </dl>
        </div>
        <div className="hero-map">
          <Readout walk={walk} res={shown} t={r.t} />
          <PlanMap walk={walk} res={shown} until={until} walker={r.t == null ? null : walkerAt(s0, r.t)} showZones={r.t == null} interactive={false} showPoints={r.t != null} />
          <div className="hero-map-cap">
            <span>{nameOf(shown.target)}</span>
            <span className="legend3"><i className="m" />measured <i className="e" />estimated <i className="u" />not visited</span>
            <button className="link" onClick={() => r.play(true)} disabled={r.playing}>{r.playing ? 'Replaying the walk…' : 'Replay the walk'}</button>
          </div>
        </div>
      </section>

      <section className="maps-strip" aria-label="Coverage per network">
        <h2>Coverage per network</h2>
        <p className="muted">Wi-Fi and mobile are measured on different scales (RSSI and RSRP) and are never compared with each other.</p>
        <ul>
          {walk.results.map(res => {
            const c = coverage(walk, res);
            return (
              <li key={res.target}>
                <Link to="/map" onClick={() => setTarget(res.target)}>
                  <Thumb walk={walk} res={res} />
                  <span className="who"><span className={`kind ${kindOf(res.target)}`}>{kindOf(res.target) === 'wifi' ? 'Wi-Fi' : 'Mobile'}</span>{res.target.slice(5)}</span>
                  <span className="big num">{c.good}<small>%</small></span>
                  <span className="desc">of {c.surveyedM2} m² is good or better{c.median != null ? `, median ${Math.round(c.median)} dBm` : ''}</span>
                  <span className="split" aria-hidden="true">{c.split.map(x => x.n ? <i key={x.name} style={{ width: `${x.frac * 100}%`, background: x.color }} /> : null)}</span>
                  <span className={`flag ${c.problemM2 ? 'bad' : 'ok'}`}>{c.problemM2 ? `${c.problemM2} m² needs attention` : 'No problem areas'}</span>
                </Link>
              </li>
            );
          })}
        </ul>
      </section>

      {found.length > 0 && (
        <section className="next-steps">
          <h2>What to do next</h2>
          <ol>
            {found.slice(0, 3).map(({ r: rr, z, why }) => (
              <li key={rr.target + z.id}>
                <span className="z">{z.id}</span>
                <div><b>{why[0]}</b> <span className="muted">on {nameOf(rr.target)}</span><p>{why[1]}</p></div>
              </li>
            ))}
          </ol>
        </section>
      )}
    </div>
  );
}
