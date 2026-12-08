// Opening walks: files from this computer, or walks and live readings from the laptop server (web/SERVER_API.md).
// Loaded after app.js; uses its loadFrom, folderSource, bands, bandFor, esc and $.
const SERVER_KEY = 'signalmap.server';
const LIVE_MS = 1000, STALE_S = 10, FETCH_MS = 4000;
const MAX_JSON = 50 * 2 ** 20;
let server = null, liveTimer = null;

// ---------- files dropped or chosen on this computer ----------
function fileSource(list) {
  const files = [...list], urls = new Map();
  const images = files.filter(f => /^image\//.test(f.type));
  const blob = f => { if (!urls.has(f)) urls.set(f, URL.createObjectURL(f)); return urls.get(f); };
  return {
    label: files.length === 1 ? files[0].name : `${files.length} files`,
    url: name => { const base = String(name).split(/[\\/]/).pop(); const f = images.find(i => i.name === base) || images[0]; return f ? blob(f) : ''; },
    async load() {
      const sessions = [], results = [];
      for (const f of files.filter(f => /\.json$/i.test(f.name))) {
        if (f.size > MAX_JSON) throw new Error(`${f.name} is larger than 50 MB`);
        let d;
        try { d = JSON.parse(await f.text()); } catch { throw new Error(`${f.name} is not valid JSON`); }
        if (Array.isArray(d?.positions) && d.floor) sessions.push(d);
        else if (Array.isArray(d?.cells) && typeof d.target === 'string') results.push(d);
      }
      if (!sessions.length) throw new Error('include the walk’s session JSON');
      if (!images.length) throw new Error('include the plan image');
      return { sessions, results };
    },
    dispose: () => urls.forEach(u => URL.revokeObjectURL(u)),
  };
}
async function openFiles(list) {
  if (!list?.length) return;
  if (await loadFrom(fileSource(list))) $('openDlg').close();
  else $('fileMsg').textContent = $('status').textContent;
}

// ---------- the laptop server ----------
/** "192.168.43.10:8000" (optionally with http://) → "http://192.168.43.10:8000"; null if malformed. */
function serverBase(s) {
  s = String(s).trim().replace(/^https?:\/\//i, '').replace(/\/+$/, '');
  const m = /^([A-Za-z0-9.-]{1,253}):(\d{1,5})$/.exec(s);
  return m && +m[2] >= 1 && +m[2] <= 65535 ? `http://${s}` : null;
}
async function call(path, opts = {}) {
  const ctl = new AbortController(), timer = setTimeout(() => ctl.abort(), FETCH_MS);
  try {
    const r = await fetch(server + path, { ...opts, signal: ctl.signal });
    const body = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error(body.error || `the laptop answered ${r.status}`);
    return body;
  } catch (e) {
    throw new Error(e.name === 'AbortError' ? 'the laptop did not answer in time' : e.message === 'Failed to fetch' ? 'cannot reach the laptop at that address' : e.message);
  } finally { clearTimeout(timer); }
}

async function connect(addr, quiet = false) {
  const base = serverBase(addr);
  const msg = t => { $('serverMsg').textContent = t; };
  if (!base) return msg('Use the form address:port, for example 192.168.43.10:8000');
  server = base;
  msg('Connecting…');
  try {
    await listWalks();
    localStorage.setItem(SERVER_KEY, addr.trim());
    $('uploadRow').hidden = false;
    msg(`Connected to ${base.slice(7)}.`);
    startLive();
    return true;
  } catch (e) {
    server = null; stopLive(); $('uploadRow').hidden = true; $('walkList').innerHTML = '';
    if (!quiet) msg(`Could not connect: ${e.message}.`);
    return false;
  }
}

async function listWalks() {
  const walks = await call('/walks');
  if (!Array.isArray(walks)) throw new Error('the laptop sent an unexpected walk list');
  const ul = $('walkList');
  ul.innerHTML = walks.length ? '' : '<li class="empty">No walks on the laptop yet. Finish a walk in the app, or upload one below.</li>';
  walks.forEach(w => {
    const li = document.createElement('li');
    const when = Number.isFinite(w.started_ms) ? new Date(w.started_ms).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' }) : esc(w.id);
    const mins = Number.isFinite(w.duration_s) ? `${Math.floor(w.duration_s / 60)}:${String(Math.round(w.duration_s % 60)).padStart(2, '0')} min` : '';
    const maps = Array.isArray(w.targets) && w.targets.length ? w.targets.map(t => esc(nameOf(String(t)))).join(', ') : 'Not analysed yet';
    li.innerHTML = `<div><b>${when}</b><span>${[mins, w.floor_id ? `floor ${esc(w.floor_id)}` : ''].filter(Boolean).join(', ')}</span><small>${maps}</small></div><button>Open</button>`;
    li.querySelector('button').onclick = async () => {
      if (await loadFrom(folderSource(`${server}/walks/${encodeURIComponent(w.id)}/`, `Walk ${w.id}`))) $('openDlg').close();
      else $('serverMsg').textContent = $('status').textContent;
    };
    ul.appendChild(li);
  });
}

async function upload(list) {
  const files = [...list];
  const session = files.find(f => /\.json$/i.test(f.name)), plan = files.find(f => /^image\//.test(f.type));
  const msg = t => { $('serverMsg').textContent = t; };
  if (!session || !plan) return msg('Choose the walk’s session JSON and its plan image together.');
  const form = new FormData();
  form.append('session', session, session.name);
  form.append('plan', plan, plan.name);
  try {
    msg('Uploading…');
    const { id } = await call('/ingest', { method: 'POST', body: form });
    msg(`Uploaded as ${id}. Analysing…`);
    try {
      await call('/analysis/run', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ walk_id: id }) });
      msg(`Uploaded and analysed as ${id}.`);
    } catch (e) { msg(`Uploaded as ${id}. The server did not analyse it (${e.message}), so it opens with quick maps from this walk.`); }
    await listWalks();
  } catch (e) { msg(`Upload failed: ${e.message}.`); }
}

