// LC105 dashboard: a low-poly FZJ105 Land Cruiser that drives, idles or sits parked to match
// the truck, with the live readings underneath. Runs in the Android app's WebView; the app
// calls lc105.update({...}) with each reading. Open index.html?sim=drive (or idle, off, cycle)
// in a browser to try it without the app.
import * as THREE from 'three';
import { mergeGeometries, toCreasedNormals } from 'three/addons/utils/BufferGeometryUtils.js';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';
import { RoomEnvironment } from 'three/addons/environments/RoomEnvironment.js';

// ------------------------------------------------------------------ options
// Factory colours offered on the 1998-2002 100/105 series, plus 040 (general-market white).
const PAINTS = [
  { code: 'ROC', name: 'Rocinante (matte olive-grey wrap)', hex: '#3b3d37' },
  { code: '040', name: 'Super White II', hex: '#f1f1ec' },
  { code: '056', name: 'Natural White', hex: '#e8e3d6' },
  { code: '1B1', name: 'Champagne Pearl', hex: '#c8b796' },
  { code: '4P3', name: 'Desert Bronze Metallic', hex: '#866948' },
  { code: '1C3', name: 'Riverock Green Mica', hex: '#5e6a61' },
  { code: '6Q7', name: 'Imperial Jade Mica', hex: '#1f3b31' },
  { code: '8L4', name: 'Atlantis Blue Mica', hex: '#293b57' },
  { code: '3N2', name: 'Mahogany Pearl', hex: '#4a1e1f' },
  { code: '202', name: 'Black', hex: '#141516' },
];
const OPTIONS = {
  view: [['drive', 'Drive'], ['q', '3/4'], ['side', 'Side'], ['flat', '2D']],
  finish: [['gloss', 'Gloss'], ['matte', 'Matte']],
  tyre: [['31', '31" stock'], ['32', '32"'], ['33', '33"'], ['35', '35"']],
  wheels: [['steel', 'Black steel'], ['alloy', 'Silver alloy']],
  trim: [['grey', 'Grey'], ['dark', 'Dark']],
  bumper: [['stock', 'Stock'], ['steel', 'Steel bar + winch']],
  rear: [['stock', 'Stock'], ['carrier', 'Tyre carrier']],
  door: [['lift', 'Lift-up'], ['barn', 'Barn doors']],
  roof: [['none', 'Bare'], ['rails', 'Stock rails'], ['basket', 'Basket rack'], ['platform', 'Platform + light bar']],
  sunroof: [['on', 'On'], ['off', 'Off']],
  snorkel: [['off', 'Off'], ['on', 'On']],
  sky: [['auto', 'Auto'], ['day', 'Day'], ['night', 'Night']],
};
// Rocinante as she is (photo, Dec 2026): matte olive-grey wrap, black steel wheels on big
// all-terrains, grey bumpers and lower cladding, aluminium steps, sunroof, bare roof.
const ROCINANTE = { paint: 'ROC', custom: '', finish: 'matte', tyre: '33', wheels: 'steel', trim: 'grey',
  bumper: 'stock', rear: 'stock', door: 'lift', roof: 'none', sunroof: 'on', snorkel: 'off' };
const DEFAULTS = Object.assign({ view: 'drive', sky: 'auto' }, ROCINANTE);
const STOCK_TYRE_IN = 31.2; // 275/70R16

const TILES = [
  ['kmpl_trip', 'Fuel economy (estimate)', 'km/L', 1],
  ['rpm', 'Engine speed', 'rpm', 0], ['speed_kmh', 'Speed (ECU)', 'km/h', 0],
  ['coolant_c', 'Coolant', '°C', 0], ['iat_c', 'Intake air', '°C', 0],
  ['map_kpa', 'Manifold pressure', 'kPa', 0], ['load_pct', 'Engine load', '%', 0],
  ['throttle_pct', 'Throttle', '%', 1], ['timing_deg', 'Timing advance', '°', 1],
  ['volts', 'Battery', 'V', 1], ['fuel_lph_est', 'Fuel (estimate)', 'L/h', 1],
];

const params = new URLSearchParams(location.search);

function loadCfg() {
  let s = null;
  try { s = window.LC105 && window.LC105.loadConfig(); } catch (e) { /* no bridge */ }
  if (!s) { try { s = localStorage.getItem('lc105.dash'); } catch (e) { /* no storage */ } }
  let c = {};
  try { c = JSON.parse(s || '{}') || {}; } catch (e) { c = {}; }
  const cfg = Object.assign({}, DEFAULTS, c);
  for (const k of Object.keys(DEFAULTS)) if (params.has(k)) cfg[k] = params.get(k);
  return cfg;
}
function saveCfg() {
  const s = JSON.stringify(cfg);
  try { if (window.LC105) window.LC105.saveConfig(s); } catch (e) { /* ignore */ }
  try { localStorage.setItem('lc105.dash', s); } catch (e) { /* ignore */ }
}
let cfg = loadCfg();

// ------------------------------------------------------------------ state from the app
let S = { conn: 'none', motion: 'off' };
let visible = true;

// ------------------------------------------------------------------ renderer and scene
const canvas = document.getElementById('c');
const sceneEl = document.getElementById('scene');
let renderer = null;
try {
  renderer = new THREE.WebGLRenderer({ canvas, antialias: true, powerPreference: 'low-power' });
} catch (e) {
  renderer = null;
}
if (!renderer) document.getElementById('nogl').style.display = 'grid';

const scene = new THREE.Scene();
const persp = new THREE.PerspectiveCamera(45, 1, 0.1, 900);
const ortho = new THREE.OrthographicCamera(-4, 4, 2, -2, 0.1, 700);
let cam = persp;

if (renderer) {
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = THREE.PCFShadowMap;
  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 1.0;
  const pmrem = new THREE.PMREMGenerator(renderer);
  scene.environment = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;
}

const hemi = new THREE.HemisphereLight(0xbcd6ff, 0x4a5a3a, 1.2);
scene.add(hemi);
const sun = new THREE.DirectionalLight(0xfff1dc, 2.4);
sun.position.set(-7, 13, 6);
sun.castShadow = true;
sun.shadow.mapSize.set(2048, 2048);
Object.assign(sun.shadow.camera, { left: -7, right: 7, top: 7, bottom: -7, near: 1, far: 40 });
sun.shadow.bias = -0.0005;
scene.add(sun);

// ------------------------------------------------------------------ textures
function noiseTexture(base, spread, size, speckle) {
  const c = document.createElement('canvas');
  c.width = c.height = size;
  const g = c.getContext('2d');
  g.fillStyle = base;
  g.fillRect(0, 0, size, size);
  const n = size * size * speckle;
  for (let i = 0; i < n; i++) {
    const v = (Math.random() - 0.5) * spread;
    g.fillStyle = v > 0 ? `rgba(255,255,255,${v})` : `rgba(0,0,0,${-v})`;
    g.fillRect(Math.random() * size, Math.random() * size, 1 + Math.random() * 2, 1 + Math.random() * 2);
  }
  const t = new THREE.CanvasTexture(c);
  t.wrapS = t.wrapT = THREE.RepeatWrapping;
  t.colorSpace = THREE.SRGBColorSpace;
  t.anisotropy = 4;
  return t;
}
function puffTexture() {
  const c = document.createElement('canvas');
  c.width = c.height = 64;
  const g = c.getContext('2d');
  const r = g.createRadialGradient(32, 32, 2, 32, 32, 30);
  r.addColorStop(0, 'rgba(255,255,255,1)');
  r.addColorStop(1, 'rgba(255,255,255,0)');
  g.fillStyle = r;
  g.fillRect(0, 0, 64, 64);
  return new THREE.CanvasTexture(c);
}

// ------------------------------------------------------------------ the world
// Trinidad drives on the left: the truck sits in the left lane, centre line to its right.
const ROAD_X = 1.9;
const HALF_ROAD = 3.65;
const LEN = 700;

const asphaltTex = noiseTexture('#45474a', 0.22, 256, 0.35);
asphaltTex.repeat.set(1, LEN / 6);
const grassTex = noiseTexture('#5d7444', 0.3, 256, 0.5);
grassTex.repeat.set(LEN / 12, LEN / 12);
const gravelTex = noiseTexture('#7a7466', 0.35, 128, 0.6);
gravelTex.repeat.set(1, LEN / 4);

