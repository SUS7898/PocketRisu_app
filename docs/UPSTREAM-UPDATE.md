# PocketRisu 버전이 바뀔 때 — 앱 점검·갱신 절차

PocketRisu(서버)는 약 2주마다 릴리스된다. 앱은 서버의 **API 경로·응답 형식·주입 전역변수**에만 의존하므로, 새 버전이 나오면 아래를 순서대로 확인하고 결과를 이 문서 맨 아래 표에 누적한다.

## 0. 먼저 알아둘 것

| 사실 | 의미 |
|---|---|
| 서버가 프론트(`dist/`)를 같이 배포한다 | 1단계(서버 UI 모드)에서는 **UI 변경은 앱과 무관**. 앱이 깨지는 건 API 계약이 바뀔 때뿐 |
| NAS 업데이트는 사용자가 `docker compose pull` 로 직접 한다 | 앱 릴리스를 먼저 확인하고 NAS를 올리는 순서를 지키면 공백이 없다 |
| 앱은 매 실행 시 `/api/update-check`로 서버 버전을 읽는다 | 검증된 버전 목록(`VERIFIED_SERVER_VERSIONS`) 밖이면 진단 화면에 "검증되지 않은 서버 버전" 표시 |
| 2단계(번들 모드)는 서버 버전 == 번들 버전일 때만 켜진다 | 버전이 다르면 서버 UI로 자동 폴백. 데이터 포맷 불일치 경로는 없음 |

## 1. 릴리스가 나오면 (앱 코드 수정 전)

1. 릴리스 노트 읽기: https://github.com/PocketRisu/PocketRisu/releases — 특히 "⚠️ 업데이트 주의", `RISU_MIN_VERSION`, 저장 포맷·동기화·에셋·인증 관련 항목.
2. 계약 파일 diff 확인 (아래 명령). 변경이 **없으면** 3·4단계는 생략하고 검증 목록만 갱신.

```bash
# 예: v1.14.0 → v1.15.0
gh api "repos/PocketRisu/PocketRisu/compare/v1.14.0...v1.15.0" \
  --jq '.files[] | select(.filename | test("server/node/server[.]cjs|server/node/model-jobs[.]cjs|src/ts/storage/(nodeStorage|risuSave|database[.]svelte|chatDeltaSync|chatStorage)[.]ts|src/ts/platform[.]ts|src/ts/parser/parser[.]svelte[.]ts|src/ts/process/stableDiff[.]ts")) | "\(.filename) +\(.additions) -\(.deletions)"'
```

3. 아래 **계약 체크리스트**를 항목별로 소스에서 대조한다.

## 2. 계약 체크리스트 (앱이 의존하는 것 전부)

