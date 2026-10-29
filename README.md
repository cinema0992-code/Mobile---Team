# 고스트 테이블 (GhostTable) — Android 앱

## 📄 기본 바탕: 팀 기획서

> **이 프로젝트는 팀 기획서 「모프 13조(팀 PGH).pdf」(게임 기획서 · 증강 마피아 게임, 2026년 10월)를 기본 바탕으로 만든다.**
> 게임 규칙, 수치, 화면 구성, 기술 스택, 일정은 모두 기획서를 기준으로 하며,
> 코드·예시 UI·AI 제안이 기획서와 다르면 **기획서를 따른다.**
> 기획서를 바꿔야 할 때는 팀에서 결정한 뒤 기획서와 이 README를 함께 고친다.

**우선순위**: 기획서 → 팀 회의 결정 → 예시 UI → AI 제안

### 기획서 핵심 요약
| 항목 | 내용 (기획서 절) |
|---|---|
| 한 줄 소개 | 인간으로 위장한 로봇을 찾아 하루 한 번 방출기로 내보내는 사이버펑크 마피아 게임 (1. 개요) |
| 장르 · 플랫폼 | 소셜 디덕션 × 로그라이트 증강 선택 / 안드로이드 세로 UI, 채팅 중심 |
| 인원 · 시간 | 6~10인 온라인 / 판당 15~25분 |
| 진행 루프 | 로비 → 첫날 대표 선출(2표) → 밤 40초 → 아침 30초(공지 + 증강 3택1) → 낮 120초 → 투표 40초 (1-2) |
| 직업 | 시민 7(경찰·의사·퇴역 군인·박사·기자·드론 오퍼레이터·해커) + 마피아 3(마피아 해커·고스트·광신도) (1-3) |
| 증강 | 101종 (범용 20 + 직업 전용 81), 일반 65 · 희귀 30 · 특별 5%, 1차 구현 20종 (1-4) |
| 밤 판정 순서 | 트랩·재밍 → 보호 → 킬 집계 → 위조 → 조사·기록 → 예약·공지 (2-1) |
| 기술 스택 | Kotlin · XML Views + Firebase(Auth · Realtime Database · Cloud Functions), 게임 진행(사회)은 서버 담당 (2-2) |
| 일정 | 10주 로드맵: 판정 모듈 → Firebase 연동 → 증강 MVP 20종 → 연출·발표 (2-5) |

### 기획 변경 기록 (기획서 반영 대기)
팀 결정으로 기획서와 다르게 정한 내용. 기획서 PDF를 고칠 때 아래 항목을 함께 반영한다.

| 날짜 | 기획서 절 | 변경 내용 | 이유 |
|---|---|---|---|
| 2026-10-28 | 1-2 게임 규칙 | 첫날 아침 **대표 후보 토론 40초**를 대표 선출 앞에 추가 | 누구를 대표로 뽑을지 이야기할 시간이 필요 (팀장 결정) |
| 2026-10-29 | 1-4 증강 시스템 | 1차 구현 20종을 범용 일반 8 → **일반 7 + 특별 1(매수)** 로 조정 (응급 처치 키트 → 2차) | 특별 등급 카드가 없으면 5% 특별 추첨이 비어서 |
| 2026-10-29 | 1-4 증강 시스템 | 무기명 투표용지: "실시간 득표 게이지에 안 보임" → **방출 후 공개되는 투표 기록에 이름이 안 남음** | 게임에 실시간 득표 게이지가 없어서, 대신 투표 기록을 공개하도록 구현 |
| 2026-10-29 | — (기획서에 없음, 예시 UI 변경) | 로그인 때 고른 **성별은 계정에 고정**(변경 불가), 홈의 남/여 전환 대신 **옷장**(뽑기 외형 아이템 장착: 칭호·의상·모션·신분증) | 팀장 결정 |
| 2026-10-29 | 1-4 증강 시스템 | 방범 알람: "그 밤 즉시 알림" → **아침 공지 전에 방문자 수 알림** | 밤 판정이 밤이 끝날 때 한 번에 이뤄지는 구조라서 |

### 현재 코드와 기획서의 차이 (앞으로 맞춰 갈 부분)
지금 코드는 예시 UI의 화면 흐름을 **수업에서 배운 방식(XML 레이아웃 + 뷰 바인딩 + 리소스 + 이벤트)** 으로 먼저 옮긴 프로토타입이다.
서버 없이 기기 안에서만 돌아가는 시뮬레이션이며, 아래 항목을 기획서대로 바꿔 나간다.