function flat(w, l, mat, x, y) {
  const m = new THREE.Mesh(new THREE.PlaneGeometry(w, l), mat);
  m.rotation.x = -Math.PI / 2;
  m.position.set(x, y, -LEN / 2 + 40);
  m.receiveShadow = true;
  scene.add(m);
  return m;
}
const grassMat = new THREE.MeshStandardMaterial({ map: grassTex, roughness: 1 });
const ground = new THREE.Mesh(new THREE.PlaneGeometry(LEN, LEN), grassMat);
ground.rotation.x = -Math.PI / 2;
ground.position.set(0, -0.02, -LEN / 2 + 40);
ground.receiveShadow = true;
scene.add(ground);
const roadMat = new THREE.MeshStandardMaterial({ map: asphaltTex, roughness: 0.92 });
flat(HALF_ROAD * 2 + 0.3, LEN, roadMat, ROAD_X, 0.0);
const gravelMat = new THREE.MeshStandardMaterial({ map: gravelTex, roughness: 1 });
flat(1.3, LEN, gravelMat, ROAD_X - HALF_ROAD - 0.8, -0.005);
flat(1.3, LEN, gravelMat, ROAD_X + HALF_ROAD + 0.8, -0.005);
const lineMat = new THREE.MeshStandardMaterial({ color: 0xf2f2ea, roughness: 0.6, emissive: 0x222222 });
flat(0.13, LEN, lineMat, ROAD_X - HALF_ROAD + 0.12, 0.012);
flat(0.13, LEN, lineMat, ROAD_X + HALF_ROAD - 0.12, 0.012);

// Things that scroll past: centre-line dashes, marker posts, palms, bushes, poles.
const dummy = new THREE.Object3D();
const scrollers = [];
function wrapZ(v, period, zMax) {
  const z = ((v % period) + period) % period;
  return z - (period - zMax);
}
function scroller(geo, mat, items, period, shadows) {
  const mesh = new THREE.InstancedMesh(geo, mat, items.length);
  mesh.frustumCulled = false;
  mesh.castShadow = !!shadows;
  scene.add(mesh);
  scrollers.push({ mesh, items, period, zMax: 30 });
  return mesh;
}
function rng(seed) {
  let s = seed;
  return () => { s = (s * 16807) % 2147483647; return (s - 1) / 2147483646; };
}
const rand = rng(12345);

{
  const dash = new THREE.PlaneGeometry(0.13, 3);
  dash.rotateX(-Math.PI / 2);
  const items = [];
  for (let i = 0; i < 34; i++) items.push({ base: i * 9, x: ROAD_X, y: 0.013, s: 1, ry: 0 });
  scroller(dash, lineMat, items, 34 * 9);

  const post = new THREE.BoxGeometry(0.09, 0.95, 0.09);
  post.translate(0, 0.475, 0);
  const postMat = new THREE.MeshStandardMaterial({ color: 0xeeeeea, roughness: 0.7 });
  const posts = [];
  for (let i = 0; i < 16; i++) {
    posts.push({ base: i * 22, x: ROAD_X - HALF_ROAD - 0.9, y: 0, s: 1, ry: 0 });
    posts.push({ base: i * 22 + 11, x: ROAD_X + HALF_ROAD + 0.9, y: 0, s: 1, ry: 0 });
  }
  scroller(post, postMat, posts, 16 * 22, true);

  // palm: curved trunk and drooping fronds, merged so each palm is one instance
  const trunk = new THREE.CylinderGeometry(0.11, 0.18, 6, 6, 6);
  trunk.translate(0, 3, 0);
  const p = trunk.attributes.position;
  for (let i = 0; i < p.count; i++) p.setX(i, p.getX(i) + 0.05 * Math.pow(p.getY(i), 1.4));
  trunk.computeVertexNormals();
  const tipX = 0.05 * Math.pow(6, 1.4);
  const fronds = [];
  for (let k = 0; k < 8; k++) {
    const f = new THREE.BoxGeometry(0.42, 0.04, 2.4);
    f.translate(0, 0, 1.2);
    f.rotateX(0.38 + (k % 2) * 0.2);
    f.rotateY((k / 8) * Math.PI * 2);
    f.translate(tipX, 6, 0);
    fronds.push(f);
  }
  const frondGeo = mergeGeometries(fronds);
  const trunkMat = new THREE.MeshStandardMaterial({ color: 0x7a6a55, roughness: 1, flatShading: true });
  const frondMat = new THREE.MeshStandardMaterial({ color: 0x3f6b2e, roughness: 0.9, flatShading: true, side: THREE.DoubleSide });
  const palms = [];
  for (let i = 0; i < 28; i++) {
    const left = i % 2 === 0;
    const x = left ? ROAD_X - HALF_ROAD - 3.5 - rand() * 12 : ROAD_X + HALF_ROAD + 4 - 0 + rand() * 14;
    palms.push({ base: i * 11 + rand() * 8, x, y: 0, s: 0.8 + rand() * 0.5, ry: rand() * 6.28 });
  }
  scroller(trunk, trunkMat, palms, 28 * 11, true);
  scroller(frondGeo, frondMat, palms, 28 * 11, true);

  const bush = new THREE.IcosahedronGeometry(0.9, 0);
  bush.scale(1, 0.7, 1);
  const bushMat = new THREE.MeshStandardMaterial({ color: 0x4d6b35, roughness: 1, flatShading: true });
  const bushes = [];
  for (let i = 0; i < 40; i++) {
    const left = rand() < 0.5;
    const x = left ? ROAD_X - HALF_ROAD - 2.4 - rand() * 22 : ROAD_X + HALF_ROAD + 2.6 + rand() * 24;
    bushes.push({ base: i * 7 + rand() * 6, x, y: 0.2, s: 0.6 + rand() * 1.1, ry: rand() * 6.28 });
  }
  scroller(bush, bushMat, bushes, 40 * 7);

  const pole = mergeGeometries([
    new THREE.CylinderGeometry(0.1, 0.14, 8.5, 6).translate(0, 4.25, 0),
    new THREE.BoxGeometry(1.6, 0.1, 0.1).translate(0, 7.9, 0),
  ]);
  const poleMat = new THREE.MeshStandardMaterial({ color: 0x6d6457, roughness: 1 });
  const poles = [];
  for (let i = 0; i < 9; i++) poles.push({ base: i * 40, x: ROAD_X + HALF_ROAD + 3.2, y: 0, s: 1, ry: 0 });
  scroller(pole, poleMat, poles, 9 * 40, true);
}

// In the 2D view the camera looks level, so the road is edge-on: this slab shows it as a band.
const slab = new THREE.Group();
const slabTex = asphaltTex.clone();
slabTex.repeat.set(LEN / 6, 2.5 / 6);
slabTex.needsUpdate = true;
{
  const face = new THREE.Mesh(new THREE.PlaneGeometry(LEN, 2.5), new THREE.MeshStandardMaterial({ map: slabTex, roughness: 1 }));
  face.rotation.y = Math.PI / 2;
  face.position.set(5.9, -1.25, -LEN / 2 + 40);
  slab.add(face);
  const edge = new THREE.Mesh(new THREE.BoxGeometry(0.05, 0.06, LEN), lineMat);
  edge.position.set(5.93, -0.03, -LEN / 2 + 40);
  slab.add(edge);
  slab.visible = false;
  scene.add(slab);
}

// Distant hills, like the Northern Range: too far away to move.
{
  const hillMat = new THREE.MeshStandardMaterial({ color: 0x3d5a3f, roughness: 1, flatShading: true });
  const r2 = rng(99);
  for (let i = 0; i < 14; i++) {
    const g = new THREE.IcosahedronGeometry(1, 1);
    const h = new THREE.Mesh(g, hillMat);
    const side = i % 2 ? 1 : -1;
    h.position.set(side * (40 + r2() * 220), -6, -220 - r2() * 160);
    h.scale.set(50 + r2() * 70, 20 + r2() * 28, 40 + r2() * 40);
    scene.add(h);
  }
}

