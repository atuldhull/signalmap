// 3D view of the floor as a cut-away house: walls at room height, the signal heatmap painted on the floor.
// "Signal terrain" mode raises a smooth surface whose height is the signal strength (weak areas are low
// ground); "Blocks" mode raises one column per 2 m square instead. Both turn the walls to glass.
// Unvisited squares get no surface and no column: no data, no verdict.
// Coordinates: three.js x = floor x (m), z = floor y (m, downwards on the plan), y = up.
import * as THREE from 'three';
import { OrbitControls } from './vendor/three/OrbitControls.js';

const MAX_H = 7;                 // terrain height for the strongest signal on the scale
const WALL_H = 2.6, WALL_T = 0.16, OUTER_T = 0.3;
const S = 4;                     // terrain mesh subdivisions per analysis square
const FLY_MS = 800, PULSE_MS = 1400;
const INK = 0x1b1f3b, MINT = 0x7fd3c7, TEAL = 0x0f766e, WALL = 0xf6f4f0;

export function createTerrain(el) {
  const renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = THREE.PCFSoftShadowMap;
  el.appendChild(renderer.domElement);

  const scene = new THREE.Scene();
  scene.add(new THREE.HemisphereLight(0xffffff, 0x9aa4b2, 1.35));
  const sun = new THREE.DirectionalLight(0xffffff, 2.1);
  sun.castShadow = true;
  sun.shadow.mapSize.set(2048, 2048);
  sun.shadow.radius = 5;
  sun.shadow.bias = -0.0004;
  sun.shadow.normalBias = 0.02;
  scene.add(sun, sun.target);

  const camera = new THREE.PerspectiveCamera(38, 1, 0.1, 2000);
  const controls = new OrbitControls(camera, renderer.domElement);
  controls.enableDamping = true;
  controls.maxPolarAngle = Math.PI * 0.47;   // never look from under the floor
  controls.minDistance = 5;

  // ---- helpers reused for every walk ----
  const marker = new THREE.LineSegments(new THREE.EdgesGeometry(new THREE.BoxGeometry(1, 1, 1)), new THREE.LineBasicMaterial({ color: INK }));
  const water = new THREE.Mesh(new THREE.PlaneGeometry(1, 1), new THREE.MeshStandardMaterial(
    { color: MINT, transparent: true, opacity: 0.42, depthWrite: false, side: THREE.DoubleSide, roughness: 0.15 }));
  water.rotation.x = -Math.PI / 2;
  const walker = new THREE.Group();
  const person = new THREE.Group();
  const bodyMat = new THREE.MeshStandardMaterial({ color: TEAL, roughness: 0.5 });
  const body = new THREE.Mesh(new THREE.CapsuleGeometry(0.22, 0.85, 6, 14), bodyMat);
  body.position.y = 0.66;
  const head = new THREE.Mesh(new THREE.SphereGeometry(0.19, 20, 14), new THREE.MeshStandardMaterial({ color: 0xffffff, roughness: 0.4 }));
  head.position.y = 1.45;
  [body, head].forEach(m => { m.castShadow = true; person.add(m); });
  const pulseMat = new THREE.MeshBasicMaterial({ color: TEAL, transparent: true, opacity: 0.9, side: THREE.DoubleSide, depthWrite: false });
  const pulse = new THREE.Mesh(new THREE.RingGeometry(0.9, 1.25, 48), pulseMat);
  pulse.rotation.x = -Math.PI / 2;
  person.scale.setScalar(1.7);   // a little larger than life, so it reads at building scale
  walker.add(person, pulse);
  [marker, water, walker].forEach(o => { o.visible = false; scene.add(o); });

  const ray = new THREE.Raycaster(), pointer = new THREE.Vector2(), v3 = new THREE.Vector3();
  const reduceMotion = matchMedia('(prefers-reduced-motion: reduce)').matches;
  let group = null, mode = 'house', floorMesh = null, heatMesh = null, heatTex = null, rampTex = null;
  let surface = null, skirt = null, nodes = null, grid = null, wallMat = null, walls = [], labels = [];
  let columns = null, cols = [], rampBytes = null;
  const m4 = new THREE.Matrix4(), q4 = new THREE.Quaternion(), sc = new THREE.Vector3(), p3 = new THREE.Vector3(), col = new THREE.Color();
  let hoverCb = null, clickCb = null, home = null, fly = null, markXY = null, walkAt = null, tNow = null;
  let cutY = null, last = 0, down = null;

  function size() {
    const w = el.clientWidth || 1, h = el.clientHeight || 1;
    renderer.setSize(w, h, false);
    renderer.domElement.style.width = w + 'px'; renderer.domElement.style.height = h + 'px';
    camera.aspect = w / h; camera.updateProjectionMatrix();
  }
  new ResizeObserver(size).observe(el);

  function dispose(o) {
    o.traverse(n => {
      n.geometry?.dispose();
      [].concat(n.material || []).forEach(m => { m.map?.dispose(); m.dispose(); });
    });
  }

  // ---- signal terrain: a smooth surface over visited squares, with skirts down to the floor ----
  function buildSurface({ g, nx, ny, visited, t }, sample) {
    const NX = nx * S + 1, NY = ny * S + 1;
    const vis = (i, j) => i >= 0 && j >= 0 && i < nx && j < ny && visited[j * nx + i] === 1;
    const idx = new Int32Array(NX * NY).fill(-1), pos = [], uv = [], full = [], reach = [];
    for (let J = 0; J < NY; J++) for (let I = 0; I < NX; I++) {
      const is = I % S === 0 ? [I / S - 1, I / S] : [Math.floor(I / S)];
      const js = J % S === 0 ? [J / S - 1, J / S] : [Math.floor(J / S)];
      let tMin = Infinity, any = false;
      for (const i of is) for (const j of js) if (vis(i, j)) { any = true; tMin = Math.min(tMin, t[j * nx + i]); }
      if (!any) continue;
      const x = (I / S) * g, z = (J / S) * g, n = sample(x, z);
      if (!Number.isFinite(n)) continue;
      idx[J * NX + I] = full.length;
      pos.push(x, 0, z); uv.push(Math.min(0.999, Math.max(0, n)), 0.5);
      full.push(Math.max(0.03, n) * MAX_H); reach.push(tMin);
    }
    const node = (I, J) => idx[J * NX + I];
    const index = [], sPos = [], sUv = [], sRef = [], sIndex = [];
    const strip = (a, b) => {               // vertical wall from the surface edge a→b down to the floor
      if (a < 0 || b < 0) return;
      const base = sPos.length / 3;
      for (const top of [true, false]) for (const n of [a, b]) { sPos.push(pos[n * 3], 0, pos[n * 3 + 2]); sUv.push(uv[n * 2], 0.5); sRef.push(top ? n : -1); }
      sIndex.push(base, base + 2, base + 1, base + 1, base + 2, base + 3);
    };
    for (let j = 0; j < ny; j++) for (let i = 0; i < nx; i++) {
      if (!vis(i, j)) continue;
      for (let b = 0; b < S; b++) for (let a = 0; a < S; a++) {
        const I = i * S + a, J = j * S + b, p00 = node(I, J), p10 = node(I + 1, J), p01 = node(I, J + 1), p11 = node(I + 1, J + 1);
        if (p00 >= 0 && p10 >= 0 && p01 >= 0 && p11 >= 0) index.push(p00, p01, p10, p10, p01, p11);
      }
      for (let a = 0; a < S; a++) {
        if (!vis(i, j - 1)) strip(node(i * S + a, j * S), node(i * S + a + 1, j * S));
        if (!vis(i, j + 1)) strip(node(i * S + a, (j + 1) * S), node(i * S + a + 1, (j + 1) * S));
        if (!vis(i - 1, j)) strip(node(i * S, j * S + a), node(i * S, j * S + a + 1));
        if (!vis(i + 1, j)) strip(node((i + 1) * S, j * S + a), node((i + 1) * S, j * S + a + 1));
      }
    }
    const geo = (p, u, ix) => {
      const gm = new THREE.BufferGeometry();
      gm.setAttribute('position', new THREE.Float32BufferAttribute(p, 3));
      gm.setAttribute('uv', new THREE.Float32BufferAttribute(u, 2));
      gm.setIndex(ix);
      return gm;
    };
    surface = new THREE.Mesh(geo(pos, uv, index), new THREE.MeshStandardMaterial({ map: rampTex, roughness: 0.55 }));
    skirt = new THREE.Mesh(geo(sPos, sUv, sIndex), new THREE.MeshStandardMaterial({ map: rampTex, color: 0xb3b9c4, roughness: 0.8, side: THREE.DoubleSide }));
    [surface, skirt].forEach(m => { m.castShadow = m.receiveShadow = true; m.visible = false; group.add(m); });
    const n = full.length;
    nodes = { full: Float32Array.from(full), t: Float32Array.from(reach), cur: new Float32Array(n), target: new Float32Array(n),
      ref: Int32Array.from(sRef), idx, NX, NY };
  }

  function writeHeights() {
    const p = surface.geometry.attributes.position, q = skirt.geometry.attributes.position;
    for (let n = 0; n < nodes.cur.length; n++) p.array[n * 3 + 1] = nodes.cur[n];
    for (let k = 0; k < nodes.ref.length; k++) if (nodes.ref[k] >= 0) q.array[k * 3 + 1] = nodes.cur[nodes.ref[k]];
    for (const m of [surface, skirt]) {
      m.geometry.attributes.position.needsUpdate = true;
      m.geometry.computeVertexNormals();
      m.geometry.computeBoundingSphere();   // keeps hover picking right as the surface moves
    }
  }

  // ---- blocks: one column per visited square, coloured from the same ramp as the floor ----
  function buildColumns({ g, nx, ny, visited, t }, sample) {
    cols = [];
    for (let j = 0; j < ny; j++) for (let i = 0; i < nx; i++) {
      if (visited[j * nx + i] !== 1) continue;
      const n = sample((i + 0.5) * g, (j + 0.5) * g);   // exact value at the square's centre
      if (!Number.isFinite(n)) continue;
      cols.push({ i, j, cx: (i + 0.5) * g, cz: (j + 0.5) * g, n: Math.min(0.999, Math.max(0, n)), full: Math.max(0.03, n) * MAX_H, t: t[j * nx + i], cur: 0, target: 0 });
    }
    columns = new THREE.InstancedMesh(new THREE.BoxGeometry(g * 0.9, 1, g * 0.9), new THREE.MeshStandardMaterial({ roughness: 0.55 }), Math.max(cols.length, 1));
    columns.count = cols.length;
    columns.castShadow = columns.receiveShadow = true;
    colourColumns();
    group.add(columns);
  }
  function colourColumns() {
    if (!columns || !rampBytes) return;
    const N = rampBytes.length / 4;
    cols.forEach((c, k) => {
      const o = Math.floor(c.n * N) * 4;
      col.setRGB(rampBytes[o] / 255, rampBytes[o + 1] / 255, rampBytes[o + 2] / 255, THREE.SRGBColorSpace);
      columns.setColorAt(k, col);
    });
    if (columns.instanceColor) columns.instanceColor.needsUpdate = true;
  }
  function writeColumns() {
    cols.forEach((c, k) => {
      const h = Math.max(0.001, c.cur);
      p3.set(c.cx, h / 2, c.cz); sc.set(1, h, 1);
      columns.setMatrixAt(k, m4.compose(p3, q4, sc));
    });
    columns.instanceMatrix.needsUpdate = true;
    columns.computeBoundingSphere();
  }
  const colAt = (x, y) => grid && cols.find(c => c.i === Math.floor(x / grid.g) && c.j === Math.floor(y / grid.g));

  /** Current height (m) of the terrain or block at the floor point [x, y]; 0 in house mode or off the data. */
  function heightAt(x, y) {
    if (mode === 'blocks') return colAt(x, y)?.cur ?? 0;
    if (!nodes || !grid) return 0;
    const I = Math.round((x / grid.g) * S), J = Math.round((y / grid.g) * S);
    if (I < 0 || J < 0 || I >= nodes.NX || J >= nodes.NY) return 0;
    const n = nodes.idx[J * nodes.NX + I];
    return n >= 0 ? nodes.cur[n] : 0;
  }

  function setTargets() {
    if (nodes) for (let n = 0; n < nodes.full.length; n++)
      nodes.target[n] = mode === 'terrain' && (tNow == null || nodes.t[n] <= tNow) ? nodes.full[n] : 0;
    cols.forEach(c => { c.target = mode === 'blocks' && (tNow == null || c.t <= tNow) ? c.full : 0; });
  }

  function applyMode() {
    const glass = mode !== 'house';
    if (wallMat) {
      wallMat.transparent = glass; wallMat.opacity = glass ? 0.28 : 1; wallMat.depthWrite = !glass; wallMat.needsUpdate = true;
      walls.forEach(w => { w.castShadow = !glass; });
    }
    water.visible = glass && cutY != null;
    setTargets();
  }

  /**
   * imageUrl: plan image; w, h: floor size; walls: [[[x,y],...]] polylines; outline: walkable-area polygon,
   * drawn as the outer walls; zones: [{poly, label}]; grid: {g, nx, ny, visited, t} per analysis square;
   * sample(x, y) → 0..1 signal on the scale (NaN off the data); heat: canvas of the floor heatmap covering
   * heatSize [w, h] metres; ramp: RGBA colour ramp along the scale; hoverCb([x,y] | null); clickCb([x,y]).
   * All lengths in metres.
   */
  function show(o) {
    if (group) { scene.remove(group); dispose(group); }
    labels.forEach(l => l.el.remove());
    labels = []; walls = [];
    group = new THREE.Group();
    hoverCb = o.hoverCb; clickCb = o.clickCb; grid = o.grid;
    const { w, h } = o;

    // the floor: a slab lying on the table, the plan on top, the heatmap painted over it
    const slab = new THREE.Mesh(new THREE.BoxGeometry(w, 0.3, h), new THREE.MeshStandardMaterial({ color: 0xffffff, roughness: 1 }));
    slab.position.set(w / 2, -0.151, h / 2);
    slab.castShadow = slab.receiveShadow = true;
    const table = new THREE.Mesh(new THREE.PlaneGeometry(w * 4, h * 4), new THREE.ShadowMaterial({ opacity: 0.16 }));
    table.rotation.x = -Math.PI / 2; table.position.set(w / 2, -0.31, h / 2); table.receiveShadow = true;
    const tex = new THREE.TextureLoader().load(o.imageUrl);
    tex.colorSpace = THREE.SRGBColorSpace;
    tex.anisotropy = renderer.capabilities.getMaxAnisotropy();
    floorMesh = new THREE.Mesh(new THREE.PlaneGeometry(w, h), new THREE.MeshStandardMaterial({ map: tex, roughness: 1 }));
    floorMesh.rotation.x = -Math.PI / 2; floorMesh.position.set(w / 2, 0, h / 2); floorMesh.receiveShadow = true;
    heatTex = new THREE.CanvasTexture(o.heat);
    heatTex.colorSpace = THREE.SRGBColorSpace;
    heatTex.anisotropy = renderer.capabilities.getMaxAnisotropy();
    const [hw, hh] = o.heatSize;
    heatMesh = new THREE.Mesh(new THREE.PlaneGeometry(hw, hh), new THREE.MeshStandardMaterial(
      { map: heatTex, transparent: true, depthWrite: false, roughness: 1, polygonOffset: true, polygonOffsetFactor: -2 }));
    heatMesh.rotation.x = -Math.PI / 2; heatMesh.position.set(hw / 2, 0.01, hh / 2); heatMesh.receiveShadow = true;
    group.add(slab, table, floorMesh, heatMesh);

    // walls at room height, with dark tops like a cut-away model
    wallMat = new THREE.MeshStandardMaterial({ color: WALL, roughness: 0.85 });
    const capMat = new THREE.MeshStandardMaterial({ color: INK, roughness: 0.6 });
    const segs = [];
    (o.walls || []).forEach(line => Array.isArray(line) && line.forEach((p, i) => { if (i) segs.push([line[i - 1], p, WALL_T]); }));
    const ol = Array.isArray(o.outline) ? o.outline : [];
    ol.forEach((p, i) => segs.push([p, ol[(i + 1) % ol.length], OUTER_T]));
    segs.forEach(([a, b, t]) => {
      if (!Array.isArray(a) || !Array.isArray(b) || ![a[0], a[1], b[0], b[1]].every(Number.isFinite)) return;
      const len = Math.hypot(b[0] - a[0], b[1] - a[1]);
      if (len < 0.05) return;
      const wall = new THREE.Mesh(new THREE.BoxGeometry(len + t, WALL_H, t), wallMat);
      const cap = new THREE.Mesh(new THREE.BoxGeometry(len + t + 0.01, 0.05, t + 0.01), capMat);
      cap.position.y = WALL_H / 2 + 0.025;
      wall.add(cap);
      wall.position.set((a[0] + b[0]) / 2, WALL_H / 2, (a[1] + b[1]) / 2);
      wall.rotation.y = -Math.atan2(b[1] - a[1], b[0] - a[0]);
      wall.castShadow = wall.receiveShadow = true;
      group.add(wall); walls.push(wall);
    });

    // problem zones: dashed outline on the floor, label floating over it
    (o.zones || []).forEach(z => {
      if (!Array.isArray(z.poly) || z.poly.length < 3) return;
      const line = new THREE.LineLoop(new THREE.BufferGeometry().setFromPoints(z.poly.map(([x, y]) => new THREE.Vector3(x, 0.04, y))),
        new THREE.LineDashedMaterial({ color: INK, dashSize: 0.8, gapSize: 0.5 }));
      line.computeLineDistances();
      group.add(line);
      const div = document.createElement('div');
      div.className = 'zone3d'; div.textContent = z.label;
      el.appendChild(div);
      const n = z.poly.length;
      labels.push({ el: div, pos: new THREE.Vector3(z.poly.reduce((s, p) => s + p[0], 0) / n, 0.3, z.poly.reduce((s, p) => s + p[1], 0) / n) });
    });

    rampTex = new THREE.DataTexture(new Uint8Array(o.ramp), o.ramp.length / 4, 1);
    rampTex.magFilter = rampTex.minFilter = THREE.NearestFilter;
    rampTex.colorSpace = THREE.SRGBColorSpace;
    rampTex.needsUpdate = true;
    rampBytes = new Uint8Array(o.ramp);
    buildSurface(o.grid, o.sample);
    buildColumns(o.grid, o.sample);
    scene.add(group);

    const d = Math.max(w, h);
    sun.position.set(w / 2 - d * 0.45, d * 1.1, h / 2 + d * 0.55);
    sun.target.position.set(w / 2, 0, h / 2);
    Object.assign(sun.shadow.camera, { left: -d * 0.9, right: d * 0.9, top: d * 0.9, bottom: -d * 0.9, near: 0.5, far: d * 3 });
    sun.shadow.camera.updateProjectionMatrix();
    water.scale.set(w, h, 1);
    water.position.set(w / 2, water.position.y, h / 2);
    controls.maxDistance = d * 4;

    home = { target: new THREE.Vector3(w / 2, 0, h / 2), pos: new THREE.Vector3(w / 2 - d * 0.28, d * 0.86, h / 2 + d * 0.86) };
    fly = null;
    controls.target.copy(home.target); camera.position.copy(home.pos); controls.update();
    markXY = null; marker.visible = false; walkAt = null; tNow = null; walker.visible = false;
    size();
    applyMode();
    if (reduceMotion) { nodes.cur.set(nodes.target); writeHeights(); cols.forEach(c => { c.cur = c.target; }); }
    writeColumns();
  }

  /** 'house' (heatmap on the floor, solid walls), 'terrain' (smooth signal surface) or 'blocks' (a column per square). */
  function setMode(m) { mode = ['terrain', 'blocks'].includes(m) ? m : 'house'; applyMode(); }

  /** Repaint the floor heatmap (and the terrain colours) after a cut-off, highlight or replay change. */
  function setHeat(canvas, ramp) {
    if (!heatTex) return;
    heatTex.image = canvas; heatTex.needsUpdate = true;
    if (ramp && rampTex && ramp.length === rampTex.image.data.length) {
      rampTex.image.data.set(ramp); rampTex.needsUpdate = true;
      rampBytes = new Uint8Array(ramp); colourColumns();
    }
  }

  /** Raise the glass cut-off plane to a 0..1 height on the signal scale (terrain mode), or hide it with null. */
  function setCut(h01) {
    if (h01 == null) { cutY = null; water.visible = false; return; }
    if (!water.visible) water.position.y = 0;      // rises from the floor
    cutY = h01 * MAX_H;
    water.visible = mode !== 'house';
  }

  /** Replay: only ground reached by time t stands; the walker is at [x, y] with its reading's colour. null = whole walk. */
  function setTime(t, xy, color) {
    tNow = t; walkAt = t == null ? null : xy;
    walker.visible = !!walkAt;
    if (color) pulseMat.color.set(color);
    setTargets();
  }

  /** Outline the analysis square under the floor point [x, y] (null clears). */
  function mark(xy) { markXY = xy; marker.visible = !!xy; }

  function flyTo(toT, toP) {
    if (reduceMotion) { controls.target.copy(toT); camera.position.copy(toP); return; }
    fly = { t0: performance.now(), fromT: controls.target.clone(), fromP: camera.position.clone(), toT, toP };
  }
  /** Glide the camera closer to the floor point [x, y], keeping the current viewing angle. */
  function focus([x, y]) {
    const toT = new THREE.Vector3(x, 0, y);
    const off = camera.position.clone().sub(controls.target);
    flyTo(toT, toT.clone().add(off.setLength(Math.max(14, off.length() * 0.55))));
  }
  const resetView = () => home && flyTo(home.target.clone(), home.pos.clone());

  function pick(e) {
    if (!group) return null;
    const r = renderer.domElement.getBoundingClientRect();
    pointer.set(((e.clientX - r.left) / r.width) * 2 - 1, -((e.clientY - r.top) / r.height) * 2 + 1);
    ray.setFromCamera(pointer, camera);
    if (mode === 'blocks' && cols.length) {
      const h = ray.intersectObject(columns)[0];
      if (h && h.instanceId != null) { const c = cols[h.instanceId]; return [c.cx, c.cz]; }
    }
    const hit = (mode === 'terrain' && surface.visible && ray.intersectObject(surface)[0]) || ray.intersectObject(floorMesh)[0];
    return hit ? [hit.point.x, hit.point.z] : null;
  }
  const cv = renderer.domElement;
  cv.addEventListener('pointermove', e => hoverCb && hoverCb(pick(e)));
  cv.addEventListener('pointerleave', () => hoverCb && hoverCb(null));
  cv.addEventListener('pointerdown', e => { down = [e.clientX, e.clientY]; });
  cv.addEventListener('pointerup', e => {     // a click, not the end of a drag
    if (down && Math.hypot(e.clientX - down[0], e.clientY - down[1]) < 5) { const xy = pick(e); if (xy && clickCb) clickCb(xy); }
    down = null;
  });
  cv.addEventListener('dblclick', resetView);

  renderer.setAnimationLoop(now => {
    const k = reduceMotion ? 1 : 1 - Math.exp(-(now - (last || now)) / 120);   // frame-rate independent easing
    last = now;
    if (nodes) {
      let moved = false, top = 0;
      for (let n = 0; n < nodes.cur.length; n++) {
        const dv = nodes.target[n] - nodes.cur[n];
        if (dv) { nodes.cur[n] = Math.abs(dv) < 0.004 ? nodes.target[n] : nodes.cur[n] + dv * k; moved = true; }
        if (nodes.cur[n] > top) top = nodes.cur[n];
      }
      if (moved) writeHeights();
      surface.visible = skirt.visible = top > 0.01;
    }
    if (columns) {
      let moved = false, top = 0;
      for (const c of cols) {
        const dv = c.target - c.cur;
        if (dv) { c.cur = Math.abs(dv) < 0.004 ? c.target : c.cur + dv * k; moved = true; }
        if (c.cur > top) top = c.cur;
      }
      if (moved) writeColumns();
      columns.visible = top > 0.01;
    }
    if (cutY != null) water.position.y += (cutY - water.position.y) * k;
    if (markXY && grid) {
      const g = grid.g, cx = (Math.floor(markXY[0] / g) + 0.5) * g, cz = (Math.floor(markXY[1] / g) + 0.5) * g;
      const hh = Math.max(0.12, heightAt(cx, cz) + 0.06);
      marker.scale.set(g * 0.98, hh, g * 0.98); marker.position.set(cx, hh / 2, cz);
    }
    if (walkAt) {
      const y = heightAt(walkAt[0], walkAt[1]);
      walker.position.set(walkAt[0], y + 0.02, walkAt[1]);
      const p = reduceMotion ? 0.5 : (now % PULSE_MS) / PULSE_MS;
      pulse.scale.setScalar(1 + p * 1.6); pulseMat.opacity = 0.9 * (1 - p);
    }
    if (fly) {
      const t = Math.min(1, (now - fly.t0) / FLY_MS), e = t < 0.5 ? 4 * t ** 3 : 1 - (-2 * t + 2) ** 3 / 2;
      controls.target.lerpVectors(fly.fromT, fly.toT, e); camera.position.lerpVectors(fly.fromP, fly.toP, e);
      if (t >= 1) fly = null;
    }
    controls.update();
    const W = el.clientWidth, H = el.clientHeight;
    labels.forEach(l => {
      v3.copy(l.pos).project(camera);
      const on = v3.z < 1 && Math.abs(v3.x) < 1.05 && Math.abs(v3.y) < 1.05;
      l.el.style.display = on ? '' : 'none';
      if (on) l.el.style.transform = `translate(${((v3.x + 1) / 2) * W}px, ${((1 - v3.y) / 2) * H}px) translate(-50%, -50%)`;
    });
    renderer.render(scene, camera);
  });

  return { show, setMode, setHeat, setCut, setTime, mark, focus, resetView, resize: size };
}
