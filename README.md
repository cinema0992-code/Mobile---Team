# 증강 마피아 게임 (Android)

인간으로 위장한 로봇을 찾아 하루 한 번 방출기로 내보내는 채팅형 마피아 게임입니다.
기존 마피아 규칙에 **매일 아침 증강(추가 능력) 3택1**과 **밤 방문 흔적**을 더해, 같은 직업이라도 판마다 전략이 달라지고 추리할 근거가 공지로 남습니다.
사람이 모자라면 **AI 플레이어**가 빈자리를 채워 혼자서도 한 판을 할 수 있습니다.

모바일 프로그래밍 팀 프로젝트 · 13조 팀 PGH

## 한눈에 보기
| 항목 | 내용 |
|---|---|
| 장르 | 소셜 디덕션(마피아) × 로그라이트 증강 선택 |
| 플랫폼 | Android (세로 화면, 채팅 중심) |
| 인원 · 시간 | 6~10인 (사람 + AI) / 한 판 15~25분 |
| 직업 | 시민 7 (경찰 · 의사 · 퇴역 군인 · 박사 · 기자 · 드론 오퍼레이터 · 해커) + 마피아 3 (마피아 해커 · 고스트 · 광신도) |
| 증강 | 19종 구현 (일반 65% · 희귀 30% · 특별 5%, 30% 확률로 직업 전용) |
| 세계관 | 2087년 네온시티 제7구역. 방출기는 하루 한 번만 가동되고, 밤마다 정전(블랙아웃)이 온다 |

## 게임 진행
1. **역할 배정** — 진영과 직업을 비밀로 받는다
2. **대표 선출** (첫날) — 후보 토론 후 투표. 대표는 투표권 2표
3. **밤** — 직업 능력과 증강 사용, 마피아는 킬 투표와 마피아 채팅
4. **아침** — 지난밤 공지(사망 · 방문 흔적) + 증강 3택1
5. **낮 토론** — 채팅으로 토론
6. **투표 · 방출** — 익명 투표로 한 명 방출, 로봇 여부 판독 공개
7. 마피아 전멸 → 시민 승리 / 마피아 수 ≥ 시민 수 → 마피아 승리. 승패가 안 나면 다시 밤으로

밤 판정은 6단계 순서로 처리한다: 트랩 · 재밍 → 보호 → 킬 집계 → 위조 → 조사 · 기록 → 공지

## 주요 기능
- 게임 진행 루프 전체, 직업 10종, 증강 19종, AI 플레이어
- 레벨 · 경험치 (참여 · 승리 · 생존), 레벨업 코인 보상
- 뽑기(코인 · 칩)와 옷장 (칭호 · 의상 · 모션 · 신분증 장착)
- 게임방 만들기 · 비밀방 · 코드 입장, 대기실 방장 기능 (AI 채우기, 퇴장, 방장 넘기기)
- 계정 저장 · 로그아웃 · 초기화, 설정 저장, 탈주 패널티 (5분 참가 금지)
- 밤 정전 연출, 직업 아이콘 연출, 단계 전환 진동

## 브랜치
| 브랜치 | 내용 |
|---|---|
| `main` | 단독 플레이 버전 — AI와 한 판, 기기에 저장, 인터넷 없이 동작 |
| `prototype` | 온라인 확장 — Firebase 로그인 · 실시간 방 · 여러 기기 동기화, AI 대사 생성 |

## 실행
1. Android Studio → **Open** → 저장소 폴더 선택
2. Gradle Sync 후 에뮬레이터에서 ▶ Run
   - AGP 9.4.1 · Gradle 9.6.0 · compileSdk/targetSdk 37 · minSdk 24
   - 경로에 한글이 있어도 빌드되도록 `gradle.properties`에 `android.overridePathCheck=true`를 넣어 두었다
3. 한 판을 빨리 보려면: 설정 → **게임 진행 속도 → 빠르게(×4)**, **내 진영 고정**, 인게임 상단 **넘기기** 버튼

### 단위 테스트
```
./gradlew testDebugUnitTest
```
| 테스트 | 내용 |
|---|---|
| `NightResolverTest` | 밤 판정 · 증강 17개 |
| `GameSimulationTest` | 6인판 300판, 8·10인판 각 100판 완주 |
| `LevelRulesTest` | 레벨 · 경험치 6개 |
| `WaitRoomTest` | 방장 승계 · 방 삭제 5개 |