| # | 앱 기능 | 의존하는 서버/클라이언트 동작 | 확인 위치 (v1.14.0 기준) | 바뀌면 |
|---|---|---|---|---|
| C1 | 서버 버전 표시·버전 게이트 | `GET /api/update-check` → `currentVersion`, `deploymentType` (인증 불필요) | `server.cjs` `/api/update-check` | `ServerProbe` 수정 |
| C2 | 설정 화면 연결 확인 | `GET /api/test_auth` → `{status: unset\|incorrect\|success}` | `server.cjs` `/api/test_auth` | `ServerProbe` 수정 |
| C3 | 네이티브 요청의 세션 공유 | 세션 쿠키 이름 `risu-session`, `HttpOnly; SameSite=Strict`, 7일 | `server.cjs` `/api/session` | `Http` 쿠키 브리지·마스킹 규칙(`Redactor`) 수정 |
| C4 | 삽화 캐시 | `GET /api/asset/:hex` — `Cache-Control: immutable`, `ETag`, 키 = hex(`inlay/<id>` 등), `inlay_thumb/` 썸네일 | `server.cjs` `/api/asset` | `AssetCache` 키 규칙·무효화 정책 재검토 |
| C5 | db.bin 조건부 캐시 | `GET /api/read` + 헤더 `file-path`(hex), 응답 헤더 `x-db-etag`, `If-None-Match` 304 | `server.cjs` `/api/read`, `nodeStorage.ts` `_lastDbEtag` | `DbBlobCache` 수정 |
| C6 | 채팅 본문 캐시·폴백 | `GET /api/chat-content/:chaId/:idx` + 헤더 `x-chat-id`, 델타 헤더 `x-chat-base-count/fp`, 응답 `Vary` | `server.cjs` `sendChatContent` | 델타 헤더 있으면 **가로채지 않는** 규칙 유지 여부 확인 |
| C6a | 패치 010 (첫 바이트 타임아웃 120초) | `const FIRST_BYTE_TIMEOUT_MS = 30_000` 한 줄 | `src/ts/storage/nodeStorage.ts` 상단 | 상수가 옮겨지면 패치 재생성; upstream이 직접 늘리면 패치 삭제 |
| C6b | 패치 020 (앱 안에서 강제 flush 생략) | `flushImmediate()` 안의 `void flushServerDbKeepalive()` 호출, 전역 `__POCKETRISU_APP_BUNDLE__`(BundleServer가 index.html에 주입) | `src/ts/globalApi.svelte.ts` ~800 | 함수가 옮겨지면 패치 재생성; upstream이 flush를 비차단으로 바꾸면 패치 삭제 검토 |
| C6c | 패치 030 (앱 다운로드 브리지) | `downloadFile(name, dat)` 시그니처, 포트 이름 `PocketRisuAppDownload` | `src/ts/globalApi.svelte.ts` ~215 | 함수가 바뀌면 패치 재생성; DownloadBridge의 페이로드 형식과 맞출 것 |
| C6d | 패치 040 (JWT 재발급·조기 갱신) | `createAuth()`의 30초 여유, `_doRefreshToken()` 본문, `/api/test_auth`가 쿠키로 `{status:'success', token}`을 돌려주는 동작 | `src/ts/storage/nodeStorage.ts` ~231·~280, `server.cjs /api/test_auth` | upstream이 `createAuth` 직접 호출자를 `checkAuth` 경유로 바꾸거나 빈 헤더 반환을 고치면 패치 삭제 |
| C6e | 패치 050 (새 인레이 첫 렌더 재시도·observer 정리) | `ChatBody.svelte`의 `await tick()` 뒤 `resolveInlayPlaceholders(bodyRoot)` 호출, `parser.svelte.ts`의 `resolveInlayPlaceholders` 본문(IntersectionObserver 생성부) | `src/lib/ChatScreens/ChatBody.svelte` ~433, `src/ts/parser/parser.svelte.ts` ~972 | 호출부가 옮겨지면 패치 재생성; upstream이 플레이스홀더 재조회나 `disconnect()`를 넣으면 패치 삭제. 2026-11-26부터 재조회는 rAF 1회 대신 `{{inlay` 있는 메시지에 한해 MutationObserver 최대 5초 |
| C6f | 패치 060 (재시도 불가 어댑터 에러 `noRetry`, 빈 응답 `finishReason` 표시) | `requestModelPreset` catch의 `noRetry:` 식, 비스트리밍 `return { type: 'success', … response.text }` 직전, `ModelPresetAdapterError.retryable` | `src/ts/process/request/request.ts` ~1018·~1038 | upstream이 `retryable`을 재시도 루프에서 읽거나 빈 응답을 실패로 돌리면 패치 삭제. 스트리밍 경로는 패치에 없음 |
| C7 | 읽기 전용 디코더 | `RISUSAVE` 매직 11B, 버전 7(msgpack)·8(zlib)·9(gzip), msgpackr `useRecords:false`, `int64AsType:'number'` | `risuSave.ts` 상단 | 디코더 버전 분기 추가. **새 버전 바이트가 나오면 디코더는 자동 비활성(폴백)** |
| C8 | 채팅 쓰기 후 캐시 무효화 | 쓰기 경로 = `POST /api/chat-content/:chaId/:idx`, `POST /api/patch`, `POST /api/write` | `server.cjs` 해당 라우트 | 무효화 트리거 경로 목록 갱신 |
| C9 | 삽화 생성 직후 프리페치 | 삽화 업로드 경로와 키 형식 (`/api/write` + `file-path`=hex(`inlay/...`)) | `stableDiff.ts`, `globalApi.svelte.ts` 업로드부 | 트리거 B 경로 수정 |
| C10 | 생성 감지(포그라운드 알림) | `POST /api/model-jobs`, `GET /api/model-jobs/:id/stream`, `DELETE /api/model-jobs/:id` | `model-jobs.cjs` `registerRoutes` | `GenWatcher` 경로 수정 |
| C11 | 메시지 내 이미지 참조 | `{{inlay::id}}`, `{{inlayed::id}}`, `{{inlayeddata::id}}` | `parser.svelte.ts`, `src/ts/process/` | 내보내기·프리페치 정규식 갱신 |
| C12 | [2단계] 번들 모드 | 서버가 `index.html`에 주입하는 전역: `__NODE__`, `__PATCH_SYNC__` 뿐. 클라이언트 API 호출은 전부 상대경로 | `server.cjs` `app.get('/')`, `platform.ts` | 주입 전역이 늘면 번들 `index.html`에 동일 반영 |
| C13 | [2단계] 패치 적용 | `patches/*.patch`가 새 태그에 깨끗이 적용되는가 | CI `upstream-sync.yml` | 충돌 시 리베이스 |
| C14 | 인증 흐름 | 비밀번호 → `POST /api/login` → 서버 JWT(5분) + `/api/token/refresh`; `/api/session` 쿠키 | `server.cjs` 3731~3800 | 자동 로그인(옵션) 로직 수정 |