// Sky dome with a vertical gradient.
const skyGeo = new THREE.SphereGeometry(600, 24, 12);
skyGeo.setAttribute('color', new THREE.BufferAttribute(new Float32Array(skyGeo.attributes.position.count * 3), 3));
const sky = new THREE.Mesh(skyGeo, new THREE.MeshBasicMaterial({ vertexColors: true, side: THREE.BackSide, fog: false }));
scene.add(sky);
function paintSky(top, horizon) {
  const pos = skyGeo.attributes.position;
  const col = skyGeo.attributes.color;
  const a = new THREE.Color(top), b = new THREE.Color(horizon), c = new THREE.Color();
  for (let i = 0; i < pos.count; i++) {
    const t = Math.max(0, Math.min(1, pos.getY(i) / 260));
    c.copy(b).lerp(a, Math.pow(t, 0.6));
    col.setXYZ(i, c.r, c.g, c.b);
  }
  col.needsUpdate = true;
}

// ------------------------------------------------------------------ the truck
// Built in metres from the FZJ105's size: 4.89 m long, 1.94 m wide, 2.85 m wheelbase,
// 0.895 m front and 1.145 m rear overhang. Parts are placed with (x, v, u): x to the right,
// v up, u forward (world z = -u). The truck faces -z; its right side (+x) carries the snorkel.
const truckRoot = new THREE.Group();
scene.add(truckRoot);
let truck = null; // { body, wheels:[], R, raise, lamps:{...}, spots:[], exhaust }

const M = {
  trim: new THREE.MeshStandardMaterial({ color: 0x2b2e31, roughness: 0.75 }),
  black: new THREE.MeshStandardMaterial({ color: 0x151617, roughness: 0.6, metalness: 0.2 }),
  chrome: new THREE.MeshStandardMaterial({ color: 0xd0d4d8, roughness: 0.25, metalness: 0.9 }),
  // Phong, not Standard: it ignores scene.environment, so the tinted glass stays dark
  glass: new THREE.MeshPhongMaterial({ color: 0x0b0f13, specular: 0x333a40, shininess: 90, side: THREE.DoubleSide }),
  tyre: new THREE.MeshStandardMaterial({ color: 0x1b1b1a, roughness: 0.92 }),
  rim: new THREE.MeshStandardMaterial({ color: 0xb9bdc1, roughness: 0.35, metalness: 0.7, side: THREE.DoubleSide }),
  bumper: new THREE.MeshStandardMaterial({ color: 0x2b2e31, roughness: 0.85 }),
  step: new THREE.MeshStandardMaterial({ color: 0xb4b2ac, roughness: 0.4, metalness: 0.6 }),
  plate: new THREE.MeshStandardMaterial({ color: 0xf2f2ee, roughness: 0.5 }),
  head: new THREE.MeshStandardMaterial({ color: 0xdfe5ea, roughness: 0.1, metalness: 0.3, emissive: 0xfff3d6, emissiveIntensity: 0 }),
  amber: new THREE.MeshStandardMaterial({ color: 0xe8952a, roughness: 0.3, emissive: 0xff9a2a, emissiveIntensity: 0 }),
  tail: new THREE.MeshStandardMaterial({ color: 0x6a2218, roughness: 0.25, emissive: 0xff1a1a, emissiveIntensity: 0 }),
  bar: new THREE.MeshStandardMaterial({ color: 0xe9eef2, roughness: 0.2, emissive: 0xffffff, emissiveIntensity: 0 }),
};
const paintMat = new THREE.MeshPhysicalMaterial({ color: 0xffffff, metalness: 0.35, roughness: 0.38, clearcoat: 0.6, clearcoatRoughness: 0.2 });

function add(parent, geo, mat, x, v, u, shadow = true) {
  const m = new THREE.Mesh(geo, mat);
  m.position.set(x, v, -u);
  m.castShadow = shadow;
  parent.add(m);
  return m;
}
function box(parent, mat, w, h, l, x, v, u) {
  return add(parent, new THREE.BoxGeometry(w, h, l), mat, x, v, u);
}
// A box with rounded edges and corners (most small parts).
function rbox(parent, mat, w, h, l, x, v, u, rad = 0.02) {
  const r = Math.min(rad, Math.min(w, h, l) / 2 - 1e-4);
  const g = r > 0.002 ? new RoundedBoxGeometry(w, h, l, 3, r) : new THREE.BoxGeometry(w, h, l);
  return add(parent, g, mat, x, v, u);
}
// A side profile in (u, v), extruded across the truck with rounded edges. bevelOffset keeps the
// outline where it was drawn, so the arches and overall size stay true.
function sideExtrude(shape, width, bevel, steps = 1) {
  const g = new THREE.ExtrudeGeometry(shape, {
    depth: width - 2 * bevel, steps, bevelEnabled: true, bevelThickness: bevel, bevelSize: bevel,
    bevelOffset: -bevel, bevelSegments: 5, curveSegments: 40,
  });
  g.translate(0, 0, -(width - 2 * bevel) / 2);
  g.rotateY(Math.PI / 2);
  return g;
}
// A plan-view outline in (x, u), extruded upwards from v0 by h: bumpers that wrap the corners.
function planExtrude(shape, v0, h, bevel) {
  const g = new THREE.ExtrudeGeometry(shape, {
    depth: h - 2 * bevel, bevelEnabled: true, bevelThickness: bevel, bevelSize: bevel,
    bevelOffset: -bevel, bevelSegments: 3, curveSegments: 16,
  });
  g.rotateX(-Math.PI / 2); // shape y (u) -> world -z, extrusion -> up
  g.translate(0, v0 + bevel, 0);
  return g;
}
function roundRect(x0, x1, u0, u1, rFront, rBack) {
  const s = new THREE.Shape();
  s.moveTo(x0 + rBack, u0);
  s.lineTo(x1 - rBack, u0);
  s.quadraticCurveTo(x1, u0, x1, u0 + rBack);
  s.lineTo(x1, u1 - rFront);
  s.quadraticCurveTo(x1, u1, x1 - rFront, u1);
  s.lineTo(x0 + rFront, u1);
  s.quadraticCurveTo(x0, u1, x0, u1 - rFront);
  s.lineTo(x0, u0 + rBack);
  s.quadraticCurveTo(x0, u0, x0 + rBack, u0);
  return s;
}
function sideShape(pts) {
  const s = new THREE.Shape();
  s.moveTo(pts[0][0], pts[0][1]);
  for (let i = 1; i < pts.length; i++) s.lineTo(pts[i][0], pts[i][1]);
  return s;
}
function tube(parent, mat, r, a, b, seg = 12) {
  // a, b are [x, v, u]
  const A = new THREE.Vector3(a[0], a[1], -a[2]);
  const B = new THREE.Vector3(b[0], b[1], -b[2]);
  const len = A.distanceTo(B);
  const m = new THREE.Mesh(new THREE.CylinderGeometry(r, r, len, seg), mat);
  m.position.copy(A).add(B).multiplyScalar(0.5);
  m.quaternion.setFromUnitVectors(new THREE.Vector3(0, 1, 0), B.clone().sub(A).normalize());
  m.castShadow = true;
  parent.add(m);
  return m;
}
// Raise the middle of the top surfaces (hood, roof) so they're crowned, not flat.
function crown(g, vMin, amt, hw) {
  const p = g.attributes.position;
  for (let i = 0; i < p.count; i++) {
    const y = p.getY(i);
    if (y <= vMin) continue;
    const k = Math.max(0, 1 - (p.getX(i) / hw) ** 2);
    p.setY(i, y + amt * k * Math.min(1, (y - vMin) / 0.12));
  }
  p.needsUpdate = true;
  return g;
}
const smooth = (g, angle = 0.62) => toCreasedNormals(g, angle);

