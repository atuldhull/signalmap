// Shared state: the profile, the walks the laptop server holds, the open walk and the chosen map.
import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import { folderSource, getJson, openWalk } from './signal.js';

const Ctx = createContext(null);
export const DEMO = folderSource('/contracts/fixtures/', 'Demo walk (sample data)', 'demo');
export const walkSource = w => folderSource(`/walks/${encodeURIComponent(w.id)}/`, walkLabel(w), w.id);
export const walkLabel = w => `Walk of ${new Date(w.started_ms).toLocaleString([], { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' })}`;
const KEY = 'signalmap.walk';
const tried = new Set();   // walks this page already asked the server to analyse

export function StoreProvider({ children }) {
  const [profile, setProfile] = useState(null);
  const [walks, setWalks] = useState(null);          // null = not asked yet; [] = server has none
  const [samples, setSamples] = useState([]);        // made-up walks on other layouts, shipped with the site
  const [online, setOnline] = useState(null);
  const [walk, setWalk] = useState(null);
  const [state, setState] = useState({ loading: true, error: null });
  const [target, setTarget] = useState(null);

  const refreshWalks = useCallback(async () => {
    try { const w = await getJson('/walks'); setWalks(Array.isArray(w) ? w : []); setOnline(true); return w; }
    catch { setWalks([]); setOnline(false); return []; }
  }, []);

  const open = useCallback(async (src, prof = profile) => {
    if (!prof) return false;
    setState({ loading: true, error: null });
    try {
      const w = await openWalk(src, prof);
      setWalk(w); setState({ loading: false, error: null });
      setTarget(t => (w.results.some(r => r.target === t) ? t : w.results[0].target));
      localStorage.setItem(KEY, src.id);
      if (w.quick && src.id !== 'demo' && !tried.has(src.id)) {   // a fresh walk from the phone: analyse it once, then show the final maps
        tried.add(src.id);
        setState({ loading: false, error: null, analysing: true });
        try {
          await getJson('/analysis/run', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ walk_id: src.id }) });
          return await open(src, prof);
        } catch { setState({ loading: false, error: null }); }   // keep the quick maps; the Walks tab can retry
      }
      return true;
    } catch (e) {
      setState({ loading: false, error: `Could not open ${src.label}: ${e.message}` });
      return false;
    }
  }, [profile]);

  useEffect(() => {
    (async () => {
      let prof;
      try { prof = await getJson('/contracts/profiles_v1.json'); setProfile(prof); }
      catch (e) { setState({ loading: false, error: `Could not load the thresholds (profiles_v1.json): ${e.message}` }); return; }
      const list = await refreshWalks();
      const smp = await getJson('samples/samples.json')
        .then(l => l.map(x => ({ ...x, src: folderSource(`samples/${x.folder}`, x.label, x.id) }))).catch(() => []);
      setSamples(smp);
      // a link can ask for a walk: #/map?walk=latest (the phone's "Full map on laptop") or ?walk=<id>
      const want = new URLSearchParams(location.hash.split('?')[1] || '').get('walk');
      const saved = want === 'latest' ? list[0]?.id : want || localStorage.getItem(KEY), hit = list.find(w => w.id === saved);
      const sample = smp.find(x => x.id === (want || localStorage.getItem(KEY)));
      if (!(hit && await open(walkSource(hit), prof)) && !(sample && await open(sample.src, prof))) await open(DEMO, prof);
    })();
  }, []);   // eslint-disable-line react-hooks/exhaustive-deps

  const value = useMemo(() => ({ profile, walks, samples, online, walk, ...state, target, setTarget, open, refreshWalks }),
    [profile, walks, samples, online, walk, state, target, open, refreshWalks]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}
export const useStore = () => useContext(Ctx);
export const useResult = () => {
  const { walk, target } = useStore();
  return walk?.results.find(r => r.target === target) || walk?.results[0] || null;
};
