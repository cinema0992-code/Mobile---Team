package com.pgh.ghosttable.data.remote

/**
 * Realtime Database 의 경로와 필드 이름을 한곳에 모았다.
 * DB 는 필드 이름이 틀려도 에러 없이 새 필드를 만들어 버리므로, 코드에서는 문자열을 직접 쓰지 말고 이 상수만 쓴다.
 * (database.rules.json 의 필드 이름과 항상 같아야 한다)
 */
object DbPaths {
    const val USERS = "users"          // users/{uid}
    const val NICKNAMES = "nicknames"  // nicknames/{소문자 닉네임} = uid
    const val ROOMS = "rooms"          // rooms/{방 코드}
}

/** users/{uid} 아래의 필드 */
object UserKey {
    const val LOGIN_ID = "loginId"
    const val NICK = "nick"
    const val GENDER = "gender"
    const val LEVEL = "level"
    const val EXP = "exp"
    const val COINS = "coins"
    const val CHIPS = "chips"
    const val PITY = "pity"
    const val INVENTORY = "inventory"
    const val EQUIPPED = "equipped"
    const val WINS = "wins"
    const val LOSSES = "losses"
    const val CITIZEN_WINS = "citizenWins"
    const val MAFIA_WINS = "mafiaWins"
    const val CREATED_AT = "createdAt"
}

/** rooms/{코드} 아래의 필드 */
object RoomKey {
    const val NAME = "name"
    const val CAPACITY = "capacity"
    const val LOCKED = "locked"
    const val STATUS = "status"        // RoomStatus.WAITING / PLAYING
    const val HOST_UID = "hostUid"
    const val CREATED_AT = "createdAt"
    const val MEMBERS = "members"      // rooms/{코드}/members/{uid}  (사람)
    const val AIS = "ais"              // rooms/{코드}/ais/{aiId}     (AI, 방장만 관리)
}

object RoomStatus {
    const val WAITING = "waiting"
    const val PLAYING = "playing"
}

/** rooms/{코드}/members/{uid} 아래의 필드 */
object MemberKey {
    const val NICK = "nick"
    const val GENDER = "gender"
    const val LEVEL = "level"
    const val WINS = "wins"
    const val LOSSES = "losses"
    const val READY = "ready"
    const val JOINED_AT = "joinedAt"   // 들어온 순서(서버 시각)
}

/** rooms/{코드}/ais/{aiId} 아래의 필드 */
object AiKey {
    const val NAME = "name"
    const val GENDER = "gender"
    const val PERSONA = "persona"
    const val JOINED_AT = "joinedAt"
}
