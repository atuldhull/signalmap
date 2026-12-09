import { lazy, Suspense } from 'react';
import { HashRouter, NavLink, Route, Routes, useLocation } from 'react-router-dom';
import { DEMO, StoreProvider, useStore, walkSource, walkLabel } from './lib/store.jsx';
import Overview from './pages/Overview.jsx';
import MapPage from './pages/MapPage.jsx';
import Live from './pages/Live.jsx';
import Walks from './pages/Walks.jsx';
import Diagnosis from './pages/Diagnosis.jsx';
import Validation from './pages/Validation.jsx';
import How from './pages/How.jsx';

const ThreeD = lazy(() => import('./pages/ThreeD.jsx'));   // three.js loads only when this tab opens

const TABS = [['/', 'Overview'], ['/map', 'Map'], ['/diagnosis', 'Diagnosis'], ['/3d', '3D'], ['/live', 'Live'], ['/walks', 'Walks'], ['/validation', 'Validation'], ['/how', 'How it works']];

function WalkSwitch() {
  const { walk, walks, samples, open, online, loading } = useStore();
  const examples = [{ id: 'demo', label: DEMO.label, src: DEMO }, ...samples];
  const mine = (walks || []).map(w => ({ id: w.id, label: walkLabel(w), src: walkSource(w) }));
  const opts = [...examples, ...mine];
  return (
    <label className="walkswitch">
      <span className={`dot ${online ? 'on' : online === false ? 'off' : ''}`} title={online ? 'Laptop server connected' : 'Laptop server not reachable: demo only'} />
      <span className="sr">Open walk</span>
      <select value={walk?.id || ''} disabled={loading && !walk} onChange={e => { const o = opts.find(x => x.id === e.target.value); if (o) open(o.src); }}>
        {!walk && <option value="">Opening…</option>}
        <optgroup label="Examples">{examples.map(o => <option key={o.id} value={o.id}>{o.label}</option>)}</optgroup>
        {mine.length > 0 && <optgroup label="Walks on this laptop">{mine.map(o => <option key={o.id} value={o.id}>{o.label}</option>)}</optgroup>}
      </select>
    </label>
  );
}

function Shell() {
  const { error, walk, loading, analysing } = useStore();
  const loc = useLocation();
  return (
    <div className="shell">
      <header className="top">
        <NavLink to="/" className="brand" aria-label="SignalMap overview"><span className="mark" aria-hidden="true" />SignalMap</NavLink>
        <nav className="tabs" aria-label="Sections">
          {TABS.map(([to, label]) => <NavLink key={to} to={to} end={to === '/'} className={({ isActive }) => (isActive ? 'on' : '')}>{label}</NavLink>)}
        </nav>
        <WalkSwitch />
      </header>
      {error && <div className="banner bad" role="alert">{error}</div>}
      {analysing && <div className="banner" role="status">Analysing this walk on the laptop. The final maps appear in a few seconds.</div>}
      {walk?.quick && !analysing && <div className="banner">Quick maps from this walk only. Run the analysis on the Walks tab for the final maps and zones.</div>}
      <main key={loc.pathname}>
        {!walk && loading ? <div className="loading">Opening the walk…</div> : (
          <Suspense fallback={<div className="loading">Loading the 3D view…</div>}>
            <Routes>
              <Route path="/" element={<Overview />} />
              <Route path="/map" element={<MapPage />} />
              <Route path="/diagnosis" element={<Diagnosis />} />
              <Route path="/3d" element={<ThreeD />} />
              <Route path="/live" element={<Live />} />
              <Route path="/walks" element={<Walks />} />
              <Route path="/validation" element={<Validation />} />
              <Route path="/how" element={<How />} />
              <Route path="*" element={<Overview />} />
            </Routes>
          </Suspense>
        )}
      </main>
    </div>
  );
}

export default function App() {
  return <HashRouter><StoreProvider><Shell /></StoreProvider></HashRouter>;
}