// A 16-inch steel or alloy wheel on an all-terrain tyre, axle along x.
function makeWheel(R) {
  const w = new THREE.Group();
  const spin = new THREE.Group();
  w.add(spin);
  const W = 0.27 * (R / 0.396) ** 0.6;
  const Rr = 0.205; // 16" rim
  // tyre: a rounded cross-section turned around the axle
  const sh = 0.04;
  const prof = [[Rr, -W * 0.4], [Rr + 0.025, -W * 0.47], [(Rr + R) / 2, -W * 0.5], [R - sh, -W * 0.5]];
  for (let i = 1; i <= 6; i++) {
    const a = (i / 6) * (Math.PI / 2);
    prof.push([R - sh + sh * Math.sin(a), -W * 0.5 + sh - sh * Math.cos(a)]);
  }
  const half = prof.slice();
  for (let i = half.length - 1; i >= 0; i--) prof.push([half[i][0], -half[i][1]]);
  const tyreGeo = new THREE.LatheGeometry(prof.map(([r0, y]) => new THREE.Vector2(r0, y)), 56);
  tyreGeo.rotateZ(-Math.PI / 2);
  const tyre = new THREE.Mesh(tyreGeo, M.tyre);
  tyre.castShadow = true;
  spin.add(tyre);
  // staggered tread blocks
  const lugs = [];
  const n = 30;
  for (let i = 0; i < n; i++) {
    const a = (i / n) * Math.PI * 2;
    for (const side of [-1, 1]) {
      const off = side * (W * 0.2 + ((i % 2) ? 0.015 : -0.015));
      lugs.push(new THREE.BoxGeometry(W * 0.36, 0.026, 0.07).rotateX(a + side * 0.04)
        .translate(off, Math.cos(a + side * 0.04) * (R + 0.006), Math.sin(a + side * 0.04) * (R + 0.006)));
    }
  }
  spin.add(new THREE.Mesh(mergeGeometries(lugs), M.tyre));
  // rim barrel and a dished face with six holes, hub cap and nuts, on both sides
  const barrel = new THREE.Mesh(new THREE.CylinderGeometry(Rr, Rr, W * 0.82, 40, 1, true), M.rim);
  barrel.rotation.z = Math.PI / 2;
  spin.add(barrel);
  const dish = new THREE.LatheGeometry([[0.001, 0.03], [0.06, 0.03], [0.09, 0.022], [0.15, 0.008], [Rr - 0.012, 0], [Rr, -0.02]]
    .map(([r0, y]) => new THREE.Vector2(r0, y)), 40);
  dish.rotateZ(-Math.PI / 2);
  const holeGeo = new THREE.CircleGeometry(0.03, 16).rotateY(Math.PI / 2);
  const nutGeo = new THREE.CylinderGeometry(0.012, 0.012, 0.022, 6).rotateZ(Math.PI / 2);
  for (const sx of [1, -1]) {
    const face = new THREE.Group();
    face.position.x = sx * (W * 0.41 - 0.035);
    face.scale.x = sx;
    face.add(new THREE.Mesh(dish, M.rim));
    const holes = [], nuts = [];
    for (let k = 0; k < 6; k++) {
      const a = (k / 6) * Math.PI * 2;
      holes.push(holeGeo.clone().translate(0.0105, Math.cos(a) * 0.128, Math.sin(a) * 0.128));
      nuts.push(nutGeo.clone().translate(0.04, Math.cos(a + 0.52) * 0.072, Math.sin(a + 0.52) * 0.072));
    }
    face.add(new THREE.Mesh(mergeGeometries(holes), M.black));
    face.add(new THREE.Mesh(mergeGeometries(nuts), M.chrome));
    const cap = new THREE.Mesh(new THREE.CylinderGeometry(0.05, 0.056, 0.03, 24).rotateZ(Math.PI / 2), M.rim);
    cap.position.x = 0.04;
    face.add(cap);
    spin.add(face);
  }
  return { group: w, spin, width: W };
}

let contactTex = null;
function contactShadow() {
  if (!contactTex) {
    const c = document.createElement('canvas');
    c.width = 64; c.height = 128;
    const g = c.getContext('2d');
    const r = g.createRadialGradient(32, 64, 4, 32, 64, 62);
    r.addColorStop(0, 'rgba(0,0,0,0.62)');
    r.addColorStop(0.6, 'rgba(0,0,0,0.35)');
    r.addColorStop(1, 'rgba(0,0,0,0)');
    g.fillStyle = r;
    g.fillRect(0, 0, 64, 128);
    contactTex = new THREE.CanvasTexture(c);
  }
  const m = new THREE.Mesh(new THREE.PlaneGeometry(2.7, 5.8),
    new THREE.MeshBasicMaterial({ map: contactTex, transparent: true, depthWrite: false }));
  m.rotation.x = -Math.PI / 2;
  m.position.y = 0.014;
  m.renderOrder = 1;
  return m;
}

