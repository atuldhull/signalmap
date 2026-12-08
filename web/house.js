// Example two-floor house: made-up readings painted on each floor, a staircase between them, and a walk
// you can follow from above or in first person (W A S D to walk yourself; the stairs climb on their own).
// "Map as you walk" starts from a blank site: walls appear as you come near them and the floor is painted
// with the signal only where you have been, the way a survey builds the map. (A phone cannot see walls
// from signal strength; here they come from the plan and are revealed as you pass.) In first person you
// hold a phone whose screen shows the reading where you stand.
// Thresholds and colours come from contracts/profiles_v1.json, as on the dashboard.
// Coordinates: x east (m), z south (m, like y on the plan), y up.
import * as THREE from 'three';
import { OrbitControls } from './vendor/three/OrbitControls.js';

const W = 24, D = 14, FH = 3.2, SLAB = 0.2, WALL_H = 2.8, RAIL_H = 1.0, EYE = 1.6, STEP = 0.45, BODY_R = 0.3;
const STAIR = { x0: 16, x1: 21, z0: 6, z1: 8 };   // climbs east, from the ground hall to the upper landing
const COLORS = ['#2c7bb6', '#abd9e9', '#ffffbf', '#fdae61', '#d7191c'];
const WALL = 0xf6f4f0, INK = 0x1b1f3b, TEAL = 0x0f766e;
const $ = id => document.getElementById(id);
if (window.top !== window.self) document.querySelector('.note a')?.remove();   // shown inside the site's 3D tab: no way back to leave

// ---- the house: wall segments [x0, z0, x1, z1] per floor (doors are the gaps) ----
const seg = (x0, z0, x1, z1, kind = 'wall') => ({ a: [x0, z0], b: [x1, z1], kind });
const outer = level => [seg(0, 0, W, 0, 'outer'), seg(W, 0, W, D, 'outer'), seg(0, D, W, D, 'outer'),
  ...(level === 0 ? [seg(0, 0, 0, 6, 'outer'), seg(0, 8, 0, D, 'outer')] : [seg(0, 0, 0, D, 'outer')])];
const WALLS = [
  [...outer(0),
    seg(0, 6, 3, 6), seg(4, 6, 10, 6), seg(11, 6, 16, 6), seg(0, 8, 5, 8), seg(6, 8, 11, 8), seg(12, 8, 16, 8),
    seg(8, 0, 8, 6), seg(8, 8, 8, 14), seg(16, 0, 16, 2), seg(16, 3, 16, 6), seg(16, 8, 16, 11), seg(16, 12, 16, 14),
    seg(16, 6, 21, 6), seg(16, 8, 21, 8), seg(21, 6, 21, 8)],
  [...outer(1),
    seg(21, 0, 21, 2), seg(21, 3, 21, 6), seg(21, 8, 21, 11), seg(21, 12, 21, 14), seg(8, 0, 8, 3), seg(8, 4, 8, 14),
    seg(8, 7, 16, 7), seg(16, 6, 21, 6, 'rail'), seg(16, 8, 21, 8, 'rail'), seg(16, 6, 16, 8, 'rail')],
];
const ROOMS = [
  [['Living room', 0, 0, 8, 6], ['Kitchen', 8, 0, 16, 6], ['Hall', 0, 6, 16, 8], ['Bedroom', 0, 8, 8, 14], ['Bathroom', 8, 8, 16, 14],
    ['Dining room', 16, 0, 24, 6], ['Garage', 16, 8, 24, 14], ['Back hall', 21, 6, 24, 8]],
  [['Study', 0, 0, 8, 14], ['Bedroom 2', 8, 0, 21, 7], ['Bedroom 3', 8, 7, 21, 14], ['Landing', 21, 0, 24, 14]],
];
// The walk: in at the front door, a look into the bedroom, along the hall, up the stairs, into the study.
const ROUTE = [[0.6, 7], [5.5, 7], [5.5, 10.5], [5.5, 7], [15.4, 7], [21.4, 7], [22.6, 5], [22.6, 2.5], [19.5, 2.5], [12, 3.5], [8.5, 3.5], [4, 3.5]];