| 기획서 | 현재 코드 |
|---|---|
| 진행 루프: 대표 선출 → 밤 40초 → 아침 30초(공지 + 증강 3택1) → 낮 120초 → 투표 40초 | ✅ 구현 (한 판 완주 가능, 6인판 기준) |
| — (기획서에 없음) | ➕ 첫날 **대표 후보 토론 40초**를 대표 선출 앞에 추가 (팀장 결정, **기획서 반영 필요**) |
| 직업 10종 · 밤 판정 6단계 (2-1) | ✅ 구현 (`NightResolver`, 단위 테스트 13개) |
| 증강 1차 구현 20종 | ✅ 구현 — 범용 일반 7 · 희귀 3 · 특별 1 + 직업 전용 9 (`assets/augments.json`) |
| 증강 3택1의 30% 직업 전용 슬롯 | ✅ 구현 |
| 화면 8종을 Fragment + ViewModel로 | 액티비티 5개 + `AppState` object |
| 채팅 목록은 RecyclerView | LinearLayout에 직접 추가 |
| Firebase 연동, 서버가 게임 진행 | 기기 안 `GameEngine` + AI 봇으로 시뮬레이션 |

## 🤖 AI 사용 규칙

이 프로젝트는 AI(Claude, ChatGPT, Copilot 등)를 개발에 활용합니다.
**기획서대로 만들고**, 누가 무엇을 바꿨는지 추적할 수 있도록 아래 규칙을 지킵니다.

### 0. 기획서 기준 규칙
- AI에게 작업을 맡길 때는 **기획서의 해당 절을 함께 전달한다.**
  - 예: 직업 구현 → 「1-3 직업」 표, 밤 판정 → 「2-1 밤 판정 우선순위」, DB 구조 → 「2-2」 데이터 모델
- 게임 수치(인원 구성, 제한 시간, 증강 확률, 판정 순서)는 **기획서 값을 그대로** 쓴다. AI가 임의로 정한 값을 쓰지 않는다.
- 기획서에 없는 기능이나 규칙을 AI가 제안하면 **바로 넣지 않고** 팀 회의에서 정한 뒤, 기획서와 README에 먼저 반영한다.
- AI 답변이 기획서와 다를 때는 기획서를 따르고, 차이가 크면 변경 로그의 [남은 문제]에 적는다.

### 1. 커밋 규칙
- 커밋할 때는 **반드시 메시지에 변경점(업데이트 내용)을 적는다.**
  - 첫 줄: `[태그] 한 줄 요약` (예: `[기능] 투표 결과 화면 추가`)
  - 본문: 무엇을, 왜 바꿨는지 2~5줄
  - 태그: `[기능]` `[수정]` `[UI]` `[리팩터]` `[문서]` `[설정]`
- AI가 작성한 코드가 들어간 커밋은 본문 끝에 **`AI: 사용 도구 / 사용 범위`** 를 적는다.
  - 예: `AI: Claude / GameActivity 투표 로직 초안 작성, 직접 검토 후 수정`
- 기능 하나에 커밋 하나. 여러 화면을 한 커밋에 몰아넣지 않는다.

### 2. 변경 로그 규칙
- 커밋할 때마다 `logs/` 폴더에 **`날짜_시간.txt`** 파일을 만들고, 자세한 변경점을 적어 같은 커밋에 넣는다.
  - 파일 이름: `YYYY-MM-DD_HH-MM.txt` (예: `logs/2026-10-12_19-33.txt`)
  - 내용: 작성자 · 커밋 제목 · AI 사용 여부 · 바뀐 파일 목록과 파일별 변경 내용 · 확인한 방법(빌드·실행) · 남은 문제
  - 양식은 [`logs/_양식.txt`](logs/_양식.txt)를 복사해서 쓴다.
- 커밋 메시지는 요약, 로그 파일은 자세한 기록이다.

### 3. 코드 작성 규칙
- **수업에서 배운 방식을 우선**한다. (XML 레이아웃, 뷰 바인딩, 리소스 분리, 이벤트 리스너)
  - AI가 Compose, 외부 라이브러리 등 수업 범위 밖 방식을 제안하면 팀과 상의한 뒤 쓴다.
- AI에게 요청할 때는 **이 README의 폴더 구조와 이름 규칙을 함께 알려 준다.**
  - 화면 = `ui/화면이름/`, 데이터·규칙 = `data/`
  - 레이아웃: `activity_` `page_` `sheet_` `overlay_` `item_`
- 화면에 보이는 글자, 색, 크기는 코드에 직접 쓰지 않고 `strings.xml` · `colors.xml` · `dimens.xml`에 넣는다.

### 4. 검토 규칙
- AI가 만든 코드는 **그대로 붙여넣지 말고, 빌드하고 실행해서 확인한 뒤** 커밋한다.
- 다른 팀원 담당 파일을 AI로 크게 고칠 때는 먼저 담당자에게 알린다.

