// DWG/DXF 파싱 + 화면에 그릴 데이터 만들기 (Web Worker)
// LibreDWG(WebAssembly)로 파일을 읽고, 모든 도형을 선/면/문자 목록으로 펼쳐서 메인 스레드로 보낸다.
// build.mjs 로 라이브러리와 함께 worker.bundle.js 하나로 묶인다.
// WebView 에서 worker 의 네트워크 요청이 가로채지지 않는 기기가 있어서, wasm 파일은 메인 스레드가 읽어서 넘겨준다.
import { LibreDwg, Dwg_File_Type, createModule } from '@mlightcad/libredwg-web';

let libPromise = null;
let wasmBinary = null;
let wasmArrived = null;
const wasmReady = new Promise((r) => { wasmArrived = r; });
function getLib() {
  if (!libPromise) {
    libPromise = wasmReady
      .then((bin) => createModule({ wasmBinary: bin, locateFile: (f) => f }))
      .then((inst) => LibreDwg.createByWasmInstance(inst))
      .catch((e) => { libPromise = null; throw e; });
  }
  return libPromise;
}

const TAU = Math.PI * 2;
const MAX_POINTS = 12_000_000;      // 메모리 보호용 전체 점 개수 한도
const MAX_HATCH_SEGMENTS = 3_000_000;
const MAX_BLOCK_DEPTH = 16;
const CAP = 0.7;                    // 글꼴 em 대비 대문자 높이 비율 (AutoCAD 문자 높이 = 대문자 높이)

self.onmessage = async (ev) => {
  const msg = ev.data;
  if (msg.type === 'warmup') {
    if (msg.wasm && !wasmBinary) { wasmBinary = new Uint8Array(msg.wasm); wasmArrived(wasmBinary); }
    try { await getLib(); self.postMessage({ type: 'ready' }); }
    catch (e) { self.postMessage({ type: 'error', message: '뷰어 엔진을 불러오지 못했습니다: ' + (e && e.message || e) }); }
    return;
  }
  if (msg.type !== 'open') return;
  try {
    progress('엔진 준비 중…');
    const lib = await getLib();
    const bytes = new Uint8Array(msg.buffer);
    const kind = detectKind(bytes);
    if (kind === 'unknown') throw new UserError('DWG/DXF 파일이 아닙니다.');
    progress('도면 읽는 중…');
    installKoreanFallbackDecoder(lib);
    // DXF 도 바이트 그대로 넘긴다 (R2004 이하 DXF 는 코드페이지(예: CP949)로 저장돼 있음)
    const ptr = lib.dwg_read_data(msg.buffer, kind === 'dwg' ? Dwg_File_Type.DWG : Dwg_File_Type.DXF);
    if (!ptr) throw new UserError('파일을 열 수 없습니다. 손상되었거나 지원하지 않는 버전일 수 있어요.');
    progress('도형 변환 중…');
    let db;
    try {
      db = lib.convert(ptr);
    } finally {
      try { lib.dwg_free(ptr); } catch (_) { /* ignore */ }
    }
    progress('화면 준비 중…');
    const result = buildScene(db, kind, bytes);
    self.postMessage({ type: 'scene', scene: result.scene }, result.transfer);
  } catch (e) {
    console.error(e);
    const message = e instanceof UserError ? e.message : '도면을 처리하는 중 오류가 났습니다: ' + (e && e.message || e);
    self.postMessage({ type: 'error', message });
  }
};

class UserError extends Error {}

function progress(text) { self.postMessage({ type: 'progress', text }); }

function detectKind(b) {
  const head = String.fromCharCode(...b.subarray(0, Math.min(b.length, 64)));
  if (/^AC1\d\d\d/.test(head) || /^MC0\.0/.test(head)) return 'dwg';
  if (head.startsWith('AutoCAD Binary DXF')) return 'dxf-binary';
  // ASCII DXF: 앞부분에 SECTION 이 있음 (공백/주석 허용)
  const text = String.fromCharCode(...b.subarray(0, Math.min(b.length, 2048)));
  if (/^\s*(999[\s\S]*?)?0\s*[\r\n]+\s*SECTION/.test(text) || /\n\s*0\s*\r?\n\s*SECTION/.test(text)) return 'dxf';
  return 'unknown';
}

// 한국 도면 중에는 코드페이지가 잘못 기록된(예: ANSI_1252) 파일이 많다.
// 그런 문자열이 EUC-KR(CP949)로 올바르게 풀리면 한글로 보여준다.
function installKoreanFallbackDecoder(lib) {
  const orig = lib.prepareStringDecoder;
  if (!orig || lib.__koreanPatched) return;
  lib.__koreanPatched = true;
  let euckr = null;
  try { euckr = new TextDecoder('euc-kr', { fatal: true }); } catch (_) { euckr = null; }
  lib.prepareStringDecoder = function (data) {
    orig.call(this, data);
    const base = this.decoder;
    if (!base || !euckr || /euc-kr|utf-8|949/i.test(base.encoding || '')) return;
    this.decoder = {
      encoding: base.encoding,
      decode(bytes) {
        let high = false;
        for (let i = 0; i < bytes.length; i++) { if (bytes[i] >= 0x80) { high = true; break; } }
        if (high) {
          try {
            const s = euckr.decode(bytes);
            if (/[가-힣]/.test(s)) return s;
          } catch (_) { /* 한글이 아님 */ }
        }
        return base.decode(bytes);
      }
    };
  };
}

// ---------------------------------------------------------------------------
// 색상 (ACI 256색)
// ---------------------------------------------------------------------------
const ACI = (() => {
  const t = new Int32Array(256);
  const base = [0, 0xff0000, 0xffff00, 0x00ff00, 0x00ffff, 0x0000ff, 0xff00ff, 0xffffff, 0x808080, 0xc0c0c0];
  for (let i = 0; i < 10; i++) t[i] = base[i];
  const V = [255, 165, 127, 76, 38];
  for (let i = 10; i < 250; i++) {
    const hue = Math.floor((i - 10) / 10) * 15;
    const j = (i - 10) % 10;
    const v = V[j >> 1];
    const s = (j & 1) ? 0.5 : 1;
    t[i] = hsv(hue, s, v);
  }
  const grays = [51, 91, 132, 173, 214, 255];
  for (let i = 0; i < 6; i++) t[250 + i] = (grays[i] << 16) | (grays[i] << 8) | grays[i];
  return t;
})();
function hsv(h, s, v) {
  const c = v * s, x = c * (1 - Math.abs(((h / 60) % 2) - 1)), m = v - c;
  let r, g, b;
  if (h < 60) [r, g, b] = [c, x, 0];
  else if (h < 120) [r, g, b] = [x, c, 0];
  else if (h < 180) [r, g, b] = [0, c, x];
  else if (h < 240) [r, g, b] = [0, x, c];
  else if (h < 300) [r, g, b] = [x, 0, c];
  else [r, g, b] = [c, 0, x];
  return (Math.round(r + m) << 16) | (Math.round(g + m) << 8) | Math.round(b + m);
}
// 메인 스레드에서 쓰는 색 코드: 0 이상 = RGB, -1 = 전경색(ACI 7: 배경에 따라 흰색/검은색)
const FG = -1;
function aciToColor(i) {
  if (i === 7) return FG;
  if (i >= 1 && i <= 255) return ACI[i];
  return FG;
}

// ---------------------------------------------------------------------------
// 2D 변환 행렬 [a b c d e f] : x' = a x + c y + e, y' = b x + d y + f
// ---------------------------------------------------------------------------
const IDENT = [1, 0, 0, 1, 0, 0];
function mul(m, n) {
  return [
    m[0] * n[0] + m[2] * n[1], m[1] * n[0] + m[3] * n[1],
    m[0] * n[2] + m[2] * n[3], m[1] * n[2] + m[3] * n[3],
    m[0] * n[4] + m[2] * n[5] + m[4], m[1] * n[4] + m[3] * n[5] + m[5]
  ];
}
function translate(x, y) { return [1, 0, 0, 1, x, y]; }
function rotate(a) { const c = Math.cos(a), s = Math.sin(a); return [c, s, -s, c, 0, 0]; }
function scale(sx, sy) { return [sx, 0, 0, sy, 0, 0]; }
function isIdent(m) { return m[0] === 1 && m[1] === 0 && m[2] === 0 && m[3] === 1 && m[4] === 0 && m[5] === 0; }

// OCS(물체 좌표계) → WCS. 2D 도면에서는 대부분 (0,0,1) 이라 단위행렬.
function ocsMatrix(n) {
  if (!n) return IDENT;
  let nx = +n.x || 0, ny = +n.y || 0, nz = +n.z || 0;
  const len = Math.hypot(nx, ny, nz);
  if (len < 1e-12) return IDENT;
  nx /= len; ny /= len; nz /= len;
  if (Math.abs(nx) < 1e-9 && Math.abs(ny) < 1e-9 && nz > 0) return IDENT;
  let ax, ay, az;
  if (Math.abs(nx) < 1 / 64 && Math.abs(ny) < 1 / 64) { // Wy × N
    ax = nz; ay = 0; az = -nx;
  } else { // Wz × N
    ax = -ny; ay = nx; az = 0;
  }
  let l = Math.hypot(ax, ay, az); ax /= l; ay /= l; az /= l;
  // Ay = N × Ax
  let bx = ny * az - nz * ay, by = nz * ax - nx * az, bz = nx * ay - ny * ax;
  l = Math.hypot(bx, by, bz) || 1; bx /= l; by /= l; bz /= l;
  return [ax, ay, bx, by, 0, 0];
}

// ---------------------------------------------------------------------------
// 출력 버퍼
// ---------------------------------------------------------------------------
class F64 {
  constructor(n = 1024) { this.a = new Float64Array(n); this.n = 0; }
  push2(x, y) {
    if (this.n + 2 > this.a.length) this.grow(this.n + 2);
    this.a[this.n++] = x; this.a[this.n++] = y;
  }
  grow(min) {
    let cap = this.a.length * 2; while (cap < min) cap *= 2;
    const b = new Float64Array(cap); b.set(this.a.subarray(0, this.n)); this.a = b;
  }
}
class U32 {
  constructor(n = 256) { this.a = new Uint32Array(n); this.n = 0; }
  push(v) {
    if (this.n + 1 > this.a.length) { const b = new Uint32Array(this.a.length * 2); b.set(this.a); this.a = b; }
    this.a[this.n++] = v;
  }
}

