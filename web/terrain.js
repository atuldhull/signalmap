// 3D signal terrain: the floor plan lies flat; every surveyed 2 m square is a column whose height is its
// signal strength, so weak areas read as low ground. Unvisited squares get no column (no data, no verdict).
// Coordinates: three.js x = floor x (m), z = floor y (m, downwards on the plan), y = up.
import * as THREE from 'three';
import { OrbitControls } from './vendor/three/OrbitControls.js';

const MAX_H = 7;          // metres of column height for the strongest signal on the scale
const GROW_MS = 900;      // the one deliberate entrance: columns rise when a map is shown
const INK = 0x1b1f3b;

export function createTerrain(el) {
  const renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  el.appendChild(renderer.domElement);

  const scene = new THREE.Scene();
  scene.add(new THREE.HemisphereLight(0xffffff, 0x9aa4b2, 1.6));
  const sun = new THREE.DirectionalLight(0xffffff, 1.6);
  sun.position.set(-30, 60, 40);
  scene.add(sun);

  const camera = new THREE.PerspectiveCamera(38, 1, 0.1, 2000);
  const controls = new OrbitControls(camera, renderer.domElement);
  controls.enableDamping = true;
  controls.maxPolarAngle = Math.PI * 0.47;   // never look from under the floor

  const ray = new THREE.Raycaster();
  const pointer = new THREE.Vector2();
  let group = null, columns = null, floorMesh = null, items = [], hover = null, onHover = null, grow = null;
  const reduceMotion = matchMedia('(prefers-reduced-motion: reduce)').matches;
  const m4 = new THREE.Matrix4(), q = new THREE.Quaternion(), s = new THREE.Vector3(), p = new THREE.Vector3();

  function size() {
    const w = el.clientWidth || 1, h = el.clientHeight || 1;
    renderer.setSize(w, h, false);
    renderer.domElement.style.width = w + 'px'; renderer.domElement.style.height = h + 'px';
    camera.aspect = w / h; camera.updateProjectionMatrix();
  }
  new ResizeObserver(size).observe(el);

  function setHeights(k) {
    items.forEach((it, i) => {
      const h = Math.max(0.08, it.h * k);
      p.set(it.cx, h / 2, it.cz); s.set(1, h, 1);
      columns.setMatrixAt(i, m4.compose(p, q, s));
    });
    columns.instanceMatrix.needsUpdate = true;
  }

  /**
   * cells: [{x, y, g, value, color}] (visited squares only); zones: [[x,y]...] polygons in metres;
   * w, h: floor size in metres; hoverCb(xM, yM | null).
   */
  function show({ imageUrl, w, h, cells, zones, heightOf, hoverCb }) {
    if (group) scene.remove(group);
    group = new THREE.Group();
    onHover = hoverCb;

    const tex = new THREE.TextureLoader().load(imageUrl);
    tex.colorSpace = THREE.SRGBColorSpace;
    tex.anisotropy = renderer.capabilities.getMaxAnisotropy();
    floorMesh = new THREE.Mesh(new THREE.PlaneGeometry(w, h), new THREE.MeshStandardMaterial({ map: tex, roughness: 1 }));
    floorMesh.rotation.x = -Math.PI / 2;
    floorMesh.position.set(w / 2, 0, h / 2);
    group.add(floorMesh);

    const g = cells[0]?.g ?? 2;
    items = cells.map(c => ({ ...c, cx: c.x + g / 2, cz: c.y + g / 2, h: heightOf(c.value) * MAX_H }));
    columns = new THREE.InstancedMesh(new THREE.BoxGeometry(g * 0.9, 1, g * 0.9),
      new THREE.MeshStandardMaterial({ roughness: 0.6, metalness: 0 }), Math.max(items.length, 1));
    columns.count = items.length;
    items.forEach((it, i) => columns.setColorAt(i, new THREE.Color(it.color)));
    group.add(columns);

    zones.forEach(poly => {
      const pts = poly.map(([x, y]) => new THREE.Vector3(x, 0.06, y));
      const line = new THREE.LineLoop(new THREE.BufferGeometry().setFromPoints(pts),
        new THREE.LineDashedMaterial({ color: INK, dashSize: 0.8, gapSize: 0.5 }));
      line.computeLineDistances();
      group.add(line);
    });
    scene.add(group);

    const d = Math.max(w, h);
    controls.target.set(w / 2, 0, h / 2);
    camera.position.set(w / 2 - d * 0.32, d * 0.82, h / 2 + d * 1.02);
    controls.update();
    size();
    grow = reduceMotion ? null : performance.now();
    setHeights(reduceMotion ? 1 : 0);
  }

  renderer.domElement.addEventListener('pointermove', e => {
    if (!group) return;
    const r = renderer.domElement.getBoundingClientRect();
    pointer.set(((e.clientX - r.left) / r.width) * 2 - 1, -((e.clientY - r.top) / r.height) * 2 + 1);
    ray.setFromCamera(pointer, camera);
    const hit = ray.intersectObject(columns)[0];
    if (hit && hit.instanceId != null) { const it = items[hit.instanceId]; hover = [it.cx, it.cz]; }
    else { const f = ray.intersectObject(floorMesh)[0]; hover = f ? [f.point.x, f.point.z] : null; }
    onHover && onHover(hover);
  });
  renderer.domElement.addEventListener('pointerleave', () => onHover && onHover(null));

  renderer.setAnimationLoop(now => {
    if (grow != null && columns) {
      const t = Math.min(1, (now - grow) / GROW_MS);
      setHeights(1 - Math.pow(1 - t, 3));
      if (t >= 1) grow = null;
    }
    controls.update();
    renderer.render(scene, camera);
  });

  return { show, resize: size };
}