function buildTruck() {
  if (truck) {
    truckRoot.remove(truck.body);
    truckRoot.remove(truck.shadow);
    truck.wheels.forEach((w) => truckRoot.remove(w.group));
    truck.spots.forEach((s) => { truckRoot.remove(s); truckRoot.remove(s.target); });
  }
  const paint = cfg.custom || (PAINTS.find((p) => p.code === cfg.paint) || PAINTS[0]).hex;
  paintMat.color.set(paint);
  const matte = cfg.finish === 'matte';
  paintMat.roughness = matte ? 0.82 : 0.38;
  paintMat.metalness = matte ? 0.05 : 0.35;
  paintMat.clearcoat = matte ? 0 : 0.6;
  M.rim.color.set(cfg.wheels === 'steel' ? 0x2e2f2c : 0xb9bdc1);
  M.rim.metalness = cfg.wheels === 'steel' ? 0.3 : 0.7;
  M.rim.roughness = cfg.wheels === 'steel' ? 0.6 : 0.35;
  M.bumper.color.set(cfg.trim === 'grey' ? 0x7d7772 : 0x2b2e31);

  const tyreIn = cfg.tyre === '31' ? STOCK_TYRE_IN : Number(cfg.tyre);
  const R = (tyreIn * 0.0254) / 2;
  const R0 = (STOCK_TYRE_IN * 0.0254) / 2;
  const lift = tyreIn >= 33 ? 0.05 : 0;
  const raise = R - R0 + lift;
  const body = new THREE.Group();
  truckRoot.add(body);
  const r = raise;

  // Proportions traced from the 100-series side and front drawings: long hood rising to the
  // cowl, raked windscreen, flat roof, sloping rear glass, big flared arches, and a cabin that
  // narrows towards the roof (1.72 m at the belt line, about 1.40 m at the top).
  const belt = 1.25 + r, roofV = 1.85 + r;
  const f = (v) => 1 - 0.19 * Math.max(0, Math.min(1, (v - belt) / (roofV - belt)));
  const taper = (g) => {
    const p = g.attributes.position;
    for (let i = 0; i < p.count; i++) p.setX(i, p.getX(i) * f(p.getY(i)));
    p.needsUpdate = true;
    return g;
  };
  const quad = (mat, pts) => { // four [x, v, u] corners
    const g = new THREE.BufferGeometry();
    const a = [];
    for (const i of [0, 1, 2, 0, 2, 3]) a.push(pts[i][0], pts[i][1], -pts[i][2]);
    g.setAttribute('position', new THREE.Float32BufferAttribute(a, 3));
    g.computeVertexNormals();
    body.add(new THREE.Mesh(g, mat));
  };

  // lower body with wheel arches, rounded edges and a crowned hood
  const vb = 0.42 + r, vc = R, rA = R + 0.105;
  const s = new THREE.Shape();
  s.moveTo(2.25, vb);
  s.lineTo(2.33, 0.5 + r);
  s.lineTo(2.34, 1.02 + r);
  s.quadraticCurveTo(2.345, 1.15 + r, 2.18, 1.165 + r);
  s.lineTo(0.92, belt);
  s.lineTo(-2.44, belt + 0.01);
  s.quadraticCurveTo(-2.55, belt + 0.01, -2.56, belt - 0.08);
  s.lineTo(-2.57, 0.5 + r);
  s.lineTo(-2.48, vb);
  for (const uc of [-1.425, 1.425]) {
    const dv = vb - vc;
    const du = Math.sqrt(Math.max(0.01, rA * rA - dv * dv));
    s.lineTo(uc - du, vb);
    s.absarc(uc, vc, rA, Math.atan2(dv, -du), Math.atan2(dv, du), true);
  }
  s.lineTo(2.25, vb);
  const lower = new THREE.Mesh(smooth(crown(sideExtrude(s, 1.86, 0.07, 12), 0.95 + r, 0.035, 0.93)), paintMat);
  lower.castShadow = true;
  body.add(lower);

  // cabin
  const cabShape = new THREE.Shape();
  cabShape.moveTo(0.92, belt);
  cabShape.lineTo(0.04, 1.78 + r);
  cabShape.quadraticCurveTo(-0.04, 1.845 + r, -0.2, 1.848 + r);
  cabShape.lineTo(-1.96, 1.85 + r);
  cabShape.quadraticCurveTo(-2.1, 1.85 + r, -2.16, 1.8 + r);
  cabShape.lineTo(-2.5, belt + 0.04);
  cabShape.lineTo(-2.52, belt);
  cabShape.lineTo(0.92, belt);
  const cabin = new THREE.Mesh(smooth(taper(crown(sideExtrude(cabShape, 1.72, 0.06, 12), 1.72 + r, 0.03, 0.86))), paintMat);
  cabin.castShadow = true;
  body.add(cabin);

  // glass: side windows follow the lean of the cabin sides
  const sideGlass = [
    [[0.78, 1.3], [0.12, 1.715], [-0.31, 1.72], [-0.31, 1.3]],
    [[-0.4, 1.3], [-0.4, 1.73], [-1.12, 1.74], [-1.12, 1.3]],
    [[-1.21, 1.3], [-1.21, 1.74], [-2.0, 1.745], [-2.08, 1.3]],
  ];
  for (const poly of sideGlass) {
    for (const side of [1, -1]) {
      const g = new THREE.ShapeGeometry(sideShape(poly.map(([u, v]) => [u, v + r])));
      g.rotateY(Math.PI / 2);
      g.translate(side * 0.866, 0, 0);
      taper(g);
      g.computeVertexNormals();
      body.add(new THREE.Mesh(g, M.glass));
    }
  }
  {
    const vB = 1.34 + r, vT = 1.76 + r, uB = 0.858, uT = 0.13, hw = 0.79;
    quad(M.glass, [[-hw * f(vB), vB, uB], [hw * f(vB), vB, uB], [hw * f(vT), vT, uT], [-hw * f(vT), vT, uT]]);
    const rT = 1.77 + r, rB = 1.36 + r, ruT = -2.215, ruB = -2.489, rw = 0.72;
    quad(M.glass, [[-rw * f(rB), rB, ruB], [rw * f(rB), rB, ruB], [rw * f(rT), rT, ruT], [-rw * f(rT), rT, ruT]]);
    // wipers
    for (const sx of [0.32, -0.28]) tube(body, M.black, 0.008, [sx - 0.3, 1.31 + r, 0.9], [sx + 0.12, 1.36 + r, 0.83], 6);
  }

  // front: grille with a chrome surround, wrap-around headlights and indicators
  rbox(body, M.chrome, 0.96, 0.25, 0.04, 0, 0.955 + r, 2.345, 0.02);
  rbox(body, M.black, 0.9, 0.2, 0.045, 0, 0.955 + r, 2.35, 0.01);
  for (const v of [0.885, 0.93, 0.975, 1.02]) box(body, M.chrome, 0.86, 0.012, 0.02, 0, v + r, 2.373);
  for (const sx of [1, -1]) {
    rbox(body, M.head, 0.38, 0.22, 0.07, sx * 0.68, 0.99 + r, 2.33, 0.035);
    for (const dx of [-0.085, 0.085]) {
      const ref = add(body, new THREE.CircleGeometry(0.055, 24), M.chrome, sx * 0.68 + dx, 0.99 + r, 2.367, false);
      ref.rotation.y = 0;
      ref.rotation.x = 0;
      ref.lookAt(ref.position.x, ref.position.y, ref.position.z - 1);
    }
    rbox(body, M.amber, 0.07, 0.13, 0.17, sx * 0.905, 0.99 + r, 2.24, 0.025);
    rbox(body, M.amber, 0.13, 0.05, 0.03, sx * 0.7, 0.845 + r, 2.35, 0.012);
  }
  // hood seams along the fenders
  for (const sx of [1, -1]) tube(body, M.black, 0.004, [sx * 0.74, 1.18 + r, 2.16], [sx * 0.74, 1.265 + r, 0.95], 6);

  if (cfg.bumper === 'steel') {
    add(body, planExtrude(roundRect(-0.99, 0.99, 2.28, 2.62, 0.1, 0.02), 0.46 + r, 0.34, 0.02), M.black, 0, 0, 0);
    for (const sx of [1, -1]) tube(body, M.black, 0.03, [sx * 0.46, 0.78 + r, 2.56], [sx * 0.46, 1.12 + r, 2.56]);
    tube(body, M.black, 0.03, [-0.46, 1.12 + r, 2.56], [0.46, 1.12 + r, 2.56]);
    rbox(body, M.trim, 0.5, 0.16, 0.14, 0, 0.66 + r, 2.62, 0.02);
    const drum = add(body, new THREE.CylinderGeometry(0.075, 0.075, 0.42, 20), M.chrome, 0, 0.66 + r, 2.7);
    drum.rotation.z = Math.PI / 2;
  } else {
    // stock bumper: wraps round the front corners
    add(body, planExtrude(roundRect(-0.97, 0.97, 2.2, 2.47, 0.17, 0.04), 0.46 + r, 0.34, 0.03), M.bumper, 0, 0, 0);
    for (const sx of [1, -1]) rbox(body, M.head, 0.17, 0.075, 0.02, sx * 0.7, 0.56 + r, 2.472, 0.01);
    rbox(body, M.plate, 0.52, 0.12, 0.015, 0, 0.66 + r, 2.474, 0.008);
  }

  // rear: wrap-around tail lamps, bumper, plate, door seams
  add(body, planExtrude(roundRect(-0.96, 0.96, -2.73, -2.5, 0.03, 0.12), 0.47 + r, 0.24, 0.025), M.bumper, 0, 0, 0);
  rbox(body, M.plate, 0.52, 0.14, 0.02, 0, 0.86 + r, -2.585, 0.01);
  for (const sx of [1, -1]) {
    rbox(body, M.tail, 0.17, 0.4, 0.05, sx * 0.845, 0.98 + r, -2.565, 0.02);
    rbox(body, M.tail, 0.05, 0.4, 0.2, sx * 0.918, 0.98 + r, -2.47, 0.02);
    rbox(body, M.tail, 0.3, 0.09, 0.03, sx * 0.47, 1.1 + r, -2.585, 0.012);
  }
  if (cfg.door === 'barn') box(body, M.black, 0.014, 0.6, 0.012, 0.18, 0.95 + r, -2.585);
  else box(body, M.black, 1.5, 0.014, 0.012, 0, 0.97 + r, -2.585);
  if (cfg.rear === 'carrier') {
    rbox(body, M.black, 1.9, 0.1, 0.1, 0, 0.7 + r, -2.8, 0.03);
    rbox(body, M.black, 0.08, 0.46, 0.08, 0.45, 0.92 + r, -2.85, 0.02);
    const spare = makeWheel(R);
    spare.group.rotation.y = Math.PI / 2;
    spare.group.position.set(0.45, 1.12 + r, 3.0);
    body.add(spare.group);
  }

  // sides: door seams, handles, chrome belt moulding, lower cladding, steps, mirrors, flares
  const archTop = (u, uc) => vc + Math.sqrt(Math.max(0, rA * rA - (u - uc) ** 2));
  for (const sx of [1, -1]) {
    box(body, M.black, 0.01, 0.8, 0.01, sx * 0.932, 0.86 + r, 0.8);
    box(body, M.black, 0.01, 0.8, 0.01, sx * 0.932, 0.86 + r, -0.36);
    const v0 = archTop(-1.16, -1.425) + 0.02;
    box(body, M.black, 0.01, belt - v0, 0.01, sx * 0.932, (belt + v0) / 2, -1.16);
    for (const u of [0.28, -0.92]) rbox(body, M.black, 0.03, 0.045, 0.17, sx * 0.94, 1.15 + r, u, 0.015);
    rbox(body, M.chrome, 0.012, 0.018, 2.9, sx * 0.872, belt + 0.02, -0.63, 0.006);
    rbox(body, M.black, 0.01, 0.06, 0.16, sx * 0.87 * f(1.33 + r), 1.33 + r, -2.27, 0.008);
    rbox(body, M.bumper, 0.02, 0.17, 1.84, sx * 0.935, 0.53 + r, 0, 0.008);
    rbox(body, M.trim, 0.014, 0.018, 1.84, sx * 0.94, 0.63 + r, 0, 0.006);
    rbox(body, M.step, 0.28, 0.05, 1.9, sx * 0.975, 0.36 + r, -0.075, 0.02);
    for (const u of [0.9, -1.05]) rbox(body, M.black, 0.3, 0.055, 0.04, sx * 0.975, 0.36 + r, u, 0.01);
    rbox(body, M.black, 0.1, 0.05, 0.08, sx * 0.93, 1.31 + r, 0.7, 0.015);
    rbox(body, paintMat, 0.09, 0.21, 0.25, sx * 1.03, 1.34 + r, 0.68, 0.04);
    for (const uc of [1.425, -1.425]) {
      const flare = new THREE.Mesh(new THREE.TorusGeometry(rA + 0.02, 0.055, 10, 48, Math.PI), paintMat);
      flare.rotation.y = Math.PI / 2;
      flare.position.set(sx * 0.95, vc, -uc);
      flare.castShadow = true;
      body.add(flare);
    }
  }

  // underneath: axles, chassis, exhaust
  for (const uc of [1.425, -1.425]) {
    const ax = add(body, new THREE.CylinderGeometry(0.07, 0.07, 1.5, 16), M.black, 0, R, uc);
    ax.rotation.z = Math.PI / 2;
    add(body, new THREE.SphereGeometry(0.17, 20, 14), M.black, uc > 0 ? 0.12 : 0, R, uc);
  }
  for (const sx of [1, -1]) box(body, M.black, 0.1, 0.16, 4.6, sx * 0.5, 0.48 + r, 0);
  const exhaust = add(body, new THREE.CylinderGeometry(0.035, 0.035, 0.3, 16), M.chrome, -0.55, 0.4 + r, -2.55);
  exhaust.rotation.x = Math.PI / 2;

  // roof (top of the cabin is about 1.40 m wide)
  const top = 1.88 + r;
  if (cfg.roof === 'none' || cfg.roof === 'rails') {
    for (let i = 0; i < 5; i++) rbox(body, paintMat, 0.035, 0.012, 1.0, -0.4 + i * 0.2, top - 0.008, -1.5, 0.005);
  }
  if (cfg.roof === 'rails') {
    for (const sx of [1, -1]) {
      rbox(body, M.black, 0.04, 0.04, 1.95, sx * 0.6, top + 0.05, -1.05, 0.015);
      for (const u of [-0.15, -1.05, -1.95]) rbox(body, M.black, 0.05, 0.05, 0.08, sx * 0.6, top + 0.02, u, 0.012);
    }
  } else if (cfg.roof === 'basket') {
    const v0 = top + 0.07, v1 = top + 0.2, L = 2.2, uc = -0.85;
    for (const sx of [1, -1]) {
      tube(body, M.black, 0.02, [sx * 0.66, v0, uc + L / 2], [sx * 0.66, v0, uc - L / 2], 8);
      tube(body, M.black, 0.017, [sx * 0.66, v1, uc + L / 2], [sx * 0.66, v1, uc - L / 2], 8);
      for (let i = 0; i <= 6; i++) tube(body, M.black, 0.013, [sx * 0.66, v0, uc + L / 2 - (i * L) / 6], [sx * 0.66, v1, uc + L / 2 - (i * L) / 6], 6);
      for (const u of [-0.1, -1.0, -1.9]) rbox(body, M.black, 0.05, 0.07, 0.06, sx * 0.6, top + 0.03, u, 0.012);
    }
    for (const u of [uc + L / 2, uc - L / 2]) {
      tube(body, M.black, 0.02, [-0.66, v0, u], [0.66, v0, u], 8);
      tube(body, M.black, 0.017, [-0.66, v1, u], [0.66, v1, u], 8);
    }
    for (let i = 0; i < 6; i++) box(body, M.black, 0.03, 0.02, L, -0.5 + i * 0.2, v0 - 0.01, uc);
  } else if (cfg.roof === 'platform') {
    const v0 = top + 0.08;
    for (let i = 0; i < 9; i++) rbox(body, M.black, 1.44, 0.03, 0.09, 0, v0, 0.3 - i * 0.29, 0.01);
    for (const sx of [1, -1]) {
      rbox(body, M.black, 0.05, 0.06, 2.42, sx * 0.72, v0, -0.86, 0.015);
      for (const u of [-0.1, -1.0, -1.9]) rbox(body, M.black, 0.05, 0.07, 0.06, sx * 0.6, top + 0.03, u, 0.012);
    }
    rbox(body, M.black, 1.2, 0.09, 0.08, 0, v0 + 0.08, 0.36, 0.025);
    rbox(body, M.bar, 1.14, 0.055, 0.012, 0, v0 + 0.08, 0.405, 0.005);
  }

  if (cfg.sunroof === 'on') {
    const v = top + 0.002, hw = 0.4;
    quad(M.glass, [[-hw, v, -0.2], [hw, v, -0.2], [hw, v, -0.98], [-hw, v, -0.98]]);
  }

  // snorkel up the right-hand A-pillar
  if (cfg.snorkel === 'on') {
    rbox(body, M.black, 0.02, 0.2, 0.24, 0.945, 1.05 + r, 1.3, 0.01);
    tube(body, M.black, 0.048, [0.98, 1.0 + r, 1.3], [0.98, 1.27 + r, 1.0], 20);
    tube(body, M.black, 0.048, [0.98, 1.27 + r, 1.0], [0.83, 1.8 + r, 0.16], 20);
    const head = rbox(body, M.black, 0.13, 0.15, 0.26, 0.83, 1.88 + r, 0.22, 0.05);
    head.rotation.x = -0.12;
  }

  // wheels
  const wheels = [];
  for (const uc of [1.425, -1.425]) {
    for (const sx of [1, -1]) {
      const w = makeWheel(R);
      w.group.position.set(sx * 0.815, R, -uc);
      truckRoot.add(w.group);
      wheels.push(w);
    }
  }
  const shadow = contactShadow();
  truckRoot.add(shadow);

  // headlight beams (on at night with the engine running)
  const spots = [];
  for (const sx of [1, -1]) {
    const sp = new THREE.SpotLight(0xfff0d6, 0, 60, 0.42, 0.55, 1.2);
    sp.position.set(sx * 0.68, 0.99 + r, -2.42);
    sp.target.position.set(sx * 0.9, 0, -24);
    truckRoot.add(sp);
    truckRoot.add(sp.target);
    spots.push(sp);
  }

  truck = { body, wheels, R, raise: r, spots, shadow, exhaustPos: new THREE.Vector3(-0.55, 0.4 + r, 2.72) };
  applyLights();
}

