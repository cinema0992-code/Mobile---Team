package com.pgh.ghosttable.data.remote

/**
 * Realtime Database 의 경로와 필드 이름을 한곳에 모았다.
 * DB 는 필드 이름이 틀려도 에러 없이 새 필드를 만들어 버리므로, 코드에서는 문자열을 직접 쓰지 말고 이 상수만 쓴다.
 * (database.rules.json 의 필드 이름과 항상 같아야 한다)
 */
object DbPaths {
    const val USERS = "users"          // users/{uid}
    const val NICKNAMES = "nicknames"  // nicknames/{소문자 닉네임} = uid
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
