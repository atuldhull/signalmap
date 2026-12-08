// Validation: how well each method predicts spots it never saw (spatial cross-validation on the server),
// with 95 % bootstrap intervals, the honesty of each method's ±1 SD, the decision rule, and the PDF report.
import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Empty, TargetPicker } from '../components/ui.jsx';
import { getJson, nameOf } from '../lib/signal.js';
import { useResult, useStore } from '../lib/store.jsx';

const NAMES = { idw: 'IDW (inverse distance)', idw_wall: 'IDW with wall penalty', kriging: 'Kriging', gp: 'Gaussian process', nn: 'Nearest reading' };

const schemeName = sc => (sc.startsWith('buffered_LOO') ? `Leave one out, ${sc.split('r=')[1] || ''} ring` : sc === 'leave_room_out' ? 'Leave one room out' : sc);

function Forest({ rows }) {
  const hi = Math.max(...rows.map(r => r.ci95[1])) * 1.1 || 1;
  const x = v => `${(100 * v) / hi}%`;
  return (
    <div className="forest" role="img" aria-label="Prediction error per method with 95 % interval">
      {rows.map(r => (
        <div key={r.algorithm} className={`f-row ${r.beats_idw ? 'win' : r.worse_than_idw ? 'lose' : ''}`}>
          <span className="f-name">{NAMES[r.algorithm] || r.algorithm}</span>
          <span className="f-track">
            <i className="ci" style={{ left: x(r.ci95[0]), width: `calc(${x(r.ci95[1])} - ${x(r.ci95[0])})` }} />
            <i className="pt" style={{ left: x(r.rmse_db) }} />
          </span>
          <span className="f-val num">{r.rmse_db.toFixed(2)} dB</span>
        </div>
      ))}
      <div className="f-axis"><span>0 dB</span><span>typical error (RMSE), lower is better</span><span>{hi.toFixed(1)} dB</span></div>
    </div>
  );
}

function Honesty({ rows, band }) {
  const withSd = rows.filter(r => r.within_1sd != null);
  if (!withSd.length) return null;
  return (
    <div className="honesty">
      <h3>Is the stated uncertainty honest?</h3>
      <p className="muted small">An honest ±1 SD band should contain {Math.round(band[0] * 100)} to {Math.round(band[1] * 100)} % of the held-out spots. Too many means the map claims more doubt than it has; too few means it is overconfident.</p>
      {withSd.map(r => (
        <div key={r.algorithm} className="h-row">
          <span className="f-name">{NAMES[r.algorithm] || r.algorithm}</span>
          <span className="h-track">
            <i className="band" style={{ left: `${band[0] * 100}%`, width: `${(band[1] - band[0]) * 100}%` }} />
            <i className={`pt ${r.sd_honest ? 'ok' : 'bad'}`} style={{ left: `${r.within_1sd * 100}%` }} />
          </span>
          <span className={`num ${r.sd_honest ? 'ok' : 'bad'}`}>{Math.round(r.within_1sd * 100)} %</span>
        </div>
      ))}
    </div>
  );
}