// ---- made-up radio: distance loss plus a loss for every wall (and floor) in the way ----
const AP = { x: 3, z: 2, level: 0 }, TOWER = { x: 75, z: 4 };
function crossings(level, x0, z0, x1, z1) {
  let n = 0, outerHit = 0;
  for (const w of WALLS[level]) {
    if (w.kind === 'rail') continue;
    const [ax, az] = w.a, [bx, bz] = w.b, d = (x1 - x0) * (bz - az) - (z1 - z0) * (bx - ax);
    if (!d) continue;
    const t = ((ax - x0) * (bz - az) - (az - z0) * (bx - ax)) / d, u = ((ax - x0) * (z1 - z0) - (az - z0) * (x1 - x0)) / d;
    if (t > 0 && t < 1 && u >= 0 && u <= 1) { if (w.kind === 'outer') outerHit++; else n++; }
  }
  return { inner: n, outer: outerHit };
}
function signal(kind, x, z, level) {
  if (kind === 'wifi') {
    const d = Math.max(1, Math.hypot(x - AP.x, z - AP.z, (level - AP.level) * FH)), c = crossings(AP.level, AP.x, AP.z, x, z);
    return -34 - 28 * Math.log10(d) - 4 * c.inner - (level !== AP.level ? 15 : 0);
  }
  const d = Math.hypot(x - TOWER.x, z - TOWER.z), c = crossings(level, TOWER.x, TOWER.z, x, z);
  return -36 - 30 * Math.log10(d) - 7 * c.outer - 3 * c.inner - (level === 0 ? 6 : 0);
}

let profile, kind = 'cell';
function bands() {
  if (kind === 'wifi') {
    const p = profile.wifi_rssi;
    return [[p.excellent, 'Excellent'], [p.good, 'Good'], [p.fair, 'Fair'], [p.unusable, 'Poor'], [-Infinity, 'Unusable']]
      .map(([min, name], i) => ({ min, name, color: COLORS[i] }));
  }
  const p = profile.nr_ss_rsrp;
  return [[p.excellent, 'Excellent'], [p.good, 'Good'], [p.fair, 'Fair'], [-Infinity, 'Limited or none']]
    .map(([min, name], i) => ({ min, name, color: [COLORS[0], COLORS[1], COLORS[3], COLORS[4]][i] }));
}
const bandOf = v => bands().find(b => v >= b.min);
const inStair = (x, z) => x >= STAIR.x0 && x <= STAIR.x1 && z >= STAIR.z0 && z <= STAIR.z1;
// height of the stair treads at x (follows the step tops, so feet stay on the steps)
const rampAt = x => Math.min(FH, Math.floor((Math.min(Math.max(x, STAIR.x0), STAIR.x1 - 1e-6) - STAIR.x0) / ((STAIR.x1 - STAIR.x0) / 16) + 1) * FH / 16);
const roomAt = (x, z, level) => ROOMS[level].find(([, a, b, c, d]) => x >= a && x < c && z >= b && z < d)?.[0] ?? '';

// ---- scene ----
const stage = $('stage');
const renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
renderer.setPixelRatio(Math.min(devicePixelRatio, 2));
renderer.outputColorSpace = THREE.SRGBColorSpace;
renderer.shadowMap.enabled = true; renderer.shadowMap.type = THREE.PCFSoftShadowMap;
stage.prepend(renderer.domElement);
const scene = new THREE.Scene();
scene.add(new THREE.HemisphereLight(0xffffff, 0x9aa4b2, 1.35));
const fill = new THREE.AmbientLight(0xffffff, 0);   // indoors (first person) the walls face away from the sun: lift them
scene.add(fill);
const sun = new THREE.DirectionalLight(0xffffff, 2.0);
sun.position.set(-6, 30, 26); sun.target.position.set(W / 2, 0, D / 2);
sun.castShadow = true; sun.shadow.mapSize.set(2048, 2048); sun.shadow.bias = -0.0004; sun.shadow.normalBias = 0.02;
Object.assign(sun.shadow.camera, { left: -22, right: 22, top: 22, bottom: -22, near: 1, far: 90 });
scene.add(sun, sun.target);
const camera = new THREE.PerspectiveCamera(45, 1, 0.05, 400);
const orbit = new OrbitControls(camera, renderer.domElement);
orbit.enableDamping = true; orbit.maxPolarAngle = Math.PI * 0.47; orbit.minDistance = 6; orbit.maxDistance = 90;
camera.position.set(W / 2 - 8, 26, D + 20); orbit.target.set(W / 2, 1.5, D / 2);

