# DWG 뷰어: 휴대폰에서 AutoCAD 도면 보기

갤럭시(안드로이드)에서 **DWG·DXF 도면 파일을 열어 보는 앱**입니다.
인터넷 권한이 없어서 도면은 휴대폰 밖으로 나가지 않습니다.

## 설치

1. GitHub 저장소 **Releases** → `DWG 뷰어 (최신)` → `DwgViewer.apk` 를 휴대폰에서 받기
   (또는 저장소의 `apk/DwgViewer.apk`, Actions 실행 결과의 `DwgViewer-apk`)
2. 받은 파일을 눌러 설치 ("출처를 알 수 없는 앱 설치" 허용)

## 쓰는 법

| 하고 싶은 것 | 방법 |
|---|---|
| 도면 열기 | 앱에서 **도면 파일 열기**를 누름. 또는 카카오톡·메일·내 파일에서 DWG 를 누르고 **DWG 뷰어** 선택 (공유하기도 됨) |
| 확대 / 축소 | 두 손가락으로 벌리고 오므리기. 두 번 톡 치면 2배 확대 |
| 이동 | 한 손가락으로 끌기 |
| 전체 보기 | 오른쪽 아래 □ 버튼 |
| 레이어 켜고 끄기 | 오른쪽 위 레이어 버튼 |
| 거리 재기 | 오른쪽 아래 자 버튼을 누르고 두 점을 톡. 선 끝점·꼭짓점 근처를 누르면 그 점에 붙어요 |
| 배치(Layout) 보기 | 아래쪽 탭에서 `모델` / `Layout1` … 선택 |
| 검은 배경 ↔ 흰 배경 | 오른쪽 위 반원 버튼 |
| 최근 파일 | 왼쪽 위 폴더 버튼 (최근 10개, 앱 안에 사본을 보관) |

## 지원 범위

- **DWG**: R14, 2000, 2004, 2007, 2010, 2013, 2018 (현재 AutoCAD 형식까지)
- **DXF**: ASCII / 바이너리
- 선, 원, 호, 타원, 폴리선(볼록·폭 포함), 스플라인, 문자·여러 줄 문자(한글 포함), 블록과 속성,
  치수, 지시선, 해치(채우기, ANSI31 같은 무늬), 솔리드, 점선 같은 선 종류, 배치 탭의 뷰포트
- 한글: 옛 도면(코드페이지 949)과 코드페이지가 잘못 적힌 도면의 한글도 자동으로 맞춰 보여줌

### 한계

- 3D 솔리드·곡면(ACIS), 래스터 이미지, OLE 개체는 표시하지 않음
- 글꼴은 휴대폰 기본 글꼴로 그려서 SHX 글꼴과 글자 폭이 조금 다를 수 있음
- 선 굵기(lineweight)는 모두 가는 선으로 표시
- 매우 큰 도면은 휴대폰 메모리에 따라 열리지 않을 수 있음 (최대 300MB)

## 구조

```
dwgviewer/
├── src/main/java/…/MainActivity.kt   WebView 화면, 파일 열기(선택기·다른 앱에서 열기·공유), 뒤로 가기
├── src/main/java/…/RecentFiles.kt    연 파일을 앱 안에 복사해서 최근 목록 관리
├── src/main/assets/viewer/           도면 뷰어 웹 페이지 (앱 안에서만 열림)
│   ├── index.html, style.css, app.js  화면, 캔버스 그리기, 손가락 조작, 레이어, 거리 재기
│   ├── worker.bundle.js               ← web/src/worker.js 를 묶은 결과물
│   └── libredwg-web.wasm              LibreDWG (WebAssembly)
└── web/                               worker 원본과 묶는 스크립트
```

- 파일 읽기: [LibreDWG](https://www.gnu.org/software/libredwg/) 를 WebAssembly 로 만든
  [@mlightcad/libredwg-web](https://github.com/mlightcad/libredwg-web) 사용
- `web/src/worker.js`: 블록을 펼치고 원호·스플라인·해치 무늬를 선으로 바꾸고, 축소 화면용 단순화 단계(LOD)를 미리 만든다
- `app.js`: Canvas 2D 로 그린다. 화면 밖 묶음은 건너뛰고, 무거운 도면은 손가락으로 움직이는 동안 이미 그린 화면을 늘리고 옮긴다

### worker 를 고쳤을 때

`worker.bundle.js` 와 `libredwg-web.wasm` 은 저장소에 들어 있어서 앱 빌드(Gradle)에는 Node 가 필요 없습니다.
`web/src/worker.js` 를 고쳤다면 다시 묶어 주세요.

```bash
cd dwgviewer/web
npm ci
npm run build     # → src/main/assets/viewer/worker.bundle.js, libredwg-web.wasm
```

### PC 브라우저에서 확인

```bash
cd dwgviewer/src/main/assets/viewer
python3 -m http.server 8000
# http://localhost:8000/ 에서 파일 열기 (또는 끌어다 놓기)
```

## 라이선스

LibreDWG 와 libredwg-web 은 GPL-3.0 입니다. 이 앱은 그 라이브러리를 포함하므로 GPL-3.0 조건을 따릅니다.
