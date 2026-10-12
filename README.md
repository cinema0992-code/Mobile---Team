# 고스트 테이블 (GhostTable) — Android 앱

예시 UI(`../예시 ui/게임 UI 디자인 예시`, Jetpack Compose)와 같은 화면 흐름을
**수업에서 배운 방식(XML 레이아웃 + 뷰 바인딩 + 리소스 + 이벤트)** 으로 다시 만든 프로젝트입니다.
지금은 서버 없이 기기 안에서만 돌아가는 시뮬레이션이며, 다음 단계에서 Firebase를 붙입니다.

## 🤖 AI 사용 규칙

이 프로젝트는 AI(Claude, ChatGPT, Copilot 등)를 개발에 활용합니다.
누가 무엇을 바꿨는지 추적할 수 있도록 아래 규칙을 지킵니다.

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

## 화면 흐름
01 타이틀 → 02 로그인(게스트 → 외형·닉네임) → 03 홈 ⇄ 04 게임방 ⇄ 05 뽑기 (좌우로 밀기)
→ 04-1 대기실(방장: 빈자리 AI 채우기) → 06 역할 배정 → 07 인게임(낮 토론 → 방출 투표 → 결과 → 다음 날)

## 폴더 구조
```
app/src/main/
├─ AndroidManifest.xml          액티비티 5개 등록 (시작 화면 = TitleActivity)
├─ java/com/pgh/ghosttable/
│  ├─ data/                     화면과 상관없는 데이터·규칙
│  │  ├─ Models.kt              enum / data class (Player, Seat, GameSession …)
│  │  ├─ GameData.kt            고정 데이터 (방 목록, 직업 설명, AI 대사, 뽑기 아이템)
│  │  ├─ Rules.kt               규칙 계산 (역할 배정, 투표, 승패, 뽑기 확률) → 나중에 서버로 이전
│  │  └─ AppState.kt            앱 전체가 함께 쓰는 상태 (object 싱글톤)
│  └─ ui/                       화면 = 액티비티 1개 + 레이아웃 XML
│     ├─ common/                UiUtils.kt(도우미 함수), SettingsSheet.kt(설정 시트 처리)
│     ├─ title/                 TitleActivity      ← activity_title.xml, sheet_login.xml
│     ├─ lobby/                 LobbyActivity      ← activity_lobby.xml, page_*.xml, sheet_*.xml
│     ├─ room/                  WaitingRoomActivity← activity_waiting_room.xml, item_slot.xml
│     ├─ role/                  RoleActivity       ← activity_role.xml, item_teammate.xml
│     └─ game/                  GameActivity       ← activity_game.xml, item_chat_*.xml …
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

## 아직 수업 전이라 단순하게 만든 부분
- **목록**: RecyclerView 대신 `LinearLayout`/`GridLayout`에 item 레이아웃을 inflate해서 추가. 채팅이 길어지면 RecyclerView로 바꿀 예정.
- **상태 저장**: ViewModel 대신 `AppState` object. 앱 프로세스가 종료되면 초기화됨.
- **네트워크**: 없음. 방 목록·다른 플레이어·AI 대사는 `GameData.kt`의 샘플 데이터. Firebase 연동 시 `data/`만 바뀌도록 화면과 분리해 둠.
- **글꼴**: 디자인의 Orbitron / IBM Plex Sans KR 대신 기본 글꼴. ttf를 `res/font`에 넣고 `styles.xml`의 `fontFamily`만 바꾸면 적용됨.
- 밤 행동, 대표 선출, 증강 3택1은 예시 UI와 같이 아직 미구현.
