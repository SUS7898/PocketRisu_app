# 작업일지

날짜별로 무엇을 했고, **어떤 명령으로 검증했고 결과가 어땠는지**를 남긴다. "됐다"는 말 대신 명령과 출력.

---

## 2026-10-16 — 설계 확정, 마일스톤 1 착수

### 결정
- 아키텍처: 1단계 B(WebView + 네이티브 가로채기 층), 2단계 C(번들 모드 + 버전 게이트 + 런타임 폴백). `docs/DESIGN.md`.
- 내보내기 단일 HTML, 삽화 캐시 상한+LRU, 앱 잠금 선택형.
- 로컬 프록시 → `shouldInterceptRequest`로 변경 (쿠키 SameSite·공격면 이유, DESIGN §2.1).
- 작업 규칙: 코드 변경 시 설계/트러블슈팅/작업일지 동반 갱신. 앱은 민감정보 마스킹된 로그를 내보낼 수 있어야 함 (`docs/LOGGING.md`).

### 조사 결과 (PocketRisu v1.14.0 소스)
- `/api/read`·`/api/chat-content` 응답 = `RISUSAVE` 매직(11B) + msgpack(+zlib/gzip). 앱은 읽기 전용 디코딩만.
- `/api/asset/:hex` = `immutable, max-age=1y` + ETag, 세션 쿠키 인증. `inlay_thumb/` 썸네일 엔드포인트 있음.
- 최근 3개 릴리스 중 2개가 저장 포맷·동기화 계약 변경 → C안 단독은 위험, 버전 게이트 필수.

### 작업
- 저장소 clone, Gradle 스캐폴드(AGP 8.10.1 / Kotlin 2.1.21 / Gradle 8.14.3, lanraragi-app과 동일 툴체인), WebView Shell, 설정 화면, AppLog + 마스킹 + 진단/내보내기 화면, 서명 설정, CI/Release 워크플로.

### 설계 검토
- 독립 검토(소스 대조) 9건 → DESIGN.md §8에 반영. 블로커 2건(인증 헤더, chat-content 폴백)은 소스에서 재확인 후 설계 변경: ChatCache 삭제, DbBlobCache 측정 후 조건부, 프리페치 C·자동 로그인 2단계로.

### 검증
| 명령 | 결과 |
|---|---|
| `.\gradlew.bat :app:testDebugUnitTest` | 11 tests, 0 failed (1차는 `RedactorTest` 기대값 오류 1건 → 테스트 수정) |
| `.\gradlew.bat :app:lintDebug` | 경고만(버전 업데이트 안내, UseKtx, SetTextI18n, MonochromeLauncherIcon), 오류 0 |
| `.\gradlew.bat :app:assembleDebug` | `app-debug.apk` 15.1MB |
| `.\gradlew.bat :app:assembleRelease` | `app-release.apk` 2.6MB. 1차는 디버그 키로 서명됨(T-3) → 수정 후 릴리스 키 서명 확인 |
| `apksigner verify --print-certs` | v3 true, `CN=PocketRisu App, OU=SUS7898`, cert SHA-256 `378a0f32…c6f4` |
| `aapt2 dump badging` | `com.sus7898.pocketrisu` 0.1.0 (1000), minSdk 33, targetSdk 35 |

### 실기기 1차 (S26 Ultra, Android 17, WebView 154)
사용자가 0.1.0 설치 후 내보낸 로그:
- `13:37:35 App start` → `13:38:01 Setup server reachable version=1.14.0 type=docker passwordSet=true` → `13:38:03 url saved` → `WebView ready` → `mode=server-ui` → `13:38:04.578 page finished path=/` (셸 오버헤드 0.8초). W/E 없음 → 셸은 정상.
- 머리의 `(version unknown)`는 T-4 버그 → 수정.
- 한계: 1단계 로그는 `/api/read`(100MB 부트스트랩)·채팅·삽화의 **소요시간을 재지 않는다**. "느린가?"는 마일스톤 2 계측 후 답할 수 있음. 이번 수정으로 `/api/read` 요청 시작 시각만 I 레벨로 추가.

### CI 변경 (사용자 요청: push로 APK 생성)
- `ci.yml`에 `nightly` 잡 추가: main push → `git describe` 버전 → 서명 릴리스 APK → `nightly` 프리릴리스 갱신(`make_latest:false`).
- versionCode 공식 변경: `X*1_000_000 + Y*10_000 + Z*100 + dev(0~99)` (`release.yml`도 동일). 기존 설치(0.1.0, code 1000) 위에 새 체계(code 10000+)가 올라감.

### push · Secrets · 첫 CI
- `main` push, `set-secrets.sh`로 Secrets 4개 등록(04:49Z), `v0.1.0` 태그 push(1차 408 네트워크 오류 → 재시도 성공).
- 첫 CI·Release 모두 `./gradlew: Permission denied` 실패 → T-5(실행 비트) 수정. 태그는 새 커밋으로 이동.

### 설정 화면 + 자체 업데이트 (DESIGN §3.6 = M5 선행)
- `SettingsActivity`: 서버 변경, nightly 채널 토글, 업데이트 확인 → 다운로드 → SHA-256(`SHA256SUMS.txt`) → 서명 인증서 동일성 → `PackageInstaller`. "알 수 없는 앱 설치" 미허용이면 시스템 설정으로 안내.
- `MainActivity`: 하루 1회 자동 확인 → 토스트만(설치는 수동).
- `VersionCode.kt`는 Gradle 공식의 거울; `VersionCodeTest`로 nightly↔정식 순서 보장 검증.

### 검증 (2차)
| 명령 | 결과 |
|---|---|
| `.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleRelease` | BUILD SUCCESSFUL (테스트 13건, Lint 오류 0) |
| `--% -PappVersionName="0.1.0-dev.3+abc1234"` | `versionCode=10003`, `versionName=0.1.0-dev.3+abc1234` (aapt2 badging) |

### CI 2차 (실행 비트 수정 후)
- CI run 38853092012 success (6m25s): 테스트·Lint·디버그 APK + nightly 잡 → `nightly (0.1.0)` 프리릴리스 발행.
- Release run 38853104614 success (3m27s): Trivy 통과, 서명 검증(v3) 통과 → `v0.1.0` 릴리스(Latest) 발행.
- 이 WORKLOG 커밋을 push하면 nightly가 `0.1.0-dev.1+<sha>`(code 10001)로 갱신되어, 설치된 v0.1.0(code 10000) 위에 앱 내 업데이트(nightly 채널)를 시험할 수 있다.

### 실기기 2차 (S26 Ultra, v0.1.0 code 10000) — "빈 채팅방인데 캐릭터 첫 진입이 느림"
로그 타임라인:
- `14:21:49.2 page finished` → `14:21:54.6` 첫 `/api/read` (로그인 후 부트스트랩 시작으로 추정) → **60초 공백** → `14:22:54` 10건 버스트(5건은 같은 ms = 병렬 소형 읽기).
- `14:25:04` 9건을 50ms 간격으로 + 플러그인 샌드박스 오류 2건(`API method toast not found (about:srcdoc)` = API v3 플러그인이 PocketRisu에 없는 `toast`를 호출, 무해).
- `14:26:26 → 14:27:19` **12건이 3~4초 간격으로 직렬** = 약 53초. 캐릭터 진입 구간으로 추정.
해석의 한계: M1은 `/api/read`를 모두 "bootstrap"으로 찍었지만 실제로는 **범용 KV 읽기**(`file-path` 헤더에 키). 소스상 `/api/read`로 바이트를 읽는 곳은 부트스트랩(`database/database.bin`), `readImage()`(process/index, characterCards, persona), **플러그인 API v3 `getItem('assets/…')`** 이다. 표시용 이미지는 `/api/asset`(HTTP 캐시)로 가므로, 3~4초 간격 직렬 12건은 플러그인 또는 처리 로직이 큰 에셋을 **순차로 통째 읽는** 패턴일 가능성이 높다. 키가 없어 확정 불가 → `RequestObserver`로 키 접두사·chaId·델타 여부를 기록하도록 변경(이 커밋). 다음 로그에서 `read key=assets/ …`가 12건 직렬로 보이면 확정.
- 셸 자체는 정상(`mode=server-ui`, W/E 없음). 업데이트 확인도 동작(`check channel=STABLE … newer=false`).