const CHUNK_POINTS = 60000; // 묶음이 커지면 새 묶음 (화면 밖 묶음은 그리기 생략)

class SpaceBuilder {
  constructor(name, kind) {
    this.name = name; this.kind = kind;
    this.batches = new Map(); // key -> current batch
    this.allBatches = [];
    this.texts = [];
    this.infinite = [];
    this.viewports = [];
    this.pointCount = 0;
  }
  batch(kind, layer, color, dash) {
    const key = kind + '|' + layer + '|' + color + '|' + (dash ? dash.join(',') : '');
    let b = this.batches.get(key);
    if (!b || b.pts.n / 2 > CHUNK_POINTS) {
      b = { kind, layer, color, dash, pts: new F64(256), starts: new U32(64) };
      this.batches.set(key, b);
      this.allBatches.push(b);
    }
    return b;
  }
  // pts: [x0,y0,x1,y1,...] (월드 좌표, 이미 변환됨)
  addPolyline(st, pts, closed) {
    const n = pts.length >> 1;
    if (n < 2) return;
    if (this.pointCount > MAX_POINTS) { overflow = true; return; }
    const b = this.batch('L', st.layer, st.color, st.dash);
    b.starts.push(b.pts.n >> 1);
    for (let i = 0; i < pts.length; i += 2) {
      const x = pts[i], y = pts[i + 1];
      if (!isFinite(x) || !isFinite(y)) continue;
      b.pts.push2(x, y);
    }
    if (closed) b.pts.push2(pts[0], pts[1]);
    this.pointCount += n;
  }
  // rings: 배열의 배열 (각 링은 [x,y,...]); 구멍은 반대 방향으로 맞춰 넣는다
  addFill(st, rings) {
    if (this.pointCount > MAX_POINTS) { overflow = true; return; }
    const b = this.batch('F', st.layer, st.color, null);
    for (const r of rings) {
      if (r.length < 6) continue;
      b.starts.push(b.pts.n >> 1);
      for (let i = 0; i < r.length; i += 2) b.pts.push2(r[i], r[i + 1]);
      this.pointCount += r.length >> 1;
    }
  }
  addText(st, m, str) {
    if (!str) return;
    const f = cjkFactor(str);
    if (f !== 1) m = mul(m, scale(f, f));
    this.texts.push({ m, str, color: st.color, layer: st.layer });
  }
}
let overflow = false;