### 5. 보안 규칙
- 다음 내용은 **AI 채팅창에 붙여넣지 않고, 저장소에도 올리지 않는다.**
  - `google-services.json` (Firebase 설정), API 키, 비밀번호, 서명 키(`.jks`)
  - `local.properties` (개인 PC 경로)
- 강제 푸시(`git push --force`)는 금지. 실수로 올린 내용은 새 커밋으로 되돌린다.

### 6. 기록 규칙
- 기획서나 구조를 크게 바꾸는 AI 제안은 README나 회의록에 **결정 내용과 이유**를 남긴다.
- 과제 제출물(보고서, 발표 자료)에 AI를 썼다면 **사용 범위를 밝힌다.** (수업 규정에 따름)

## 실행
1. Android Studio → **Open** → 이 폴더(저장소를 받은 폴더) 선택
2. Gradle Sync가 끝나면 에뮬레이터(Medium Phone API 37)에서 ▶ Run
   - AGP 9.4.1 · Gradle 9.6.0 · compileSdk/targetSdk 37 · minSdk 24
   - 경로에 한글이 있어 `gradle.properties`에 `android.overridePathCheck=true`를 넣어 두었습니다.
3. 한 판을 빨리 확인하려면: 설정 → **테스트 · 게임 진행 속도 → 빠르게(×4)**, **역할 배정 테스트**로 내 진영 고정 가능

### 단위 테스트
```
./gradlew testDebugUnitTest
```
- `NightResolverTest`(밤 판정·증강 17개) · `GameSimulationTest`(6인판 300판 · 8/10인판 각 100판 완주, 증강 3택1 검사)
- ⚠️ **폴더 경로에 한글이 있으면 Windows에서 테스트 클래스를 못 찾는 문제**가 있습니다(`ClassNotFoundException`). 앱 빌드는 정상. 저장소를 영문 경로(예: `C:\dev\Mobile-Team`)에 받으면 테스트가 돕니다.

## 화면 흐름
01 타이틀 → 02 로그인(게스트 → 외형·닉네임) → 03 홈 ⇄ 04 게임방 ⇄ 05 뽑기 (좌우로 밀기)
→ 03 홈의 **옷장**(뽑기로 얻은 칭호·의상·모션·신분증 장착)
→ 04-1 대기실(방장: AI 채우기 · 프로필 누르면 정보 보기/퇴장시키기) → 06 역할 배정
→ 07 인게임: 대표 후보 토론 → 대표 선출 → 밤 → 아침(공지 + 증강 3택1) → 낮 토론 → 투표 → 방출 판독 → … → 결과(전원 직업 공개)
(게임 도중에는 뒤로 가기 불가)

## 폴더 구조
```
app/src/main/
├─ AndroidManifest.xml          액티비티 5개 등록 (시작 화면 = TitleActivity)
├─ java/com/pgh/ghosttable/
│  ├─ data/                     화면과 상관없는 데이터·규칙
│  │  ├─ Models.kt              enum / data class (Player, Seat, RoleSession …)
│  │  ├─ GameData.kt            고정 데이터 (방 목록, 직업 설명, AI 대사, 뽑기 아이템)
│  │  ├─ Rules.kt               역할 배정(기획서 1-3 인원표), 뽑기 확률
│  │  ├─ AppState.kt            앱 전체가 함께 쓰는 상태 (object 싱글톤)
│  │  └─ game/                  인게임 규칙 (나중에 Cloud Functions 로 옮길 부분)
│  │     ├─ GameModels.kt       단계(Phase)·밤 능력·공지(Notice) 정의
│  │     ├─ GameEngine.kt       한 판 진행 (단계 전환, 투표, 증강 3택1, 승패)
│  │     ├─ NightResolver.kt    밤 판정 6단계 순수 함수 (기획서 2-1)
│  │     ├─ Bots.kt             AI 플레이어 결정 (규칙 기반)
│  │     └─ Augment.kt          증강 데이터 · augments.json 읽기
│  └─ ui/                       화면 = 액티비티 1개 + 레이아웃 XML
│     ├─ common/                UiUtils.kt(도우미 함수), SettingsSheet.kt(설정 시트 처리)
│     ├─ title/                 TitleActivity      ← activity_title.xml, sheet_login.xml
│     ├─ lobby/                 LobbyActivity      ← activity_lobby.xml, page_*.xml, sheet_*.xml
│     ├─ room/                  WaitingRoomActivity← activity_waiting_room.xml, item_slot.xml
│     ├─ role/                  RoleActivity       ← activity_role.xml, item_teammate.xml
│     └─ game/                  GameActivity · NoticeText ← activity_game.xml, overlay_end.xml, item_augment_*.xml …
├─ assets/augments.json         증강 데이터 (코드 수정 없이 수치 조정)
└─ res/
   ├─ layout/    activity_*  화면 전체 / page_* 로비 페이지 / sheet_* 하단 시트
   │             overlay_* 전체 덮개 / item_* 목록 한 줄 (코드에서 inflate)
   ├─ values/    colors · strings · dimens · styles · themes
   ├─ drawable/  bg_* 배경 도형(shape) · btn_* 버튼 상태(selector) · gradient_* · glow_*
   ├─ drawable-nodpi/ 캐릭터·배경 그림 (png)
   ├─ color/     상태별 글자색 selector
   └─ anim/      blink(깜빡임) · scan(스캔선)
```

