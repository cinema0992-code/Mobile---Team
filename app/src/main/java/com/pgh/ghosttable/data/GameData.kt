package com.pgh.ghosttable.data

import com.pgh.ghosttable.R

/**
 * 게임에 쓰는 고정 데이터 (샘플 방 목록, 직업 설명, AI 대사, 뽑기 아이템).
 * 서버를 붙이면 방 목록은 Firebase 에서 받아오게 바뀐다.
 */
object GameData {

    val rooms = listOf(
        RoomInfo("K7Q2MX", "초보 환영! 규칙 설명해드려요", 5, 8, locked = false, playing = false),
        RoomInfo("B3NE0N", "발전소 앞 집합", 9, 10, locked = false, playing = false),
        RoomInfo("GH0ST1", "고인물 랭크전", 10, 10, locked = false, playing = true),
        RoomInfo("P9D4ZL", "동아리 정기전", 4, 8, locked = true, playing = false),
        RoomInfo("X2C8RT", "블랙아웃 20초 생존기", 6, 6, locked = false, playing = true),
        RoomInfo("M5V1QA", "마피아 연습방 (텍스트 채팅)", 2, 6, locked = false, playing = false),
        RoomInfo("T0B1E7", "13조 플레이테스트", 3, 10, locked = true, playing = false),
    )

    /** 방에 먼저 들어와 있는 다른 플레이어 */
    val others = listOf(
        "neon_kim" to Gender.MALE, "유령7호" to Gender.FEMALE, "SECTOR7" to Gender.MALE,
        "라임" to Gender.FEMALE, "blackout" to Gender.MALE, "ID_404" to Gender.FEMALE,
        "토끼" to Gender.FEMALE, "minj" to Gender.MALE, "ash" to Gender.MALE,
    )

    val aiNames = listOf("레인", "노바", "픽셀", "미로", "카이", "소라", "듀크", "루나", "제로")
    val personas = listOf("공격적 추리꾼", "소심한 관망자", "수다쟁이")

    /** 게임 시작 시 무작위로 나눠 주는 닉네임 (정체를 숨기기 위함) */
    val nicks = listOf(
        "회색 우산", "새벽 택시", "네온 고양이", "붉은 우비", "빈 캔",
        "꺼진 간판", "유리 새", "녹슨 열쇠", "밤의 우체부", "파란 가로등"
    )

    /** 역할 판독 연출에서 빠르게 바뀌는 직업 이름 */
    val scanNames = listOf("경찰", "고스트", "의사", "해커", "기자", "광신도", "박사", "퇴역 군인", "드론 오퍼레이터")

    val citizenJobs = mapOf(
        "경찰" to Job("POLICE", "밤마다 1명을 조사해 로봇인지 판정합니다.", "광신도는 진짜 인간이라 “인간”으로 나옵니다.", R.drawable.role_police),
        "의사" to Job("DOCTOR", "밤마다 1명을 보호해 그 밤의 공격을 무효로 만듭니다.", "자기 자신은 보호할 수 없습니다. (증강 ‘자가 처방’으로만 1회 예외)", R.drawable.role_doctor),
        "퇴역 군인" to Job("VETERAN", "공격을 1회 버팁니다.", "개조 부작용으로 경찰 조사에 ‘수상함’이 표시됩니다.", R.drawable.role_veteran),
        "박사" to Job("DOCTOR OF SCIENCE", "증강 선택 때 등급 확률이 올라갑니다. (일반 40 · 희귀 48 · 특별 12)", "정보 능력은 없는 성장형 직업입니다.", R.drawable.role_scientist),
        "기자" to Job("REPORTER", "짝수 밤에만 1명을 취재합니다. 다음 날 아침 대상의 그 밤 행동이 공개됩니다.", "특종의 대가로 기자의 정체도 함께 공개됩니다.", R.drawable.role_reporter),
        "드론 오퍼레이터" to Job("DRONE OPERATOR", "밤마다 1명을 감시해 그 집 방문자의 신원을 확인합니다.", "고스트의 흔적 위조에는 속을 수 있습니다.", R.drawable.role_drone_operator),
        "해커" to Job("HACKER", "밤마다 1명을 재밍해 그 밤 능력을 무효로 만듭니다.", "같은 대상을 연속으로 지목할 수 없습니다. 마피아 해커와 능력이 같아 재밍만으로는 진영을 알 수 없습니다.", R.drawable.role_civilian_hacker),
        "일반 거주민" to Job("RESIDENT", "특수 능력은 없습니다. 증강과 추리로 승부합니다.", "능력이 없다는 것은 숨길 것도 없다는 뜻입니다.", R.drawable.role_resident),
    )