// ------------------------------------------------------------------ exhaust puffs
const puffMat = new THREE.SpriteMaterial({ map: puffTexture(), color: 0xd9dde2, transparent: true, depthWrite: false, opacity: 0 });
const puffs = [];
for (let i = 0; i < 28; i++) {
  const sp = new THREE.Sprite(puffMat.clone());
  sp.visible = false;
  scene.add(sp);
  puffs.push({ sp, age: 0, life: 1, vel: new THREE.Vector3() });
}
let puffClock = 0;
function updatePuffs(dt, engineOn, rpm, vMs, night) {
  puffClock += dt;
  const rate = engineOn ? Math.min(8, 2 + (rpm || 700) / 450) : 0;
  if (rate > 0 && puffClock > 1 / rate) {
    puffClock = 0;
    const p = puffs.find((q) => !q.sp.visible);
    if (p) {
      p.sp.visible = true;
      p.age = 0;
      p.life = 1.4 + Math.random() * 0.6;
      p.sp.position.copy(truck.exhaustPos).applyMatrix4(truck.body.matrixWorld);
      p.vel.set((Math.random() - 0.5) * 0.25, 0.25 + Math.random() * 0.15, 0.9 + vMs);
      p.base = night ? 0.16 : 0.32;
    }
  }
  for (const p of puffs) {
    if (!p.sp.visible) continue;
    p.age += dt;
    const k = p.age / p.life;
    if (k >= 1) { p.sp.visible = false; continue; }
    p.sp.position.addScaledVector(p.vel, dt);
    const sc = 0.14 + k * 0.75;
    p.sp.scale.set(sc, sc, sc);
    p.sp.material.opacity = p.base * (1 - k) * Math.min(1, k * 6);
  }
}

