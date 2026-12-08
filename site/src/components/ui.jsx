// Small shared pieces: map picker, the dBm scale with its cut-off handle, evidence meter, replay control.
import { useEffect, useRef, useState } from 'react';
import { bands, evidence, kindOf, mmss, nameOf, pct, shortName } from '../lib/signal.js';
import { useStore } from '../lib/store.jsx';

/** One button per map, grouped: Wi-Fi networks, then mobile operators. */
export function TargetPicker({ value, onChange, results, label = 'Map' }) {
  const groups = [['wifi', 'Wi-Fi'], ['cell', 'Mobile']].map(([k, n]) => [n, results.filter(r => kindOf(r.target) === k)]).filter(([, g]) => g.length);
  return (
    <div className="picker" role="radiogroup" aria-label={label}>
      {groups.map(([n, g]) => (
        <div className="picker-group" key={n}>
          <span className="picker-kind">{n}</span>
          {g.map(r => (
            <button key={r.target} role="radio" aria-checked={r.target === value} className={r.target === value ? 'on' : ''} onClick={() => onChange(r.target)}>
              {shortName(r.target)}
            </button>
          ))}
        </div>
      ))}
    </div>
  );
}

/** The scale from profiles_v1.json. Drag (or use arrow keys) to set a cut-off; point at a band to show only it. */
export function Scale({ target, cut, onCut, needle = [], onBand, compact = false }) {
  const { profile } = useStore();
  const track = useRef(null);
  const b = bands(profile, target);
  const edges = [b.hi, ...b.list.slice(0, -1).map(x => x.min), b.lo];
  const segs = b.list.map((x, i) => ({ ...x, from: edges[i + 1], to: edges[i] })).reverse();
  const fromX = clientX => {
    const r = track.current.getBoundingClientRect(), v = b.lo + (b.hi - b.lo) * Math.min(1, Math.max(0, (clientX - r.left) / r.width));
    const edge = b.list.slice(0, -1).map(x => x.min).find(m => Math.abs(m - v) < 1.5);
    return Math.round(edge ?? v);
  };
  const drag = e => {
    if (!onCut) return;
    e.preventDefault();
    onCut(fromX(e.clientX));
    const move = ev => onCut(fromX(ev.clientX)), up = () => { removeEventListener('pointermove', move); removeEventListener('pointerup', up); };
    addEventListener('pointermove', move); addEventListener('pointerup', up);
  };
  const key = e => {
    if (!onCut) return;
    const d = { ArrowLeft: -1, ArrowRight: 1, PageDown: -5, PageUp: 5 }[e.key];
    if (d) { e.preventDefault(); onCut(Math.max(b.lo, Math.min(b.hi, (cut ?? Math.round((b.lo + b.hi) / 2)) + d))); }
    if (e.key === 'Escape' || e.key === 'Delete') onCut(null);
  };
  return (
    <div className={`scale ${compact ? 'compact' : ''}`}>
      {!compact && <div className="scale-head"><span>{b.title}</span>{onCut && (cut == null ? <span className="muted">Drag along the scale to set a cut-off</span>
        : <button className="link" onClick={() => onCut(null)}>Clear cut-off</button>)}</div>}
      <div className="track" ref={track} onPointerDown={drag} tabIndex={onCut ? 0 : -1} onKeyDown={key}
        role={onCut ? 'slider' : undefined} aria-label="Cut-off in dBm" aria-valuemin={b.lo} aria-valuemax={b.hi} aria-valuenow={cut ?? undefined}>
        {segs.map(s => (
          <div key={s.name} className="seg" style={{ width: `${pct(s.to, b) - pct(s.from, b)}%`, background: s.color }}
            onPointerEnter={() => onBand?.(s.name)} onPointerLeave={() => onBand?.(null)} title={`${s.name}: ${s.from === b.lo ? 'below' : 'from'} ${s.from === b.lo ? s.to : s.from} dBm`} />
        ))}
        {cut != null && <div className="cut" style={{ left: `${pct(cut, b)}%` }}><span>below {cut}</span></div>}
        {needle.filter(n => n.v != null).map((n, i) => <div key={i} className={`needle ${i ? 'low' : ''}`} style={{ left: `${pct(n.v, b)}%` }}><span>{n.label ? `${n.label} ` : ''}{Math.round(n.v)}</span></div>)}
      </div>
      <div className="ticks">
        {segs.slice(1).map(s => <span key={s.name} className="tick" style={{ left: `${pct(s.from, b)}%` }}>{s.from}</span>)}
      </div>
      <div className="bandkey">{segs.map(s => <span key={s.name}><i style={{ background: s.color }} />{s.name}</span>)}</div>
      {!compact && <p className="source">Thresholds: {b.source}</p>}
    </div>
  );
}

export function Evidence({ z }) {
  const { profile } = useStore();
  const ev = evidence(profile, z);
  return (
    <div className="evidence">
      <ol className="ev-steps">{ev.steps.map((s, i) => <li key={i} className={s.ok ? 'ok' : ''}><i aria-hidden="true" />{s.text}</li>)}</ol>
      <div className="conf" aria-label={`Confidence: ${ev.confidence.toLowerCase()}`}>
        {['LOW', 'MEDIUM', 'HIGH'].map(c => <span key={c} className={c === ev.confidence ? 'on' : ''}>{c[0] + c.slice(1).toLowerCase()}</span>)}
      </div>
    </div>
  );
}

/** Replays the walk in `ms` whatever its real length. Returns t (null when stopped) and controls. */
export function useReplay(tEnd, ms = 14000) {
  const [frac, setFrac] = useState(1), [playing, setPlaying] = useState(false), last = useRef(0);
  useEffect(() => {
    if (!playing) return;
    let id; last.current = performance.now();
    const tick = now => {
      setFrac(f => { const n = Math.min(1, f + (now - last.current) / ms); if (n >= 1) setPlaying(false); return n; });
      last.current = now; id = requestAnimationFrame(tick);
    };
    id = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(id);
  }, [playing, ms]);
  const play = on => { if (on && frac >= 1) setFrac(0); setPlaying(on && tEnd > 0); };
  return { t: frac < 1 ? frac * tEnd : null, frac, setFrac: f => { setPlaying(false); setFrac(f); }, playing, play };
}

export function ReplayBar({ r, tEnd }) {
  return (
    <div className="replay">
      <button className={`play ${r.playing ? 'on' : ''}`} onClick={() => r.play(!r.playing)} aria-label={r.playing ? 'Pause the replay' : 'Replay the walk'} disabled={!tEnd}>
        <svg viewBox="0 0 16 16" aria-hidden="true">{r.playing ? <path d="M4 3h3v10H4zM9 3h3v10H9z" /> : <path d="M4 2.5v11l9-5.5z" />}</svg>
      </button>
      <input type="range" min="0" max="1000" value={Math.round(r.frac * 1000)} onChange={e => r.setFrac(+e.target.value / 1000)} aria-label="Replay position" />
      <span className="clock">{mmss(r.frac * tEnd)} / {mmss(tEnd)}</span>
    </div>
  );
}

export function Empty({ title, children, action }) {
  return <div className="empty"><h3>{title}</h3>{children && <p>{children}</p>}{action}</div>;
}

export const Name = ({ t }) => <>{nameOf(t)}</>;