const wallMat = new THREE.MeshStandardMaterial({ color: WALL, roughness: 0.85 });
const capMat = new THREE.MeshStandardMaterial({ color: INK, roughness: 0.6 });
const slabMat = new THREE.MeshStandardMaterial({ color: 0xffffff, roughness: 1 });
const floors = [new THREE.Group(), new THREE.Group()];
floors[1].position.y = FH;
scene.add(...floors);
const shade = m => { m.castShadow = m.receiveShadow = true; return m; };

// floor surfaces carrying the heatmap (the upper one has the stairwell cut out)
const PX = 12;   // heatmap pixels per metre
const canvas = () => { const c = document.createElement('canvas'); c.width = W * PX; c.height = D * PX; return c; };
const full = [canvas(), canvas()];   // the whole floor's signal
const heat = [canvas(), canvas()];   // what is shown: all of it, or only where the walk has been
const heatTex = heat.map(c => { const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace; t.anisotropy = 8; return t; });
const ground = shade(new THREE.Mesh(new THREE.BoxGeometry(W, 0.3, D), slabMat));
ground.position.set(W / 2, -0.15, D / 2);
const g0 = shade(new THREE.Mesh(new THREE.PlaneGeometry(W, D), new THREE.MeshBasicMaterial({ map: heatTex[0], toneMapped: false })));
g0.rotation.x = -Math.PI / 2; g0.position.set(W / 2, 0.002, D / 2);
floors[0].add(ground, g0);
const plate = new THREE.Shape([[0, 0], [W, 0], [W, -D], [0, -D]].map(([x, y]) => new THREE.Vector2(x, y)));
plate.holes.push(new THREE.Path([[STAIR.x0, -STAIR.z0], [STAIR.x0, -STAIR.z1], [STAIR.x1, -STAIR.z1], [STAIR.x1, -STAIR.z0]].map(([x, y]) => new THREE.Vector2(x, y))));
const slab1 = shade(new THREE.Mesh(new THREE.ExtrudeGeometry(plate, { depth: SLAB, bevelEnabled: false }), slabMat));
slab1.rotation.x = -Math.PI / 2; slab1.position.y = -SLAB;
const topGeo = new THREE.ShapeGeometry(plate), uv = topGeo.attributes.uv, pos = topGeo.attributes.position;
for (let i = 0; i < uv.count; i++) uv.setXY(i, pos.getX(i) / W, 1 + pos.getY(i) / D);
const g1 = shade(new THREE.Mesh(topGeo, new THREE.MeshBasicMaterial({ map: heatTex[1], toneMapped: false })));
g1.rotation.x = -Math.PI / 2; g1.position.y = 0.002;
floors[1].add(slab1, g1);