## 수업 내용 ↔ 코드 위치
| 수업 | 쓰인 곳 |
|---|---|
| Ch2 앱 구조 · 매니페스트 | `AndroidManifest.xml`에 액티비티 5개 등록, 화면 전환은 `Intent` |
| Ch3~5 코틀린 (data class, enum, object, 람다, 확장 함수) | `data/` 전체, `ui/common/UiUtils.kt` |
| Ch6 기본 뷰 · visibility | TextView·ImageView·EditText·SeekBar·Switch·RadioButton, 단계 전환은 `View.show()` |
| Ch6 뷰 바인딩 | 모든 액티비티 `XxxBinding.inflate(layoutInflater)`, 목록은 `ItemXxxBinding` |
| Ch7 LinearLayout · weight | 대부분의 줄 배치, 게임방 버튼 1.3 : 1 : 1 |
| Ch7 FrameLayout | 화면 위에 시트·오버레이 겹치기, 캐릭터 위 태그 |
| Ch7 GridLayout | 홈 전적 2×2, 대기실 자리 4열, 투표 카드 3열 |
| Ch7 ConstraintLayout | 타이틀·홈·진영 공개의 화면 비율(%) 배치 |
| Ch8 클릭 · 롱클릭 · 람다 / 익명 객체 / 별도 클래스 | `setOnClickListener { }`, SeekBar 리스너(object), `SettingsSheet` 클래스 |
| Ch8 터치 이벤트 · rawX | 로비 좌우 스와이프 (`LobbyActivity.dispatchTouchEvent`) |
| Ch8 뒤로 가기 (OnBackPressedDispatcher) | 모든 액티비티 — 시트부터 닫기, 대기실은 방 나가기 |
| Ch9 values · 스타일 상속 | `strings.xml`(화면 글자 전부), `styles.xml`의 `Text.Body` → `Text.Body.Muted` |
| Ch9 drawable shape · gradient · selector | `bg_panel`, `gradient_fade_down`, `btn_cyan`(비활성·눌림·기본) |
| Ch9 color selector | `color/btn_text_cyan`, `color/nav_text` (선택된 탭만 밝게) |
| Ch9 dp ↔ px | `Context.dp()` — 코드에서 크기 지정할 때 |
| Ch10 AlertDialog | 방 나가기 확인, 퇴장 확인, 인게임 참가자 정보 · 내 역할 |
| Ch10 목록 다이얼로그 `setItems()` | 대기실 프로필 메뉴(퇴장시키기 · 정보 보기 · 나가기), 매수 대상 고르기 |
| Ch10 퍼미션 · API 레벨 분기 · 진동 | `VIBRATE` 퍼미션, `Build.VERSION.SDK_INT`로 VibratorManager / VibrationEffect 분기 (`Context.vibrate()`) |

## 아직 수업 전이라 단순하게 만든 부분
- **목록**: RecyclerView 대신 `LinearLayout`/`GridLayout`에 item 레이아웃을 inflate해서 추가. 채팅이 길어지면 RecyclerView로 바꿀 예정.
- **상태 저장**: ViewModel 대신 `AppState` object. 앱 프로세스가 종료되면 초기화됨.
- **네트워크**: 없음. 방 목록·다른 플레이어·AI 대사는 `GameData.kt`의 샘플 데이터. Firebase 연동 시 `data/`만 바뀌도록 화면과 분리해 둠.
- **글꼴**: 디자인의 Orbitron / IBM Plex Sans KR 대신 기본 글꼴. ttf를 `res/font`에 넣고 `styles.xml`의 `fontFamily`만 바꾸면 적용됨.
- **AI 봇**: 규칙 기반의 단순한 판단(경찰 봇은 낮에 조사 결과를 주장, 투표는 의심도 기준). 밸런스 조정 전.
