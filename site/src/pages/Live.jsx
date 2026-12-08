// Live: phones with "Share live readings" on, polled once a second from GET /live (SERVER_API.md).
// Each reading sits on its own scale (Wi-Fi RSSI or mobile RSRP) with the last minute drawn behind it.
import { useEffect, useRef, useState } from 'react';
import { bandFor, bands, getJson, minus, pct } from '../lib/signal.js';
import { useStore } from '../lib/store.jsx';
import { Empty } from '../components/ui.jsx';

const KEEP_S = 60;

function Spark({ pts, b }) {
  if (pts.length < 2) return <svg className="spark" viewBox="0 0 100 30" aria-hidden="true" />;
  const t1 = pts[pts.length - 1].t, d = pts.map((p, i) => `${i ? 'L' : 'M'}${100 - ((t1 - p.t) / (KEEP_S * 1000)) * 100},${30 - (pct(p.v, b) / 100) * 30}`).join('');
  return <svg className="spark" viewBox="0 0 100 30" preserveAspectRatio="none" aria-hidden="true"><path d={d} /></svg>;
}

function Gauge({ title, sub, v, target, hist, note }) {
  const { profile } = useStore();
  const b = bands(profile, target), band = v != null ? bandFor(v, b) : null;
  return (
    <div className="gauge" style={{ '--c': band?.color || '#3a4366' }}>
      <div className="g-head"><span className="g-title">{title}</span>{sub && <span className="g-sub">{sub}</span>}</div>
      <div className="g-val num">{v == null ? <span className="none">No reading</span> : <>{minus(v)}<small>dBm</small></>}</div>
      <div className="g-band">{band ? band.name : note || 'The phone reports nothing for this'}</div>
      <div className="g-bar"><i style={{ width: `${v == null ? 0 : pct(v, b)}%` }} /></div>
      <Spark pts={hist} b={b} />
      {note && band && <div className="g-note">{note}</div>}
    </div>
  );
}

export default function Live() {
  const [devs, setDevs] = useState(null), [err, setErr] = useState(null);
  const hist = useRef(new Map());
  useEffect(() => {
    let stop = false, id;
    const poll = async () => {
      try {
        const j = await getJson('/live');
        const now = Date.now(), list = Array.isArray(j.devices) ? j.devices : [];
        list.forEach(d => {
          const push = (k, v) => { if (v == null) return; const a = hist.current.get(k) || []; a.push({ t: now, v }); while (a.length && now - a[0].t > KEEP_S * 1000) a.shift(); hist.current.set(k, a); };
          push(`${d.device}|wifi`, d.wifi?.rssi ?? null);
          (d.cells || []).forEach((c, i) => push(`${d.device}|cell|${i}|${c.operator}`, c.dbm));
        });
        if (!stop) { setDevs(list); setErr(null); }
      } catch (e) { if (!stop) setErr(e.message); }
      if (!stop) id = setTimeout(poll, 1000);
    };
    poll();
    return () => { stop = true; clearTimeout(id); };
  }, []);

  return (
    <div className="page live">
      <header className="page-head">
        <h1>Live readings</h1>
        <p className="lede">What each phone measures right now, updated every second. Use it to check a spot before and after you move the router.</p>
      </header>
      {err && <div className="banner bad">The laptop server is not answering ({err}). Start it with <code>py -m uvicorn api.main:app --host 0.0.0.0 --port 8000</code> in backend/.</div>}
      {devs && !devs.length && (
        <Empty title="No phone is sharing readings yet">
          On the phone, open Settings, turn on Share live readings and enter this laptop's address. Readings appear here within a second.
          Nothing personal is sent: no BSSID, cell ID, IMEI or phone number.
        </Empty>
      )}
      <div className="devices">
        {(devs || []).map(d => (
          <section key={d.device} className="device">
            <header><h2>{d.device}</h2><span className={`age ${d.age_s > 5 ? 'stale' : ''}`}>{d.age_s > 5 ? `last heard ${Math.round(d.age_s)} s ago` : 'live'}</span></header>
            <div className="gauges">
              <Gauge title="Wi-Fi" sub={d.wifi?.ssid || 'not connected'} v={d.wifi?.rssi ?? null} target="wifi:x" hist={hist.current.get(`${d.device}|wifi`) || []}
                note={d.wifi ? null : 'Not connected to Wi-Fi'} />
              {(d.cells || []).map((c, i) => (
                <Gauge key={i} title={c.operator || `SIM ${i + 1}`} sub={c.mode} v={c.dbm} target="cell:x" note={c.note}
                  hist={hist.current.get(`${d.device}|cell|${i}|${c.operator}`) || []} />
              ))}
            </div>
          </section>
        ))}
      </div>
    </div>
  );
}