## 2a. 자동화된 부분 (`upstream-sync.yml`, 매일 12:17 KST)

1. PocketRisu 최신 릴리스 태그가 `upstream.lock`보다 새로우면 그 태그로 `scripts/build-frontend.sh`(패치 적용 + 번들 빌드)를 시도한다.
2. 성공 → `upstream.lock`과 `VERIFIED_SERVER_VERSIONS`를 올려 **`main`에 바로 커밋**하고(`upstream: PocketRisu vX.Y.Z`, 본문에 계약 파일 diff 요약), `ci.yml`을 `workflow_dispatch`로 실행해 nightly APK를 만든다. 2026-11-02부터 — 그 전에는 PR을 열었는데, `GITHUB_TOKEN`이 만든 PR·푸시는 다른 워크플로를 트리거하지 못해(GitHub 규칙; 예외는 `workflow_dispatch`뿐) 자동 머지와 nightly가 이어지지 않았고, 저장소 설정상 PR 생성 자체도 막혀 있었다.
3. 실패 → 이슈 `upstream vX.Y.Z: 번들 빌드/패치 실패 — 리베이스 필요`. 이때만 사람이 patches/를 리베이스한다.
4. 사람이 할 일: 태블릿에서 업데이트 알림 탭. §2 체크리스트는 **마이너 릴리스**(x.Y.0)에서 돌려본다. 핫픽스는 자동 커밋 본문의 계약 파일 diff를 보고, 변경이 있으면 돌려본다(1.20.1이 `server.cjs`·`parser.svelte.ts`를 바꾼 첫 핫픽스다). 앱은 핫픽스 차이에서 번들 모드를 유지한다(§2b).

번들 버전 ≠ 서버 버전이면 앱이 서버 UI로 자동 폴백하므로, nightly가 늦어도 앱은 멈추지 않는다 — 번들 모드만 꺼진다.

## 2c. CI 신뢰 경계 (2026-11-02 보안 검토)

`scripts/build-frontend.sh`는 **제3자 코드를 실행한다** — upstream의 `pnpm install`(허용된 빌드 스크립트)과 `vite build`(upstream의 vite 설정·플러그인). upstream 저장소나 그 빌드 의존성이 오염되면 그 코드가 CI 러너에서 돈다. 같은 잡 안의 백그라운드 프로세스는 이후 스텝까지 살아남고, `/proc/<pid>/environ`과 `$RUNNER_TEMP`, 체크아웃이 남긴 `.git/config` 토큰을 읽을 수 있다.