// walls (ground ones stop under the upper slab), railings round the stairwell, and the steps
WALLS.forEach((list, level) => list.forEach(w => {
  const [ax, az] = w.a, [bx, bz] = w.b, len = Math.hypot(bx - ax, bz - az);
  const h = w.kind === 'rail' ? RAIL_H : level === 0 ? FH - SLAB : WALL_H, t = w.kind === 'outer' ? 0.3 : w.kind === 'rail' ? 0.08 : 0.16;
  const wm = wallMat.clone(), cm = capMat.clone();
  const m = shade(new THREE.Mesh(new THREE.BoxGeometry(len + t, h, t), wm));
  const cap = new THREE.Mesh(new THREE.BoxGeometry(len + t + 0.01, 0.05, t + 0.01), cm);
  cap.position.y = h / 2 + 0.025; m.add(cap);
  const skirting = new THREE.Mesh(new THREE.BoxGeometry(len + t + 0.02, 0.1, t + 0.04), cm);   // edge where wall meets floor
  skirting.position.y = -h / 2 + 0.05; m.add(skirting);
  m.position.set((ax + bx) / 2, h / 2, (az + bz) / 2);
  m.rotation.y = -Math.atan2(bz - az, bx - ax);
  floors[level].add(m);
  Object.assign(w, { y0: level * FH, y1: level * FH + h, t, level, mesh: m, mats: [wm, cm], seen: 0 });
}));
const stairs = new THREE.Group();
scene.add(stairs);
const N_STEPS = 16, run = (STAIR.x1 - STAIR.x0) / N_STEPS;
for (let i = 0; i < N_STEPS; i++) {
  const h = ((i + 1) * FH) / N_STEPS;
  const s = shade(new THREE.Mesh(new THREE.BoxGeometry(run, h, STAIR.z1 - STAIR.z0 - 0.3), new THREE.MeshStandardMaterial({ color: i % 2 ? 0xe9e6e0 : 0xf3f1ec, roughness: 0.8 })));
  s.position.set(STAIR.x0 + (i + 0.5) * run, h / 2, (STAIR.z0 + STAIR.z1) / 2);
  stairs.add(s);
}

// the walker (hidden in first person) and its dotted route
const walker = new THREE.Group();
const body = shade(new THREE.Mesh(new THREE.CapsuleGeometry(0.22, 0.85, 6, 14), new THREE.MeshStandardMaterial({ color: TEAL, roughness: 0.5 })));
body.position.y = 0.66;
const head = shade(new THREE.Mesh(new THREE.SphereGeometry(0.19, 20, 14), new THREE.MeshStandardMaterial({ color: 0xffffff, roughness: 0.4 })));
head.position.y = 1.45;
walker.add(body, head);
scene.add(walker);

function paint() {
  const b = bands();
  full.forEach((c, level) => {
    const ctx = c.getContext('2d');
    for (let py = 0; py < c.height; py++) for (let px = 0; px < c.width; px++) {
      const x = (px + 0.5) / PX, z = (py + 0.5) / PX;
      ctx.fillStyle = level === 1 && inStair(x, z) ? '#ffffff' : b.find(q => signal(kind, x, z, level) >= q.min).color;
      ctx.fillRect(px, py, 1, 1);
    }
  });
  showMap();
  $('key').innerHTML = `<b>${kind === 'wifi' ? 'Wi-Fi RSSI' : 'Mobile RSRP'}</b>` + b.map(q => `<div><i style="background:${q.color}"></i>${q.name}${Number.isFinite(q.min) ? ` (from ${q.min} dBm)` : ''}</div>`).join('');
}