// ---------- live phones: readings the app shares once a second ----------
function startLive() {
  stopLive();
  $('liveSec').hidden = false;
  const tick = async () => {
    if (!server) return;
    if (!document.hidden) {
      try { renderLive((await call('/live')).devices); }
      catch (e) { $('live').innerHTML = `<p class="hint">Live readings unavailable: ${esc(e.message)}.</p>`; }
    }
    liveTimer = setTimeout(tick, LIVE_MS);
  };
  tick();
}
function stopLive() { clearTimeout(liveTimer); liveTimer = null; $('liveSec').hidden = true; }

function liveRow(label, v, b) {
  const band = Number.isFinite(v) ? bandFor(v, b) : null;
  return `<div class="ph-row"><span>${label}</span>${band
    ? `<b>${Math.round(v)}<small>dBm</small></b><span class="lvl"><i style="background:${band.color}"></i>${band.name}</span>`
    : '<span class="none">No reading</span><span></span>'}</div>`;
}
function renderLive(devices) {
  if (!profile) return;   // thresholds not loaded yet
  if (!Array.isArray(devices) || !devices.length) {
    $('live').innerHTML = '<p class="hint">No phone is sharing right now. In the app, turn on Settings, Share live readings.</p>';
    return;
  }
  const wifiB = bands('wifi:'), cellB = bands('cell:');
  $('live').innerHTML = devices.map(d => {
    const age = Number(d.age_s) || 0, stale = age > STALE_S;
    const rows = (d.wifi ? liveRow(`Wi-Fi ${esc(d.wifi.ssid)}`, d.wifi.rssi, wifiB) : '<div class="ph-row"><span>Wi-Fi</span><span class="none">Not connected</span><span></span></div>')
      + (Array.isArray(d.cells) ? d.cells : []).map(c => liveRow(`${esc(c.operator)} <em>${esc(c.mode)}</em>${c.note ? `<small class="note">${esc(c.note)}</small>` : ""}`, c.dbm, cellB)).join('');
    return `<div class="phone${stale ? ' stale' : ''}"><div class="ph-head"><b>${esc(d.device)}</b><span>${stale ? `last seen ${Math.round(age)} s ago` : 'live'}</span></div>${rows}</div>`;
  }).join('');
}

// ---------- wiring ----------
$('openBtn').onclick = () => { $('fileMsg').textContent = ''; $('openDlg').showModal(); };
$('files').onchange = e => openFiles(e.target.files);
$('connectForm').onsubmit = e => { e.preventDefault(); connect($('server').value); };
$('upload').onchange = e => { upload(e.target.files); e.target.value = ''; };
const drop = $('drop');
['dragenter', 'dragover'].forEach(ev => drop.addEventListener(ev, e => { e.preventDefault(); drop.classList.add('over'); }));
['dragleave', 'drop'].forEach(ev => drop.addEventListener(ev, () => drop.classList.remove('over')));
drop.addEventListener('drop', e => { e.preventDefault(); openFiles(e.dataTransfer.files); });
// Dropping files anywhere on the page opens them too
document.addEventListener('dragover', e => { if ([...(e.dataTransfer?.types || [])].includes('Files')) e.preventDefault(); });
document.addEventListener('drop', e => { if (e.target.closest?.('#drop')) return; e.preventDefault(); openFiles(e.dataTransfer?.files); });

// Reconnect to the last laptop, or to this page's own server if it speaks the API
(async () => {
  const saved = localStorage.getItem(SERVER_KEY);
  if (saved) { $('server').value = saved; if (await connect(saved, true)) return; }
  if (location.protocol.startsWith('http') && location.port) {
    try { if ((await (await fetch('/health')).json()).ok) { $('server').value = location.host; connect(location.host, true); } } catch { /* a plain file server */ }
  }
})();