- `upstream-sync.yml`: **분리됨.** `build` 잡(읽기 전용 토큰, `persist-credentials: false`, 시크릿 없음)이 빌드만 하고, `publish` 잡(쓰기 권한)은 upstream 코드를 실행하지 않으며 태그를 API에서 다시 받아 `^v\d+\.\d+\.\d+$`로 검증한다. 태그명은 env로만 넘기고 `run:` 안에 `${{ }}`로 넣지 않는다(태그명에 `$(…)`가 들어갈 수 있다 — git 참조 규칙이 `$ ( ) ;`를 허용).
- `ci.yml` / `release.yml`: **분리됨.** `bundle` 잡(읽기 전용, 자격증명 미보존, 시크릿 없음)만 `build-frontend.sh`를 실행하고 `app/src/main/assets/bundle/`을 artifact로 넘긴다. `build`(테스트·디버그), `nightly`·`release`(서명) 잡은 artifact를 내려받기만 한다. 이전에는 번들 빌드와 서명이 같은 잡이라, 빌드 단계가 남긴 프로세스가 이후 스텝의 서명 키(`$RUNNER_TEMP/release.jks`)·비밀번호를 읽을 수 있었다 — 키가 새면 앱의 자체 업데이트 서명자 검증을 통과하는 APK를 만들 수 있다.
- artifact도 제3자 산출물이다: 앱에 **데이터(asset)로만** 들어가야 한다. 유일하게 코드로 흘러가던 값 — `BUNDLE.json`의 `upstreamVersion` → `BuildConfig` Java 소스 — 은 Gradle에서 `\d+\.\d+\.\d+`만 허용한다(그 외는 빌드 실패). `"`처럼 javac가 파싱 전에 따옴표로 바꾸는 이스케이프로 주입할 수 있었다.
- 검사 방법: 체크리스트 P9/P10 (`pocketrisu-review-checklist.md`).

## 2b. 버전 게이트 (`UiMode.decide`)

번들 모드는 서버 버전 == 번들 버전일 때 켜진다. 2026-11-02부터 설정 **"서버가 핫픽스 버전만 앞서도 내장 UI 유지"**(기본 켜짐)가 있으면 `major.minor`만 비교한다(`UiMode.sameMinor`): 서버 1.16.2 / 번들 1.16.0은 번들 모드, 1.17.0은 server-ui. 근거는 §5 — 핫픽스 1.15.1, 1.15.2, 1.16.1은 계약 파일을 바꾸지 않았고, 1.20.1은 바꿨지만 앱이 쓰는 경로·헤더는 그대로다. 잘못 판단해도 2회 연속 실패 시 그 번들 버전을 끄는 폴백이 그대로 작동한다.

## 3. 앱을 고쳐야 할 때

1. 해당 모듈 수정 + 단위 테스트(`:app:testDebugUnitTest`).
2. 실제 서버(새 버전)로 **진단 화면 로그 확인**: `I/Setup server reachable version=<새 버전>`, 캐시 히트/미스 줄이 정상인지, `E/` 줄이 없는지. 로그를 내보내 `docs/MEASUREMENTS.md`에 요약 첨부.
3. `app/build.gradle.kts`의 `VERIFIED_SERVER_VERSIONS`에 새 버전 추가.
4. `docs/TROUBLESHOOTING.md`에 문제가 있었다면 항목 추가, `docs/WORKLOG.md`에 검증 명령·결과.
5. 태그 `vX.Y.Z` push → `release.yml`이 서명 APK 릴리스 → 앱 내 업데이트로 설치.
6. 그 다음 NAS `docker compose pull && docker compose up -d`.

## 4. 사용자 운영 순서 (요약)

```
PocketRisu 릴리스 공지
 → (앱 저장소) 호환 확인/릴리스   ← 이 문서 §1~§3
 → 태블릿에서 앱 업데이트
 → NAS docker compose pull (서버가 다 열린 뒤에 앱을 켠다. 응답이 6초 넘게 없으면 저장된 옛 버전으로 판단해 서버 UI로 뜨고, 앱을 완전히 껐다 켜야 돌아온다)
 → 앱 실행 → 진단 화면에서 서버 버전·E 로그 확인
```

순서가 바뀌어(NAS 먼저) 서버 UI로 떠도 앱은 동작한다. 캐시 기능이 자동 비활성됐다면 진단 화면에 `W/Intercept … disabled (decode failed)` 로 남는다.