// ---- mapping as you walk: paint near the walker (inside the room it is in), reveal walls it passes ----
const SEE_M = 1.8, WALL_SEE_M = 3.5, MINT_C = new THREE.Color(0x7fd3c7), WALL_C = new THREE.Color(WALL), INK_C = new THREE.Color(INK);
let mapping = true, trail = [], walkedM = 0, upperSeen = false, stairsSeen = false;
function stamp([x, z, level]) {
  const ctx = heat[level].getContext('2d'), room = ROOMS[level].find(([, a, b, c, d]) => x >= a && x < c && z >= b && z < d);
  ctx.save();
  ctx.beginPath();
  if (room && !inStair(x, z)) { ctx.rect(room[1] * PX, room[2] * PX, (room[3] - room[1]) * PX, (room[4] - room[2]) * PX); ctx.clip(); ctx.beginPath(); }
  ctx.arc(x * PX, z * PX, SEE_M * PX, 0, Math.PI * 2);
  ctx.clip();
  ctx.drawImage(full[level], 0, 0);
  ctx.restore();
  heatTex[level].needsUpdate = true;
}
function showMap() {
  heat.forEach((c, level) => {
    const ctx = c.getContext('2d');
    ctx.fillStyle = '#e8e4dc'; ctx.fillRect(0, 0, c.width, c.height);   // not measured yet: plain grey
    if (!mapping) ctx.drawImage(full[level], 0, 0);
    heatTex[level].needsUpdate = true;
  });
  if (mapping) trail.forEach(stamp);
}
function setWall(w, a) {   // a: 0 hidden … 1 shown; a fresh wall flashes mint, then settles
  w.mesh.visible = a > 0.01;
  const [wm, cm] = w.mats, glass = a < 1;
  wm.transparent = cm.transparent = glass; wm.opacity = cm.opacity = a; wm.depthWrite = cm.depthWrite = !glass;
  const flash = mapping ? Math.max(0, 1 - (performance.now() - (w.seenAt || 0)) / 900) : 0;
  wm.color.copy(WALL_C).lerp(MINT_C, flash); cm.color.copy(INK_C).lerp(MINT_C, flash);
}
function resetMap() {
  trail = []; walkedM = 0; upperSeen = stairsSeen = false;
  WALLS.flat().forEach(w => { w.seen = mapping ? 0 : 1; w.seenAt = 0; setWall(w, w.seen); });
  showMap();
}
function mapTick(dt, level) {
  const at = [player.x, player.z, level], prev = trail[trail.length - 1];
  if (!prev || Math.hypot(at[0] - prev[0], at[1] - prev[1]) > 0.25 || prev[2] !== level) {
    if (prev && prev[2] === level) walkedM += Math.hypot(at[0] - prev[0], at[1] - prev[1]);
    trail.push(at); if (mapping) stamp(at);
  }
  if (level === 1) upperSeen = true;
  if (Math.hypot(Math.max(STAIR.x0 - player.x, 0, player.x - STAIR.x1), Math.max(STAIR.z0 - player.z, 0, player.z - STAIR.z1)) < WALL_SEE_M) stairsSeen = true;
  stairs.visible = !mapping || stairsSeen;
  updateFloors();
  for (const w of WALLS.flat()) {
    if (mapping && w.seen === 0 && Math.abs(player.y - w.level * FH) < 2) {
      const [ax, az] = w.a, [bx, bz] = w.b, dx = bx - ax, dz = bz - az;
      const u = Math.min(1, Math.max(0, ((player.x - ax) * dx + (player.z - az) * dz) / (dx * dx + dz * dz)));
      if (Math.hypot(player.x - ax - u * dx, player.z - az - u * dz) < WALL_SEE_M) { w.seen = 0.02; w.seenAt = performance.now(); }
    }
    if (w.seen > 0 && w.seen < 1) w.seen = Math.min(1, w.seen + dt * 2.5);
    if (w.seen > 0 && (w.seen < 1 || performance.now() - w.seenAt < 1000)) setWall(w, w.seen);
  }
}