    val mafiaJobs = mapOf(
        "해커" to Job("ROGUE HACKER", "밤마다 1명을 재밍해 능력을 무효로 만들고, 킬 투표에 참여합니다.", "의사를 재밍해 킬을 통과시키는 콤보가 핵심입니다.", R.drawable.role_mafia_hacker),
        "고스트" to Job("GHOST", "자신 또는 팀원 1명의 흔적을 위조합니다. 드론에 찍히지 않고, 기자 취재에는 ‘무행동’으로 나옵니다. 킬 투표에 참여합니다.", "드론·기자 같은 기록 정보의 카운터입니다.", R.drawable.role_ghost),
        "광신도" to Job("ZEALOT", "실제 인간입니다. 경찰 조사에서 ‘인간’으로 판정됩니다. 마피아 채팅에 참여하지만 킬 투표에는 불참합니다.", "방출돼도 판독 결과는 “인간” — 시민을 혼란에 빠뜨리세요.", R.drawable.role_fanatic),
    )

    fun jobOf(seat: Seat): Job =
        if (seat.isMafia) mafiaJobs.getValue(seat.job) else citizenJobs.getValue(seat.job)

    // ---------- AI 대사 ({t} = 다른 사람 닉네임, {me} = 내 닉네임) ----------
    val botLines = listOf(
        "{t} 님 아까부터 너무 조용하신데요. 뭐라도 말씀 좀 해주세요.",
        "저는 시민이에요. 직업은 아직 안 밝힐게요, 첫날부터 까면 밤에 바로 당하니까.",
        "첫날이라 정보가 하나도 없네요. 투표는 신중하게 합시다. 괜히 시민 내보내면 우리만 손해예요.",
        "{t} 님 말투가 좀 기계 같지 않아요? 문장이 너무 반듯해요 ㅋㅋ",
        "경찰 계시면 오늘 밤에 {t} 님 조사 부탁드려요. 저는 그쪽이 제일 수상해요.",
        "아니 왜 다들 저를 의심해요? 저 진짜 인간이에요. 판독기 돌려봐도 됩니다.",
        "대표부터 정하고 가는 게 어때요? 2표짜리라 신중하게 뽑아야 해요.",
        "{t} 님은 지금까지 나온 얘기 어떻게 생각하세요?",
        "기권 많이 나오면 로봇한테 유리해요. 다들 꼭 투표합시다.",
        "어제 블랙아웃 직전에 {t} 님 접속이 잠깐 끊겼던 것 같은데, 저만 봤나요?",
        "저는 일단 {t} 님한테 표 줄 생각이에요. 반박 있으면 지금 해주세요.",
        "의사분은 오늘 밤 본인 말고 말 많은 사람 지켜주세요.",
    )
    /** 첫날 대표 후보 토론 대사 */
    val repLines = listOf(
        "대표는 2표라서 중요해요. 말 차분하게 하는 사람이 했으면 좋겠어요.",
        "{t} 님 대표 어때요? 아까부터 침착해 보이던데.",
        "저는 대표 안 할래요. 표 몰리면 밤에 바로 노려질 것 같아서요.",
        "대표가 로봇이면 끝이에요. 신중하게 뽑읍시다.",
        "{t} 님은 대표 하실 생각 있으세요?",
        "제가 대표 해볼게요. 표 맡겨주시면 끝까지 시민 편에서 쓸게요.",
        "아직 아무 정보도 없으니까 그냥 말 많이 하는 사람 뽑는 게 나아요.",
        "{t} 님한테 한 표 드릴게요. 반대 있으면 지금 말해주세요.",
    )

    val mafiaLines = listOf(
        "오늘 밤엔 의사부터 재밍하자. 그래야 킬이 들어가.",
        "난 낮에 {t} 몰아갈게. 표 맞춰줘.",
        "광신도는 경찰인 척 떠봐줘. 진짜 경찰이 튀어나오면 그게 타깃.",
        "{t} 쪽이 경찰 같아. 말을 너무 조심해.",
    )
    val replyLines = listOf(
        "{me} 님 말도 일리 있네요.",
        "{me} 님, 그럼 누구 찍으실 건데요?",
        "음… {me} 님 지금 말 좀 급하게 하시는 것 같은데요?",
    )

    val deadLines = listOf(
        "아… 나 진짜 시민이었는데.",
        "저 사람 말투 처음부터 이상하다고 했잖아요.",
        "여기서 보니까 다 보이네요. 다들 화이팅.",
        "의사는 뭐 했어요…",
        "다음 판엔 꼭 살아남는다.",
    )

    // ---------- 뽑기 아이템 (외형 전용) ----------
    val gachaPool = mapOf(
        Grade.COMMON to listOf("의심 표정" to "이모트", "승리 포즈" to "SD 모션", "손 흔들기" to "이모트", "달리기 잔상" to "SD 이펙트", "당황 말풍선" to "이모트"),
        Grade.RARE to listOf("홀로 신분증" to "신분증 스킨", "블랙아웃 생존자" to "칭호", "네온 백팩" to "의상 소품", "방출기 정비복" to "의상"),
        Grade.SPECIAL to listOf("블랙아웃 러너 재킷" to "한정 의상", "“진실은 침묵한다”" to "한정 칭호"),
    )
}
