// Walks: every walk on the laptop server, the demo walk, and uploading a walk (session JSON + plan picture).
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { getJson, kindOf } from '../lib/signal.js';
import { DEMO, useStore, walkLabel, walkSource } from '../lib/store.jsx';
import { Empty } from '../components/ui.jsx';

async function ingest(sessionBlob, planBlob, planName) {
  const fd = new FormData();
  fd.append('session', sessionBlob, 'session.json');
  if (planBlob) fd.append('plan', planBlob, planName);
  return getJson('/ingest', { method: 'POST', body: fd });
}
const analyse = id => getJson('/analysis/run', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ walk_id: id }) });

export default function Walks() {
  const { walks, samples, online, walk, open, refreshWalks } = useStore();
  const nav = useNavigate();
  const [busy, setBusy] = useState(null), [msg, setMsg] = useState(null);
  const [files, setFiles] = useState({ session: null, plan: null });

  const run = async (label, fn) => {
    setBusy(label); setMsg(null);
    try { await fn(); } catch (e) { setMsg({ bad: true, text: `${label} failed: ${e.message}` }); }
    setBusy(null);
  };
  const openAndGo = async src => { if (await open(src)) nav('/map'); };
  const analyseWalk = w => run(`Analysing ${walkLabel(w)}`, async () => {
    const r = await analyse(w.id);
    setMsg({ text: `Analysed: ${r.results.length} map${r.results.length === 1 ? '' : 's'}${r.skipped?.length ? `. Skipped: ${r.skipped.join('; ')}` : ''}.` });
    await open(walkSource(w));
  });
  const uploadDemo = () => run('Uploading the demo walk', async () => {
    const sess = await (await fetch('/contracts/fixtures/session_demo.json')).blob();
    const plan = await (await fetch('/contracts/fixtures/floor_demo.png')).blob();
    const up = await ingest(sess, plan, 'floor_demo.png');
    await analyse(up.id);
    const list = await refreshWalks();
    const w = list.find(x => x.id === up.id);
    setMsg({ text: 'The demo walk is on the laptop server and analysed. Its validation and PDF report now work too.' });
    if (w) await open(walkSource(w));
  });
  const uploadFiles = e => { e.preventDefault(); run('Uploading', async () => {
    const up = await ingest(files.session, files.plan, files.plan?.name || 'plan.png');
    await analyse(up.id).catch(err => setMsg({ bad: true, text: `Uploaded, but the analysis failed: ${err.message}` }));
    const list = await refreshWalks();
    const w = list.find(x => x.id === up.id);
    if (w) await open(walkSource(w));
  }); };

  return (
    <div className="page walks">
      <header className="page-head">
        <h1>Walks</h1>
        <p className="lede">Each survey walk the phone uploads to this laptop. Open one to see its maps; analyse it to get the final maps and problem zones.</p>
      </header>
      {msg && <div className={`banner ${msg.bad ? 'bad' : 'good'}`} role="status">{msg.text}</div>}
      {busy && <div className="banner" role="status">{busy}…</div>}

      <ul className="walklist">
        <li className={walk?.id === 'demo' ? 'current' : ''}>
          <div className="w-main"><b>{DEMO.label}</b><span className="muted">A 48 × 30 m hostel floor with Wi-Fi and two SIMs, Jio and Airtel. Made-up readings for trying the site.</span></div>
          <div className="w-tags"><span className="kind wifi">Wi-Fi</span><span className="kind cell">Jio</span><span className="kind cell">Airtel</span></div>
          <div className="w-act">
            <button className="btn" onClick={() => openAndGo(DEMO)}>Open</button>
            <button className="btn ghost" disabled={!online || !!busy} onClick={uploadDemo} title={online ? '' : 'Needs the laptop server'}>Upload to server</button>
          </div>
        </li>
        {samples.map(x => (
          <li key={x.id} className={walk?.id === x.id ? 'current' : ''}>
            <div className="w-main"><b>{x.label}</b><span className="muted">{x.blurb} Made-up readings.</span></div>
            <div className="w-tags"><span className="kind wifi">Wi-Fi</span><span className="kind cell">Jio</span><span className="kind cell">Airtel</span></div>
            <div className="w-act"><button className="btn" onClick={() => openAndGo(x.src)}>Open</button></div>
          </li>
        ))}
        {(walks || []).map(w => (
          <li key={w.id} className={walk?.id === w.id ? 'current' : ''}>
            <div className="w-main"><b>{walkLabel(w)}</b><span className="muted">{w.floor_id ? `Floor ${w.floor_id}, ` : ''}{w.duration_s >= 60 ? `${Math.round(w.duration_s / 60)} min` : `${w.duration_s} s`} walked</span></div>
            <div className="w-tags">{w.targets.map(t => <span key={t} className={`kind ${kindOf(t)}`}>{t.slice(5)}</span>)}</div>
            <div className="w-act">
              <button className="btn" onClick={() => openAndGo(walkSource(w))}>Open</button>
              <button className="btn ghost" disabled={!!busy} onClick={() => analyseWalk(w)}>Analyse</button>
            </div>
          </li>
        ))}
      </ul>
      {online === false && <Empty title="The laptop server is not running">Only the demo walk is available. Start the server in backend/ with <code>py -m uvicorn api.main:app --host 0.0.0.0 --port 8000</code>, then reload.</Empty>}
      {online && walks && !walks.length && <p className="muted">No walks uploaded yet. On the phone, finish a walk and tap Send to laptop.</p>}

      <form className="upload" onSubmit={uploadFiles}>
        <h2>Upload a walk from files</h2>
        <p className="muted">The session JSON the phone exported, and the plan picture it was drawn on.</p>
        <label className="file"><span>Session (.json)</span><input type="file" accept=".json,application/json" onChange={e => setFiles(f => ({ ...f, session: e.target.files[0] || null }))} /></label>
        <label className="file"><span>Plan picture (optional for outdoor walks)</span><input type="file" accept="image/*" onChange={e => setFiles(f => ({ ...f, plan: e.target.files[0] || null }))} /></label>
        <button className="btn primary" disabled={!files.session || !online || !!busy}>Upload and analyse</button>
      </form>
    </div>
  );
}