// ---- the phone in your hand (first person): its screen shows the reading where you stand ----
const phoneCanvas = document.createElement('canvas');
phoneCanvas.width = 300; phoneCanvas.height = 620;
const phoneTex = new THREE.CanvasTexture(phoneCanvas);
phoneTex.colorSpace = THREE.SRGBColorSpace; phoneTex.anisotropy = 8;
const rig = new THREE.Group();
const phone = new THREE.Group();
phone.add(new THREE.Mesh(new THREE.BoxGeometry(0.078, 0.16, 0.009), new THREE.MeshStandardMaterial({ color: 0x1b1f3b, roughness: 0.35, metalness: 0.2 })));
const screen = new THREE.Mesh(new THREE.PlaneGeometry(0.07, 0.146), new THREE.MeshBasicMaterial({ map: phoneTex, toneMapped: false }));
screen.position.z = 0.0047; phone.add(screen);
const skin = new THREE.MeshStandardMaterial({ color: 0xc68a63, roughness: 0.7 });
const palm = new THREE.Mesh(new THREE.BoxGeometry(0.085, 0.07, 0.028), skin); palm.position.set(0.004, -0.085, -0.016);
const thumb = new THREE.Mesh(new THREE.CapsuleGeometry(0.011, 0.045, 4, 8), skin); thumb.position.set(0.045, -0.078, 0.006); thumb.rotation.z = 0.7;
const fingers = [0, 1, 2].map(i => { const f = new THREE.Mesh(new THREE.CapsuleGeometry(0.009, 0.03, 4, 8), skin); f.position.set(-0.05, -0.045 - i * 0.02, -0.002); f.rotation.z = Math.PI / 2; return f; });
const sleeve = new THREE.Mesh(new THREE.CylinderGeometry(0.035, 0.04, 0.2, 16), new THREE.MeshStandardMaterial({ color: TEAL, roughness: 0.8 }));
sleeve.position.set(0.01, -0.2, -0.05); sleeve.rotation.x = 0.9;
phone.add(palm, thumb, ...fingers, sleeve);
phone.rotation.set(0.12, -0.14, 0.03);
rig.add(phone);
rig.position.set(0.12, -0.12, -0.27);
camera.add(rig);
scene.add(camera);
let shownOnPhone = '';
function drawPhone(v, b, where) {
  const key = `${kind}|${v}|${where}|${Math.round(walkedM)}|${mapping}`;
  if (key === shownOnPhone) return;
  shownOnPhone = key;
  const c = phoneCanvas.getContext('2d'), Wd = c.canvas.width, list = bands(), rank = list.length - 1 - list.indexOf(b);
  c.fillStyle = '#ffffff'; c.fillRect(0, 0, Wd, c.canvas.height);
  c.fillStyle = b.color; c.fillRect(0, 0, Wd, 330);
  const dark = ['#2c7bb6', '#d7191c'].includes(b.color);
  c.fillStyle = dark ? '#ffffff' : '#1b1f3b';
  c.font = '600 22px Barlow, sans-serif'; c.fillText('SignalMap', 22, 42);
  c.font = '500 26px Barlow, sans-serif'; c.fillText(kind === 'wifi' ? 'Wi-Fi Home-Net' : 'Jio', 22, 104);
  c.font = '700 96px Barlow, sans-serif'; c.fillText(String(v), 18, 212);
  c.font = '500 26px Barlow, sans-serif'; c.fillText('dBm', 22, 250);
  c.font = '700 34px Barlow, sans-serif'; c.fillText(b.name, 22, 305);
  for (let i = 0; i < 4; i++) {   // signal bars
    c.fillStyle = i < rank + (list.length === 4 ? 1 : 0) ? (dark ? '#ffffff' : '#1b1f3b') : (dark ? 'rgba(255,255,255,.2)' : 'rgba(27,31,59,.18)');
    c.fillRect(Wd - 110 + i * 22, 120 - (i + 1) * 18, 14, (i + 1) * 18);
  }
  c.fillStyle = '#1b1f3b'; c.font = '600 30px Barlow, sans-serif'; c.fillText(where.replace(' floor', ''), 22, 384);
  c.fillStyle = '#4b5170'; c.font = '500 26px Barlow, sans-serif';
  c.fillText(mapping ? `Mapping · ${Math.round(walkedM)} m walked` : `${Math.round(walkedM)} m walked`, 22, 428);
  c.fillStyle = '#eef1f4'; c.fillRect(22, 462, Wd - 44, 126);
  c.fillStyle = '#1b1f3b'; c.font = '500 27px Barlow, sans-serif';
  const say = ['Excellent', 'Good'].includes(b.name) ? ['Good for calls', 'and video.'] : b.name === 'Fair' ? ['Usable, may', 'slow down.'] : ['Weak here:', 'calls may drop.'];
  say.forEach((t, i) => c.fillText(t, 38, 512 + i * 38));
  phoneTex.needsUpdate = true;
}