### 실기기 3차 — 자체 업데이트 성공
- `0.1.0(code 10000)` → nightly `0.1.0-dev.1+267ecc1(code 10001)` 앱 내 설치 성공 (`I/Update install success`가 새 버전 첫 실행 시 기록됨 = 설치 리시버가 재시작 후 수신). nightly 채널 확인 `newer=false` 정상.
- `WebView ready → page finished` 37초 (1차 0.8초). 업데이트 직후 재시작이라 WebView 콜드 스타트/서버 응답 중 어느 쪽인지 미확정. 번들 모드에서는 `index.html`·JS가 로컬이라 이 구간이 사라지므로, 다음 로그로 비교.

### C(번들 모드) 구현 — 사용자 지시로 2단계 착수
- `scripts/build-frontend.sh` + `upstream.lock`(v1.14.0) + `patches/`(0개). 로컬 실행: 233 files, 70,775KB. 필요 도구 `pnpm@10.34.1` 전역 설치(`npm i -g`).
- 앱: `bundle/` 패키지(BundleRepository·UiMode·ServerIndexProbe·BundleServer), MainActivity 모드 결정·폴백·health, 설정 토글, 진단 머리.
- CI: ci.yml(build·nightly)·release.yml에 Node 24 + pnpm + 번들 빌드 단계. `upstream-sync.yml` 신규.
- 발견: Kotlin 블록 주석 안의 `/api/*`는 **중첩 주석 시작**이라 컴파일 오류("Unclosed comment") — 주석에는 `/api/…`로 쓴다.

### 검증 (3차)
| 명령 | 결과 |
|---|---|
| `UPSTREAM_DIR=… SKIP_INSTALL=1 PNPM=pnpm bash scripts/build-frontend.sh` | 233 files, 70MB, `BUNDLE.json` 생성 |
| `.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleRelease` | BUILD SUCCESSFUL (테스트 19건), `[PocketRisuApp] bundled UI upstream v1.14.0`, `app-release.apk` 26.4MB |

### 실기기 4차 (dev.2, RequestObserver 키 포함) — 채팅 열기 실패 원인 특정
- 부트스트랩 `database/database.bin` → 홈 표시까지 **13초**(S26). 플러그인 저장소 6건 읽기 후 chat-content 요청이 **정확히 30.000초 뒤 재시도** = 클라이언트 첫 바이트 타임아웃. 다른 채팅은 즉시 열림 → 서버가 그 시점에 30초+ 막혀 있었음. 상세·가설·확인 방법은 T-7.
- 첫 패치 `patches/010-chat-first-byte-timeout-120s.patch` 작성(번들 모드 전용). `build-frontend.sh`로 적용·빌드 검증.

### 실기기 5차 (dev.4, 번들 모드 첫 실행) — **C 모드 동작 확인**
- `mode=bundled v1.14.0 patchSync=true` → `I/Bundle healthy (served 17 bundle files)` → `page finished` **0.2초**(서버 UI 모드 0.8~37초). 부트스트랩→홈 16초(서버 UI 13초와 같은 수준 = 데이터 시간).
- 자체 업데이트 dev.2→dev.4(26MB): 1차 `INSTALL_FAILED_ABORTED … unknown source package`(T-8), 2차 성공. `USER_ACTION_NOT_REQUIRED` 제거.
- 채팅 열기: 패치 010대로 120초 대기 후 재시도, 재시도는 25초 뒤 `Failed to fetch`. 요청 3초 전 두 번째 `database.bin` 전체 읽기 관찰 → 전체 쓰기(full write) 가설(T-7 추가 증거). 쓰기 경로·`[Save]` 콘솔 경고 기록 추가.

### 실기기 6차 (dev.5) — 실행 정지·설치 검증·플러그인 발견
- 실행 후 44초 빈 화면 → `mode=server-ui (server version unknown)`: 블로킹 프로브가 타임아웃을 무력화(T-9). `Call.await()` + `probeClient`로 교체, 서버 못 닿으면 캐시된 버전으로 번들 시작 후 백그라운드 재확인.
- 업데이트 첫 시도 `INSTALL_FAILED_VERIFICATION_FAILURE`, 두 번째 성공(T-10). 안내 토스트 + APK 재사용.
- 채팅 3개 모두 재시도 없이 열림. 전체 업로드(`write database.bin`) 없음 → T-7 가설 보류. 대신 ① 직전 4분 서버 연결 불가(ConnectException, 공인 IP 경로) ② WygLore 플러그인 78MB+ 옛 페이로드 경고 발견.
- 테스트: 19건 통과, Lint 오류 0, assembleRelease 성공.

### 휴대폰 스크린샷 — 시스템 바 겹침 (T-11)
- 웹 UI가 상태 표시줄·제스처 바 밑에 깔림 → 루트에 systemBars+displayCutout+ime 인셋 패딩. 키보드 겹침도 같이 해결. 보조 화면은 `fitsSystemWindows`.

### 실기기 7차 (522KB 로그, dev.5~dev.7) — 백그라운드 복귀 시 재접속 (T-12), 플러그인 읽기 폭주 (T-13)
- `renderer gone crashed=false priority=2` + 앱 프로세스 재시작 2회 → `KeepAliveService`(specialUse 포그라운드) + 배터리 최적화 예외 버튼 + PocketRisu `nodeOnlyRestoreLastChat` 안내.
- `wl.web.v1` 6,370회/10분 읽기 폭주(WygLore Leaf 3.1.0) 발견. 230회 patch, db.bin 전체 쓰기 0회, `[Save] Patch conflict with a foreign revision, rebasing` 1회(다른 기기/탭 동시 사용?).
- 번들 모드 재시작 2회 모두 `healthy`, page finished 0.2~0.4초.

### 실기기 8차 (592KB 로그, dev.7→dev.8) — 채팅 지연의 결정적 패턴, 동결 아티팩트
- 4개 세션 대조: `/api/db/flush` **뒤**의 첫 채팅 열기만 120초 무응답, **앞**의 것은 즉시. flush = 클라이언트가 `visibilitychange: hidden`마다 보내는 "전체 DB 저장+백업" 강제 요청 → 패치 020으로 번들 모드에서 생략(T-7 결론).
- 67분 백그라운드 후 복귀 시 asset-manifests 타임아웃 253건 동시 발생 = 캐시 앱 동결 아티팩트(T-14). keep-alive가 해결해야 함.
- dev.8 첫 실행: `KeepAlive started` → `bundled` → `healthy`. 설치 재시도 시 `reusing downloaded` 동작 확인.
- 번들 재빌드: 패치 2개 적용.

### 실기기 9차 (Tab S7+, dev.9) — 첫 태블릿 로그
- 번들 모드·keep-alive·알림 권한 정상. 부트스트랩→홈 14초. 채팅 열기 재시도 없음, `/api/db/flush` 0건 → **패치 020 효과 확인**.
- 20:06:57 MainActivity 0.3초 간격 2회 재생성(프로세스 유지) → 페이지 재로드(T-15). `RetainedSession`으로 WebView를 Activity 재생성에서 살리고 `configChanges` 확대.