// ------------------------------------------------------------------ day / night
let night = false;
function isNight() {
  if (cfg.sky === 'day') return false;
  if (cfg.sky === 'night') return true;
  const h = new Date().getHours();
  return h < 6 || h >= 18;
}
function applySky() {
  night = isNight();
  if (night) {
    paintSky('#04060b', '#182030');
    scene.background = new THREE.Color(0x141b27);
    scene.fog = new THREE.Fog(0x141b27, 14, 150);
    hemi.color.set(0x34446a); hemi.groundColor.set(0x0b0d10); hemi.intensity = 0.45;
    sun.color.set(0x9fb4ff); sun.intensity = 0.35;
    scene.environmentIntensity = 0.25;
  } else {
    paintSky('#5f97d6', '#d5e4ee');
    scene.background = new THREE.Color(0xc9dbe8);
    scene.fog = new THREE.Fog(0xc9dbe8, 45, 330);
    hemi.color.set(0xbcd6ff); hemi.groundColor.set(0x4a5a3a); hemi.intensity = 1.2;
    sun.color.set(0xfff1dc); sun.intensity = 2.4;
    scene.environmentIntensity = 1.0;
  }
  applyLights();
}
function applyLights() {
  if (!truck) return;
  const on = engineOn();
  const beams = night && on;
  M.head.emissiveIntensity = beams ? 2.2 : 0;
  M.tail.emissiveIntensity = night && on ? 1.4 : 0;
  M.bar.emissiveIntensity = beams && cfg.roof === 'platform' ? 2.5 : 0;
  truck.spots.forEach((sp) => { sp.intensity = beams ? 260 : 0; });
}
function engineOn() {
  return S.conn !== 'none' && S.motion !== 'off';
}

// ------------------------------------------------------------------ cameras
const views = {
  drive: { pos: [0, 2.1, 9.4], look: [0, 0.85, -6], fov: 42 },
  q: { pos: [5.4, 2.25, -6.1], look: [0, 0.95, 0.1], fov: 40, fitW: 2.7 },
  side: { pos: [10.5, 1.35, 0.2], look: [0, 1.0, 0.2], fov: 30, fitW: 3.35 },
};
// Move the camera back far enough that the whole truck fits across a narrow (portrait) screen.
function viewPose(v) {
  const look = new THREE.Vector3(...v.look);
  const pos = new THREE.Vector3(...v.pos);
  if (v.fitW) {
    const hf = Math.atan(Math.tan(THREE.MathUtils.degToRad(v.fov / 2)) * persp.aspect);
    const need = v.fitW / Math.tan(hf);
    const dir = pos.clone().sub(look);
    if (need > dir.length()) pos.copy(look).addScaledVector(dir.normalize(), need);
  }
  return { pos, look };
}
const camPos = new THREE.Vector3(...views.drive.pos);
const camLook = new THREE.Vector3(...views.drive.look);
function resize() {
  if (!renderer) return;
  const w = canvas.clientWidth, h = canvas.clientHeight;
  if (!w || !h) return;
  renderer.setSize(w, h, false);
  persp.aspect = w / h;
  persp.updateProjectionMatrix();
  // 2D: fit the truck's length with room for the HUD above it
  let halfH = 2.1;
  if ((w / h) * halfH < 3.1) halfH = 3.1 / (w / h);
  ortho.left = -halfH * (w / h); ortho.right = halfH * (w / h);
  ortho.top = halfH * 1.2; ortho.bottom = -halfH * 0.8;
  ortho.updateProjectionMatrix();
}
window.addEventListener('resize', resize);

// ------------------------------------------------------------------ animation
let dist = 0, vAnim = 0, vPrevForAccel = 0, accel = 0, wheelAngle = 0, t = 0, pitch = 0, rpmAnim = 0;
let last = performance.now();
function frame(now) {
  requestAnimationFrame(frame);
  const dt = Math.min(0.1, (now - last) / 1000);
  last = now;
  if (!renderer || !visible || document.hidden || !truck) return;
  t += dt;

  const on = engineOn();
  const driving = on && S.motion === 'driving';
  let target = 0;
  if (driving) target = S.speed != null ? S.speed : Math.max(12, Math.min(80, (S.rpm || 1500) * 0.03));
  vAnim += (target - vAnim) * (1 - Math.exp(-dt / 0.9));
  if (vAnim < 0.05 && target === 0) vAnim = 0;
  const vMs = vAnim / 3.6;
  const a = (vAnim - vPrevForAccel) / Math.max(dt, 1e-3);
  vPrevForAccel = vAnim;
  accel += (a - accel) * (1 - Math.exp(-dt / 0.4));
  rpmAnim += ((on ? S.rpm || 700 : 0) - rpmAnim) * (1 - Math.exp(-dt / 0.3));

  dist += vMs * dt;
  asphaltTex.offset.y = (dist / 6) % 1;
  gravelTex.offset.y = (dist / 4) % 1;
  grassTex.offset.y = (dist / 12) % 1;
  slabTex.offset.x = (dist / 6) % 1;
  for (const sc of scrollers) {
    sc.items.forEach((it, i) => {
      dummy.position.set(it.x, it.y, wrapZ(it.base + dist, sc.period, sc.zMax));
      dummy.rotation.set(0, it.ry, 0);
      dummy.scale.setScalar(it.s);
      dummy.updateMatrix();
      sc.mesh.setMatrixAt(i, dummy.matrix);
    });
    sc.mesh.instanceMatrix.needsUpdate = true;
  }

  wheelAngle -= (vMs / truck.R) * dt;
  truck.wheels.forEach((w) => { w.spin.rotation.x = wheelAngle; });

  // body: idle shake, road bumps, nose up under acceleration
  const targetPitch = Math.max(-0.03, Math.min(0.03, accel * 0.0035));
  pitch += (targetPitch - pitch) * (1 - Math.exp(-dt / 0.35));
  let y = 0, roll = 0;
  if (on) {
    y += 0.0018 * Math.sin(t * 47) + 0.0012 * Math.sin(t * 31.7);
    roll += 0.0012 * Math.sin(t * 23.3);
  }
  if (vMs > 0.3) {
    y += 0.006 * Math.sin(dist * 1.7) * Math.min(1, vMs / 10) + 0.003 * Math.sin(dist * 4.3);
    roll += 0.004 * Math.sin(dist * 0.9);
  }
  truck.body.position.y = y;
  truck.body.rotation.set(pitch, 0, roll);
  truck.body.updateMatrixWorld();

  updatePuffs(dt, on, rpmAnim, vMs, night);

  // camera
  slab.visible = cfg.view === 'flat';
  if (cfg.view === 'flat') {
    // camera just inside the far road edge, so the posts, poles and palms on that side
    // (all beyond x = 6) are behind it and can't block the truck
    cam = ortho;
    ortho.position.set(6.0, 1.0, 0.2);
    ortho.lookAt(0, 1.0, 0.2);
  } else {
    cam = persp;
    const v = views[cfg.view] || views.drive;
    const pose = viewPose(v);
    const k = 1 - Math.exp(-dt * 3);
    camPos.lerp(pose.pos, k);
    camLook.lerp(pose.look, k);
    // side view: clip everything nearer than the far road edge (posts, poles, palms)
    const near = cfg.view === 'side' ? Math.max(0.1, camPos.x - 6.0) : 0.1;
    if (Math.abs(persp.near - near) > 0.01) { persp.near = near; persp.updateProjectionMatrix(); }
    if (Math.abs(persp.fov - v.fov) > 0.05) {
      persp.fov += (v.fov - persp.fov) * k;
      persp.updateProjectionMatrix();
    }
    persp.position.copy(camPos);
    if (cfg.view === 'drive') persp.position.x += 0.12 * Math.sin(t * 0.25);
    persp.lookAt(camLook);
  }
  sky.position.copy(cam.position);
  renderer.render(scene, cam);
}

// ------------------------------------------------------------------ HUD, tiles, customizer
const $ = (id) => document.getElementById(id);
function fmt(v, d) {
  if (v == null || Number.isNaN(v)) return '–';
  return d === 0 ? String(Math.round(v)) : Number(v).toFixed(1);
}
const tileEls = {};
for (const [key, label, unit] of TILES) {
  const el = document.createElement('div');
  el.className = 'tile';
  el.innerHTML = `<div class="l">${label}</div><div class="v">–</div><div class="n">${unit}</div>`;
  $('tiles').appendChild(el);
  tileEls[key] = el;
}