export default function Validation() {
  const { walk, online, setTarget } = useStore();
  const res = useResult();
  const [recs, setRecs] = useState(null), [busy, setBusy] = useState(false), [err, setErr] = useState(null);
  const onServer = online && !!res.run_id && Array.isArray(res.session_ids) && !!res.metric && !walk.quick && walk.id !== 'demo';
  const same = v => v.target === res.target && v.metric === res.metric && [...v.session_ids].sort().join() === [...res.session_ids].sort().join();
  useEffect(() => { if (onServer) getJson('/validation').then(setRecs).catch(e => setErr(e.message)); }, [onServer, res.target]);   // eslint-disable-line react-hooks/exhaustive-deps
  const rec = onServer ? (recs || []).filter(same).pop() : null;
  const run = async () => {
    setBusy(true); setErr(null);
    try {
      const v = await getJson('/analysis/validate', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ session_ids: res.session_ids, target: res.target, metric: res.metric }) });
      setRecs(r => [...(r || []), v]);
    } catch (e) { setErr(e.message); }
    setBusy(false);
  };
  const s = rec?.schemes?.[0];
  return (
    <div className="page validation">
      <header className="page-head">
        <h1>Validation</h1>
        <p className="lede">Each method predicts spots it never saw: every spot is hidden in turn, with a {walk.profile.validation.buffer_m} m ring around it, and predicted from the rest. A smarter method is adopted only if it beats plain IDW with a 95 % interval that excludes zero.</p>
      </header>
      <TargetPicker results={walk.results} value={res.target} onChange={setTarget} />
      {!onServer ? (
        <Empty title={walk.id === 'demo' ? 'The demo walk is not on the laptop server yet' : 'Validation runs on the laptop server'}
          action={<Link className="btn primary" to="/walks">{online ? 'Go to Walks to upload and analyse it' : 'Open Walks'}</Link>}>
          {online ? 'Validation needs an analysed walk stored on the server. Upload the demo walk (or analyse a phone walk) on the Walks tab, then come back.' : 'Start the server in backend/, then open an analysed walk.'}
        </Empty>
      ) : (
        <>
          <div className="val-actions">
            <button className="btn primary" disabled={busy} onClick={run}>{busy ? 'Running cross-validation…' : rec ? 'Run it again' : `Validate ${nameOf(res.target)}`}</button>
            <a className="btn" href={`/report/${encodeURIComponent(res.run_id)}${rec ? `?validation_id=${encodeURIComponent(rec.validation_id)}` : ''}`} target="_blank" rel="noreferrer">Download the PDF report</a>
          </div>
          {err && <div className="banner bad">{err}</div>}
          {!rec && !busy && <p className="muted">No validation logged for this map yet. It takes a few seconds.</p>}
          {rec && s && (
            <div className="val-body">
              <section className="decision">
                <h2>{rec.recommended_algorithm === 'idw' || rec.recommended_algorithm === 'idw_wall' ? `Keep ${NAMES[rec.recommended_algorithm]}` : `Adopt ${NAMES[rec.recommended_algorithm]}`}</h2>
                <p>{rec.decision.replaceAll('+-', '±')}</p>
                <dl className="facts">
                  <div><dt>Spots</dt><dd className="num">{s.n_spots}</dd></div>
                  <div><dt>Held out</dt><dd className="num">{s.n_common}</dd></div>
                  <div><dt>Noise at one spot</dt><dd className="num">{rec.noise_floor_db != null ? `${rec.noise_floor_db} dB` : 'n/a'}</dd></div>
                  <div><dt>Scheme</dt><dd>{schemeName(s.scheme)}</dd></div>
                </dl>
              </section>
              {s.rows.length ? <><Forest rows={s.rows} /><Honesty rows={s.rows} band={rec.params.within_1sd || [0.6, 0.75]} /></> : <p className="muted">Too few spots to compare methods.</p>}
              <table className="vtable">
                <thead><tr><th>Method</th><th>RMSE</th><th>95 % CI</th><th>vs IDW</th><th>Bias</th><th>Within ±1 SD</th></tr></thead>
                <tbody>{s.rows.map(r => (
                  <tr key={r.algorithm}><td>{NAMES[r.algorithm] || r.algorithm}</td><td className="num">{r.rmse_db}</td><td className="num">{r.ci95.join(' to ')}</td>
                    <td className="num">{r.algorithm === 'idw' ? 'baseline' : `${r.d_rmse_vs_idw > 0 ? '+' : ''}${r.d_rmse_vs_idw} [${r.d_ci95.join(', ')}]`}</td>
                    <td className="num">{r.bias_db}</td><td className="num">{r.within_1sd != null ? `${Math.round(r.within_1sd * 100)} %` : 'no SD'}</td></tr>
                ))}</tbody>
              </table>
            </div>
          )}
        </>
      )}
    </div>
  );
}