### 패치 080·090을 다시 맞출 때 (2026-12-24)
- 080은 `Chats.svelte`가 메시지를 새로 만드는 방식(`updateChatBody`, `x-hashed`)과 `flex-col-reverse`, `data-chat-index`에 기댄다. 이 중 하나가 바뀌면 적용은 돼도 동작이 틀릴 수 있으니, 중간을 읽는 중에 새 답변과 삽화를 넣어 본다.
- 080은 `ReloadGUIPointer`가 올라가면 `Chat.svelte`의 `{#key}`가 본문을 비웠다 채운다는 것에도 기댄다(T-27). 이 방식이 바뀌면 `holdThroughRedraw()`를 다시 본다.
- v1.20.0부터 `Chats.svelte`의 해시에 `isStreaming`이 들어가, 답변이 끝나는 순간 마지막 메시지를 새로 만든다. 080 시험에 "맨 아래에서 생성이 끝날 때"를 꼭 넣는다.
- 080은 upstream이 스크롤 위치 유지를 직접 고치면 뺀다. 둘이 같이 움직이면 두 번 보정된다.
- 090은 v1.20.0에서 upstream이 `updateInteraction`을 따르게 되어 줄었다. 이제 막는 값은 `lastInteraction`이 아니라 `nodeOnlyLastOpenedAt`(최근 목록 정렬에만 쓰임)이다. 이 값을 다른 기능이 쓰기 시작하면 다시 본다. 메시지를 보낼 때 `lastInteraction`을 바꾸는 코드(`process/index.svelte.ts`)가 남아 있는지도 확인한다.

## 5. 검증 이력

