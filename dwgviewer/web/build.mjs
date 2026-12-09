// worker.js + LibreDWG(WebAssembly) 를 파일 하나로 묶어서 앱 assets 에 넣는다.
// 묶은 결과물은 저장소에 커밋되어 있으므로, 앱 빌드(Gradle) 때는 이 스크립트가 필요 없다.
//   cd dwgviewer/web && npm ci && npm run build
import { build } from 'esbuild';
import { copyFileSync } from 'node:fs';

const out = new URL('../src/main/assets/viewer/', import.meta.url);
await build({
  entryPoints: [new URL('./src/worker.js', import.meta.url).pathname],
  bundle: true,
  format: 'iife',
  target: ['chrome80'],
  minify: true,
  legalComments: 'none',
  banner: { js: '/* DWG 뷰어 worker. LibreDWG(GPL-3.0) 와 @mlightcad/libredwg-web(GPL-3.0) 포함. https://github.com/mlightcad/libredwg-web */' },
  external: ['node:*'], // Node 에서만 쓰는 import (WebView 에서는 실행되지 않음)
  logLevel: 'warning',
  logOverride: { 'empty-import-meta': 'silent' },
  outfile: new URL('worker.bundle.js', out).pathname,
});
copyFileSync(new URL('./node_modules/@mlightcad/libredwg-web/wasm/libredwg-web.wasm', import.meta.url), new URL('libredwg-web.wasm', out));
console.log('built worker.bundle.js + libredwg-web.wasm');