### 실기기 10차 (Tab S7+, dev.9, 실제 채팅 1턴 전체) — 시간 분해
| 구간 | 로그 | 소요 |
|---|---|---|
| 메인 모델(Gemini 3.1 Pro, 서버 job) | `POST model-jobs` 20:15:22 → `DELETE` 20:16:07 / 20:16:14 → 20:17:19 | **45초 / 65초** |
| 보조 모델(3.8 Flash) | `[ModelJob] job creation rejected (400), falling back to direct request path` → `POST /proxy2` 20:18:20 → 첫 NAI 호출 20:19:12 | **≈52초** (서버 job 거부 → 브라우저 직접 경로) |
| 삽화 12장(NAI) | `/proxy2` → `inlay_meta` 읽기 → `inlay`·`inlay_info`·`inlay_meta` 쓰기, 장당 ≈5.5초 **직렬** | **68초** (20:19:12 → 20:20:20) |
| 채팅 열기 3회 | 각 1회 요청, 재시도 없음, `/api/db/flush` 0건 | 즉시 |
| 부트스트랩→홈 | 19:53:33 → 19:53:47 | 14초 |
- 1턴 합계 ≈ 165~185초 = 사용자가 말한 "90~180초"의 정체. 앱이 건드릴 수 있는 건 삽화 직렬 68초(병렬화 패치 후보)와 부트스트랩 다운로드 부분뿐; 모델 시간(45~65 + 52초)은 Gemini 응답 시간.
- 보조 모델이 서버 job에서 400으로 거부돼 **브라우저 직접 경로**로 간다 → 이 구간은 앱이 백그라운드로 가면 끊긴다(keep-alive가 중요한 이유). 왜 400인지는 PocketRisu 쪽 확인 필요(Vertex 서비스계정 모델?).
- 블롭 다운로드 실패 1건(T-16) → `DownloadBridge` + 패치 030.
- 기타: Lua 스크립트 오류(`secondLastChat` nil), Lightboard 플러그인 출력 처리 실패, 플러그인 저장소 읽기 ≈8/분(WygLore, 폭주는 아님), `drafts/` 초고 자동저장 분당 ~20회.

### 삽화 병렬화 조사 — 패치 불필요
- 12장은 PocketRisu 코어가 아니라 **Lightboard 모듈(lb-xnai)** 의 Lua가 돌린다: `xnai.gen.lua` → `lb--be/lorebooks/image.lua generateImageFromPrompts` → PocketRisu Lua API `generateImage()`(`scriptings.ts:409`, 뮤텍스 없음) → `generateAIImage` → `/proxy2`(NAI) → `writeInlayImage`.
- Lightboard `lb--be/triggers/pipeline.lua runGenerationBatch`가 **이미 동시 실행을 지원**: 전역 변수 `toggle_lightboard.concurrent`(1~5, 기본 1)만큼 워커를 띄움. 사용자 설정이 1이라 직렬이었음. → 앱 패치(040) 대신 **모듈 설정에서 2~3으로** 올리면 됨. NAI 429가 나면 1~2로.
- 저장 구조 재확인(사용자 질문): 채팅 생성/편집은 `POST /api/chat-content …`(서버가 `queueStorageOperation` 안에서 즉시 저장), 그 외 변경은 `POST /api/patch`(메모리 반영 → 5초 뒤 디스크 + 백업 회전), 임포트·이미지는 `POST /api/write`(즉시). 패치 020이 뺀 것은 "화면 전환 때 5초 타이머를 지금 당장 돌려라"뿐.

### 실기기 11차 (Tab S7+, dev.9) — 삽화 오류 뒤 새로고침
- 20:58:28 `[Lightboard] sideEffect 출력 처리 실패 … 응답이 비어있습니다. 검열?`(모듈 오류, 앱 무관) → 20:59:18 `KeepAlive started` → `state restored` → 재부트스트랩. `App start` 없음 = T-15 재발(dev.9에는 수정 미포함). 원인 필드를 잡기 위해 `onConfigurationChanged` diff 로깅 + "activity recreated" 로그 추가.

### 실기기 12차 (Tab S7+, dev.12, 21:12 → 익일 04:41, 279KB)
- **T-15 원인 확정**: `configuration changed in place: keyboard,keyboardHidden,navigation` 9회 = 키보드 커버 탈착. 모두 제자리 처리, 재생성 0회, `App start` 0회(설치 시 제외). 해결.
- `/api/db/flush` 0건, 채팅 열기 재시도 0건 유지.
- **삽화는 여전히 직렬**(장당 4~11초, 12장 64~93초): Lightboard `concurrent`는 모듈(manifest) 간 동시성이고, xnai는 `xnai.onOutput.lua`에서 슬롯을 `for … pcall(gen.generate)`로 **순차 호출**한다. 따라서 설정값으로는 안 풀리고 xnai 모듈 Lua 수정(모듈 제작자) 또는 PocketRisu `generateImage` 지연-인레이 패치가 필요. 후자는 파서의 미존재 인레이 처리 확인이 선행돼야 해 보류.
- 메인 모델 job 400 → CORS → proxy 실패 → 재시도 체인으로 턴당 1~3분 허비(T-18). 앱 밖.
- 클립보드 복사 거부(T-17) → `ClipboardBridge`.

### T-18 확정 — 요청 로그 `{"error":"No auth header"}`
- 메인 모델 job 400의 정체는 Vertex가 아니라 **빈 `risu-auth`**. `authFetch`가 인증 오류 후 `cachedJwt`를 비우면, `createAuth()`를 직접 쓰는 job/proxy/Vertex 토큰 호출이 `''`를 받아 실패. 서버 정지(54~167초) 뒤 처리되며 JWT(5분)가 만료된 것이 방아쇠.
- 패치 040: 갱신 여유 30초→2분, 토큰 없으면 `/api/test_auth`(세션 쿠키)로 즉시 재발급. 번들 패치 4개.

### 실기기 13차 (Tab S7+, dev.14, 05:15 → 09:35)
- 패치 040 작동: 400 1회 → `JWT re-issued` 즉시 → proxy 성공, `[ModelPreset] request failed` 0건.
- 남은 것: 서버 정지 162초(05:44:42 job POST → 05:47:24 응답). 서버 소스상 5분 간격 백업(`BACKUP_INTERVAL_MS`) 복사와 시각·길이가 일치 → T-18에 사용자 조치(env로 간격 확대) 기록. 여유 2분→4분(dev.15).
- 삽화 12장: **48초 / 41초**(이전 64~93초; NAI 응답 자체가 빨라진 시간대). 여전히 직렬.
- 서버 연결 실패로 캐시 버전 번들 시작 → healthy (T-9 경로 정상). 키보드 구성 변경 6회 제자리 처리. `renderer gone` 0, flush 0.
- Lightboard "응답이 비어있습니다. 검열?" 1회(Gemini 빈 응답, 앱 무관). 복사(T-17)는 아직 사용 흔적 없음.