> Windows에서 폴더 경로에 한글이 있으면 테스트 클래스를 찾지 못하는 문제가 있다(`ClassNotFoundException`). 영문 경로(예: `C:\dev\Mobile-Team`)에서 실행하면 된다.

## 화면 흐름
타이틀 · 로그인 → 로비 (홈 ⇄ 게임방 ⇄ 뽑기, 좌우로 밀기 · 홈의 옷장) → 대기실 → 역할 배정 → 인게임 → 결과 (전원 직업 공개 · 보상)

게임 도중에는 뒤로 가기로 나갈 수 없고, 사망한 뒤에는 나갈 수 있다.

## 폴더 구조
```
app/src/main/
├─ AndroidManifest.xml          액티비티 5개 (시작 화면 = TitleActivity)
├─ java/com/pgh/ghosttable/
│  ├─ data/                     화면과 상관없는 데이터 · 규칙
│  │  ├─ Models.kt              데이터 모양 (Player, Seat, WaitRoom …)
│  │  ├─ GameData.kt            고정 데이터 (직업 설명, 뽑기 아이템 등)
│  │  ├─ Rules.kt               역할 배정(인원별 구성표), 뽑기 확률
│  │  ├─ LevelRules.kt          레벨 · 경험치 계산
│  │  ├─ AppState.kt            앱 전체가 함께 쓰는 상태
│  │  ├─ AccountStore.kt        계정 · 기록 · 코인 · 아이템 저장 (SharedPreferences)
│  │  ├─ SettingsStore.kt       설정 저장
│  │  └─ game/                  인게임 규칙
│  │     ├─ GameModels.kt       단계(Phase) · 밤 능력 · 공지 정의
│  │     ├─ GameEngine.kt       한 판 진행 (단계 전환, 투표, 증강 3택1, 승패)
│  │     ├─ NightResolver.kt    밤 판정 6단계
│  │     ├─ Bots.kt             AI 플레이어 판단 (규칙 기반)
│  │     └─ Augment.kt          증강 데이터 읽기
│  └─ ui/                       화면 = 액티비티 + XML 레이아웃
│     ├─ common/                UiUtils.kt, SettingsSheet.kt
│     ├─ title/                 TitleActivity
│     ├─ lobby/                 LobbyActivity (홈 · 게임방 · 뽑기 · 옷장)
│     ├─ room/                  WaitingRoomActivity
│     ├─ role/                  RoleActivity
│     └─ game/                  GameActivity · NoticeText
├─ assets/augments.json         증강 데이터 (코드 수정 없이 수치 조정)
└─ res/
   ├─ layout/    activity_* 화면 / page_* 로비 페이지 / sheet_* 하단 시트 / overlay_* 전체 덮개 / item_* 목록 한 줄
   ├─ values/    colors · strings · dimens · styles · themes
   ├─ drawable/  배경 도형 · 버튼 상태(selector)
   ├─ drawable-nodpi/  직업 아이콘 · 캐릭터 · 배경 그림
   └─ anim/      깜빡임 · 스캔선
```

## 사용 기술 (수업 내용)
| 수업 | 쓰인 곳 |
|---|---|
| 앱 구조 · 매니페스트 | 액티비티 5개 등록, 화면 전환은 `Intent` |
| Kotlin (data class, enum, object, sealed class, 람다) | `data/` 전체 |
| 기본 뷰 · 뷰 바인딩 | 모든 화면 `XxxBinding`, 목록은 item 레이아웃을 inflate |
| LinearLayout · FrameLayout · GridLayout · ConstraintLayout | 줄 배치, 화면 겹치기(인게임 · 시트), 투표 카드 3열 · 대기실 4열, 타이틀 비율 배치 |
| 이벤트 · 터치 · 뒤로 가기 | 클릭 · SeekBar 리스너, 로비 좌우 스와이프, 게임 중 뒤로 가기 차단 |
| 리소스 | strings · colors · dimens, 스타일 상속, shape · selector · anim |
| 다이얼로그 · 퍼미션 | AlertDialog(나가기 · 퇴장 · 초기화 · 종료 확인, 목록 메뉴), 진동 퍼미션과 API 버전별 처리 |
| 데이터 저장 | SharedPreferences (계정 · 기록 · 설정) |

## 문서
- `docs/아이콘_규격.md` — 앱 아이콘 · 직업 아이콘 규격

## 팀
13조 팀 PGH — 기획(팀장) · 프론트엔드 · 백엔드 · 풀스택

## 보안
`google-services.json`, API 키, 서명 키(`.jks`), `local.properties`는 저장소에 올리지 않는다.