// ---------------------------------------------------------------------------
// 장면 만들기
// ---------------------------------------------------------------------------
function buildScene(db, kind, bytes) {
  overflow = false;
  const header = db.header || {};
  const tables = db.tables || {};
  const layerEntries = (tables.LAYER && tables.LAYER.entries) || [];
  const layers = [];
  const layerIndex = new Map();
  const layerByHandle = new Map();
  for (const l of layerEntries) {
    const idx = layers.length;
    let color;
    if (l.colorIndex >= 1 && l.colorIndex <= 255) color = aciToColor(l.colorIndex);
    else if (typeof l.color === 'number' && l.colorIndex === 256) color = l.color & 0xffffff;
    else color = FG;
    const ltypeName = l.lineType || 'Continuous';
    layers.push({ name: l.name || '0', color, visible: !l.off && !l.frozen, ltype: ltypeName });
    layerIndex.set((l.name || '0').toUpperCase(), idx);
    if (l.handle) layerByHandle.set(String(l.handle).toUpperCase(), idx);
  }
  function layerOf(name) {
    const key = (name || '0').toUpperCase();
    let i = layerIndex.get(key);
    if (i === undefined) {
      i = layers.length;
      layers.push({ name: name || '0', color: FG, visible: true, ltype: 'Continuous' });
      layerIndex.set(key, i);
    }
    return i;
  }
  const layer0 = layerOf('0');

  // 선 종류(점선 등)
  const ltypes = new Map();
  for (const lt of ((tables.LTYPE && tables.LTYPE.entries) || [])) {
    const pat = (lt.pattern || []).map(p => +p.elementLength || 0);
    let dash = null;
    if (pat.length >= 2 && pat.some(v => v < 0)) {
      // 캔버스 setLineDash 형식 [그림, 빈칸, 그림, 빈칸 …] 으로 맞춤 (0 = 점)
      dash = [];
      let expectOn = true;
      for (const v of pat) {
        const on = v >= 0;
        if (on !== expectOn) { dash.push(0); expectOn = !expectOn; }
        dash.push(Math.abs(v)); expectOn = !expectOn;
      }
      if (dash.length % 2 === 1) dash.push(0);
    }
    ltypes.set((lt.name || '').toUpperCase(), dash);
  }
  const ltscale = +header.LTSCALE > 0 ? +header.LTSCALE : 1;

  const dimstyles = new Map();
  for (const d of ((tables.DIMSTYLE && tables.DIMSTYLE.entries) || [])) dimstyles.set((d.name || '').toUpperCase(), d);
  const textStyles = new Map();
  for (const s of ((tables.STYLE && tables.STYLE.entries) || [])) textStyles.set((s.name || '').toUpperCase(), s);

  // 블록
  const blocksByName = new Map();
  const blocksByHandle = new Map();
  const records = (tables.BLOCK_RECORD && tables.BLOCK_RECORD.entries) || [];
  for (const b of records) {
    blocksByName.set((b.name || '').toUpperCase(), b);
    if (b.handle) blocksByHandle.set(String(b.handle).toUpperCase(), b);
  }

  // INSERT 에 딸린 ATTRIB 은 INSERT 를 그릴 때 함께 그린다 (중복 방지)
  const attribHandles = new Set();
  for (const b of records) for (const e of (b.entities || [])) {
    if (e.type === 'INSERT' && e.attribs) for (const a of e.attribs) if (a.handle) attribHandles.add(a.handle);
  }

  const measure = makeMeasurer();
  const pdmode = +header.PDMODE || 0;
  let hatchSegments = 0;

  // 상태: 레이어/색 상속을 위해 블록 안으로 전달
  function resolve(e, parent) {
    // 레이어 "0" 의 블록 안 도형은 블록 참조의 레이어를 따른다
    let layer = layerOf(e.layer);
    if (parent && layer === layer0) layer = parent.layer;
    let color;
    if (typeof e.color === 'number') color = e.color & 0xffffff;
    else {
      const ci = e.colorIndex;
      if (ci === 0) color = parent ? parent.color : FG;                 // ByBlock
      else if (ci >= 1 && ci <= 255) color = aciToColor(ci);
      else color = layers[layer].color;                                   // ByLayer
    }
    // 선 종류
    let ltName = (e.lineType || '').toUpperCase();
    let dash = null;
    if (!ltName || ltName === 'BYLAYER') ltName = (layers[layer].ltype || '').toUpperCase();
    if (ltName === 'BYBLOCK') dash = parent ? parent.dashBase : null;
    else dash = ltypes.get(ltName) || null;
    const lts = (+e.lineTypeScale > 0 ? +e.lineTypeScale : 1);
    return { layer, color, dashBase: dash, dashScale: lts };
  }
  function withDash(st, m) {
    if (!st.dashBase) return { layer: st.layer, color: st.color, dash: null };
    const s = Math.sqrt(Math.abs(m[0] * m[3] - m[1] * m[2])) * st.dashScale * ltscale;
    if (!(s > 0)) return { layer: st.layer, color: st.color, dash: null };
    return { layer: st.layer, color: st.color, dash: st.dashBase.map(v => +(v * s).toPrecision(6)) };
  }

  function tx(m, x, y, out) { out.push(m[0] * x + m[2] * y + m[4], m[1] * x + m[3] * y + m[5]); }
  function txArr(m, arr) {
    if (isIdent(m)) return arr;
    const out = new Array(arr.length);
    for (let i = 0; i < arr.length; i += 2) {
      const x = arr[i], y = arr[i + 1];
      out[i] = m[0] * x + m[2] * y + m[4]; out[i + 1] = m[1] * x + m[3] * y + m[5];
    }
    return out;
  }

  // ---- 엔티티 그리기 ----------------------------------------------------
  function drawEntities(sb, list, M, parent, depth) {
    for (const e of list) {
      if (overflow) return;
      if (!e || e.isVisible === false) continue;
      try { drawEntity(sb, e, M, parent, depth); }
      catch (err) { /* 개별 도형 오류는 건너뜀 */ }
    }
  }

  function drawEntity(sb, e, M, parent, depth) {
    const t = e.type;
    if (t === 'ATTRIB' && attribHandles.has(e.handle)) return;
    if (t === 'ATTDEF' && depth > 0) return; // 블록 정의 안의 속성 정의는 표시 안 함
    const st = resolve(e, parent);
    switch (t) {
      case 'LINE': {
        const p = [e.startPoint.x, e.startPoint.y, e.endPoint.x, e.endPoint.y];
        sb.addPolyline(withDash(st, M), txArr(M, p), false);
        break;
      }
      case 'XLINE': case 'RAY': {
        const p = e.firstPoint, d = e.unitDirection;
        if (!p || !d) break;
        const a = [p.x, p.y, p.x + d.x, p.y + d.y];
        const w = txArr(M, a);
        sb.infinite.push({ x: w[0], y: w[1], dx: w[2] - w[0], dy: w[3] - w[1], ray: t === 'RAY', layer: st.layer, color: st.color });
        break;
      }
      case 'CIRCLE': {
        const m = mul(M, ocsMatrix(e.extrusionDirection));
        sb.addPolyline(withDash(st, m), txArr(m, arcPts(e.center.x, e.center.y, e.radius, 0, TAU)), true);
        break;
      }
      case 'ARC': {
        const m = mul(M, ocsMatrix(e.extrusionDirection));
        let a0 = e.startAngle, a1 = e.endAngle;
        while (a1 <= a0) a1 += TAU;
        sb.addPolyline(withDash(st, m), txArr(m, arcPts(e.center.x, e.center.y, e.radius, a0, a1 - a0)), false);
        break;
      }
      case 'ELLIPSE': {
        const pts = ellipsePts(e.center, e.majorAxisEndPoint, e.axisRatio, e.startAngle, e.endAngle, e.extrusionDirection);
        const full = Math.abs((e.endAngle - e.startAngle) - TAU) < 1e-9 || Math.abs(e.endAngle - e.startAngle) < 1e-12;
        sb.addPolyline(withDash(st, M), txArr(M, pts), full);
        break;
      }
      case 'LWPOLYLINE': {
        const m = mul(M, ocsMatrix(e.extrusionDirection));
        const closed = !!(e.flag & 512);
        drawPolyVerts(sb, st, m, e.vertices || [], closed, e.constantWidth || 0);
        break;
      }
      case 'POLYLINE2D': case 'POLYLINE3D': {
        drawOldPolyline(sb, st, M, e);
        break;
      }
      case 'SPLINE': {
        const pts = splinePts(e);
        if (pts.length >= 4) sb.addPolyline(withDash(st, M), txArr(M, pts), false);
        break;
      }
      case 'SOLID': case 'TRACE': {
        const m = mul(M, ocsMatrix(e.extrusionDirection));
        const c1 = e.corner1, c2 = e.corner2, c3 = e.corner3, c4 = e.corner4 || e.corner3;
        const ring = [c1.x, c1.y, c2.x, c2.y, c4.x, c4.y, c3.x, c3.y];
        sb.addFill(st, [txArr(m, ring)]);
        break;
      }
      case '3DFACE': {
        const c = [e.corner1, e.corner2, e.corner3, e.corner4 || e.corner3];
        const flag = e.flag || 0;
        for (let i = 0; i < 4; i++) {
          if (flag & (1 << i)) continue; // 숨은 모서리
          const a = c[i], b = c[(i + 1) % 4];
          if (!a || !b || (a.x === b.x && a.y === b.y)) continue;
          sb.addPolyline(withDash(st, M), txArr(M, [a.x, a.y, b.x, b.y]), false);
        }
        break;
      }
      case 'POINT': {
        if (pdmode === 1) break;
        const p = e.position; if (!p) break;
        const w = txArr(M, [p.x, p.y, p.x, p.y]);
        sb.addPolyline(st, w, false);
        break;
      }
      case 'TEXT': case 'ATTRIB': case 'ATTDEF': {
        drawText(sb, st, M, e, t);
        break;
      }
      case 'MTEXT': {
        drawMText(sb, st, M, e);
        break;
      }
      case 'INSERT': {
        drawInsert(sb, st, M, e, depth);
        break;
      }
      case 'DIMENSION': {
        const blk = e.name ? blocksByName.get(e.name.toUpperCase()) : null;
        if (blk && blk.entities && blk.entities.length && depth < MAX_BLOCK_DEPTH) {
          const bp = blk.basePoint || { x: 0, y: 0 };
          const m = mul(M, translate(-bp.x, -bp.y));
          drawEntities(sb, blk.entities, m, st, depth + 1);
        } else {
          drawDimensionFallback(sb, st, M, e);
        }
        break;
      }
      case 'ACAD_TABLE': {
        const blk = e.blockRecordHandle ? blocksByHandle.get(String(e.blockRecordHandle).toUpperCase()) : null;
        if (blk && blk.entities && depth < MAX_BLOCK_DEPTH) {
          drawEntities(sb, blk.entities, M, st, depth + 1);
        }
        break;
      }
      case 'HATCH': {
        drawHatch(sb, st, M, e);
        break;
      }
      case 'LEADER': {
        drawLeader(sb, st, M, e);
        break;
      }
      case 'MULTILEADER': {
        drawMLeader(sb, st, M, e);
        break;
      }
      case 'MLINE': {
        drawMLine(sb, st, M, e);
        break;
      }
      case 'TOLERANCE': {
        const p = e.insertionPoint; if (!p) break;
        const ds = dimstyles.get((e.styleName || '').toUpperCase());
        const h = ds ? (+ds.DIMTXT || 2.5) * (+ds.DIMSCALE || 1) : 2.5;
        const dir = e.xAxisDirection || { x: 1, y: 0 };
        const ang = Math.atan2(dir.y, dir.x);
        const plain = (e.text || '').replace(/\{\\F[^;]*;/gi, '').replace(/[{}]/g, '').replace(/%%v/gi, ' | ');
        const lines = plain.split(/\n|\\P/);
        lines.forEach((ln, i) => {
          const m = mul(M, mul(translate(p.x, p.y - h * 1.6 * (i + 1) + h * 0.3), mul(rotate(ang), scale(h, h))));
          sb.addText(st, m, decodeSpecial(ln));
        });
        break;
      }
      case 'WIPEOUT': case 'IMAGE': {
        // 이미지/가림 영역은 테두리만 (가림 영역은 기본적으로 테두리도 숨김)
        if (t === 'WIPEOUT') break;
        drawImageFrame(sb, st, M, e);
        break;
      }
      case 'VIEWPORT': {
        if (sb.kind === 'paper' && depth === 0) addViewport(sb, st, e);
        break;
      }
      default:
        break; // 3DSOLID, REGION, BODY, MESH 등 3D 는 표시하지 않음
    }
  }

  function drawPolyVerts(sb, st, m, verts, closed, constWidth) {
    const n = verts.length;
    if (n === 0) return;
    if (n === 1) { sb.addPolyline(st, txArr(m, [verts[0].x, verts[0].y, verts[0].x, verts[0].y]), false); return; }
    const pts = [];
    const segCount = closed ? n : n - 1;
    let wide = constWidth > 0;
    if (!wide) for (const v of verts) if ((v.startWidth || 0) > 0 || (v.endWidth || 0) > 0) { wide = true; break; }
    pts.push(verts[0].x, verts[0].y);
    const segs = [];
    for (let i = 0; i < segCount; i++) {
      const a = verts[i], b = verts[(i + 1) % n];
      const bulge = a.bulge || 0;
      const seg = [];
      if (Math.abs(bulge) > 1e-9) bulgePts(a.x, a.y, b.x, b.y, bulge, seg);
      else seg.push(b.x, b.y);
      for (let k = 0; k < seg.length; k++) pts.push(seg[k]);
      if (wide) segs.push({ a, b, seg });
    }
    if (wide) {
      // 폭 있는 폴리선: 각 구간을 채운 사각형으로
      for (const s of segs) {
        const w0 = constWidth > 0 ? constWidth : (s.a.startWidth || 0);
        const w1 = constWidth > 0 ? constWidth : (s.a.endWidth || 0);
        const path = [s.a.x, s.a.y, ...s.seg];
        widePath(sb, st, m, path, w0, w1);
      }
    } else {
      // 닫힌 폴리선은 마지막→첫 점 구간이 이미 pts 에 들어 있음
      sb.addPolyline(withDash(st, m), txArr(m, pts), false);
    }
  }

  function widePath(sb, st, m, path, w0, w1) {
    const n = path.length >> 1;
    if (n < 2) return;
    // 누적 길이로 폭 보간
    let total = 0; const len = [0];
    for (let i = 1; i < n; i++) { total += Math.hypot(path[2 * i] - path[2 * i - 2], path[2 * i + 1] - path[2 * i - 1]); len.push(total); }
    if (total <= 0) return;
    for (let i = 0; i < n - 1; i++) {
      const x0 = path[2 * i], y0 = path[2 * i + 1], x1 = path[2 * i + 2], y1 = path[2 * i + 3];
      const dx = x1 - x0, dy = y1 - y0, l = Math.hypot(dx, dy);
      if (l <= 0) continue;
      const nx = -dy / l, ny = dx / l;
      const ha = (w0 + (w1 - w0) * len[i] / total) / 2;
      const hb = (w0 + (w1 - w0) * len[i + 1] / total) / 2;
      if (ha <= 0 && hb <= 0) { sb.addPolyline(withDash(st, m), txArr(m, [x0, y0, x1, y1]), false); continue; }
      const ring = [x0 + nx * ha, y0 + ny * ha, x1 + nx * hb, y1 + ny * hb, x1 - nx * hb, y1 - ny * hb, x0 - nx * ha, y0 - ny * ha];
      sb.addFill(st, [orient(txArr(m, ring), true)]);
    }
  }

  function drawOldPolyline(sb, st, M, e) {
    const flag = e.flag || 0;
    const verts = (e.vertices || []);
    const m = e.type === 'POLYLINE2D' ? mul(M, ocsMatrix(e.extrusionDirection)) : M;
    if (flag & 64) { // 폴리페이스 메쉬
      const coords = verts.filter(v => (v.flag & 64) && !(v.flag & 128) || ((v.flag & 192) === 192));
      const faces = verts.filter(v => (v.flag & 128) && !(v.flag & 64));
      for (const f of faces) {
        const idx = [f.polyfaceIndex0, f.polyfaceIndex1, f.polyfaceIndex2, f.polyfaceIndex3].filter(v => v);
        for (let i = 0; i < idx.length; i++) {
          const a = idx[i], b = idx[(i + 1) % idx.length];
          if (a < 0) continue; // 숨은 모서리
          const pa = coords[Math.abs(a) - 1], pb = coords[Math.abs(b) - 1];
          if (pa && pb) sb.addPolyline(withDash(st, m), txArr(m, [pa.x, pa.y, pb.x, pb.y]), false);
        }
      }
      if (!faces.length) for (let i = 0; i + 1 < coords.length; i++) {
        sb.addPolyline(withDash(st, m), txArr(m, [coords[i].x, coords[i].y, coords[i + 1].x, coords[i + 1].y]), false);
      }
      return;
    }
    if (flag & 16) { // 다각형 메쉬 M x N
      const M_ = e.meshMVertexCount || 0, N_ = e.meshNVertexCount || 0;
      if (M_ > 0 && N_ > 0 && verts.length >= M_ * N_) {
        for (let i = 0; i < M_; i++) {
          const row = []; for (let j = 0; j < N_; j++) row.push(verts[i * N_ + j].x, verts[i * N_ + j].y);
          sb.addPolyline(withDash(st, m), txArr(m, row), !!(flag & 32));
        }
        for (let j = 0; j < N_; j++) {
          const col = []; for (let i = 0; i < M_; i++) col.push(verts[i * N_ + j].x, verts[i * N_ + j].y);
          sb.addPolyline(withDash(st, m), txArr(m, col), !!(flag & 1));
        }
        return;
      }
    }
    let vs = verts;
    if (flag & 4) { // 스플라인 맞춤: 생성된 점만 사용
      const fit = verts.filter(v => v.flag & 8);
      if (fit.length >= 2) vs = fit;
    } else {
      vs = verts.filter(v => !(v.flag & 16));
    }
    const closed = !!(flag & 1);
    if (e.type === 'POLYLINE3D') {
      const pts = []; for (const v of vs) pts.push(v.x, v.y);
      if (closed && vs.length) pts.push(vs[0].x, vs[0].y);
      sb.addPolyline(withDash(st, m), txArr(m, pts), false);
    } else {
      const cw = (e.startWidth > 0 && e.startWidth === e.endWidth) ? e.startWidth : 0;
      drawPolyVerts(sb, st, m, vs.map(v => ({ x: v.x, y: v.y, bulge: v.bulge || 0, startWidth: v.startWidth || e.startWidth || 0, endWidth: v.endWidth || e.endWidth || 0 })), closed, cw);
    }
  }

  function drawInsert(sb, st, M, e, depth) {
    if (depth >= MAX_BLOCK_DEPTH) return;
    const blk = blocksByName.get((e.name || '').toUpperCase());
    const ocs = ocsMatrix(e.extrusionDirection);
    const p = e.insertionPoint || { x: 0, y: 0 };
    const sx = e.xScale || 1, sy = e.yScale || 1;
    const cols = Math.max(1, e.columnCount || 1), rows = Math.max(1, e.rowCount || 1);
    if (blk && blk.entities && blk.entities.length) {
      const bp = blk.basePoint || { x: 0, y: 0 };
      for (let r = 0; r < rows && r < 500; r++) for (let c = 0; c < cols && c < 500; c++) {
        const local = mul(translate(p.x, p.y), mul(rotate(e.rotation || 0), mul(translate(c * (e.columnSpacing || 0), r * (e.rowSpacing || 0)), mul(scale(sx, sy), translate(-bp.x, -bp.y)))));
        const m = mul(M, mul(ocs, local));
        drawEntities(sb, blk.entities, m, st, depth + 1);
        if (overflow) return;
      }
    }
    // 속성값(ATTRIB)은 블록 좌표가 아니라 바깥 좌표계 기준
    if (e.attribs) for (const a of e.attribs) {
      if (!a || a.isVisible === false || (a.flags & 1)) continue;
      const ast = resolve(a, st);
      drawText(sb, ast, M, a, 'ATTRIB');
    }
  }

  // ---- 문자 ------------------------------------------------------------
  function styleWidth(name) {
    const s = textStyles.get((name || '').toUpperCase());
    return s && s.widthFactor > 0 ? s.widthFactor : 1;
  }

  function drawText(sb, st, M, e, t) {
    const tb = (t === 'TEXT') ? e : (e.text || {});
    let str = t === 'TEXT' ? e.text : (tb.text);
    if (t === 'ATTDEF') str = e.tag || str;
    if (str == null) return;
    str = decodeSpecial(String(str));
    if (!str.trim()) return;
    const h = +tb.textHeight > 0 ? +tb.textHeight : 2.5;
    const wf = +tb.xScale > 0 ? +tb.xScale : styleWidth(tb.styleName);
    const ocs = ocsMatrix(tb.extrusionDirection);
    const halign = tb.halign || 0, valign = tb.valign || 0;
    const sp = tb.startPoint || { x: 0, y: 0 };
    let ap = (t === 'TEXT') ? tb.endPoint : (e.alignmentPoint || tb.endPoint);
    if (!ap) ap = sp;
    const wUnits = measure(str) / CAP * cjkFactor(str) * wf; // 문자 높이 단위의 폭
    let rot = tb.rotation || 0;
    let base, sx = wf * h, sy = h, ox = 0, oy = 0;
    if ((halign === 3 || halign === 5) && (ap.x !== sp.x || ap.y !== sp.y)) {
      const dx = ap.x - sp.x, dy = ap.y - sp.y, d = Math.hypot(dx, dy);
      rot = Math.atan2(dy, dx);
      base = sp;
      const k = d / (wUnits * h || 1);
      if (halign === 3) { sx = wf * h * k; sy = h * k; } else { sx = wf * h * k; }
    } else if (halign === 0 && valign === 0) {
      base = sp;
    } else {
      base = ap;
      if (halign === 1 || halign === 4) ox = -wUnits / wf / 2;
      else if (halign === 2) ox = -wUnits / wf;
      if (halign === 4) oy = -0.5;
      else if (valign === 1) oy = 0.33;
      else if (valign === 2) oy = -0.5;
      else if (valign === 3) oy = -1;
    }
    let local = mul(translate(base.x, base.y), rotate(rot));
    const obl = tb.obliqueAngle || 0;
    if (obl) local = mul(local, [1, 0, Math.tan(obl), 1, 0, 0]);
    local = mul(local, scale(sx, sy));
    const gen = tb.generationFlag || 0;
    if (gen & 2) local = mul(local, mul(translate(wUnits / wf, 0), scale(-1, 1)));
    if (gen & 4) local = mul(local, mul(translate(0, 1), scale(1, -1)));
    local = mul(local, translate(ox, oy));
    sb.addText(st, mul(M, mul(ocs, local)), str);
  }

  function drawMText(sb, st, M, e) {
    let h = +e.textHeight > 0 ? +e.textHeight : 2.5;
    const p = e.insertionPoint || { x: 0, y: 0 };
    let dir = e.direction;
    let ang;
    if (dir && Math.hypot(dir.x, dir.y) > 1e-9) ang = Math.atan2(dir.y, dir.x);
    else ang = e.rotation || 0;
    const wf = styleWidth(e.styleName);
    const base = mul(M, mul(translate(p.x, p.y), rotate(ang)));
    layoutMText(sb, st, base, e.text || '', h, wf, +e.rectWidth || 0, e.attachmentPoint || 1, +e.lineSpacing || 1);
  }

  // MTEXT 서식 코드를 해석해서 줄/조각(run) 단위로 배치
  function layoutMText(sb, st, base, raw, h, wf, width, attach, spacing) {
    const paras = parseMText(raw, h, wf, st.color);
    // 줄 바꿈
    const lines = [];
    for (const para of paras) {
      let line = { runs: [], w: 0, h: 0 };
      const pushLine = () => { lines.push(line); line = { runs: [], w: 0, h: 0 }; };
      if (!para.length) { line.h = h; pushLine(); continue; }
      for (const run of para) {
        const tokens = width > 0 ? splitTokens(run.t) : [run.t];
        for (const tok of tokens) {
          const w = measure(tok) / CAP * cjkFactor(tok) * run.h * run.wf;
          if (width > 0 && line.runs.length && line.w + w > width * 1.03 && tok.trim()) {
            pushLine();
            if (!tok.trim()) continue;
          }
          const last = line.runs[line.runs.length - 1];
          if (last && last.h === run.h && last.color === run.color && last.wf === run.wf) { last.t += tok; last.w += w; }
          else line.runs.push({ t: tok, h: run.h, wf: run.wf, color: run.color, w });
          line.w += w;
          line.h = Math.max(line.h, run.h);
        }
      }
      pushLine();
    }
    if (!lines.length) return;
    for (const ln of lines) if (!ln.h) ln.h = h;
    const gap = 5 / 3 * spacing;
    let total = lines[0].h;
    for (let i = 1; i < lines.length; i++) total += lines[i].h * gap;
    const col = (attach - 1) % 3; // 0 왼쪽 1 가운데 2 오른쪽
    const row = Math.floor((attach - 1) / 3); // 0 위 1 중간 2 아래
    let top = row === 0 ? 0 : row === 1 ? total / 2 : total;
    let y = top - lines[0].h;
    lines.forEach((ln, i) => {
      if (i > 0) y -= ln.h * gap;
      let x = col === 0 ? 0 : col === 1 ? -ln.w / 2 : -ln.w;
      for (const r of ln.runs) {
        if (r.t.trim()) {
          const m = mul(base, mul(translate(x, y), scale(r.h * r.wf, r.h)));
          sb.addText({ layer: st.layer, color: r.color }, m, r.t);
        }
        x += r.w;
      }
    });
  }

  function drawDimensionFallback(sb, st, M, e) {
    const tp = e.textPoint; if (!tp) return;
    let s = e.text || '';
    const val = e.measurement != null ? (Math.round(e.measurement * 100) / 100).toString() : '';
    if (!s || s === '<>') s = val; else s = s.replace('<>', val);
    const ds = dimstyles.get((e.styleName || '').toUpperCase());
    const h = ds ? (+ds.DIMTXT || 2.5) * (+ds.DIMSCALE || 1) : 2.5;
    layoutMText(sb, st, mul(M, mul(translate(tp.x, tp.y), rotate(e.textRotation || 0))), s, h, 1, 0, 5, 1);
  }

  function arrowHead(sb, st, M, tip, from, size) {
    const dx = from.x - tip.x, dy = from.y - tip.y, l = Math.hypot(dx, dy);
    if (!(l > 0) || !(size > 0)) return;
    const ux = dx / l, uy = dy / l;
    const bx = tip.x + ux * size, by = tip.y + uy * size;
    const w = size / 6;
    sb.addFill(st, [orient(txArr(M, [tip.x, tip.y, bx - uy * w, by + ux * w, bx + uy * w, by - ux * w]), true)]);
  }

  function drawLeader(sb, st, M, e) {
    const v = e.vertices || []; if (v.length < 2) return;
    const pts = []; for (const p of v) pts.push(p.x, p.y);
    sb.addPolyline(withDash(st, M), txArr(M, pts), false);
    if (e.isArrowheadEnabled !== false) {
      const ds = dimstyles.get((e.styleName || '').toUpperCase());
      const size = ds ? (+ds.DIMASZ || 2.5) * (+ds.DIMSCALE || 1) : 2.5;
      arrowHead(sb, st, M, v[0], v[1], size);
    }
  }

  function mleaderColor(raw, st) {
    if (typeof raw !== 'number') return st.color;
    const method = (raw >>> 24) & 0xff;
    if (method === 0xc2) return raw & 0xffffff;
    if (method === 0xc3) return aciToColor(raw & 0xff);
    if (method === 0xc1) return st.color;
    return st.color;
  }

  function drawMLeader(sb, st, M, e) {
    const scaleF = +e.contentScale > 0 ? +e.contentScale : 1;
    const lst = { layer: st.layer, color: mleaderColor(e.leaderLineColor, st), dashBase: null, dashScale: 1 };
    const arrow = (+e.arrowheadSize || 0) * scaleF;
    for (const sec of (e.leaderSections || [])) {
      const last = sec.lastLeaderLinePoint;
      for (const ln of (sec.leaderLines || [])) {
        const v = (ln.vertices || []).slice();
        if (last) v.push(last);
        if (v.length < 2) continue;
        const pts = []; for (const p of v) pts.push(p.x, p.y);
        sb.addPolyline(lst, txArr(M, pts), false);
        if (arrow > 0) arrowHead(sb, lst, M, v[0], v[1], arrow);
      }
      if (last && sec.doglegVector && e.doglegEnabled !== false) {
        const dl = (+sec.doglegLength || +e.doglegLength || 0) * scaleF;
        if (dl > 0) sb.addPolyline(lst, txArr(M, [last.x, last.y, last.x + sec.doglegVector.x * dl, last.y + sec.doglegVector.y * dl]), false);
      }
    }
    if (e.textContent && e.textAnchor) {
      const p = e.textAnchor;
      const d = e.textDirection && Math.hypot(e.textDirection.x, e.textDirection.y) > 1e-9 ? Math.atan2(e.textDirection.y, e.textDirection.x) : (e.textRotation || 0);
      const tst = { layer: st.layer, color: mleaderColor(e.textColor, st) };
      const h = (+e.textHeight || 2.5) * (e.annotativeScaleEnabled ? 1 : 1);
      layoutMText(sb, tst, mul(M, mul(translate(p.x, p.y), rotate(d))), e.textContent, h, 1, +e.textWidth || 0, e.textAttachmentPoint || 1, +e.textLineSpacingFactor || 1);
    }
  }

  function drawMLine(sb, st, M, e) {
    const verts = e.vertices || [];
    if (verts.length < 2) return;
    const nl = e.numberOfLines || (verts[0].lines ? verts[0].lines.length : 0);
    const closed = !!(e.flags & 2);
    for (let k = 0; k < nl; k++) {
      const pts = [];
      for (const v of verts) {
        const ln = v.lines && v.lines[k];
        const off = ln && ln.segmentParams && ln.segmentParams.length ? ln.segmentParams[0] : 0;
        const md = v.miterDirection || { x: 0, y: 0 };
        pts.push(v.vertex.x + md.x * off, v.vertex.y + md.y * off);
      }
      if (closed) pts.push(pts[0], pts[1]);
      sb.addPolyline(withDash(st, M), txArr(M, pts), false);
    }
    // 끝 막음선
    if (!closed && nl >= 2) {
      for (const idx of [0, verts.length - 1]) {
        const v = verts[idx];
        const md = v.miterDirection || { x: 0, y: 0 };
        const offs = (v.lines || []).map(l => (l.segmentParams && l.segmentParams[0]) || 0);
        const lo = Math.min(...offs), hi = Math.max(...offs);
        if (hi > lo) sb.addPolyline(withDash(st, M), txArr(M, [v.vertex.x + md.x * lo, v.vertex.y + md.y * lo, v.vertex.x + md.x * hi, v.vertex.y + md.y * hi]), false);
      }
    }
  }

  function drawImageFrame(sb, st, M, e) {
    const p = e.position, u = e.uPixel, v = e.vPixel, s = e.imageSize;
    if (!p || !u || !v || !s) return;
    const W = s.x, H = s.y;
    const pts = [p.x, p.y, p.x + u.x * W, p.y + u.y * W, p.x + u.x * W + v.x * H, p.y + u.y * W + v.y * H, p.x + v.x * H, p.y + v.y * H, p.x, p.y];
    sb.addPolyline(st, txArr(M, pts), false);
  }

  // ---- 해치 ------------------------------------------------------------
  function drawHatch(sb, st, M, e) {
    const m = mul(M, ocsMatrix(e.extrusionDirection));
    const rings = [];
    for (const path of (e.boundaryPaths || [])) {
      const r = boundaryRing(path);
      if (r && r.length >= 6) rings.push(r);
    }
    if (!rings.length) return;
    const solid = e.solidFill === 1 || (e.patternName || '').toUpperCase() === 'SOLID';
    if (solid || e.gradientFlag === 1) {
      let fst = st;
      if (e.gradientFlag === 1 && e.gradientColors && e.gradientColors.length) {
        const gc = e.gradientColors[0];
        fst = { layer: st.layer, color: (gc.colorIndex >= 1 && gc.colorIndex <= 255) ? aciToColor(gc.colorIndex) : (gc.rgb & 0xffffff) };
      }
      sb.addFill(fst, normalizeRings(rings.map(r => txArr(m, r))));
      return;
    }
    const lines = e.definitionLines || [];
    if (!lines.length) return;
    const segs = hatchLines(rings, lines);
    if (!segs) { // 너무 촘촘함 → 반투명 채움 대신 외곽만
      for (const r of rings) sb.addPolyline(st, txArr(m, r.concat([r[0], r[1]])), false);
      return;
    }
    const b = { layer: st.layer, color: st.color, dash: null };
    for (let i = 0; i < segs.length; i += 4) {
      sb.addPolyline(b, txArr(m, [segs[i], segs[i + 1], segs[i + 2], segs[i + 3]]), false);
    }
  }

  function boundaryRing(path) {
    const out = [];
    if (path.vertices) {
      const v = path.vertices; const n = v.length;
      if (!n) return null;
      out.push(v[0].x, v[0].y);
      const segN = path.isClosed === false ? n - 1 : n;
      for (let i = 0; i < segN; i++) {
        const a = v[i], b = v[(i + 1) % n];
        if (path.hasBulge !== false && Math.abs(a.bulge || 0) > 1e-9) bulgePts(a.x, a.y, b.x, b.y, a.bulge, out);
        else out.push(b.x, b.y);
      }
      return out;
    }
    for (const ed of (path.edges || [])) {
      const pts = [];
      switch (ed.type) {
        case 1: pts.push(ed.start.x, ed.start.y, ed.end.x, ed.end.y); break;
        case 2: {
          let s = ed.startAngle, en = ed.endAngle;
          if (ed.isCCW === false) { s = -s; en = -en; while (en >= s) en -= TAU; }
          else { while (en <= s) en += TAU; }
          if (Math.abs(ed.endAngle - ed.startAngle) >= TAU - 1e-9) en = s + (ed.isCCW === false ? -TAU : TAU);
          const a = arcPts(ed.center.x, ed.center.y, ed.radius, s, en - s);
          for (const v of a) pts.push(v);
          break;
        }
        case 3: {
          let s = ed.startAngle, en = ed.endAngle;
          if (ed.isCCW === false) { s = -s; en = -en; while (en >= s) en -= TAU; }
          else { while (en <= s) en += TAU; }
          const c = ed.center, mj = ed.end, r = ed.lengthOfMinorAxis || 1;
          const steps = Math.max(8, Math.min(256, Math.ceil(Math.abs(en - s) / (TAU / 96))));
          for (let i = 0; i <= steps; i++) {
            const t = s + (en - s) * i / steps;
            const ct = Math.cos(t), stt = Math.sin(t);
            pts.push(c.x + mj.x * ct - mj.y * r * stt, c.y + mj.y * ct + mj.x * r * stt);
          }
          break;
        }
        case 4: {
          const sp = splinePts({
            degree: ed.degree, knots: ed.knots || [], controlPoints: ed.controlPoints || [],
            weights: (ed.controlPoints || []).map(p => p.weight != null ? p.weight : 1), fitPoints: ed.fitDatum || []
          });
          for (const v of sp) pts.push(v);
          break;
        }
      }
      if (!pts.length) continue;
      // 이전 끝점과 이어지도록 (첫 점이 같으면 생략)
      const L = out.length;
      if (L >= 2 && Math.abs(out[L - 2] - pts[0]) < 1e-9 && Math.abs(out[L - 1] - pts[1]) < 1e-9) {
        for (let i = 2; i < pts.length; i++) out.push(pts[i]);
      } else {
        for (const v of pts) out.push(v);
      }
    }
    return out;
  }

  function hatchLines(rings, defs) {
    // 경계 상자
    let minx = Infinity, miny = Infinity, maxx = -Infinity, maxy = -Infinity;
    for (const r of rings) for (let i = 0; i < r.length; i += 2) {
      const x = r[i], y = r[i + 1];
      if (x < minx) minx = x; if (x > maxx) maxx = x; if (y < miny) miny = y; if (y > maxy) maxy = y;
    }
    const corners = [[minx, miny], [maxx, miny], [maxx, maxy], [minx, maxy]];
    // 줄 수 추정
    let est = 0;
    const plans = [];
    for (const d of defs) {
      const a = d.angle || 0;
      const dx = Math.cos(a), dy = Math.sin(a);
      const nx = -dy, ny = dx;
      const o = d.offset || { x: 0, y: 0 };
      const spacing = o.x * nx + o.y * ny;
      if (!(Math.abs(spacing) > 1e-12)) continue;
      const shift = o.x * dx + o.y * dy;
      const b = d.base || { x: 0, y: 0 };
      const bn = b.x * nx + b.y * ny;
      let pmin = Infinity, pmax = -Infinity;
      for (const [x, y] of corners) { const p = x * nx + y * ny; if (p < pmin) pmin = p; if (p > pmax) pmax = p; }
      let k0 = Math.ceil((pmin - bn) / spacing), k1 = Math.floor((pmax - bn) / spacing);
      if (k0 > k1) [k0, k1] = [k1, k0];
      est += (k1 - k0 + 1);
      plans.push({ d, dx, dy, nx, ny, spacing, shift, b, k0, k1 });
    }
    if (est > 20000) return null;
    const out = [];
    const edges = [];
    for (const r of rings) {
      const n = r.length >> 1;
      for (let i = 0; i < n; i++) {
        const j = (i + 1) % n;
        edges.push(r[2 * i], r[2 * i + 1], r[2 * j], r[2 * j + 1]);
      }
    }
    for (const pl of plans) {
      const { dx, dy, nx, ny, spacing, b } = pl;
      const dashes = (pl.d.dashLengths || []).map(Number);
      const period = dashes.reduce((s, v) => s + Math.abs(v), 0);
      for (let k = pl.k0; k <= pl.k1; k++) {
        const ox = b.x + (pl.d.offset.x) * k, oy = b.y + (pl.d.offset.y) * k;
        // 교점 매개변수 t
        const ts = [];
        for (let i = 0; i < edges.length; i += 4) {
          const ax = edges[i], ay = edges[i + 1], bx = edges[i + 2], by = edges[i + 3];
          const da = (ax - ox) * nx + (ay - oy) * ny;
          const db2 = (bx - ox) * nx + (by - oy) * ny;
          if ((da >= 0) === (db2 >= 0)) continue;
          const u = da / (da - db2);
          const ix = ax + (bx - ax) * u, iy = ay + (by - ay) * u;
          ts.push((ix - ox) * dx + (iy - oy) * dy);
        }
        if (ts.length < 2) continue;
        ts.sort((p, q) => p - q);
        for (let i = 0; i + 1 < ts.length; i += 2) {
          const t0 = ts[i], t1 = ts[i + 1];
          if (period > 0 && dashes.length) {
            let start = Math.floor(t0 / period) * period;
            for (let base = start; base < t1; base += period) {
              let pos = base;
              for (const dl of dashes) {
                const len = Math.abs(dl);
                const s0 = pos, s1 = pos + len;
                if (dl >= 0) {
                  const a0 = Math.max(s0, t0), a1 = Math.min(s1, t1);
                  if (dl === 0 ? (s0 >= t0 && s0 <= t1) : a1 > a0) {
                    const e0 = dl === 0 ? s0 : a0, e1 = dl === 0 ? s0 : a1;
                    out.push(ox + dx * e0, oy + dy * e0, ox + dx * e1, oy + dy * e1);
                  }
                }
                pos = s1;
              }
              if (out.length / 4 + hatchSegments > MAX_HATCH_SEGMENTS) return null;
            }
          } else {
            out.push(ox + dx * t0, oy + dy * t0, ox + dx * t1, oy + dy * t1);
          }
        }
      }
    }
    hatchSegments += out.length / 4;
    return out;
  }

  // ---- 뷰포트 (배치 탭) ---------------------------------------------------
  function addViewport(sb, st, e) {
    const w = +e.width, h = +e.height;
    if (!(w > 0 && h > 0)) return;
    const c = e.viewportCenter || { x: 0, y: 0 };
    // 테두리
    sb.addPolyline({ layer: st.layer, color: st.color, dash: null },
      [c.x - w / 2, c.y - h / 2, c.x + w / 2, c.y - h / 2, c.x + w / 2, c.y + h / 2, c.x - w / 2, c.y + h / 2, c.x - w / 2, c.y - h / 2], false);
    if (e.viewportId === 1) return; // 배치 전체 뷰포트
    if (e.statusBitFlags & 131072) return; // 꺼진 뷰포트
    const vh = +e.viewHeight;
    if (!(vh > 0)) return;
    const s = h / vh;
    const tgt = e.targetPoint || { x: 0, y: 0 };
    const vc = e.displayCenter || { x: 0, y: 0 };
    const tw = e.viewTwistAngle || 0;
    // 모델 → 종이: paper = c + s * (R(tw) * (m - tgt) - vc)
    let mm = mul(translate(c.x - s * vc.x, c.y - s * vc.y), mul(scale(s, s), mul(rotate(tw), translate(-tgt.x, -tgt.y))));
    const frozen = (e.frozenLayerIds || []).map(hd => layerByHandle.get(String(hd).toUpperCase())).filter(v => v !== undefined);
    sb.viewports.push({ m: mm, clip: [c.x - w / 2, c.y - h / 2, c.x + w / 2, c.y + h / 2], frozen });
  }

  // ---- 공간(모델/배치) 만들기 ------------------------------------------------
  const spaces = [];
  const modelRec = records.find(b => /^\*MODEL_SPACE$/i.test(b.name || ''));
  let modelList = modelRec && modelRec.entities && modelRec.entities.length ? modelRec.entities : null;
  if (!modelList) {
    modelList = (db.entities || []).filter(e => !e.isInPaperSpace && e.type !== 'VIEWPORT');
  }
  const model = new SpaceBuilder('모델', 'model');
  drawEntities(model, modelList, IDENT, null, 0);
  spaces.push(model);

  const layouts = ((db.objects && db.objects.LAYOUT) || []).slice().sort((a, b) => (a.tabOrder || 0) - (b.tabOrder || 0));
  for (const lo of layouts) {
    if (/^model$/i.test(lo.layoutName || '')) continue;
    const rec = blocksByHandle.get(String(lo.paperSpaceTableId || '').toUpperCase());
    if (!rec || !rec.entities || !rec.entities.length) continue;
    if (/^\*MODEL_SPACE$/i.test(rec.name || '')) continue;
    const sb = new SpaceBuilder(lo.layoutName || '배치', 'paper');
    drawEntities(sb, rec.entities, IDENT, null, 0);
    // 뷰포트 말고 그릴 게 없으면 생략 (전체 뷰포트만 있는 빈 배치)
    if (!sb.allBatches.length && !sb.texts.length) continue;
    if (sb.viewports.length === 0 && sb.allBatches.length <= 1 && sb.texts.length === 0) continue;
    spaces.push(sb);
  }

  // ---- 직렬화 ------------------------------------------------------------
  const transfer = [];
  const outSpaces = spaces.map(sb => finalizeSpace(sb, transfer));
  const scene = {
    layers,
    spaces: outSpaces,
    info: {
      kind,
      version: versionName(bytes),
      units: header.INSUNITS,
      overflow,
      entityCount: (db.entities || []).length
    }
  };
  // 뷰포트 행렬: 모델 상대좌표 → 종이 상대좌표
  const mo = outSpaces[0].origin;
  for (const sp of outSpaces) {
    for (const vp of sp.viewports) {
      vp.m = mul(translate(-sp.origin[0], -sp.origin[1]), mul(vp.m, translate(mo[0], mo[1])));
      vp.clip = [vp.clip[0] - sp.origin[0], vp.clip[1] - sp.origin[1], vp.clip[2] - sp.origin[0], vp.clip[3] - sp.origin[1]];
    }
  }
  return { scene, transfer };
}

function finalizeSpace(sb, transfer) {
  // 경계
  let minx = Infinity, miny = Infinity, maxx = -Infinity, maxy = -Infinity;
  // 도형(폴리선/문자) 하나당 경계상자 하나씩 모아서, 멀리 떨어진 소수 도형을 걸러낸다
  const boxes = [];
  for (const b of sb.allBatches) {
    const a = b.pts.a, n = b.pts.n, st = b.starts.a, ns = b.starts.n;
    for (let k = 0; k < ns; k++) {
      const s = st[k] * 2, e = k + 1 < ns ? st[k + 1] * 2 : n;
      let x0 = Infinity, y0 = Infinity, x1 = -Infinity, y1 = -Infinity;
      for (let i = s; i < e; i += 2) {
        const x = a[i], y = a[i + 1];
        if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y;
      }
      if (x0 > x1) continue;
      boxes.push(x0, y0, x1, y1);
      if (x0 < minx) minx = x0; if (x1 > maxx) maxx = x1; if (y0 < miny) miny = y0; if (y1 > maxy) maxy = y1;
    }
  }
  for (const t of sb.texts) {
    const x = t.m[4], y = t.m[5];
    boxes.push(x, y, x, y);
    if (x < minx) minx = x; if (x > maxx) maxx = x; if (y < miny) miny = y; if (y > maxy) maxy = y;
  }
  const nb = boxes.length / 4;
  const stride = Math.max(1, Math.floor(nb / 40000));
  const sampleX = [], sampleY = [];
  for (let i = 0; i < nb; i += stride) {
    sampleX.push((boxes[4 * i] + boxes[4 * i + 2]) / 2);
    sampleY.push((boxes[4 * i + 1] + boxes[4 * i + 3]) / 2);
  }
  for (const vp of sb.viewports) {
    const c = vp.clip;
    if (c[0] < minx) minx = c[0]; if (c[2] > maxx) maxx = c[2]; if (c[1] < miny) miny = c[1]; if (c[3] > maxy) maxy = c[3];
  }
  if (!isFinite(minx)) {
    if (sb.infinite.length) { const f = sb.infinite[0]; minx = f.x - 50; maxx = f.x + 50; miny = f.y - 50; maxy = f.y + 50; }
    else { minx = 0; miny = 0; maxx = 100; maxy = 100; }
  }
  let fit = [minx, miny, maxx, maxy];
  // 멀리 떨어진 몇 개 때문에 도면이 점처럼 보이는 것 방지
  if (sampleX.length > 50) {
    sampleX.sort((a, b) => a - b); sampleY.sort((a, b) => a - b);
    const q = (arr, p) => arr[Math.min(arr.length - 1, Math.max(0, Math.floor(p * (arr.length - 1))))];
    const rx0 = q(sampleX, 0.005), rx1 = q(sampleX, 0.995), ry0 = q(sampleY, 0.005), ry1 = q(sampleY, 0.995);
    const rw = Math.max(rx1 - rx0, 1e-9), rh = Math.max(ry1 - ry0, 1e-9);
    // 중심이 주 영역 안에 있는 도형들의 실제 경계
    const mx = Math.max(rw, rh) * 0.1;
    let fx0 = Infinity, fy0 = Infinity, fx1 = -Infinity, fy1 = -Infinity;
    for (let i = 0; i < nb; i++) {
      const cx = (boxes[4 * i] + boxes[4 * i + 2]) / 2, cy = (boxes[4 * i + 1] + boxes[4 * i + 3]) / 2;
      if (cx < rx0 - mx || cx > rx1 + mx || cy < ry0 - mx || cy > ry1 + mx) continue;
      if (boxes[4 * i] < fx0) fx0 = boxes[4 * i]; if (boxes[4 * i + 2] > fx1) fx1 = boxes[4 * i + 2];
      if (boxes[4 * i + 1] < fy0) fy0 = boxes[4 * i + 1]; if (boxes[4 * i + 3] > fy1) fy1 = boxes[4 * i + 3];
    }
    const fw = maxx - minx, fh = maxy - miny;
    const gw = fx1 - fx0, gh = fy1 - fy0;
    if (fx0 < fx1 && fy0 < fy1 && fw * fh > 30 * gw * gh && (fw > 5 * gw || fh > 5 * gh)) {
      fit = [fx0, fy0, fx1, fy1];
    }
  }
  const ox = (fit[0] + fit[2]) / 2, oy = (fit[1] + fit[3]) / 2;

  const batches = [];
  let totalPts = 0;
  for (const b of sb.allBatches) {
    const pb = packBatch(b.kind, b.layer, b.color, b.dash, b.pts.a, b.pts.n, b.starts.a, b.starts.n, ox, oy, transfer);
    if (pb) { batches.push(pb); totalPts += pb.pts.length >> 1; }
  }
  // 축소 화면용 단순화 단계(LOD): 화면에서 1화소보다 작은 부분은 미리 줄여 둔다
  const levels = [];
  if (totalPts > 150000) {
    const E = Math.max(fit[2] - fit[0], fit[3] - fit[1], 1e-9);
    for (const div of [600, 2400, 9600]) {
      const tol = E / div;
      const lv = simplifyAll(sb.allBatches, tol, ox, oy, transfer);
      if (lv.points > totalPts * 0.75) break; // 더 줄어들지 않으면 원본 사용
      levels.push({ tol, batches: lv.batches });
    }
  }
  // 문자: 행렬 6개 + 경계상자 4개
  const nT = sb.texts.length;
  const tm = new Float64Array(nT * 6);
  const tb = new Float32Array(nT * 4);
  const tc = new Int32Array(nT);
  const tl = new Int32Array(nT);
  const strs = new Array(nT);
  const measure = makeMeasurer();
  for (let i = 0; i < nT; i++) {
    const t = sb.texts[i];
    const m = t.m;
    tm.set([m[0], m[1], m[2], m[3], m[4] - ox, m[5] - oy], i * 6);
    const w = measure(t.str) / CAP;
    // 네 모서리 (0,-0.35)~(w,1.1)
    let x0 = Infinity, y0 = Infinity, x1 = -Infinity, y1 = -Infinity;
    for (const [u, v] of [[0, -0.35], [w, -0.35], [w, 1.1], [0, 1.1]]) {
      const x = m[0] * u + m[2] * v + m[4] - ox, y = m[1] * u + m[3] * v + m[5] - oy;
      if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y;
    }
    tb.set([x0, y0, x1, y1], i * 4);
    tc[i] = t.color; tl[i] = t.layer; strs[i] = t.str;
  }
  transfer.push(tm.buffer, tb.buffer, tc.buffer, tl.buffer);
  return {
    name: sb.name, kind: sb.kind,
    origin: [ox, oy],
    fit: [fit[0] - ox, fit[1] - oy, fit[2] - ox, fit[3] - oy],
    full: [minx - ox, miny - oy, maxx - ox, maxy - oy],
    batches,
    levels,
    texts: { m: tm, bbox: tb, color: tc, layer: tl, str: strs },
    infinite: sb.infinite.map(f => ({ ...f, x: f.x - ox, y: f.y - oy })),
    viewports: sb.viewports
  };
}

// 월드 좌표(F64) → 원점 기준 Float32 묶음
function packBatch(kind, layer, color, dash, a, n, st, ns, ox, oy, transfer) {
  if (n < 2 || ns < 1) return null;
  const pts = new Float32Array(n);
  let bx0 = Infinity, by0 = Infinity, bx1 = -Infinity, by1 = -Infinity;
  for (let i = 0; i < n; i += 2) {
    const x = a[i] - ox, y = a[i + 1] - oy;
    pts[i] = x; pts[i + 1] = y;
    if (x < bx0) bx0 = x; if (x > bx1) bx1 = x; if (y < by0) by0 = y; if (y > by1) by1 = y;
  }
  const starts = st.slice(0, ns);
  transfer.push(pts.buffer, starts.buffer);
  return { kind, layer, color, dash, pts, starts, bbox: [bx0, by0, bx1, by1] };
}

// 허용오차 tol 보다 작은 도형은 점 하나로, 가까운 꼭짓점은 건너뛰어 단순화
function simplifyAll(src, tol, ox, oy, transfer) {
  const out = new Map();
  const list = [];
  let points = 0;
  const tol2 = tol * tol;
  const get = (b) => {
    const key = b.kind + '|' + b.layer + '|' + b.color + '|' + (b.dash ? b.dash.join(',') : '');
    let o = out.get(key);
    if (!o || o.pts.n / 2 > CHUNK_POINTS) {
      o = { kind: b.kind, layer: b.layer, color: b.color, dash: b.dash, pts: new F64(256), starts: new U32(64) };
      out.set(key, o); list.push(o);
    }
    return o;
  };
  for (const b of src) {
    const a = b.pts.a, n = b.pts.n, st = b.starts.a, ns = b.starts.n;
    const fill = b.kind === 'F';
    for (let k = 0; k < ns; k++) {
      const s = st[k] * 2, e = k + 1 < ns ? st[k + 1] * 2 : n;
      if (e - s < 2) continue;
      let x0 = Infinity, y0 = Infinity, x1 = -Infinity, y1 = -Infinity;
      for (let i = s; i < e; i += 2) {
        const x = a[i], y = a[i + 1];
        if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y;
      }
      const small = (x1 - x0) < tol && (y1 - y0) < tol;
      if (small && fill) continue;
      const o = get(b);
      o.starts.push(o.pts.n >> 1);
      if (small) {
        const cx = (x0 + x1) / 2, cy = (y0 + y1) / 2;
        o.pts.push2(cx, cy); o.pts.push2(cx, cy);
        points += 2;
        continue;
      }
      let lx = a[s], ly = a[s + 1];
      o.pts.push2(lx, ly); points++;
      for (let i = s + 2; i < e - 2; i += 2) {
        const x = a[i], y = a[i + 1];
        const dx = x - lx, dy = y - ly;
        if (dx * dx + dy * dy >= tol2) { o.pts.push2(x, y); lx = x; ly = y; points++; }
      }
      o.pts.push2(a[e - 2], a[e - 1]); points++;
    }
  }
  const batches = [];
  for (const o of list) {
    const pb = packBatch(o.kind, o.layer, o.color, o.dash, o.pts.a, o.pts.n, o.starts.a, o.starts.n, ox, oy, transfer);
    if (pb) batches.push(pb);
  }
  return { batches, points };
}

function versionName(b) {
  const v = String.fromCharCode(...b.subarray(0, 6));
  const map = { AC1009: 'R11/12', AC1012: 'R13', AC1014: 'R14', AC1015: '2000', AC1018: '2004', AC1021: '2007', AC1024: '2010', AC1027: '2013', AC1032: '2018' };
  return map[v] || (v.startsWith('AC') ? v : 'DXF');
}

// ---------------------------------------------------------------------------
// 기하 도우미
// ---------------------------------------------------------------------------
function arcPts(cx, cy, r, a0, sweep) {
  const n = Math.max(4, Math.min(720, Math.ceil(Math.abs(sweep) / (TAU / 128))));
  const out = new Array((n + 1) * 2);
  for (let i = 0; i <= n; i++) {
    const a = a0 + sweep * i / n;
    out[2 * i] = cx + r * Math.cos(a); out[2 * i + 1] = cy + r * Math.sin(a);
  }
  return out;
}

function bulgePts(x0, y0, x1, y1, b, out) {
  const dx = x1 - x0, dy = y1 - y0, d = Math.hypot(dx, dy);
  if (d < 1e-12) { out.push(x1, y1); return; }
  const theta = 4 * Math.atan(b);
  const hgt = d * (1 - b * b) / (4 * b);
  const mx = (x0 + x1) / 2, my = (y0 + y1) / 2;
  const ux = -dy / d, uy = dx / d;
  const cx = mx + ux * hgt, cy = my + uy * hgt;
  const r = Math.hypot(x0 - cx, y0 - cy);
  const a0 = Math.atan2(y0 - cy, x0 - cx);
  const n = Math.max(2, Math.min(360, Math.ceil(Math.abs(theta) / (TAU / 128))));
  for (let i = 1; i < n; i++) {
    const a = a0 + theta * i / n;
    out.push(cx + r * Math.cos(a), cy + r * Math.sin(a));
  }
  out.push(x1, y1);
}

function ellipsePts(c, mj, ratio, s, e, extr) {
  let nz = extr && typeof extr.z === 'number' && extr.z < 0 ? -1 : 1;
  const mx = mj.x, my = mj.y;
  const nx = -my * ratio * nz, ny = mx * ratio * nz;
  let a0 = s || 0, a1 = e;
  if (a1 == null) a1 = TAU;
  while (a1 <= a0) a1 += TAU;
  const n = Math.max(8, Math.min(720, Math.ceil((a1 - a0) / (TAU / 128))));
  const out = [];
  for (let i = 0; i <= n; i++) {
    const t = a0 + (a1 - a0) * i / n;
    const ct = Math.cos(t), st = Math.sin(t);
    out.push(c.x + mx * ct + nx * st, c.y + my * ct + ny * st);
  }
  return out;
}

function splinePts(e) {
  const deg = e.degree || 3;
  const cps = e.controlPoints || [];
  const knots = e.knots || [];
  if (cps.length >= deg + 1 && knots.length === cps.length + deg + 1) {
    const w = (e.weights && e.weights.length === cps.length) ? e.weights : null;
    return nurbs(deg, knots, cps, w, Math.min(4000, Math.max(32, cps.length * 12)));
  }
  const fit = e.fitPoints || [];
  if (fit.length >= 2) return catmullRom(fit, 12);
  if (cps.length >= 2) { const out = []; for (const p of cps) out.push(p.x, p.y); return out; }
  return [];
}

function nurbs(p, U, P, W, samples) {
  const n = P.length - 1;
  const t0 = U[p], t1 = U[n + 1];
  const out = [];
  if (!(t1 > t0)) { for (const q of P) out.push(q.x, q.y); return out; }
  const dx = new Float64Array(p + 1), dy = new Float64Array(p + 1), dw = new Float64Array(p + 1);
  for (let s = 0; s <= samples; s++) {
    let t = t0 + (t1 - t0) * s / samples;
    let k = p;
    if (t >= t1) k = n; else { while (k < n && U[k + 1] <= t) k++; }
    for (let j = 0; j <= p; j++) {
      const q = P[j + k - p]; const w = W ? (W[j + k - p] || 1) : 1;
      dx[j] = q.x * w; dy[j] = q.y * w; dw[j] = w;
    }
    for (let r = 1; r <= p; r++) {
      for (let j = p; j >= r; j--) {
        const i = j + k - p;
        const den = U[i + p - r + 1] - U[i];
        const a = den > 0 ? (t - U[i]) / den : 0;
        dx[j] = (1 - a) * dx[j - 1] + a * dx[j];
        dy[j] = (1 - a) * dy[j - 1] + a * dy[j];
        dw[j] = (1 - a) * dw[j - 1] + a * dw[j];
      }
    }
    const w = dw[p] || 1;
    out.push(dx[p] / w, dy[p] / w);
  }
  return out;
}

function catmullRom(P, seg) {
  const out = [];
  const n = P.length;
  const get = (i) => P[Math.max(0, Math.min(n - 1, i))];
  out.push(P[0].x, P[0].y);
  for (let i = 0; i < n - 1; i++) {
    const p0 = get(i - 1), p1 = get(i), p2 = get(i + 1), p3 = get(i + 2);
    for (let s = 1; s <= seg; s++) {
      const t = s / seg, t2 = t * t, t3 = t2 * t;
      const x = 0.5 * ((2 * p1.x) + (-p0.x + p2.x) * t + (2 * p0.x - 5 * p1.x + 4 * p2.x - p3.x) * t2 + (-p0.x + 3 * p1.x - 3 * p2.x + p3.x) * t3);
      const y = 0.5 * ((2 * p1.y) + (-p0.y + p2.y) * t + (2 * p0.y - 5 * p1.y + 4 * p2.y - p3.y) * t2 + (-p0.y + 3 * p1.y - 3 * p2.y + p3.y) * t3);
      out.push(x, y);
    }
  }
  return out;
}

function signedArea(r) {
  let a = 0; const n = r.length >> 1;
  for (let i = 0; i < n; i++) {
    const j = (i + 1) % n;
    a += r[2 * i] * r[2 * j + 1] - r[2 * j] * r[2 * i + 1];
  }
  return a / 2;
}
function reverseRing(r) {
  const out = new Array(r.length);
  const n = r.length >> 1;
  for (let i = 0; i < n; i++) { out[2 * i] = r[2 * (n - 1 - i)]; out[2 * i + 1] = r[2 * (n - 1 - i) + 1]; }
  return out;
}
function orient(r, ccw) {
  const a = signedArea(r);
  return (a >= 0) === ccw ? r : reverseRing(r);
}
function pointInRing(x, y, r) {
  let inside = false; const n = r.length >> 1;
  for (let i = 0, j = n - 1; i < n; j = i++) {
    const xi = r[2 * i], yi = r[2 * i + 1], xj = r[2 * j], yj = r[2 * j + 1];
    if (((yi > y) !== (yj > y)) && (x < (xj - xi) * (y - yi) / (yj - yi) + xi)) inside = !inside;
  }
  return inside;
}
// 구멍 있는 해치: 중첩 깊이에 따라 방향을 바꿔서 nonzero 채우기로도 구멍이 생기게
function normalizeRings(rings) {
  if (rings.length === 1) return [orient(rings[0], true)];
  if (rings.length > 300) return rings.map(r => orient(r, true));
  return rings.map((r, i) => {
    let depth = 0;
    const x = r[0], y = r[1];
    for (let j = 0; j < rings.length; j++) if (j !== i && pointInRing(x, y, rings[j])) depth++;
    return orient(r, depth % 2 === 0);
  });
}

// ---------------------------------------------------------------------------
// 문자 처리
// ---------------------------------------------------------------------------
function decodeSpecial(s) {
  return s
    .replace(/\\U\+([0-9A-Fa-f]{4})/g, (_, h) => String.fromCharCode(parseInt(h, 16)))
    .replace(/\\M\+([1-5])([0-9A-Fa-f]{4})/g, (_, k, h) => decodeMBCS(k, h))
    .replace(/%%[cC]/g, 'Ø').replace(/%%[dD]/g, '°').replace(/%%[pP]/g, '±')
    .replace(/%%[uUoOkK]/g, '').replace(/%%%/g, '%')
    .replace(/%%(\d{3})/g, (_, n) => String.fromCharCode(+n));
}

const mbDecoders = {};
function decodeMBCS(kind, hex) {
  const enc = { 1: 'shift_jis', 2: 'big5', 3: 'euc-kr', 4: 'euc-kr', 5: 'gbk' }[kind];
  try {
    const d = mbDecoders[enc] || (mbDecoders[enc] = new TextDecoder(enc));
    return d.decode(new Uint8Array([parseInt(hex.slice(0, 2), 16), parseInt(hex.slice(2), 16)]));
  } catch (_) { return '?'; }
}

// MTEXT → 문단 배열, 문단 = 조각 배열 {t, h, wf, color}
function parseMText(raw, h0, wf0, color0) {
  const paras = [];
  let runs = [];
  let cur = '';
  const stack = [];
  let st = { h: h0, wf: wf0, color: color0 };
  const flush = () => { if (cur) { runs.push({ t: decodeSpecial(cur), h: st.h, wf: st.wf, color: st.color }); cur = ''; } };
  const newPara = () => { flush(); paras.push(runs); runs = []; };
  const s = raw;
  let i = 0;
  const readTo = (ch) => { const j = s.indexOf(ch, i); const v = j < 0 ? s.slice(i) : s.slice(i, j); i = j < 0 ? s.length : j + 1; return v; };
  while (i < s.length) {
    const c = s[i];
    if (c === '\\') {
      const n = s[i + 1];
      i += 2;
      switch (n) {
        case 'P': case 'X': newPara(); break;
        case '~': cur += ' '; break;
        case '\\': case '{': case '}': cur += n; break;
        case 'H': {
          flush();
          const v = readTo(';');
          const num = parseFloat(v);
          if (num > 0) st.h = /x$/i.test(v.trim()) ? st.h * num : num;
          break;
        }
        case 'W': {
          flush();
          const v = readTo(';'); const num = parseFloat(v);
          if (num > 0) st.wf = /x$/i.test(v.trim()) ? st.wf * num : num;
          break;
        }
        case 'C': {
          flush();
          const v = parseInt(readTo(';'), 10);
          if (v >= 1 && v <= 255) st.color = aciToColor(v);
          else if (v === 256 || v === 0) st.color = color0;
          break;
        }
        case 'c': {
          flush();
          const v = parseInt(readTo(';'), 10);
          if (v >= 0) st.color = ((v & 0xff) << 16) | (v & 0xff00) | ((v >> 16) & 0xff);
          break;
        }
        case 'S': {
          const v = readTo(';');
          const parts = v.split(/[\^/#]/);
          cur += parts.filter(p => p.trim() !== '').join('/');
          break;
        }
        case 'f': case 'F': case 'A': case 'T': case 'Q': case 'p': case 'a': case 'q':
          readTo(';'); break;
        case 'L': case 'l': case 'O': case 'o': case 'K': case 'k': case 'N':
          break;
        case 'U': case 'M':
          cur += '\\' + n; break; // decodeSpecial 에서 처리
        default:
          if (n !== undefined) cur += n;
      }
      continue;
    }
    if (c === '{') { flush(); stack.push({ ...st }); i++; continue; }
    if (c === '}') { flush(); if (stack.length) st = stack.pop(); i++; continue; }
    if (c === '\n') { newPara(); i++; continue; }
    if (c === '^' && i + 1 < s.length) {
      const n = s[i + 1];
      if (n === 'J') { newPara(); i += 2; continue; }
      if (n === 'I') { cur += '    '; i += 2; continue; }
      if (n === ' ') { cur += '^'; i += 2; continue; }
    }
    cur += c; i++;
  }
  flush();
  paras.push(runs);
  // 끝의 빈 문단 제거
  while (paras.length > 1 && !paras[paras.length - 1].some(r => r.t.trim())) paras.pop();
  return paras;
}

// 한글/한자는 글자 높이가 em 의 약 0.88 이라 대문자 기준(0.7)으로 그리면 AutoCAD 보다 커 보인다 → 줄여서 맞춤
const CJK_RE = /[\u1100-\u11ff\u2e80-\ua4cf\uac00-\ud7a3\uf900-\ufaff\uff00-\uffef]/;
function cjkFactor(s) { return CJK_RE.test(s) ? CAP / 0.88 : 1; }

function splitTokens(s) {
  // 공백 단위 + 한중일 문자는 글자 단위로 줄바꿈 가능
  const out = [];
  let cur = '';
  for (const ch of s) {
    const cp = ch.codePointAt(0);
    const cjk = cp >= 0x1100 && (cp <= 0x11ff || (cp >= 0x2e80 && cp <= 0xa4cf) || (cp >= 0xac00 && cp <= 0xd7a3) || (cp >= 0xf900 && cp <= 0xfaff) || (cp >= 0xff00 && cp <= 0xffef));
    if (ch === ' ') { cur += ch; out.push(cur); cur = ''; }
    else if (cjk) { if (cur) out.push(cur); out.push(ch); cur = ''; }
    else cur += ch;
  }
  if (cur) out.push(cur);
  return out;
}

// 글자 폭 측정 (em 단위). OffscreenCanvas 가 있으면 실제 글꼴로, 없으면 근사값
let measurer = null;
function makeMeasurer() {
  if (measurer) return measurer;
  const cache = new Map();
  let ctx = null;
  try {
    if (typeof OffscreenCanvas !== 'undefined') {
      ctx = new OffscreenCanvas(8, 8).getContext('2d');
      ctx.font = '100px sans-serif';
    }
  } catch (_) { ctx = null; }
  measurer = (s) => {
    let v = cache.get(s);
    if (v !== undefined) return v;
    if (ctx) v = ctx.measureText(s).width / 100;
    else {
      v = 0;
      for (const ch of s) { const cp = ch.codePointAt(0); v += cp >= 0x1100 ? 1 : (ch === ' ' ? 0.28 : 0.56); }
    }
    if (cache.size < 50000) cache.set(s, v);
    return v;
  };
  return measurer;
}