// ---- moving about: highest floor under you that you can step onto; walls block ----
const player = { x: ROUTE[0][0], z: ROUTE[0][1], y: 0, yaw: 0, pitch: 0 };
function groundAt(x, z, y) {
  let g = 0;
  if (inStair(x, z)) { const r = rampAt(x); if (r <= y + STEP) g = Math.max(g, r); }
  if (!inStair(x, z) && FH <= y + STEP) g = FH;
  return g;
}
function blocked(x, z, y) {
  if (x < 0.2 || z < 0.2 || x > W - 0.2 || z > D - 0.2) return true;
  if (inStair(x, z) && rampAt(x) > y + STEP) return true;   // under the stairs
  for (const list of WALLS) for (const w of list) {
    if (w.y1 < y + 0.3 || w.y0 > y + 1.7) continue;
    const [ax, az] = w.a, [bx, bz] = w.b, dx = bx - ax, dz = bz - az, L2 = dx * dx + dz * dz;
    const u = Math.min(1, Math.max(0, ((x - ax) * dx + (z - az) * dz) / L2));
    if (Math.hypot(x - ax - u * dx, z - az - u * dz) < BODY_R + w.t / 2) return true;
  }
  return false;
}
function moveBy(dx, dz) {   // slide along walls: try both axes, then each
  if (!blocked(player.x + dx, player.z + dz, player.y)) { player.x += dx; player.z += dz; }
  else if (!blocked(player.x + dx, player.z, player.y)) player.x += dx;
  else if (!blocked(player.x, player.z + dz, player.y)) player.z += dz;
}

// ---- views and the guided walk ----
let fp = false, walking = false, leg = 1, lookYaw = 0;
const keys = new Set();
function setView(first) {
  fp = first;
  $('vOver').setAttribute('aria-pressed', String(!fp)); $('vFp').setAttribute('aria-pressed', String(fp));
  document.body.classList.toggle('fp', fp);
  orbit.enabled = !fp; walker.visible = !fp; rig.visible = fp; fill.intensity = fp ? 0.6 : 0;
  if (!fp) { camera.position.set(W / 2 - 8, 26, D + 20); orbit.target.set(W / 2, 1.5, D / 2); }
  camera.fov = fp ? 72 : 45; camera.updateProjectionMatrix();
  $('floorsSeg').style.visibility = fp ? 'hidden' : '';
  if (fp) { setFloors(true); player.pitch = -0.3;   // look a little down, at the floor being mapped
    player.yaw = Math.atan2(-(ROUTE[leg][0] - player.x), -(ROUTE[leg][1] - player.z)); }
  $('help').innerHTML = fp ? 'Drag to look around · <kbd>W</kbd><kbd>A</kbd><kbd>S</kbd><kbd>D</kbd> or arrows to walk · the stairs climb on their own'
    : 'Press <kbd>Walk the route</kbd>: the house is mapped as you walk · drag to turn · scroll to zoom';
}
let floorsBoth = true;
function updateFloors() { floors[1].visible = floorsBoth && (!mapping || upperSeen); }
function setFloors(both) {
  floorsBoth = both; updateFloors();
  $('fBoth').setAttribute('aria-pressed', String(both)); $('fGround').setAttribute('aria-pressed', String(!both));
}
function setWalking(on) {
  walking = on;
  if (on && leg >= ROUTE.length) { Object.assign(player, { x: ROUTE[0][0], z: ROUTE[0][1], y: 0 }); leg = 1; resetMap(); }
  $('walk').textContent = on ? 'Pause' : leg >= ROUTE.length ? 'Walk it again' : 'Walk the route';
}
$('vOver').onclick = () => setView(false);
$('vFp').onclick = () => setView(true);
$('fBoth').onclick = () => setFloors(true);
$('fGround').onclick = () => setFloors(false);
$('walk').onclick = () => setWalking(!walking);
$('target').onchange = e => { kind = e.target.value; paint(); };
function setMapping(on) {
  mapping = on;
  $('mReveal').setAttribute('aria-pressed', String(on)); $('mWhole').setAttribute('aria-pressed', String(!on));
  if (on) { Object.assign(player, { x: ROUTE[0][0], z: ROUTE[0][1], y: 0 }); leg = 1; setWalking(false); }
  resetMap(); updateFloors();
}
$('mReveal').onclick = () => setMapping(true);
$('mWhole').onclick = () => setMapping(false);
addEventListener('keydown', e => {
  if (!fp || e.target.tagName === 'SELECT') return;
  const k = { KeyW: 'f', ArrowUp: 'f', KeyS: 'b', ArrowDown: 'b', KeyA: 'l', ArrowLeft: 'l', KeyD: 'r', ArrowRight: 'r' }[e.code];
  if (k) { keys.add(k); e.preventDefault(); if (walking) setWalking(false); }
});
addEventListener('keyup', e => keys.clear());
let drag = null;
renderer.domElement.addEventListener('pointerdown', e => { if (fp) { drag = [e.clientX, e.clientY]; renderer.domElement.setPointerCapture(e.pointerId); } });
renderer.domElement.addEventListener('pointermove', e => {
  if (!fp || !drag) return;
  player.yaw -= (e.clientX - drag[0]) * 0.005; player.pitch = Math.max(-1.2, Math.min(1.2, player.pitch - (e.clientY - drag[1]) * 0.005));
  lookYaw = 0; drag = [e.clientX, e.clientY];
});
renderer.domElement.addEventListener('pointerup', () => { drag = null; });

