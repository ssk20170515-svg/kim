// DWG 뷰어 화면: 캔버스 렌더링, 터치 확대/이동, 레이어, 배치 탭, 거리 재기
// 일반 스크립트로 불러온다 (모듈 스크립트는 WebView 의 MIME 형식 검사에 걸릴 수 있음)
(() => {
'use strict';
const $ = (id) => document.getElementById(id);
const canvas = $('view');
const ctx = canvas.getContext('2d', { alpha: false });
const native = window.Android || null; // 안드로이드 앱 안에서 실행될 때의 연결 객체

const CAP = 0.7;          // worker.js 와 같은 값 (글꼴 em 대비 대문자 높이)
const FONT_PX = 100;
const FONT = `${FONT_PX}px sans-serif`;

const state = {
  scene: null,
  spaceIdx: 0,
  view: { cx: 0, cy: 0, s: 1 },
  views: [],                 // 공간별로 마지막 화면 위치 기억
  dark: localStorage.getItem('dwg.theme') !== 'light',
  layerOn: [],
  measuring: false,
  measurePts: [],
  fileName: '',
  lastRenderMs: 0,
  interacting: false,
};

// ---------------------------------------------------------------------------
// Worker
// ---------------------------------------------------------------------------
// worker 코드와 wasm 은 메인 스레드에서 읽어서 넘긴다 (WebView 에서 worker 의 요청은 가로채지지 않을 수 있음)
let workerPromise = null;
let pending = null;
function getWorker() {
  if (workerPromise) return workerPromise;
  workerPromise = (async () => {
    const [code, wasm] = await Promise.all([
      fetch('worker.bundle.js').then((r) => { if (!r.ok) throw new Error('worker ' + r.status); return r.text(); }),
      fetch('libredwg-web.wasm').then((r) => { if (!r.ok) throw new Error('wasm ' + r.status); return r.arrayBuffer(); }),
    ]);
    const url = URL.createObjectURL(new Blob([code], { type: 'text/javascript' }));
    const w = new Worker(url);
    w.onmessage = (ev) => {
      const m = ev.data;
      if (m.type === 'progress') setLoading(m.text);
      else if (m.type === 'scene') { const p = pending; pending = null; p && p.resolve(m.scene); }
      else if (m.type === 'error') { const p = pending; pending = null; p && p.reject(new Error(m.message)); }
    };
    w.onerror = (e) => {
      const p = pending; pending = null;
      p && p.reject(new Error('뷰어 엔진 오류: ' + (e.message || '알 수 없음')));
    };
    w.postMessage({ type: 'warmup', wasm }, [wasm]);
    return w;
  })();
  workerPromise.catch(() => { workerPromise = null; });
  return workerPromise;
}
async function parseInWorker(buffer) {
  let w;
  try { w = await getWorker(); }
  catch (e) { throw new Error('뷰어 엔진을 불러오지 못했습니다: ' + (e.message || e)); }
  return new Promise((resolve, reject) => {
    pending = { resolve, reject };
    w.postMessage({ type: 'open', buffer }, [buffer]);
  });
}

// ---------------------------------------------------------------------------
// 파일 열기
// ---------------------------------------------------------------------------
async function openBuffer(buffer, name) {
  hideError();
  setLoading('도면 읽는 중…');
  const t0 = performance.now();
  try {
    const scene = await parseInWorker(buffer);
    showScene(scene, name);
    console.log('opened in', Math.round(performance.now() - t0), 'ms');
    if (scene.info.overflow) toast('도면이 매우 커서 일부만 표시했어요');
  } catch (e) {
    showError(e.message || String(e));
  } finally {
    setLoading(null);
  }
}

async function openUrl(url, name) {
  hideError();
  setLoading('파일 가져오는 중…');
  try {
    const res = await fetch(url);
    if (!res.ok) throw new Error('파일을 읽을 수 없습니다 (' + res.status + ')');
    const buf = await res.arrayBuffer();
    if (!buf.byteLength) throw new Error('빈 파일입니다.');
    await openBuffer(buf, name || decodeURIComponent(url.split('/').pop().split('?')[0]));
  } catch (e) {
    setLoading(null);
    showError(e.message || String(e));
  }
}

async function openFile(file) {
  if (!file) return;
  setLoading('파일 가져오는 중…');
  try {
    const buf = await file.arrayBuffer();
    await openBuffer(buf, file.name);
  } catch (e) {
    setLoading(null);
    showError(e.message || String(e));
  }
}

function requestOpen() {
  if (native && native.openFile) native.openFile();
  else $('fileInput').click();
}

$('fileInput').addEventListener('change', (e) => { openFile(e.target.files[0]); e.target.value = ''; });
$('btnOpen').addEventListener('click', requestOpen);
$('btnOpen2').addEventListener('click', () => showStart(true));
$('btnCloseStart').addEventListener('click', () => showStart(false));

// 시작 화면(열기 버튼 + 최근 파일)을 도면 위에 띄우거나 닫기
function showStart(on) {
  if (on) { hideError(); showRecent(); $('layerPanel').hidden = true; }
  $('start').hidden = !on;
  $('btnCloseStart').hidden = !state.scene;
}

// 브라우저에서 끌어다 놓기
window.addEventListener('dragover', (e) => e.preventDefault());
window.addEventListener('drop', (e) => { e.preventDefault(); openFile(e.dataTransfer.files[0]); });

// ---------------------------------------------------------------------------
// 장면 표시
// ---------------------------------------------------------------------------
function showScene(scene, name) {
  const prep = (o) => {
    o.fills = o.batches.filter(b => b.kind === 'F');
    o.lines = o.batches.filter(b => b.kind === 'L');
    for (const b of o.batches) b.path = null; // Path2D 는 처음 그릴 때 만든다
  };
  for (const sp of scene.spaces) {
    prep(sp);
    for (const lv of (sp.levels || [])) prep(lv);
  }
  heavy = false; drawnView = null;
  state.scene = scene;
  state.layerOn = scene.layers.map(l => l.visible);
  state.views = scene.spaces.map(() => null);
  state.spaceIdx = 0;
  state.measurePts = [];
  state.fileName = name || '';
  $('start').hidden = true;
  $('layerPanel').hidden = true;
  if (state.measuring) { state.measuring = false; $('btnMeasure').classList.remove('on'); }
  updateMeasureInfo();
  $('topbar').hidden = false;
  $('tools').hidden = false;
  $('fileName').textContent = name || '도면';
  const info = scene.info;
  const unit = { 1: 'inch', 2: 'feet', 4: 'mm', 5: 'cm', 6: 'm' }[info.units] || '';
  $('fileInfo').textContent = [info.kind === 'dwg' ? 'DWG ' + info.version : 'DXF', unit && '단위 ' + unit].filter(Boolean).join(' · ');
  buildTabs();
  buildLayerList();
  resize();
  fitView();
  requestRender();
}

function buildTabs() {
  const tabs = $('tabs');
  tabs.innerHTML = '';
  const spaces = state.scene.spaces;
  tabs.hidden = spaces.length < 2;
  document.body.classList.toggle('has-tabs', spaces.length >= 2);
  spaces.forEach((sp, i) => {
    const b = document.createElement('button');
    b.textContent = sp.name;
    b.className = i === state.spaceIdx ? 'on' : '';
    b.addEventListener('click', () => switchSpace(i));
    tabs.appendChild(b);
  });
}

function switchSpace(i) {
  if (i === state.spaceIdx) return;
  state.views[state.spaceIdx] = { ...state.view };
  state.spaceIdx = i;
  state.measurePts = [];
  updateMeasureInfo();
  [...$('tabs').children].forEach((b, k) => b.className = k === i ? 'on' : '');
  if (state.views[i]) state.view = { ...state.views[i] };
  else fitView();
  requestRender();
}

function currentSpace() { return state.scene && state.scene.spaces[state.spaceIdx]; }

function fitView() {
  const sp = currentSpace();
  if (!sp) return;
  const [x0, y0, x1, y1] = sp.fit;
  const { w, h } = viewportCss();
  const top = $('topbar').hidden ? 0 : $('topbar').offsetHeight;
  const bottom = $('tabs').hidden ? 0 : $('tabs').offsetHeight;
  const availH = Math.max(50, h - top - bottom);
  const bw = Math.max(x1 - x0, 1e-9), bh = Math.max(y1 - y0, 1e-9);
  const s = Math.min((w * 0.94) / bw, (availH * 0.94) / bh);
  state.view.s = isFinite(s) && s > 0 ? s : 1;
  state.view.cx = (x0 + x1) / 2;
  // 상단 바/탭을 피해서 가운데
  state.view.cy = (y0 + y1) / 2 + ((top - bottom) / 2) / state.view.s;
  requestRender();
}

// ---------------------------------------------------------------------------
// 렌더링
// ---------------------------------------------------------------------------
let dpr = 1;
function viewportCss() { return { w: canvas.clientWidth || window.innerWidth, h: canvas.clientHeight || window.innerHeight }; }

function resize() {
  dpr = Math.min(window.devicePixelRatio || 1, 3);
  const { w, h } = viewportCss();
  const W = Math.max(1, Math.round(w * dpr)), H = Math.max(1, Math.round(h * dpr));
  if (canvas.width !== W || canvas.height !== H) { canvas.width = W; canvas.height = H; drawnView = null; }
  requestRender();
}
new ResizeObserver(resize).observe(canvas);
window.addEventListener('resize', resize);

let rafId = 0;
function requestRender() {
  if (rafId) return;
  rafId = requestAnimationFrame(() => { rafId = 0; render(); });
}

const colorCache = new Map();
function css(color) {
  const key = color * 2 + (state.dark ? 1 : 0);
  let v = colorCache.get(key);
  if (v) return v;
  if (color < 0) v = state.dark ? '#ffffff' : '#000000';
  else {
    let r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
    if (!state.dark) {
      // 흰 배경에서 안 보이는 밝은 색은 어둡게
      const lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255;
      if (lum > 0.72) { const k = 0.55; r = Math.round(r * k); g = Math.round(g * k); b = Math.round(b * k); }
    } else {
      const lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255;
      if (lum < 0.12) { r = Math.max(r, 70); g = Math.max(g, 70); b = Math.max(b, 70); }
    }
    v = '#' + ((1 << 24) | (r << 16) | (g << 8) | b).toString(16).slice(1);
  }
  colorCache.set(key, v);
  return v;
}

function viewMatrix() {
  const { w, h } = viewportCss();
  const s = state.view.s * dpr;
  return [s, 0, 0, -s, (w / 2) * dpr - state.view.cx * s, (h / 2) * dpr + state.view.cy * s];
}
function mul(m, n) {
  return [
    m[0] * n[0] + m[2] * n[1], m[1] * n[0] + m[3] * n[1],
    m[0] * n[2] + m[2] * n[3], m[1] * n[2] + m[3] * n[3],
    m[0] * n[4] + m[2] * n[5] + m[4], m[1] * n[4] + m[3] * n[5] + m[5]
  ];
}
function invert(m) {
  const det = m[0] * m[3] - m[1] * m[2];
  if (!det) return [1, 0, 0, 1, 0, 0];
  const a = m[3] / det, b = -m[1] / det, c = -m[2] / det, d = m[0] / det;
  return [a, b, c, d, -(a * m[4] + c * m[5]), -(b * m[4] + d * m[5])];
}
function apply(m, x, y) { return [m[0] * x + m[2] * y + m[4], m[1] * x + m[3] * y + m[5]]; }

function ensurePath(b) {
  if (b.path) return b.path;
  const p = new Path2D();
  const pts = b.pts, st = b.starts, n = st.length;
  const fill = b.kind === 'F';
  for (let k = 0; k < n; k++) {
    const s = st[k] * 2, e = k + 1 < n ? st[k + 1] * 2 : pts.length;
    if (e - s < 2) continue;
    p.moveTo(pts[s], pts[s + 1]);
    if (e - s === 2) { p.lineTo(pts[s], pts[s + 1]); continue; }
    for (let i = s + 2; i < e; i += 2) p.lineTo(pts[i], pts[i + 1]);
    if (fill) p.closePath();
  }
  b.path = p;
  return p;
}

// 무거운 도면: 손가락으로 움직이는 동안에는 다시 그리지 않고, 이미 그린 화면을 CSS 로 늘리고 옮긴다
let heavy = false;
let drawnView = null;
let lastFrameCost = 0;
const frameStats = { points: 0, texts: 0 };

function applyCssTransform() {
  const v0 = drawnView, v = state.view;
  const { w, h } = viewportCss();
  const k = v.s / v0.s;
  const tx = w / 2 - k * w / 2 + (v0.cx - v.cx) * v.s;
  const ty = h / 2 - k * h / 2 - (v0.cy - v.cy) * v.s;
  canvas.style.transform = `translate(${tx}px, ${ty}px) scale(${k})`;
}

function render() {
  if (state.interacting && heavy && drawnView && currentSpace()) { applyCssTransform(); return; }
  const t0 = performance.now();
  const W = canvas.width, H = canvas.height;
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.fillStyle = state.dark ? '#000000' : '#ffffff';
  ctx.fillRect(0, 0, W, H);
  const sp = currentSpace();
  if (!sp) return;
  canvas.style.transform = '';
  frameStats.points = 0; frameStats.texts = 0;

  const V = viewMatrix();
  drawSpace(sp, V, null, [0, 0, W, H]);
  if (sp.kind === 'paper' && state.scene.spaces[0]) {
    const model = state.scene.spaces[0];
    for (const vp of sp.viewports) {
      const [cx0, cy0, cx1, cy1] = vp.clip;
      const a = apply(V, cx0, cy0), b = apply(V, cx1, cy1);
      const rx0 = Math.min(a[0], b[0]), rx1 = Math.max(a[0], b[0]), ry0 = Math.min(a[1], b[1]), ry1 = Math.max(a[1], b[1]);
      if (rx1 < 0 || ry1 < 0 || rx0 > W || ry0 > H) continue;
      ctx.save();
      ctx.setTransform(1, 0, 0, 1, 0, 0);
      ctx.beginPath(); ctx.rect(rx0, ry0, rx1 - rx0, ry1 - ry0); ctx.clip();
      drawSpace(model, mul(V, vp.m), vp.frozen && vp.frozen.length ? new Set(vp.frozen) : null,
        [Math.max(0, rx0), Math.max(0, ry0), Math.min(W, rx1), Math.min(H, ry1)]);
      ctx.restore();
    }
  }
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  drawMeasureOverlay();

  state.lastRenderMs = performance.now() - t0;
  const rt = window.__renderTimes || (window.__renderTimes = []);
  rt.push(Math.round(state.lastRenderMs)); if (rt.length > 20) rt.shift();
  drawnView = { ...state.view };
  // 실제 그리기(래스터) 시간은 다음 프레임이 올 때까지의 시간으로 어림잡는다
  requestAnimationFrame(() => {
    lastFrameCost = performance.now() - t0;
    heavy = frameStats.points > 350000 || frameStats.texts > 5000 || lastFrameCost > 90;
  });
}

function drawSpace(sp, V, frozen, screenRect) {
  const inv = invert(V);
  // 화면 사각형 → 도면 좌표 경계
  let vx0 = Infinity, vy0 = Infinity, vx1 = -Infinity, vy1 = -Infinity;
  for (const [x, y] of [[screenRect[0], screenRect[1]], [screenRect[2], screenRect[1]], [screenRect[2], screenRect[3]], [screenRect[0], screenRect[3]]]) {
    const p = apply(inv, x, y);
    if (p[0] < vx0) vx0 = p[0]; if (p[0] > vx1) vx1 = p[0]; if (p[1] < vy0) vy0 = p[1]; if (p[1] > vy1) vy1 = p[1];
  }
  const vis = (layer) => state.layerOn[layer] && !(frozen && frozen.has(layer));
  const hit = (bb) => !(bb[2] < vx0 || bb[0] > vx1 || bb[3] < vy0 || bb[1] > vy1);
  const k = Math.sqrt(Math.abs(V[0] * V[3] - V[1] * V[2])); // 도면 1단위 = k 화소
  const tiny = 0.75 / k; // 화면에서 1화소보다 작은 묶음은 생략
  // 축소되어 있으면 단순화된 단계를 쓴다
  let src = sp;
  for (const lv of (sp.levels || [])) { if (lv.tol * k <= 0.8 * dpr) { src = lv; break; } }

  ctx.setTransform(V[0], V[1], V[2], V[3], V[4], V[5]);
  // 1) 채우기
  for (const b of src.fills) {
    if (!vis(b.layer) || !hit(b.bbox)) continue;
    if (b.bbox[2] - b.bbox[0] < tiny && b.bbox[3] - b.bbox[1] < tiny) continue;
    frameStats.points += b.pts.length >> 1;
    ctx.fillStyle = css(b.color);
    ctx.fill(ensurePath(b), 'nonzero');
  }
  // 2) 선
  const lw = Math.max(1, dpr * 0.9) / k;
  ctx.lineWidth = lw;
  ctx.lineCap = 'round';
  ctx.lineJoin = 'round';
  let dashOn = false;
  for (const b of src.lines) {
    if (!vis(b.layer) || !hit(b.bbox)) continue;
    frameStats.points += b.pts.length >> 1;
    ctx.strokeStyle = css(b.color);
    if (b.dash) {
      let total = 0; for (const v of b.dash) total += v;
      if (total * k >= 6 * dpr && total * k < 1e6) { ctx.setLineDash(b.dash); dashOn = true; }
      else if (dashOn) { ctx.setLineDash([]); dashOn = false; }
    } else if (dashOn) { ctx.setLineDash([]); dashOn = false; }
    ctx.stroke(ensurePath(b));
  }
  if (dashOn) ctx.setLineDash([]);
  // 3) 무한선(XLINE/RAY)
  for (const f of sp.infinite) {
    if (!vis(f.layer)) continue;
    const L = Math.hypot(f.dx, f.dy) || 1;
    const ux = f.dx / L, uy = f.dy / L;
    const R = Math.hypot(vx1 - vx0, vy1 - vy0) + Math.hypot(f.x - (vx0 + vx1) / 2, f.y - (vy0 + vy1) / 2);
    ctx.strokeStyle = css(f.color);
    ctx.beginPath();
    ctx.moveTo(f.ray ? f.x : f.x - ux * R, f.ray ? f.y : f.y - uy * R);
    ctx.lineTo(f.x + ux * R, f.y + uy * R);
    ctx.stroke();
  }
  // 4) 문자
  drawTexts(sp, V, vis, vx0, vy0, vx1, vy1);
}

function drawTexts(sp, V, vis, vx0, vy0, vx1, vy1) {
  const T = sp.texts;
  const n = T.str.length;
  if (!n) return;
  ctx.font = FONT;
  ctx.textAlign = 'left';
  ctx.textBaseline = 'alphabetic';
  const kk = 1 / (CAP * FONT_PX);
  const m = T.m, bb = T.bbox;
  let lastColor = null;
  for (let i = 0; i < n; i++) {
    if (!vis(T.layer[i])) continue;
    const b = i * 4;
    if (bb[b + 2] < vx0 || bb[b] > vx1 || bb[b + 3] < vy0 || bb[b + 1] > vy1) continue;
    const o = i * 6;
    const a = m[o], bq = m[o + 1], c = m[o + 2], d = m[o + 3];
    // S = V * m
    const Sa = V[0] * a + V[2] * bq, Sb = V[1] * a + V[3] * bq;
    const Sc = V[0] * c + V[2] * d, Sd = V[1] * c + V[3] * d;
    const capPx = Math.hypot(Sc, Sd);
    if (capPx < 1.6 * dpr || capPx > 30000) continue;
    const Se = V[0] * m[o + 4] + V[2] * m[o + 5] + V[4];
    const Sf = V[1] * m[o + 4] + V[3] * m[o + 5] + V[5];
    frameStats.texts++;
    const col = css(T.color[i]);
    if (col !== lastColor) { ctx.fillStyle = col; lastColor = col; }
    ctx.setTransform(Sa * kk, Sb * kk, -Sc * kk, -Sd * kk, Se, Sf);
    ctx.fillText(T.str[i], 0, 0);
  }
}

// ---------------------------------------------------------------------------
// 확대/이동 (터치, 마우스)
// ---------------------------------------------------------------------------
const pointers = new Map();
let gesture = null;
let lastTap = { t: 0, x: 0, y: 0 };
let endTimer = 0;

function screenToWorld(x, y) {
  const { w, h } = viewportCss();
  return [state.view.cx + (x - w / 2) / state.view.s, state.view.cy - (y - h / 2) / state.view.s];
}
function setInteracting(on) {
  if (on) { state.interacting = true; clearTimeout(endTimer); }
  else {
    clearTimeout(endTimer);
    endTimer = setTimeout(() => { state.interacting = false; requestRender(); }, 120);
  }
}

function zoomAt(x, y, factor) {
  const [wx, wy] = screenToWorld(x, y);
  const s = clampScale(state.view.s * factor);
  const { w, h } = viewportCss();
  state.view.s = s;
  state.view.cx = wx - (x - w / 2) / s;
  state.view.cy = wy + (y - h / 2) / s;
  requestRender();
}
function clampScale(s) {
  const sp = currentSpace();
  if (!sp) return s;
  const size = Math.max(sp.full[2] - sp.full[0], sp.full[3] - sp.full[1], 1e-6);
  const minS = 50 / (size * 20), maxS = 1e6 * 400 / size;
  return Math.min(maxS, Math.max(minS, s));
}

canvas.addEventListener('pointerdown', (e) => {
  if (!state.scene) return;
  canvas.setPointerCapture(e.pointerId);
  pointers.set(e.pointerId, { x: e.offsetX, y: e.offsetY });
  startGesture(e);
});
canvas.addEventListener('pointermove', (e) => {
  if (!pointers.has(e.pointerId)) return;
  pointers.set(e.pointerId, { x: e.offsetX, y: e.offsetY });
  moveGesture(e);
});
const endPointer = (e) => {
  if (!pointers.has(e.pointerId)) return;
  const wasTap = gesture && gesture.type === 'pan' && !gesture.moved && pointers.size === 1 && (performance.now() - gesture.t0) < 450;
  pointers.delete(e.pointerId);
  if (wasTap) handleTap(e.offsetX, e.offsetY);
  if (pointers.size === 0) { gesture = null; setInteracting(false); }
  else startGesture(e);
};
canvas.addEventListener('pointerup', endPointer);
canvas.addEventListener('pointercancel', endPointer);

function startGesture() {
  const pts = [...pointers.values()];
  if (pts.length === 1) {
    gesture = { type: 'pan', x: pts[0].x, y: pts[0].y, sx: pts[0].x, sy: pts[0].y, moved: false, t0: performance.now(), cx: state.view.cx, cy: state.view.cy };
  } else if (pts.length >= 2) {
    const [a, b] = pts;
    const mx = (a.x + b.x) / 2, my = (a.y + b.y) / 2;
    gesture = { type: 'pinch', d0: Math.hypot(a.x - b.x, a.y - b.y) || 1, s0: state.view.s, world: screenToWorld(mx, my), moved: true };
    setInteracting(true);
  }
}
function moveGesture() {
  if (!gesture) return;
  const pts = [...pointers.values()];
  const { w, h } = viewportCss();
  if (gesture.type === 'pan' && pts.length === 1) {
    const p = pts[0];
    if (!gesture.moved && Math.hypot(p.x - gesture.sx, p.y - gesture.sy) < 8) return;
    if (!gesture.moved) { gesture.moved = true; setInteracting(true); }
    state.view.cx = gesture.cx - (p.x - gesture.sx) / state.view.s;
    state.view.cy = gesture.cy + (p.y - gesture.sy) / state.view.s;
    requestRender();
  } else if (gesture.type === 'pinch' && pts.length >= 2) {
    const [a, b] = pts;
    const d = Math.hypot(a.x - b.x, a.y - b.y) || 1;
    const mx = (a.x + b.x) / 2, my = (a.y + b.y) / 2;
    const s = clampScale(gesture.s0 * d / gesture.d0);
    state.view.s = s;
    state.view.cx = gesture.world[0] - (mx - w / 2) / s;
    state.view.cy = gesture.world[1] + (my - h / 2) / s;
    requestRender();
  }
}

function handleTap(x, y) {
  const now = performance.now();
  if (state.measuring) { addMeasurePoint(x, y); return; }
  if (now - lastTap.t < 320 && Math.hypot(x - lastTap.x, y - lastTap.y) < 30) {
    zoomAt(x, y, 2);
    lastTap.t = 0;
    return;
  }
  lastTap = { t: now, x, y };
}

canvas.addEventListener('wheel', (e) => {
  if (!state.scene) return;
  e.preventDefault();
  const f = Math.exp(-e.deltaY * (e.deltaMode === 1 ? 0.05 : 0.0018));
  setInteracting(true);
  zoomAt(e.offsetX, e.offsetY, f);
  setInteracting(false);
}, { passive: false });

$('btnFit').addEventListener('click', fitView);

// ---------------------------------------------------------------------------
// 거리 재기 (가까운 끝점/꼭짓점에 붙음)
// ---------------------------------------------------------------------------
$('btnMeasure').addEventListener('click', () => {
  state.measuring = !state.measuring;
  state.measurePts = [];
  $('btnMeasure').classList.toggle('on', state.measuring);
  updateMeasureInfo();
  requestRender();
});

function snapPoint(x, y) {
  const sp = currentSpace();
  const [wx, wy] = screenToWorld(x, y);
  const tol = 22 / state.view.s;
  let best = null, bd = tol * tol;
  for (const b of sp.lines.concat(sp.fills)) {
    if (!state.layerOn[b.layer]) continue;
    const bb = b.bbox;
    if (wx < bb[0] - tol || wx > bb[2] + tol || wy < bb[1] - tol || wy > bb[3] + tol) continue;
    const p = b.pts;
    for (let i = 0; i < p.length; i += 2) {
      const dx = p[i] - wx, dy = p[i + 1] - wy, d = dx * dx + dy * dy;
      if (d < bd) { bd = d; best = [p[i], p[i + 1]]; }
    }
  }
  return best ? { p: best, snapped: true } : { p: [wx, wy], snapped: false };
}

function addMeasurePoint(x, y) {
  if (state.measurePts.length >= 2) state.measurePts = [];
  state.measurePts.push(snapPoint(x, y));
  updateMeasureInfo();
  requestRender();
}

function fmt(v) {
  const a = Math.abs(v);
  const digits = a >= 1000 ? 1 : a >= 10 ? 2 : a >= 1 ? 3 : 4;
  return v.toLocaleString('ko-KR', { maximumFractionDigits: digits });
}

function updateMeasureInfo() {
  const box = $('measureInfo');
  if (!state.measuring) { box.hidden = true; return; }
  box.hidden = false;
  const p = state.measurePts;
  if (p.length === 0) box.innerHTML = '첫 번째 점을 누르세요<br><small>선 끝점·꼭짓점 근처를 누르면 그 점에 붙어요</small>';
  else if (p.length === 1) box.innerHTML = '두 번째 점을 누르세요';
  else {
    const dx = p[1].p[0] - p[0].p[0], dy = p[1].p[1] - p[0].p[1];
    let k = 1;
    const sp = currentSpace();
    // 배치(종이) 공간에서 뷰포트 안을 재면 모델 길이로 환산
    if (sp.kind === 'paper') {
      const vp = sp.viewports.find(v => inClip(v.clip, p[0].p) && inClip(v.clip, p[1].p));
      if (vp) k = 1 / Math.sqrt(Math.abs(vp.m[0] * vp.m[3] - vp.m[1] * vp.m[2]));
    }
    const d = Math.hypot(dx, dy) * k;
    const ang = (Math.atan2(dy, dx) * 180 / Math.PI + 360) % 360;
    box.innerHTML = `거리 <b>${fmt(d)}</b><br><small>가로 ${fmt(Math.abs(dx * k))} · 세로 ${fmt(Math.abs(dy * k))} · 각도 ${ang.toFixed(1)}°</small>`;
  }
}
function inClip(c, p) { return p[0] >= c[0] && p[0] <= c[2] && p[1] >= c[1] && p[1] <= c[3]; }

function drawMeasureOverlay() {
  if (!state.measuring || !state.measurePts.length) return;
  const V = viewMatrix();
  const pts = state.measurePts.map(m => apply(V, m.p[0], m.p[1]));
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.lineWidth = 2 * dpr;
  ctx.strokeStyle = '#ff9f1a';
  ctx.fillStyle = '#ff9f1a';
  if (pts.length === 2) {
    ctx.setLineDash([6 * dpr, 4 * dpr]);
    ctx.beginPath(); ctx.moveTo(pts[0][0], pts[0][1]); ctx.lineTo(pts[1][0], pts[1][1]); ctx.stroke();
    ctx.setLineDash([]);
  }
  state.measurePts.forEach((m, i) => {
    const [x, y] = pts[i];
    ctx.beginPath(); ctx.arc(x, y, 6 * dpr, 0, Math.PI * 2);
    if (m.snapped) ctx.fill(); else ctx.stroke();
  });
  ctx.restore();
}

// ---------------------------------------------------------------------------
// 레이어 패널
// ---------------------------------------------------------------------------
function buildLayerList() {
  const ul = $('layerList');
  ul.innerHTML = '';
  const layers = state.scene.layers.map((l, i) => ({ ...l, i }))
    .sort((a, b) => a.name.localeCompare(b.name, 'ko', { numeric: true }));
  for (const l of layers) {
    const li = document.createElement('li');
    li.className = state.layerOn[l.i] ? '' : 'off';
    const label = document.createElement('label');
    const sw = document.createElement('span'); sw.className = 'sw'; sw.style.background = css(l.color);
    const name = document.createElement('span'); name.className = 'lname'; name.textContent = l.name;
    const cb = document.createElement('input'); cb.type = 'checkbox'; cb.checked = state.layerOn[l.i];
    cb.addEventListener('change', () => {
      state.layerOn[l.i] = cb.checked;
      li.className = cb.checked ? '' : 'off';
      requestRender();
    });
    label.append(sw, name, cb);
    li.appendChild(label);
    ul.appendChild(li);
  }
}
function setAllLayers(on) {
  state.layerOn = state.layerOn.map(() => on);
  buildLayerList();
  requestRender();
}
$('btnLayers').addEventListener('click', () => { $('layerPanel').hidden = !$('layerPanel').hidden; });
$('btnCloseLayers').addEventListener('click', () => { $('layerPanel').hidden = true; });
$('btnAllOn').addEventListener('click', () => setAllLayers(true));
$('btnAllOff').addEventListener('click', () => setAllLayers(false));

// ---------------------------------------------------------------------------
// 배경색
// ---------------------------------------------------------------------------
function applyTheme() {
  document.body.classList.toggle('dark', state.dark);
  document.body.classList.toggle('light', !state.dark);
  if (native && native.setDarkTheme) try { native.setDarkTheme(state.dark); } catch (_) { /* 무시 */ }
}
$('btnTheme').addEventListener('click', () => {
  state.dark = !state.dark;
  localStorage.setItem('dwg.theme', state.dark ? 'dark' : 'light');
  applyTheme();
  if (state.scene) buildLayerList();
  drawnView = null;
  requestRender();
});
applyTheme();

// ---------------------------------------------------------------------------
// 화면 도우미
// ---------------------------------------------------------------------------
function setLoading(text) {
  $('loading').hidden = !text;
  if (text) $('loadingText').textContent = text;
}
function showError(msg) {
  if (state.scene) { toast(msg, 4000); return; }
  $('start').hidden = false;
  const el = $('startError');
  el.textContent = msg;
  el.hidden = false;
}
function hideError() { $('startError').hidden = true; }
let toastTimer = 0;
function toast(msg, ms = 2500) {
  const t = $('toast');
  t.textContent = msg; t.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { t.hidden = true; }, ms);
}

function showRecent() {
  if (!native || !native.getRecent) return;
  let list = [];
  try { list = JSON.parse(native.getRecent() || '[]'); } catch (_) { list = []; }
  const ul = $('recentList');
  ul.innerHTML = '';
  $('recentBox').hidden = !list.length;
  for (const r of list) {
    const li = document.createElement('li');
    const b = document.createElement('button');
    const n = document.createElement('span'); n.className = 'rname'; n.textContent = r.name;
    const t = document.createElement('span'); t.className = 'rtime'; t.textContent = r.time ? new Date(r.time).toLocaleString('ko-KR') : '';
    b.append(n, t);
    b.addEventListener('click', () => native.openRecent(r.uri));
    li.appendChild(b);
    ul.appendChild(li);
  }
}

// 안드로이드 뒤로 가기: 패널 → 측정 → 시작 화면 순서로 닫기. 처리했으면 true
function handleBack() {
  if (!$('loading').hidden) return true;
  if (state.scene && !$('start').hidden) { showStart(false); return true; }
  if (!$('layerPanel').hidden) { $('layerPanel').hidden = true; return true; }
  if (state.measuring) { $('btnMeasure').click(); return true; }
  return false;
}

// 안드로이드 쪽에서 부르는 함수들
window.dwgViewer = { openUrl, handleBack, showRecent, showError: (m) => { setLoading(null); showError(m); }, setLoading };

// 미리 엔진(WebAssembly) 준비
getWorker().catch(() => { /* 파일을 열 때 다시 시도 */ });

// 주소에 ?src=파일 이 있으면 바로 열기 (개발/테스트용)
const src = new URLSearchParams(location.search).get('src');
if (src) openUrl(src);
if (native) {
  $('startHint').hidden = false;
  showRecent();
  if (native.ready) native.ready();
} else {
  $('startHint').textContent = 'DWG·DXF 파일을 이 창에 끌어다 놓아도 됩니다';
}
})();