### upstream v1.15.0 + 번들 패치 050·060 (2026-10-20)
- 서버를 v1.15.0으로 올린 뒤 로그: 409 `modelJobBusy`·토큰 5xx HTML 0건(v1.12.0 #87 + DSM 프록시 read timeout 600초). `[Storage] No response headers within 120000ms` 10/16 220건·10/18 397건은 각각 **한 초에 216건·387건** 몰린 버스트 — T-14(캐시 앱 동결 복귀 아티팩트) 패턴이지 서버 정지가 아님. 10/19 0건은 keep-alive 효과. (처음엔 v1.15.0 #102 에셋 스윕과 연결했으나 버스트 분포로 철회.)
- 앱은 `mode=server-ui (version mismatch: server 1.15.0, bundle 1.14.0)` 폴백 → `upstream.lock` v1.15.0, `VERIFIED_SERVER_VERSIONS`에 1.15.0 추가.
- **패치 050** `ChatBody.svelte`·`parser.svelte.ts`: 삽화 생성 직후 이미지가 빈 채로 남고 채팅을 나갔다 와야 보이던 문제. `await tick()` 뒤 플레이스홀더 조회가 0개면 `requestAnimationFrame`에서 재시도(`{:then}` 교체와 effect의 `.then()`이 별개 마이크로태스크). 같은 함수의 IntersectionObserver가 저장소 8곳 중 유일하게 `disconnect()`가 없어 함께 정리. upstream 단위 테스트 8/8.
- **패치 060** `request.ts`: `ModelPresetAdapterError.retryable === false`(auth/404/invalid-request/차단)에 `noRetry` — 지금까지 로그에서만 읽혀 같은 요청이 2회 더 나갔음. 비스트리밍 빈 텍스트 + 비정상 `finishReason`(SAFETY/MAX_TOKENS/RECITATION/…)은 사유를 담은 실패로 반환 → Lightboard "응답이 비어있습니다. 검열?" 추측 대신 이유가 보임. upstream `pnpm check` 0 errors, request 경로 테스트 174/174.
- 두 패치 모두 v1.14.0·v1.15.0 태그에 `--3way` 없이 깨끗이 적용됨.
- 서버 쪽(`server.cjs` 토큰·hub-proxy 타임아웃)은 번들 범위 밖 — 로컬 PocketRisu 클론 브랜치 `fix/bounded-fetches-and-empty-responses`에 보관, 컨테이너를 직접 빌드할 때만 적용.
- 같은 날 upstream **v1.15.1** 핫픽스(#104, Vite 8.3.4 — Termux ARMv8.0 빌드). 소스 변경 없이 `package.json`·lockfile만 → lock을 v1.15.1로, 패치 6개 그대로 적용. 서버는 v1.15.0에 머물러도 동작 차이 없음(번들 모드만 서버 버전 == 번들 버전 조건이라, 서버를 1.15.1로 올려야 켜짐).

### dev.20 로그 (10/21) — 캐릭터 가져오기 무반응, upstream v1.15.2
- 번들 모드 정상: `mode=bundled v1.15.1 patchSync=true` → `Bundle healthy`. 409·토큰 HTML 0건.
- **T-20**: 가져오기에서 파일을 골라도 무반응. 로그에 선택·쓰기 흔적 없음 → `FileChooserParams.parseResult`가 `ClipData`를 무시해 `null`을 돌려주는 경로. `parseFileChooserResult()`로 교체 + 선택창 열림/결과 로그 추가. 실기기 재현 로그로 확정 필요.
- `SyntaxError: Invalid regular expression: /<img="(?!(?:(?:shiro|…` 162건(10/20 23:15~): 캐릭터 `f008a40d`를 열 때마다 그 카드의 정규식 스크립트가 컴파일 실패(`scripts.ts`가 플래그 없으면 `u`를 붙임 — `u` 모드에서 이스케이프 안 된 `{`·`-` 등이 에러). 스크립트는 건너뛰어지고 채팅은 동작하므로 가져오기 문제와 무관. 로그 줄이 384자에서 잘려 정확한 사유는 불명 — 카드의 정규식 `in`을 직접 확인해야 함.
- upstream **v1.15.2**(PR #107, Lua 엔진 옵션 1줄): 계약 파일 변경 0, 패치 6개 그대로 적용. lock → v1.15.2.
- **T-21**: 모듈 가져오기에서 `.risum`이 회색 비활성. `createIntent()`가 확장자 accept를 MIME으로 넘김 → `fileChooserIntent()`로 교체(진짜 MIME만, 아니면 `*/*`). T-20과 합쳐 `FileChooserParams` 기본 헬퍼 의존 0.

### 입력 장치 — 하드웨어 키보드(Rii i4+) 대응 (10/22)
- 앱에는 키보드·마우스 처리가 없었음. 확실한 한 가지만: **하드웨어 키보드가 붙어 있으면 화면 키보드를 띄우지 않음**(설정 → 입력 장치, 기본 켜짐). `applySystemInsets`의 insets 리스너에서 IME inset이 생기고 `Configuration.keyboard == QWERTY && hardKeyboardHidden == NO`이면 `WindowInsetsControllerCompat.hide(ime())` + 패딩에서 IME 제외. 로그 `ime hidden: hardware keyboard attached`(상태 전환 시 1회).
- Enter 전송·Shift+Enter 줄바꿈은 upstream `sendWithEnter`(기본 켜짐)가 담당, 터치패드 마우스는 WebView 기본 처리 — 앱 수정 없음.
- 전체 검토(R1~R10): OkHttp 타임아웃 설정됨(15/60s, probe 5/8/10s), GlobalScope·runBlocking 없음, 공유 상태는 `@Volatile`/`ConcurrentHashMap`/`AtomicInteger`, 로그는 `Redactor` 경유, 포그라운드 서비스 `specialUse` 명시. **숨은 문제 없음.** 최적화 후보(보류): WygLore `wl.web.v1` 초당 12회 읽기(T-13)를 InterceptLayer에서 단기 캐시 — 플러그인 쓰기와의 정합이 먼저라 설계 필요.

### upstream v1.16.0 (10/22) — 패치 010·040 리베이스
- 큰 릴리스(계정 가져오기, 세션 요청 30초 타임아웃, 413, 정규식 로어북 수정, 원본 v2026.10.211 동기화). 계약 체크리스트 C1~C14 대조 결과 앱이 쓰는 경로·헤더·주입 전역 변경 없음. `risuSave.ts`에 블록 타입 `KV = 12` 예약 추가 — "PocketRisu가 쓰지 않음"이라 디코더 폴백 그대로.
- **010**: `nodeStorage.ts` 상단에 `RISU_ACCOUNT_REQUEST_TIMEOUT_MS`·`AUTH_REQUEST_TIMEOUT_MS` 상수가 추가돼 컨텍스트만 어긋남 → 재생성.
- **040**: `_doRefreshToken`이 `fetch` → `authRequest`(30초 타임아웃 래퍼)로 바뀜. 같은 의도로 재작성: 토큰 없으면 refresh를 빈 헤더로 보내지 않고, 세션 쿠키로 `/api/test_auth` 재발급도 `authRequest` 경유(타임아웃 적용). `createAuth` 여유 4분은 그대로.
- 리베이스는 LF 클론(`git -c core.autocrlf=false clone` + `git config core.autocrlf false`)에서 파이썬으로 치환 → `git diff`. `reset --hard`만 해도 CRLF로 되돌아가므로 로컬 config 설정이 필수(T-19 보강).
- 서버 쪽 `RISU_UPDATE: required` — 나스 업데이트 필수.
- `scripts/build-frontend.sh`: 이전 실행이 남긴 패치 적용 상태(dirty tree) 때문에 lock이 **다른 태그로** 바뀌는 첫 실행에서 `checkout`이 거부됨(`Your local changes … would be overwritten`). 체크아웃 전에 `reset --hard`를 한 번 더. CI는 매번 새 클론이라 로컬에서만 나던 문제.

### 업데이트 피로 해소 (11/02) — 자동화 수리 + 게이트 완화 + v1.17.0
- 5주에 릴리스 7번(v1.13→v1.17). 매번 lock→PR→머지→설치는 지속 불가. 불편의 원인은 `UiMode.kt`의 완전 일치 게이트 한 줄.
- **자동화**: `upstream-sync`가 매일 실패하던 원인은 저장소 설정("Actions가 PR 생성 허용" 꺼짐). 그런데 설정을 켜도 `GITHUB_TOKEN`이 만든 PR·푸시는 CI를 트리거하지 못해(예외: `workflow_dispatch`) 자동 머지→nightly가 이어지지 않는다. → PR 대신 **lock·`VERIFIED_SERVER_VERSIONS`를 main에 직접 커밋 + `gh workflow run ci.yml`**. `ci.yml`의 nightly 잡 조건에 `workflow_dispatch` 추가. PAT·저장소 설정 변경 없이 동작.
- **게이트 완화**: `UiMode.decide(…, allowHotfixMismatch)` — `sameMinor`로 major.minor만 비교. 설정 "서버가 핫픽스 버전만 앞서도 내장 UI 유지"(기본 켜짐). 단위 테스트 3케이스 추가. 근거: 핫픽스 3회(1.15.1/1.15.2/1.16.1) 모두 계약 변경 0.
- **v1.17.0**: 패치 6개 그대로 적용. `/proxy2` 응답 캐시 금지는 앱의 `/api/asset` 캐시와 무관. upstream이 `SafeMutationObserver` 콜백 버그를 고침 — `image_hover_preview` 플러그인의 "콜백 인자를 트리거로만" 우회는 그대로 둬도 무해.
- 운영은 이제: 핫픽스 → 나스 `pull`만. 마이너 → 다음날 nightly 자동 → 태블릿 알림 탭 1회. 패치 리베이스가 필요할 때만 이슈가 열림.

### 보안 검토 (11/02) — CI 신뢰 경계, 로그 마스킹, 외부 스킴
- **CI**: `build-frontend.sh`(제3자 코드)가 서명 키·쓰기 토큰과 같은 잡에서 돌던 것을 전부 분리 — `ci.yml`/`release.yml`/`upstream-sync.yml` 모두 권한·시크릿 없는 잡에서만 빌드하고 결과를 artifact로 넘김. 워크플로 기본 `permissions: {}`. 판정 스크립트는 체크리스트 P9.
- **BUNDLE.json → BuildConfig 주입**: 분리 후에도 artifact의 `upstreamVersion`이 Java 소스로 컴파일되는 유일한 통로였음. `"`로 따옴표를 만들 수 있어 Gradle에서 X.Y.Z만 허용(아니면 빌드 실패).
- **upstream-sync 태그 주입**: 태그명이 `run:`에 `${{ }}`로 들어가던 것을 정규식 검증 + env로.
- **Redactor**: 공유되는 진단 로그에서 `sk-…`, `AIza…`, `x-goog-api-key`, 서비스 계정 PEM(잘린 것 포함), bare Bearer, `refresh_token`/`client_secret` 등 접두사 이름을 마스킹. 테스트 3개 추가.
- **외부 스킴**: WebView 내비게이션이 `intent:`/`market:`/`tel:` 등으로 다른 앱을 띄우지 못하게 http/https/mailto만 허용.
- 확인하고 문제없던 것: 매니페스트, 브리지 출처 제한, 플러그인 iframe 샌드박스(`allow-same-origin` 없음), 업데이트 SHA-256+서명자 검증, 번들 경로 화이트리스트, 키스토어 커밋 이력 없음.
- 보류: Actions SHA 고정, DownloadBridge MIME 제한.

### 하드웨어 키보드 전송 키 (11/08) — 패치 070
- 사용자 요청: 앱에서 Enter는 줄바꿈이고 Ctrl+Enter로 전송 **또는 진행 중인 생성 취소**. upstream은 이미 모바일 기본 전송 키가 Ctrl+Enter(`sendKeyMobile ??= 'ctrl-enter'`, 설정 → 접근성 → 메시지 보내기 키 (모바일)에서 변경 가능). 생성 중 전송 키는 "아직 생성 중" 토스트만 띄웠음 — 화면의 그 자리 버튼은 Stop인데 키보드만 멈출 방법이 없었다.
- `patches/070-send-key-stops-generation.patch` (`DefaultChatScreen.svelte`만): 전송 키 → `sendKeyPressed(e)` — 현재 채팅이 생성 중이면 `abortChat()`(Stop 버튼과 같은 호출), 아니면 `send()`. 키 자동 반복(`e.repeat`)은 무시 — 누르고 있으면 전송 직후 반복 입력이 방금 시작한 생성을 멈추므로. 번역 입력창도 같은 경로. **전체화면 작성기**(Maximize)에는 전송 키 핸들러 자체가 없었음 → 같은 키로 `sendFullscreen`.
- 앱(Kotlin)이 아니라 번들 UI 패치로 한 이유: 키 이벤트는 WebView 안의 textarea가 받고, 생성 상태(`generationStates`)도 페이지 안에 있다. 네이티브에서 가로채 JS를 주입하면 upstream 내부 식별자에 의존해 더 깨지기 쉽다. 단점: 서버 UI 폴백 모드에서는 적용되지 않음(다른 패치와 동일).
- 검토(P5 다수결): 전송 키를 처리하는 곳 4곳 — 인라인·번역 입력창(수정), 전체화면 작성기(핸들러 없음 → 수정), 핫키 `send`(Ctrl+Alt+Enter, `.button-icon-send` 클릭 — 생성 중엔 그 버튼이 없어 무동작, 보류). 부수 발견: 입력창에서 Ctrl+M은 `reroll()`과 전역 핫키 `modelSelect`가 **둘 다** 실행됨(textarea가 `stopPropagation`을 안 함) — upstream 버그, 미수정.

### 실기기 (11/08, dev.38 · SM-S948N · WebView 156) — 패치 070 1차: 생성 중 Ctrl+Enter 무반응
- 로그: `mode=bundled v1.17.0 patchSync=true`, `Bundle healthy`, `ime hidden: hardware keyboard attached` — 패치가 실린 UI가 맞다. nightly APK를 받아 확인: `BUNDLE.json patches=7`, 압축 청크에 `F(Ve)?e.repeat||We():t()`(= sendKeyPressed)와 keydown 3곳이 들어 있다.
- 증상(사용자): 평소 Ctrl+Enter 전송은 됨. 생성 중엔 Stop 버튼이 보이고 입력창 포커스도 남아 있는데 Ctrl+Enter에 아무 반응 없음(줄바꿈·토스트 없음).
- 압축 청크 대조: 키 경로와 Stop 버튼이 같은 상태(`Ve = derived(() => generationStates.has(key))`)와 같은 함수(`We` = stopGeneration)를 쓴다. 두 경로가 공유하지 않는 입력은 `e.repeat` 하나.
- Chromium 소스(`content/.../ImeAdapterImpl.java` `getModifiers`, `components/input/web_input_event_builders_android.cc`): Android는 키 이벤트에 Shift/Alt/Ctrl/CapsLock/NumLock 메타 상태만 넘기고 **자동 반복 플래그를 아예 넣지 않는다** → Android WebView에서 `e.repeat`는 항상 false. 따라서 "repeat 오보" 가설은 기각. 역으로 옛 코드는 Android에서 키를 꾹 누르면 반복 입력이 전부 새 눌림으로 읽혀 방금 보낸 생성을 멈추는 문제가 있었다.
- 남은 후보: 생성 중엔 keydown이 핸들러에 안 닿거나(IME가 Ctrl 없는 Enter로 바꿔 보냄·performEditorAction·keyCode 229), `isComposing=true`로 걸러짐. 코드만으로는 더 좁힐 수 없어 계측을 넣는다.
- 패치 070 개정: `sendKeyPressed` → `sendKeyDown(e, doSend)`로 Enter 판정·isComposing·preventDefault까지 한 곳에 모음(인라인·번역·전체화면 3곳이 한 줄 호출). 자동 반복 가드는 `e.repeat` 대신 **키로 보낸 뒤 1초 시간창**. 생성 중 Enter 계열 keydown(key=enter·keyCode 13·229)마다 `console.warn('[SendKey] keydown while generating key=… ctrl=… composing=… keyCode=… sendKey=…')`(300ms 스로틀), 중단 호출 시 `[SendKey] stop`, 가드에 걸리면 `[SendKey] stop ignored`. 앱은 `[`로 시작하는 console warning을 `W/Shell console[warning]: …`로 진단 로그에 남긴다(MainActivity.onConsoleMessage).
- 교훈: `patches/README.md` 경고 그대로 — `git apply --3way`가 성공하면 결과가 인덱스에 올라가므로 패치 재생성은 `git diff HEAD -- <file>`로 해야 한다(첫 재생성이 옛 070 기준 diff가 되어 깨끗한 체크아웃에서 실패했음).

### 실기기 (11/08, dev.40 · Rii i4+ 블루투스 키보드) — 평상시 Ctrl+Enter 전송도 안 됨 → 키 경로 계측 2차
- PR #8(dev.40) 설치 뒤 사용자 보고: 생성 중이 아니라도 Rii i4+에서 Ctrl+Enter 전송이 안 된다. 로그(15:48~15:52): 키보드 연결 뒤 `drafts/` 쓰기는 이어지므로 글자 입력은 되고, 3분간 새 메시지 저장(`chat-content save idx=N`)이 없다가 15:52:22에야 전송됨(화면 버튼 추정). `[SendKey]` 줄 없음 — dev.40 계측은 생성 중에만 찍혔으므로 당연.
- 가설: Samsung 키보드(IME)가 물리 키보드의 Enter를 가로채 (a) `sendDownUpKeyEvents`로 재전송하며 **수식키를 버리거나**(metaState 0 → 페이지엔 Ctrl 없는 Enter → 줄바꿈), (b) `commitText("\n")`로 넣어 키 이벤트 없이 input만 발생, (c) Rii i4+의 Ctrl이 META_CTRL을 안 세움. 셋 다 페이지 쪽만으론 구분 불가.
- 계측 2차: ① 네이티브 `KeyLogWebView`(WebView 서브클래스) — `dispatchKeyEventPreIme`(IME 전 원시 이벤트)·`dispatchKeyEvent`(IME 통과 후)에서 Enter 계열과 Ctrl 눌린 키의 down만 `I/Key preIme|postIme KEYCODE_… ctrl= shift= alt= repeat= metaState= source= device=`로 기록. ② 패치 070 — `[SendKey] keydown generating=… key= code= keyCode= ctrl= … sendKey=`을 생성 중 아닐 때도 기록(Enter 계열은 항상, keyCode 229는 Ctrl 동반 또는 생성 중일 때만, 300ms 스로틀), 세 입력창에 `onbeforeinput`을 달아 `insertLineBreak`/`insertParagraph`/`\n` 삽입을 `[SendKey] beforeinput …`으로 기록.
- 판독표: preIme에 `ctrl=true`가 있고 postIme에 없으면 (a) IME가 수식키를 버림 → 네이티브 PreIme에서 Ctrl+Enter를 잡아 페이지에 합성 keydown을 넣는 수정으로 간다. preIme부터 `ctrl=false`면 (c) 키보드 문제 → 전송 키를 Enter로 바꾸는 설정 안내. postIme엔 있는데 `[SendKey] keydown`이 없고 `beforeinput`만 있으면 (b).
- 별건: 15:00:36·15:52:33 `[ModelPreset] stream error / request failed` — 모델 요청 실패. 전송 키와 무관하며 서버·프리셋 쪽 확인 필요.

### upstream v1.18.0 반영 + 최적화 (11/26)
- PocketRisu v1.18.0(11/26 08:49 UTC, 데이터 유실 방지 11건·자동 저장 응답 기한). upstream-sync를 수동 실행 → 봇이 `upstream.lock`·`VERIFIED_SERVER_VERSIONS` 갱신(388e952) → nightly.
- 계약 대조(UPSTREAM-UPDATE §5 1.18.0 행): 앱이 쓰는 경로·헤더·주입 전역 변화 없음, 패치 010~070 그대로 적용.
- 주의: v1.18의 자동 저장 응답 기한은 120초(+업로드 여유). NAS 백업 복사 정지(T-18, 약 160초)와 겹치면 저장 요청이 기한을 넘겨 재시도된다(upstream이 충돌 안전하게 처리). `POCKETRISU_BACKUP_INTERVAL_MS`를 늘려 두면 겹칠 일이 거의 없다.
- 최적화: 패치 050 보강(T-22), 번들에 없는 `.map` 즉시 404(T-23), 인레이 요청 I 레벨·`/api` HTTP 오류 W 로그(T-22).

| 명령 | 결과 |
|---|---|
| `git apply --check patches/*.patch` (v1.18.0) | 7개 모두 적용 |
| `UPSTREAM_DIR=<scratch> PNPM=pnpm bash scripts/build-frontend.sh` | patches applied: 7, bundle 245 files 72,079KB, `upstreamVersion 1.18.0` |
| `.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` | BUILD SUCCESSFUL, `bundled UI upstream v1.18.0` |

### 런처 아이콘 교체 (12/03)
- 사용자 요청: "앱은 아이콘이 동일하니깐 헷갈리니 다각도로 검토해서 아이콘등을 넣어줘". 같은 기기의 앱 셋이 모두 '어두운 남색 바탕 + 흰 종이 모양 + 줄 두세 개'라 홈 화면에서 헷갈렸다.
- 새 그림: 주황 바탕(`ic_launcher_background` `#1F2430` → `#F97316`)에 흰 말풍선, 그 안에 도토리(risu = 다람쥐). 줄 무늬를 없애 다른 앱과 윤곽이 겹치지 않게 했다.
- 테마 아이콘(안드로이드 13+)용 한 색 그림 `ic_launcher_monochrome.xml` 추가, `mipmap-anydpi-v26/ic_launcher*.xml` 에 `<monochrome>` 연결 — 린트 `MonochromeLauncherIcon` 경고가 없어진다.
- 그림은 가운데 66dp 원 안에 들어온다. 64·40px 로 줄인 그림, 원·둥근 네모 자르기, 한 색·흑백 그림을 나란히 놓고 견줬다(실기기 아님).
- 겪은 것: 첫 빌드가 `drawable/ic_launcher_foreground not found` 로 실패. `build/intermediates/merged_res/debug/drawable_ic_launcher_foreground.xml.flat` 이 12바이트 자리표시 파일로 바뀌어 있었다(동기화 폴더). `--rerun-tasks` 로 자원 단계를 새로 돌려 해결.

| 명령 | 결과 |
|---|---|
| `.\gradlew.bat :app:lintDebug :app:assembleDebug` (1차) | 실패 — `processDebugResources`: `drawable/ic_launcher_foreground not found` (위의 자리표시 파일) |
| `.\gradlew.bat :app:mergeDebugResources :app:processDebugResources --rerun-tasks` | BUILD SUCCESSFUL |
| `.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` | BUILD SUCCESSFUL, 린트 0 errors, 24 warnings, `app-debug.apk` 생성 |

### 성능·화면 튐 1차 (12/23~24) — 설계 검토 반영
- 한 일: 패치 080·090, 응답 시간 기록. 설계는 `PERF-PHASE1.md`.
- 앱: `gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` → `BUILD SUCCESSFUL`, 테스트 28개 실패 0.
- 번들: `scripts/build-frontend.sh` → 패치 9개 적용. `svelte-check` → 오류 0, 경고 4.
- 스크롤: 헤드리스 Edge로 32가지(처음 14가지에서 늘림). 처음에는 새 답변과 재생성이 겹치면 6273px 밀렸고(패치가 못 막음), 목록 전체를 지켜보도록 고친 뒤 -1px. 손가락 스크롤은 600px 중 296px만 따라갔다가, 터치를 처음 닿은 요소에서 듣게 고친 뒤 600px 가까이 따라간다.
- 설계 검토(막음 0, 권장 6): 던지는 중 삽화가 들어가면 한 프레임에 4339px 튀는 것을 확인하고 고쳤다. 손가락을 감지하는 대신, `scrollTop`이 패치가 둔 값과 다르면 기준점을 함께 옮긴다. 첫 수정은 손가락 스크롤 시험이 588 → -7px로 나빠져 버렸다.
- 짧은 답변 + 삽화: 설계 세션이 전한 사용자 질문으로 찾았다. 맨 아래에서 읽던 글이 2470px 밀리던 것을 0으로 고쳤다.
- 독립 코드 검토(막음 2, 권장 4): 내용이 짧아지는 교체에서 화면 오류 이벤트가 나는 것, 스와이프 뒤 빈 자리가 남는 것 등을 고치기 전 판에서 재현하고 고쳤다. 글이 늘어나는 시험만 있어서 놓친 문제였다.
- 재검토(막음 0, 권장 4): 고침이 만든 문제까지 고쳤다. PC는 글을 너무 빨리 그려서 느린 기기의 문제가 안 나온다. 시험 사본에서 그리기를 200ms 늦추자 재현됐다.
- 응답 시간: 대기와 연결을 나누고, 페이지 멈춤과 캐시 적중을 더했다. 스크립트를 헤드리스 Edge에서 가짜 포트로 돌려 연결 대기, 캐시, 끊김, 페이지 멈춤이 각각 구분되는 것을 확인했다.
- 측정 실수: DOM 변경과 그리기 사이에 재면 화면에 나오지 않은 상태가 "튐"으로 잡힌다. 화면 밖으로 나간 문단을 재도 숫자가 틀어진다. 보이는 문단을 프레임마다 다시 골라 재야 한다.
- 시험 도구에서 배운 것: 숨은 브라우저 창은 프레임이 0회라 채팅이 "로딩 중"에 머문다. 스크롤 시험은 헤드리스 Edge로 한다. `Input.synthesizeScrollGesture`는 먹지 않아 `dispatchTouchEvent`를 썼다.
- 저장: 캐릭터를 네 번 바꾸는 동안 원본은 채팅 저장과 `lastInteraction` 패치가 매번 나갔고, 패치는 38바이트 빈 요청만 나갔다.
- 역할: 이 작업부터 설계는 "PocketRisu 모델 응답 지연 문제" 세션, 구현·검사는 "poketrisu" 세션이 맡는다(사용자 지시).

### 삽화 생성 뒤 맨 위로 이동 (12/24, T-27)
- 사용자 보고: dev.47에서 삽화 모듈이 그림을 다 만들면 맨 위로 이동. 로그로 시각(11:58)을, 소스로 원인을 찾았다. 로그에는 스크롤 기록이 없어 원인은 코드와 재현으로 확인했다.
- 한 일: 패치 080에 전체 다시 그리기 처리 추가. 독립 검토(막음 0, 권장 4, 참고 2)와 재검토(막음 0, 권장 2, 참고 1)의 권장 6건을 모두 재현한 뒤 고쳤다. 참고는 약점으로 적었다. 마지막 고침(D7~D9)은 시험만 하고 다시 검토받지 않았다.
- 스크롤 시험: 헤드리스 Edge, 새로 15가지를 더했다. 예외 하나: 그림이 아닌 칸이 6.5초 뒤에 커지는 시험(`s`)은 580 밀린다(붙잡기가 5초에 끝남, 고치지 않음). 여러 개를 동시에 돌릴 때 `j`·`n`·`r`이 시간 초과한 적이 있으나 따로 돌리면 통과했다. `svelte-check` 오류 0, 경고 4.
- 번들: `scripts/build-frontend.sh` → 패치 9개 적용.
- 로그에서 본 것: 서버가 한 번에 5~12초씩 답하지 않는 때가 여러 번 있다(`patch`, `token/refresh`, `write`, 그림 요청이 같은 순간에 함께 풀림). 앱이 아니라 서버 쪽 멈춤이며 이번에는 손대지 않았다.

### upstream v1.20.0 (12/27) — 패치 060·090 리베이스
- 12/27 11:27 UTC에 나와 그날의 upstream-sync(10:20 UTC)에는 걸리지 않았다. 패치 두 개가 맞지 않아 다음 자동 실행도 실패할 상태였다.
- **060**: 원본이 `finishReason`을 결과에 넣기 시작해 주변 줄만 어긋났다. 바꾸는 줄은 같지만 원본과의 차이가 생겼다. 원본은 이제 토큰 한도로 잘리면 "응답 잘림"을 표시하는데, 본문이 비면 패치는 전처럼 이유를 적은 실패로 돌린다(추론 내용은 버려지고 재시도한다). Lightboard가 빈 응답의 이유를 받아야 해서 그대로 둔다.
- **090**: 원본이 열 때 `lastInteraction`을 바꾸지 않게 됐다. 대신 저장하는 `nodeOnlyLastOpenedAt`만 막는다. 뒤 지침을 옮긴 경우는 원본처럼 저장한다.
- 서버만 1.20.0이고 앱이 1.19.0이면 서버 UI로 뜬다. 그동안 패치(T-27 포함)는 작동하지 않는다.
- 독립 검토: 막음 0, 권장 2, 참고 4. 문서 지적은 고쳤고, 060의 차이는 위에 적고 그대로 둔다.
- 새 설정 "페이지를 나갈 때 확인"(기본 꺼짐)을 켜면 앱에서 뒤로가기로 끝내기가 번거로워진다. 앱에서는 켜지 않는 편이 낫다. 고치지 않았다.

| 명령 | 결과 |
|---|---|
| `scripts/build-frontend.sh` | patches applied: 9, 247 files 72,555KB, `upstreamVersion 1.20.0` |
| `svelte-check` (패치 적용본) | 0 ERRORS 4 WARNINGS |
| upstream vitest (request·storage·ChatScreens·parser) | 701 통과, 4 실패. 실패는 첫 응답 30초 제한을 가정한 시험이고, 패치 010(120초)을 되돌리면 5개 모두 통과 |
| 헤드리스 Edge 스크롤 시험 (서버도 v1.20.0) | T-27 재현 시험 모두 이동 0. 예외는 전부터 있던 `s`(580)와 손가락으로 넘기는 중의 추가 이동 |
| 캐릭터를 열기만 할 때 나가는 저장 | 두 번째부터 빈 패치 38바이트 |
| `.\gradlew.bat :app:testDebugUnitTest` | BUILD SUCCESSFUL, 28개 통과 |

### upstream v1.20.1 (12/28) — 패치 변경 없음
- 12/27 19:24 UTC에 나왔다. 패치 9개가 그대로 맞는다. 자동 배포는 빌드만 확인하므로, CBS 엔진이 바뀐 이번 판은 화면 시험을 먼저 했다.
- 서버만 1.20.1이면 앱은 1.20.0 번들을 계속 쓴다(핫픽스 차이 허용). 이때 앱은 구버전 CBS 파서, 브라우저는 RapidCBS라서 같은 카드의 출력이 다를 수 있다. 또 앱에서 카드를 가져오면 온보딩의 `fullCustomHTML`·`floatingButtonHTML`이 버려지고, 앱을 올려도 돌아오지 않아 다시 가져와야 한다.
- 독립 검토: 막음 0, 권장 3, 참고 3. 권장은 문서와 주석으로 고쳤다. 참고 하나는 남긴다: 인사말만 있는 채팅에서 인사말 중간을 읽다가 메뉴로 온보딩을 끝내면 배너 높이만큼 밀릴 수 있다(코드로 본 추정).
- RapidCBS는 `#when`에서 고른 분기만 실행한다. 출력이 달라지면 고급 설정 → 프롬프트·생성 → "구버전 CBS 파서 사용"을 켠다.
- 스크롤 시험 첫 실행에서 짧은 답변 두 가지(`y`, `3`의 첫 항목)가 34 밀렸다. 단독, 겹쳐 실행, 새 브라우저 프로필로 다시 돌린 세 번은 모두 0이었다. 원인은 찾지 못했다.

| 명령 | 결과 |
|---|---|
| `scripts/build-frontend.sh` | patches applied: 9, 248 files 73,063KB, `upstreamVersion 1.20.1` |
| `svelte-check` (패치 적용본) | 0 errors 4 warnings |
| upstream vitest (request·storage·ChatScreens·parser·onboarding·Others) | 756 통과, 6 실패. 4개는 패치 010(120초) 때문이고 30초로 되돌리면 통과. 2개(`jobRecovery`, `risuSavePatcher`)는 빌드와 겹쳐 느려진 탓으로, 따로 세 번 돌려 모두 통과 |
| 헤드리스 Edge 스크롤 시험 (서버도 v1.20.1) | 위의 34와 전부터 있던 예외(`s` 580, 손가락으로 넘기는 중의 추가 이동) 말고는 이동 0(±1). 겹쳐 돌릴 때 시간 초과한 `c`·`G`·`O`는 단독으로 통과 |
| RapidCBS·온보딩 (헤드리스 Edge) | wasm 200으로 불러옴. 시험 문구에서 새 엔진과 구버전 출력 같음. 온보딩 배너가 있을 때 삽화 삽입 이동 0, 완료하면 변수 저장·배너 사라짐 |
| `.\gradlew.bat :app:testDebugUnitTest` | BUILD SUCCESSFUL, 28개 통과 |

### 미검증 / 다음
- v1.20.1 실기기: 로그에 `mode=bundled v1.20.1`이 나오는지. 실제 카드·모듈(Lightboard)의 출력이 RapidCBS에서도 같은지.
- 1차 실기기: 중간을 읽는 중 답변·삽화가 와도 자리가 유지되는지(분할 화면 포함), 캐릭터만 바꿀 때 `POST chat-content save`가 없는지, `I/Timing` 줄이 실제 WebView에서 나오는지.
- 1차 실기기에서 함께 볼 것: 붙잡는 5초 안에 키보드를 열거나 메시지 이동 버튼을 눌렀을 때의 움직임.
- 1차 남은 의문: 실제 Lightboard 리롤, 삽화 생성 뒤 자리가 유지되는지(T-27), 11/26의 약 95초 멈춤 3회 원인, NAS·태블릿 실측.
- 새 아이콘: 실기기 홈 화면·앱 서랍에서 모양(원·둥근 네모)과 테마 아이콘(배경화면 색 따르기)이 제대로 보이는지. 빌드로만 확인했다.
- v1.18.0 nightly: `mode=bundled v1.18.0`. 삽화 생성 직후 `I/Intercept asset inlay/ …` 줄이 따라 나오고 이미지가 바로 보이는지(T-22). 오류 시 `Sourcemap fetch timed out`이 더는 없는지(T-23).
- 계측 2차(다음 nightly): Rii i4+로 입력창에서 Enter, Ctrl+Enter를 각각 누른 뒤 로그 저장 → `I/Key preIme/postIme` 줄과 `[SendKey] keydown/beforeinput` 줄로 위 판독표 적용.
- 패치 070(개정): 다음 nightly에서 생성 중 Ctrl+Enter → 멈추는지. 안 멈추면 진단 로그의 `console[warning]: [SendKey] keydown while generating …` 줄(ctrl·composing·keyCode 값)과 `[SendKey] stop` 유무로 분기 — 줄 자체가 없으면 keydown이 입력창에 안 닿는 것. 같은 때 화면 Stop 버튼도 눌러 멈추는지 함께 확인. 기존 항목: 태블릿에서 Ctrl+Enter로 보낸 뒤 생성 중 Ctrl+Enter 한 번 더 → Stop 버튼을 누른 것처럼 멈추는지. 전체화면 작성기에서 Ctrl+Enter 전송. 한글 조합 중이면 첫 Enter가 조합 확정에 쓰이는 건 IME 동작(PC와 동일).
- CI 분리: 다음 main push의 nightly가 `bundle` artifact로 서명 APK를 만드는지(첫 실행).
- 게이트 완화: 서버 1.17.x 핫픽스가 나왔을 때 `mode=bundled v1.17.0` 유지되는지(로그에 `version mismatch` 없음).
- 자동화: 다음 upstream 릴리스 다음날 12:17 KST 이후 main에 `upstream: PocketRisu v…` 커밋과 nightly 갱신이 있는지.
- v1.16.0 번들: `mode=bundled v1.16.0`, 패치 040 로그 `[Storage] JWT re-issued from the session cookie`가 필요할 때만 뜨는지.
- 하드웨어 키보드: Rii i4+ 연결 상태에서 입력창 터치 → 화면 키보드가 안 뜨고 로그에 `ime hidden` 1회. 키보드를 끈 뒤에는 정상적으로 떠야 함(`configuration changed in place: keyboard,keyboardHidden` 뒤).
- T-20: 다음 nightly로 가져오기 재현 → `file chooser result code=-1 uris=N` 뒤에 쓰기 요청이 이어지는지.
- 패치 050: 실기기에서 삽화 생성 직후 스크롤·채팅 이동 없이 이미지가 뜨는지. 로그엔 안 남으니 육안 확인.
- 패치 060: Lightboard 빈 응답 재발 시 `Model returned no text (finishReason: …)` 문구가 뜨는지 → SAFETY면 프롬프트, MAX_TOKENS면 maxOutputTokens/thinking 조정.
- 서버 env `POCKETRISU_BACKUP_INTERVAL_MS` 확대 후 정지 재발 여부.
- dev.15: 4분 여유로 정지 중 400 소멸 여부, `[Storage] JWT re-issued from the session cookie` 출현 여부.
- T-17: 복사 동작 확인. T-18: PocketRisu 요청 로그에서 400 본문 확인 → 제보.
- Lightboard `concurrent` 2~3 설정 후 12장 소요 비교(68초 기준).
- 삽화 병렬화 패치(040) — Lightboard 설정으로 대체, 보류: NAI 동시 2~3장, 429 시 직렬 복귀.
- T-15: 태블릿에서 키보드 커버 탈착·회전·분할 화면 뒤 `WebView re-attached` 로그와 함께 페이지가 유지되는지.
- dev.9 로그: `POST /api/db/flush` 부재 + 첫 채팅 열기 재시도 없음 확인.
- T-12: keep-alive 켠 상태에서 앱 전환 후 복귀 시 `renderer gone` 재발 여부.
- T-11 실기기 확인(세로/가로/키보드/분할 화면).
- 사용자 조치 권고: WygLore 옛 데이터 정리, Wi-Fi에서 내부 주소/Tailscale로 접속 비교.
- dev.5 로그에서 `POST write key=database/database.bin len=…` 또는 `[Save] Patch hash mismatch` 확인 → 전체 쓰기 가설 확정.
- T-7 서버 로그 확인(사용자: `docker logs --since 5m risuai-nodeonly`).
- 번들 모드 실기기: 로그에 `mode=bundled v1.14.0 patchSync=…` → `I/Bundle healthy` 가 나와야 함. 안 나오면 `E/Bundle fallback …` 사유 확인.
- 캐릭터 첫 진입 53초의 정체 — 새 nightly로 같은 동작 반복 후 로그 (키 이름 포함).
- 실기기에서 설정 → 업데이트 확인 → 설치까지의 흐름(특히 `USER_ACTION_NOT_REQUIRED`가 One UI에서 적용되는지) — nightly 2개가 쌓이면 테스트 가능.
- S7+ 설치·로그 — 사용자 확인 필요.
- 마일스톤 2: InterceptLayer tee + 계측 → `MEASUREMENTS.md` 0차 실측.