function renderHud() {
  const on = engineOn();
  sceneEl.classList.toggle('off', !on);
  let speedText = '–';
  if (S.conn !== 'none') {
    if (S.motion === 'driving') speedText = S.speed != null ? fmt(S.speed, 0) : '–';
    else speedText = '0';
  }
  $('spd').textContent = speedText;
  $('src').textContent = S.motion === 'driving' && S.speed != null ? (S.speedSrc || '') : '';
  const bits = [];
  if (S.rpm != null) bits.push(`${fmt(S.rpm, 0)} rpm`);
  if (S.coolant_c != null) bits.push(`${fmt(S.coolant_c, 0)} °C`);
  if (S.volts != null) bits.push(`${fmt(S.volts, 1)} V`);
  if (S.fuel_lph_est != null && on) bits.push(`~${fmt(S.fuel_lph_est, 1)} L/h`);
  $('sub').textContent = S.conn === 'none' ? 'Not connected' : bits.join(' · ') || '…';

  let chip = 'Not connected', color = 'var(--dim)';
  if (S.conn !== 'none') {
    if (S.motion === 'driving') {
      chip = S.speed == null ? 'Driving · no GPS' : 'Driving';
      color = 'var(--green)';
    } else if (S.motion === 'idle') {
      chip = 'Idling'; color = 'var(--accent)';
    } else {
      chip = 'Engine off';
    }
    if (S.conn === 'demo') chip = `Demo · ${chip.toLowerCase()}`;
  }
  $('chip').querySelector('span').textContent = chip;
  $('chip').querySelector('i').style.background = color;

  const running = S.rpm != null && S.rpm > 0;
  for (const [key, , unit, dec] of TILES) {
    const el = tileEls[key];
    const v = S[key];
    let cls = '', note = unit;
    if (key === 'iat_c' && v != null && (v <= -40 || v >= 140)) {
      cls = 'bad'; note = '°C · sensor dropout (P0110)';
    } else if (key === 'speed_kmh' && v === 0 && S.gps_kmh != null && S.gps_kmh > 10) {
      cls = 'warn'; note = `km/h · GPS says ${fmt(S.gps_kmh, 0)} (P0500)`;
    } else if (key === 'speed_kmh' && v === 0 && (S.rpm || 0) > 1500 && (S.load_pct || 0) > 35) {
      cls = 'warn'; note = 'km/h · 0 while driving (P0500)';
    } else if (key === 'kmpl_trip') {
      // GPS distance over the estimated litres since connecting (or since the log started).
      const parts = [];
      if (v != null) parts.push(`${fmt(v * 2.352145, 1)} mpg`);
      if (S.kmpl_now != null) parts.push(`now ${fmt(S.kmpl_now, 1)}`);
      note = parts.length ? `km/L · ${parts.join(' · ')}` : (S.conn === 'none' ? 'km/L' : 'km/L · after ½ km of driving');
    } else if (key === 'coolant_c' && v != null && v >= 105) {
      cls = 'bad'; note = '°C · hot';
    } else if (key === 'volts' && v != null) {
      if (v > 14.8) { cls = 'bad'; note = 'V · high'; }
      else if (running ? v < 13.2 : v < 12.2) { cls = 'warn'; note = running ? 'V · low for a running engine' : 'V · battery low'; }
    }
    el.className = `tile ${cls}`;
    el.querySelector('.v').textContent = fmt(v, dec);
    el.querySelector('.n').textContent = note;
  }
}

function buildSegs() {
  document.querySelectorAll('.seg[data-key]').forEach((seg) => {
    const key = seg.dataset.key;
    seg.innerHTML = '';
    for (const [val, label] of OPTIONS[key]) {
      const b = document.createElement('button');
      b.textContent = label;
      b.className = cfg[key] === val ? 'on' : '';
      b.onclick = () => setOpt(key, val);
      seg.appendChild(b);
    }
  });
  const vb = $('viewbar');
  vb.innerHTML = '';
  for (const [val, label] of OPTIONS.view) {
    const b = document.createElement('button');
    b.textContent = label;
    b.className = cfg.view === val ? 'on' : '';
    b.onclick = () => setOpt('view', val);
    vb.appendChild(b);
  }
  const sw = $('swatches');
  sw.innerHTML = '';
  for (const p of PAINTS) {
    const b = document.createElement('button');
    b.className = `sw${!cfg.custom && cfg.paint === p.code ? ' on' : ''}`;
    b.style.background = p.hex;
    b.title = `${p.name} (${p.code})`;
    b.onclick = () => { cfg.custom = ''; setOpt('paint', p.code); };
    sw.appendChild(b);
  }
  const custom = document.createElement('input');
  custom.type = 'color';
  custom.id = 'custom';
  custom.value = cfg.custom || '#808080';
  custom.title = 'Your own colour';
  custom.oninput = () => { cfg.custom = custom.value; saveCfg(); buildTruck(); buildSegs(); };
  sw.appendChild(custom);
  const p = PAINTS.find((x) => x.code === cfg.paint) || PAINTS[0];
  $('paintname').textContent = cfg.custom ? `Your own colour ${cfg.custom}` : `${p.name} · code ${p.code}`;
  const d = cfg.tyre === '31' ? STOCK_TYRE_IN : Number(cfg.tyre);
  const pct = Math.round((d / STOCK_TYRE_IN - 1) * 100);
  $('tyrenote').textContent = pct > 0
    ? `${cfg.tyre}" tyres turn ${pct}% farther per revolution, so the speedometer and the ECU's speed read about ${pct}% low. GPS speed isn't affected.`
    : 'Stock size: 275/70R16, about 31".';
}
function setOpt(key, val) {
  cfg[key] = val;
  saveCfg();
  if (key === 'sky') applySky();
  else if (key !== 'view') buildTruck();
  buildSegs();
}
$('preset').onclick = () => {
  Object.assign(cfg, ROCINANTE);
  saveCfg();
  buildTruck();
  buildSegs();
};
$('gear').onclick = () => document.body.classList.add('cust');
$('close').onclick = () => document.body.classList.remove('cust');
$('shade').onclick = () => document.body.classList.remove('cust');

// ------------------------------------------------------------------ API for the app
window.lc105 = {
  update(s) {
    const prevOn = engineOn();
    S = Object.assign({ conn: 'truck', motion: 'idle' }, s || {});
    renderHud();
    if (prevOn !== engineOn()) applyLights();
  },
  setVisible(v) { visible = !!v; last = performance.now(); },
  config() { return JSON.stringify(cfg); },
};

// ------------------------------------------------------------------ try it in a browser: ?sim=
function startSim(mode) {
  let st = 0;
  const tick = () => {
    st += 0.5;
    let m = mode, gps = null;
    if (mode === 'cycle') {
      const p = st % 60;
      m = p < 6 ? 'off' : p < 16 ? 'idle' : p < 52 ? 'drive' : 'idle';
    }
    const s = { conn: 'demo', motion: m === 'drive' ? 'driving' : m };
    if (m === 'off') Object.assign(s, { rpm: 0, volts: 12.6, coolant_c: 52, iat_c: 33, map_kpa: 100 });
    else if (m === 'idle') Object.assign(s, { rpm: 690 + Math.random() * 30, map_kpa: 28, load_pct: 27, throttle_pct: 11.8,
      coolant_c: 84, iat_c: 34, timing_deg: 5, volts: 14.1, fuel_lph_est: 2.1, speed_kmh: 0 });
    else {
      gps = 62 + 8 * Math.sin(st / 6);
      Object.assign(s, { rpm: 2150 + 120 * Math.sin(st / 5), map_kpa: 58, load_pct: 46, throttle_pct: 24, coolant_c: 86,
        iat_c: Math.random() < 0.06 ? -40 : 35, timing_deg: 22, volts: 14.1, fuel_lph_est: 9.6, speed_kmh: 0,
        gps_kmh: gps, speed: gps, speedSrc: 'GPS', kmpl_now: gps / 9.6, kmpl_trip: 5.4, trip_km: st / 60 });
    }
    window.lc105.update(s);
  };
  tick();
  setInterval(tick, 500);
}

buildSegs();
buildTruck();
applySky();
resize();
renderHud();
requestAnimationFrame(frame);
if (params.has('sim')) startSim(params.get('sim'));
setInterval(() => { if (isNight() !== night) applySky(); }, 60000);
if (window.LC105 && window.LC105.ready) window.LC105.ready();