| 서버 버전 | 앱 버전 | 계약 변경 | 조치 | 확인일 |
|---|---|---|---|---|
| 1.14.0 | 0.1.0 (M1) | — (기준) | — | 2026-10-16 |
| 1.15.0 | 0.1.0-dev.15 → 다음 nightly | 계약 파일 중 `server.cjs`·`parser.svelte.ts` 변경 있음(#102 에셋 스윕·프리셋 복구). C1~C14 대조 결과 앱이 쓰는 경로·헤더·전역 변경 없음. 패치 010~040 `--3way` 적용 확인 | `upstream.lock` v1.15.0, `VERIFIED_SERVER_VERSIONS` 추가, 패치 050·060 추가(C6e·C6f) | 2026-10-20 |
| 1.15.1 | 다음 nightly | 없음 — 변경 파일은 `package.json`·`pnpm-lock.yaml`뿐(#104, Termux ARMv8.0용 Vite 8.3.4). 계약 파일 변경 0 | `upstream.lock` v1.15.1, `VERIFIED_SERVER_VERSIONS` 추가. 패치 6개 `git apply --check` 통과 | 2026-10-20 |
| 1.15.2 | 다음 nightly | 없음 — `src/ts/process/scriptings.ts` 1줄(Lua 엔진 옵션, PR #107) + 테스트 + `package.json`. 계약 파일 변경 0 | `upstream.lock` v1.15.2, `VERIFIED_SERVER_VERSIONS` 추가. 패치 6개 `git apply --check` 통과 | 2026-10-21 |
| 1.16.0 | 다음 nightly | **있음** — `server.cjs` +449(계정 가져오기·세션 요청 30초 타임아웃·413), `nodeStorage.ts` +189(`authRequest` 래퍼), `parser.svelte.ts`(`risu-form` ADD_ATTR), `ChatBody.svelte`, `stableDiff.ts`, `globalApi.svelte.ts`, `risuSave.ts`(`KV = 12` 예약). C1~C14 대조: 앱이 쓰는 경로·헤더·주입 전역(`__NODE__`, `__PATCH_SYNC__`) 변경 없음. C7: 새 블록 타입 12는 "PocketRisu가 쓰지 않음" 예약 — 디코더 폴백 경로 그대로. `RISU_UPDATE: required` | `upstream.lock` v1.16.0, `VERIFIED_SERVER_VERSIONS` 추가. **패치 010·040 리베이스**(`nodeStorage.ts` 상단 상수 추가, `_doRefreshToken`이 `authRequest`로 바뀜 → 쿠키 재발급도 `authRequest` 경유). 020·030·050·060 그대로 | 2026-10-22 |
| 1.16.1 | (건너뜀) | 핫픽스. 계약 파일 변경 없음 | 앱 미갱신 — 이때 서버만 올라가 server-ui 폴백으로 운영됨 → §2b 게이트 완화의 계기 | 2026-11-02 |
| 1.17.0 | 다음 nightly | `server.cjs` +161(Proton Drive 가져오기, `/proxy2` 응답 `Cache-Control: private, no-store`, `/api/session/claim` 추가), `globalApi.svelte.ts` +90, `nodeStorage.ts` +38. C1~C14 대조: 앱이 쓰는 경로·헤더 변경 없음(`/api/asset`의 캐시 헤더는 그대로 — 바뀐 건 `/proxy2`). `SafeMutationObserver` 콜백 버그 수정(플러그인 영향) | `upstream.lock` v1.17.0, `VERIFIED_SERVER_VERSIONS` += 1.16.1, 1.17.0. 패치 6개 그대로 적용. 자동화를 PR → 직접 커밋+dispatch로, 게이트 완화(§2b) | 2026-11-02 |
| 1.18.0 | 다음 nightly | 계약 파일 변경 있음: `server.cjs` +109(쓰기 권한 탭을 재시작 뒤에도 기억하는 `createSessionLock` 옵션 — 경로·헤더·주입 전역 변화 없음), `nodeStorage.ts` +127(자동 저장 요청에 응답 기한 `SAVE_RESPONSE_BASE_MS` 120초 + 업로드 여유·본문 무응답 60초 추가 — 패치 010·040이 건드리는 상수·함수와 겹치지 않음), `risuSave.ts` +73(블록 타입 추가 없음), `parser.svelte.ts` +5(`rel` 속성·`ownerDocument`), `scriptings.ts` +50(Lua `generateImage` 인레이 이름). C1~C14 대조: 앱이 쓰는 경로·헤더·`__NODE__`/`__PATCH_SYNC__` 변경 없음. 패치 010~070 그대로 적용(`git apply --check`) | upstream-sync 봇이 `upstream.lock`·`VERIFIED_SERVER_VERSIONS` 갱신(388e952). 같은 날 패치 050 보강(MutationObserver 5초), `.map` 즉시 404, 이미지 실패 로그 | 2026-11-26 |
| 1.20.0 | 다음 nightly | `server.cjs`가 크게 바뀜(백업 복원, 인증 검사 강화). C1~C14 대조: 앱이 쓰는 경로·쿠키·주입 전역은 그대로. C4: 그림 주소에 `?v=<버전>`이 붙을 수 있고(백업 복원 뒤), 캐시 헤더가 `public`→`private`, `assets/`·`inlay/`·`inlay_thumb/` 밖의 키는 403. 앱은 경로만 보므로 영향 없음. C7: 새 블록 타입 없음. 예약만 돼 있던 `KV = 12`를 서버 저장 파일과 백업에는 보존하지만 `/api/read`에는 넣지 않는다 | **패치 060·090 리베이스**(나머지 7개는 그대로 적용). `upstream.lock` v1.20.0, `VERIFIED_SERVER_VERSIONS` 추가 | 2026-12-27 |
| 1.20.1 | 다음 nightly | 핫픽스지만 기능이 들어왔다. `parser.svelte.ts`: CBS를 RapidCBS(`@panpka/rapidcbs`, wasm 483KB)로 처리하고, 불러오지 못하면 구버전 파서로 돌아간다. `server.cjs`: `/logo2.png` 경로 하나 추가(RapidCBS가 `{{risu}}`에 쓰는 그림, 번들에 없어 서버에서 받는다). 캐릭터 온보딩 화면 추가. 새 저장 필드: `useLegacyCBS`, 채팅의 `onboardingDone`, `onboarding`의 `fullCustomHTML`·`floatingButtonHTML`. C1~C14 대조: 앱이 쓰는 경로·헤더·주입 전역 변화 없음. 앱만 1.20.1이고 서버가 1.20.0이면 `{{risu}}` 그림이 깨진다(서버를 올리면 풀림) | `upstream.lock` v1.20.1, `VERIFIED_SERVER_VERSIONS` 추가. 패치 9개 그대로 적용 | 2026-12-28 |
