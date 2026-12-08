// 3D signal terrain: the floor plan lies flat; every surveyed 2 m square is a column whose height is its
// signal strength, so weak areas read as low ground. Unvisited squares get no column (no data, no verdict).
// A glass "cut-off" plane can be raised to any dBm level: whatever stays under it is below the cut-off.
// Coordinates: three.js x = floor x (m), z = floor y (m, downwards on the plan), y = up.
import * as THREE from 'three';
import { OrbitControls } from './vendor/three/OrbitControls.js';

const MAX_H = 7;          // metres of column height for the strongest signal on the scale
const WALL_H = 2.4;       // walls drawn at room height, so the building reads at a glance
const FLY_MS = 800;
const INK = 0x1b1f3b, MINT = 0x7fd3c7, TEAL = 0x0f766e;

export function createTerrain(el) {
  const renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = THREE.PCFSoftShadowMap;
  el.appendChild(renderer.domElement);

  const scene = new THREE.Scene();
  scene.add(new THREE.HemisphereLight(0xffffff, 0x9aa4b2, 1.5));
  const sun = new THREE.DirectionalLight(0xffffff, 1.8);
  sun.castShadow = true;
  sun.shadow.mapSize.set(2048, 2048);
  sun.shadow.radius = 4;
  sun.shadow.bias = -0.0005;
  scene.add(sun, sun.target);

  const camera = new THREE.PerspectiveCamera(38, 1, 0.1, 2000);
  const controls = new OrbitControls(camera, renderer.domElement);
  controls.enableDamping = true;
  controls.maxPolarAngle = Math.PI * 0.47;   // never look from under the floor

  // Fixed helpers, reused for every map
  const marker = new THREE.LineSegments(new THREE.EdgesGeometry(new THREE.BoxGeometry(1, 1, 1)),
    new THREE.LineBasicMaterial({ color: INK }));
  const water = new THREE.Mesh(new THREE.PlaneGeometry(1, 1), new THREE.MeshStandardMaterial(
    { color: MINT, transparent: true, opacity: 0.42, depthWrite: false, side: THREE.DoubleSide, roughness: 0.15 }));
  water.rotation.x = -Math.PI / 2;
  const walker = new THREE.Group();
  const ball = new THREE.Mesh(new THREE.SphereGeometry(0.6, 24, 16),
    new THREE.MeshStandardMaterial({ color: TEAL, emissive: TEAL, emissiveIntensity: 0.35 }));
  const stem = new THREE.Mesh(new THREE.CylinderGeometry(0.06, 0.06, 1, 8), new THREE.MeshBasicMaterial({ color: INK }));
  walker.add(ball, stem);
  [marker, water, walker].forEach(o => { o.visible = false; scene.add(o); });

  const ray = new THREE.Raycaster(), pointer = new THREE.Vector2();
  const m4 = new THREE.Matrix4(), q = new THREE.Quaternion(), sc = new THREE.Vector3(), p = new THREE.Vector3();
  const reduceMotion = matchMedia('(prefers-reduced-motion: reduce)').matches;
  let group = null, columns = null, floorMesh = null, items = [], hoverCb = null, clickCb = null;
  let home = null, fly = null, markIdx = -1, walkAt = null, cutY = null, last = 0, down = null;

  function size() {
    const w = el.clientWidth || 1, h = el.clientHeight || 1;
    renderer.setSize(w, h, false);
    renderer.domElement.style.width = w + 'px'; renderer.domElement.style.height = h + 'px';
    camera.aspect = w / h; camera.updateProjectionMatrix();
  }
  new ResizeObserver(size).observe(el);

  function writeHeights() {
    items.forEach((it, i) => {
      const h = Math.max(0.001, it.cur);
      p.set(it.cx, h / 2, it.cz); sc.set(1, h, 1);
      columns.setMatrixAt(i, m4.compose(p, q, sc));
    });
    columns.instanceMatrix.needsUpdate = true;
  }

  function dispose(o) {
    o.traverse(n => {
      n.geometry?.dispose();
      [].concat(n.material || []).forEach(m => { m.map?.dispose(); m.dispose(); });
    });
  }

  /**
   * cells: [{x, y, g, value, color, t}] visited squares only (t = when the walk first reached it);
   * zones: [[x,y]...] polygons; walls: [[[x,y],[x,y]]...]; w, h: floor size; all in metres.
   * heightOf(dBm) → 0..1; hoverCb([x,y] | null); clickCb([x,y]).
   */
  function show({ imageUrl, w, h, cells, zones, walls, heightOf, hoverCb: hc, clickCb: cc }) {
    if (group) { scene.remove(group); dispose(group); }
    group = new THREE.Group();
    hoverCb = hc; clickCb = cc;

    const tex = new THREE.TextureLoader().load(imageUrl);
    tex.colorSpace = THREE.SRGBColorSpace;
    tex.anisotropy = renderer.capabilities.getMaxAnisotropy();
    floorMesh = new THREE.Mesh(new THREE.PlaneGeometry(w, h), new THREE.MeshStandardMaterial({ map: tex, roughness: 1 }));
    floorMesh.rotation.x = -Math.PI / 2;
    floorMesh.position.set(w / 2, 0, h / 2);
    floorMesh.receiveShadow = true;
    group.add(floorMesh);

    const g = cells[0]?.g ?? 2;
    items = cells.map(c => {
      const full = heightOf(c.value) * MAX_H;
      return { ...c, cx: c.x + g / 2, cz: c.y + g / 2, full, target: full, cur: reduceMotion ? full : 0 };
    });
    columns = new THREE.InstancedMesh(new THREE.BoxGeometry(g * 0.9, 1, g * 0.9),
      new THREE.MeshStandardMaterial({ roughness: 0.55, metalness: 0 }), Math.max(items.length, 1));
    columns.count = items.length;
    columns.castShadow = columns.receiveShadow = true;
    items.forEach((it, i) => columns.setColorAt(i, new THREE.Color(it.color)));
    group.add(columns);

    const wallMat = new THREE.MeshStandardMaterial({ color: 0xffffff, transparent: true, opacity: 0.5, depthWrite: false });
    const edgeMat = new THREE.LineBasicMaterial({ color: INK, transparent: true, opacity: 0.55 });
    (walls || []).forEach(([[x1, y1], [x2, y2]]) => {
      const len = Math.hypot(x2 - x1, y2 - y1);
      if (len < 0.05) return;
      const box = new THREE.BoxGeometry(len, WALL_H, 0.16);
      const wall = new THREE.Mesh(box, wallMat);
      wall.add(new THREE.LineSegments(new THREE.EdgesGeometry(box), edgeMat));
      wall.position.set((x1 + x2) / 2, WALL_H / 2, (y1 + y2) / 2);
      wall.rotation.y = -Math.atan2(y2 - y1, x2 - x1);
      group.add(wall);
    });

    zones.forEach(poly => {
      const line = new THREE.LineLoop(new THREE.BufferGeometry().setFromPoints(poly.map(([x, y]) => new THREE.Vector3(x, 0.06, y))),
        new THREE.LineDashedMaterial({ color: INK, dashSize: 0.8, gapSize: 0.5 }));
      line.computeLineDistances();
      group.add(line);
    });
    scene.add(group);

    const d = Math.max(w, h);
    sun.position.set(w / 2 - d * 0.4, d * 1.1, h / 2 + d * 0.6);
    sun.target.position.set(w / 2, 0, h / 2);
    Object.assign(sun.shadow.camera, { left: -d * 0.8, right: d * 0.8, top: d * 0.8, bottom: -d * 0.8, near: 0.5, far: d * 3 });
    sun.shadow.camera.updateProjectionMatrix();
    water.scale.set(w, h, 1);
    water.position.set(w / 2, water.position.y, h / 2);

    home = { target: new THREE.Vector3(w / 2, 0, h / 2), pos: new THREE.Vector3(w / 2 - d * 0.32, d * 0.82, h / 2 + d * 1.02) };
    fly = null;
    controls.target.copy(home.target); camera.position.copy(home.pos); controls.update();
    markIdx = -1; marker.visible = false; walkAt = null; walker.visible = false;
    size();
    writeHeights();
  }

  /** Raise the glass plane to a 0..1 height (same scale as the columns), or hide it with null. */
  function setCut(h01) {
    if (h01 == null) { water.visible = false; cutY = null; return; }
    if (!water.visible) water.position.y = 0;      // rises from the floor the first time
    water.visible = true; cutY = h01 * MAX_H;
  }

  /** Replay: only squares reached by time t stand; the walker floats over [x, y]. null = whole walk. */
  function setTime(t, xy) {
    items.forEach(it => { it.target = t == null || it.t <= t ? it.full : 0; });
    walkAt = t == null ? null : xy;
    walker.visible = !!walkAt;
  }

  /** Outline the square whose centre is [x, y] (null clears). */
  function mark(xy) {
    markIdx = xy ? items.findIndex(i => Math.abs(i.cx - xy[0]) < 1e-6 && Math.abs(i.cz - xy[1]) < 1e-6) : -1;
    marker.visible = markIdx >= 0;
  }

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
    const hit = items.length ? ray.intersectObject(columns)[0] : null;
    if (hit && hit.instanceId != null) { const it = items[hit.instanceId]; return [it.cx, it.cz]; }
    const f = ray.intersectObject(floorMesh)[0];
    return f ? [f.point.x, f.point.z] : null;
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
    const k = reduceMotion ? 1 : 1 - Math.exp(-(now - (last || now)) / 110);   // frame-rate independent easing
    last = now;
    if (columns) {
      let moved = false;
      for (const it of items) {
        const dv = it.target - it.cur;
        if (dv) { it.cur = Math.abs(dv) < 0.005 ? it.target : it.cur + dv * k; moved = true; }
      }
      if (moved) writeHeights();
    }
    if (cutY != null) water.position.y += (cutY - water.position.y) * k;
    if (markIdx >= 0) {
      const it = items[markIdx], hh = Math.max(0.05, it.cur) + 0.06;
      marker.scale.set(it.g * 0.96, hh, it.g * 0.96); marker.position.set(it.cx, hh / 2, it.cz);
    }
    if (walkAt) {
      const it = items.find(i => Math.abs(i.cx - walkAt[0]) <= i.g / 2 && Math.abs(i.cz - walkAt[1]) <= i.g / 2);
      const top = (it ? it.cur : 0) + 1.2;
      walker.position.set(walkAt[0], 0, walkAt[1]);
      ball.position.y = top; stem.scale.y = top; stem.position.y = top / 2;
    }
    if (fly) {
      const t = Math.min(1, (now - fly.t0) / FLY_MS), e = t < 0.5 ? 4 * t ** 3 : 1 - (-2 * t + 2) ** 3 / 2;
      controls.target.lerpVectors(fly.fromT, fly.toT, e); camera.position.lerpVectors(fly.fromP, fly.toP, e);
      if (t >= 1) fly = null;
    }
    controls.update();
    renderer.render(scene, camera);
  });

  return { show, setCut, setTime, mark, focus, resetView, resize: size };
}