function size() {
  const w = stage.clientWidth, h = stage.clientHeight;
  renderer.setSize(w, h); camera.aspect = w / h; camera.updateProjectionMatrix();
}
new ResizeObserver(size).observe(stage);

let last = 0;
renderer.setAnimationLoop(now => {
  const dt = Math.min(0.05, (now - (last || now)) / 1000); last = now;
  if (walking && leg < ROUTE.length) {            // follow the route at walking pace
    const [tx, tz] = ROUTE[leg], dx = tx - player.x, dz = tz - player.z, d = Math.hypot(dx, dz), s = 1.4 * dt;
    if (d <= s) { player.x = tx; player.z = tz; if (++leg >= ROUTE.length) setWalking(false); }
    else { player.x += (dx / d) * s; player.z += (dz / d) * s; }
    if (d > 0.01) {   // face where we're going, turning smoothly
      const want = Math.atan2(-dx, -dz); let diff = want - player.yaw;
      diff = Math.atan2(Math.sin(diff), Math.cos(diff)); player.yaw += diff * Math.min(1, dt * 5);
    }
  } else if (fp && keys.size) {
    const f = (keys.has('f') ? 1 : 0) - (keys.has('b') ? 1 : 0), r = (keys.has('r') ? 1 : 0) - (keys.has('l') ? 1 : 0), s = 2.2 * dt;
    const sx = -Math.sin(player.yaw), sz = -Math.cos(player.yaw);
    moveBy((f * sx - r * sz) * s, (f * sz + r * sx) * s);
  }
  const g = groundAt(player.x, player.z, player.y);
  player.y += (g - player.y) * Math.min(1, dt * 14);
  walker.position.set(player.x, player.y, player.z); walker.rotation.y = player.yaw;

  const stepPhase = (walkedM + Math.hypot(player.x - (trail.at(-1)?.[0] ?? player.x), player.z - (trail.at(-1)?.[1] ?? player.z))) * 5.5;
  if (fp) {
    camera.position.set(player.x, player.y + EYE + Math.sin(stepPhase) * 0.012, player.z);
    camera.rotation.set(player.pitch, player.yaw, 0, 'YXZ');
    rig.position.set(0.15 + Math.sin(stepPhase / 2) * 0.006, -0.16 + Math.abs(Math.sin(stepPhase / 2)) * 0.006, -0.38);
  } else orbit.update();

  if (!profile) return renderer.render(scene, camera);
  const level = player.y > FH / 2 + 0.2 ? 1 : 0, v = Math.round(signal(kind, player.x, player.z, level)), b = bandOf(v);
  mapTick(dt, level);
  const where = inStair(player.x, player.z) ? 'Stairs' : `${level ? 'Upper floor' : 'Ground floor'} · ${roomAt(player.x, player.z, level) || 'Hall'}`;
  if (fp) drawPhone(v, b, where);
  $('where').textContent = where;
  $('val').innerHTML = `${v}<small>dBm</small>`;
  $('band').innerHTML = `<i style="background:${b.color}"></i>${b.name}`;
  renderer.render(scene, camera);
});

profile = await (await fetch('../contracts/profiles_v1.json')).json();
await document.fonts.load('700 40px Barlow');
paint();
resetMap();
size();
setView(false);
