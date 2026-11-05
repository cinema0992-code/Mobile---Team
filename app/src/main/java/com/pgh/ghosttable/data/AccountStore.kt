package com.pgh.ghosttable.data

import android.content.Context
import android.content.SharedPreferences

/**
 * 이 기기에 만든 계정(닉네임 · 성별)과 성장 기록(레벨 · 경험치 · 전적 · 코인 · 뽑은 아이템)을 저장한다.
 * 성별은 가입할 때 한 번 정하면 바꿀 수 없으므로, 다음 로그인부터는 저장된 값을 그대로 쓴다.
 *
 * SharedPreferences = 앱 안에 작은 값(키-값)을 파일로 저장하는 안드로이드 기본 기능.
 * Firebase 를 붙이면 계정 정보는 서버(users/{uid})로 옮긴다.
 */
object AccountStore {

    private const val FILE = "account"
    private const val KEY_NICK = "nick"
    private const val KEY_GENDER = "gender"
    private const val KEY_LEVEL = "level"
    private const val KEY_EXP = "exp"
    private const val KEY_WINS = "wins"
    private const val KEY_LOSSES = "losses"
    private const val KEY_CITIZEN_WINS = "citizen_wins"
    private const val KEY_MAFIA_WINS = "mafia_wins"
    private const val KEY_COINS = "coins"
    private const val KEY_PITY = "pity"
    private const val KEY_CHIPS = "chips"
    private const val KEY_INVENTORY = "inventory"
    private const val KEY_EQUIPPED = "equipped"
    private const val KEY_IN_GAME = "in_game"
    private const val KEY_BAN_UNTIL = "ban_until"

    const val START_COINS = 900   // 10회 뽑기 1번 비용
    const val START_PITY = 80
    const val PENALTY_MILLIS = 5 * 60 * 1000L   // 탈주 1회 = 5분 게임 참가 금지

    data class Account(val nick: String, val gender: Gender)

    /** 성장 기록. 새 계정은 Lv.1 · 경험치 0 · 0승 0패 */
    data class Progress(
        val level: Int = 1,
        val exp: Int = 0,
        val wins: Int = 0,
        val losses: Int = 0,
        val citizenWins: Int = 0,
        val mafiaWins: Int = 0
    )

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** 저장된 계정 (없으면 null) */
    fun load(context: Context): Account? {
        val p = prefs(context)
        val nick = p.getString(KEY_NICK, null) ?: return null
        val gender = p.getString(KEY_GENDER, null)?.let { runCatching { Gender.valueOf(it) }.getOrNull() } ?: return null
        return Account(nick, gender)
    }

    /** 처음 가입할 때 한 번만 저장한다. 나머지 기록은 지워서 Lv.1 · 0승 0패로 시작 */
    fun save(context: Context, nick: String, gender: Gender) {
        checkDesertion(context)
        val banUntil = prefs(context).getLong(KEY_BAN_UNTIL, 0L)
        prefs(context).edit()
            .clear()
            .putLong(KEY_BAN_UNTIL, banUntil)
            .putString(KEY_NICK, nick)
            .putString(KEY_GENDER, gender.name)
            .apply()
    }

    /** 계정 초기화: 닉네임 · 성별 · 레벨 · 전적 · 코인 · 아이템을 지운다. 탈주 패널티는 피할 수 없게 남긴다 */
    fun reset(context: Context) {
        checkDesertion(context)
        val banUntil = prefs(context).getLong(KEY_BAN_UNTIL, 0L)
        prefs(context).edit().clear().putLong(KEY_BAN_UNTIL, banUntil).apply()
        clearAppState()
    }

    /** 로그아웃: 기록은 기기에 남기고 지금 접속 상태만 비운다. 다음 로그인 때 그대로 불러온다 */
    fun logout(context: Context) {
        saveState(context)
        clearAppState()
    }

    private fun clearAppState() {
        AppState.nick = ""
        AppState.gender = Gender.MALE
        AppState.progress = Progress()
        AppState.coins = START_COINS
        AppState.pity = START_PITY
        AppState.chips = 0
        AppState.inventory.clear()
        AppState.equipped.clear()
    }

    /** 역할 배정부터 게임이 끝날 때까지 true. 이 표시가 남은 채 앱이 다시 시작되면 탈주다 */
    fun setInGame(context: Context, inGame: Boolean) {
        prefs(context).edit().putBoolean(KEY_IN_GAME, inGame).apply()
    }

    /** 남은 게임 참가 금지 시간 (없으면 0) */
    fun banLeftMillis(context: Context) =
        (prefs(context).getLong(KEY_BAN_UNTIL, 0L) - System.currentTimeMillis()).coerceAtLeast(0L)

    private fun checkDesertion(context: Context) {
        if (!prefs(context).getBoolean(KEY_IN_GAME, false)) return
        prefs(context).edit()
            .putBoolean(KEY_IN_GAME, false)
            .putLong(KEY_BAN_UNTIL, System.currentTimeMillis() + PENALTY_MILLIS)
            .apply()
    }

    /** 저장된 계정과 기록을 AppState 로 불러온다. @return 계정이 없으면 false */
    fun restore(context: Context): Boolean {
        checkDesertion(context)
        val account = load(context) ?: return false
        val p = prefs(context)
        AppState.nick = account.nick
        AppState.gender = account.gender
        AppState.progress = Progress(
            level = p.getInt(KEY_LEVEL, 1),
            exp = p.getInt(KEY_EXP, 0),
            wins = p.getInt(KEY_WINS, 0),
            losses = p.getInt(KEY_LOSSES, 0),
            citizenWins = p.getInt(KEY_CITIZEN_WINS, 0),
            mafiaWins = p.getInt(KEY_MAFIA_WINS, 0)
        )
        AppState.coins = p.getInt(KEY_COINS, START_COINS)
        AppState.pity = p.getInt(KEY_PITY, START_PITY)
        AppState.chips = p.getInt(KEY_CHIPS, 0)
        AppState.inventory.clear()
        AppState.inventory += readItems(p, KEY_INVENTORY)
        AppState.equipped.clear()
        readItems(p, KEY_EQUIPPED).forEach { AppState.equipped[it.slot] = it }
        return true
    }

    /** 지금 AppState 의 기록을 저장한다 (게임이 끝났을 때 · 뽑기 · 옷장 장착) */
    fun saveState(context: Context) {
        val pr = AppState.progress
        prefs(context).edit()
            .putInt(KEY_LEVEL, pr.level)
            .putInt(KEY_EXP, pr.exp)
            .putInt(KEY_WINS, pr.wins)
            .putInt(KEY_LOSSES, pr.losses)
            .putInt(KEY_CITIZEN_WINS, pr.citizenWins)
            .putInt(KEY_MAFIA_WINS, pr.mafiaWins)
            .putInt(KEY_COINS, AppState.coins)
            .putInt(KEY_PITY, AppState.pity)
            .putInt(KEY_CHIPS, AppState.chips)
            .putString(KEY_INVENTORY, writeItems(AppState.inventory))
            .putString(KEY_EQUIPPED, writeItems(AppState.equipped.values))
            .apply()
    }

    // 아이템 한 개 = "등급|이름|종류", 여러 개는 줄바꿈으로 구분
    private fun writeItems(items: Collection<GachaItem>) =
        items.joinToString("\n") { "${it.grade.name}|${it.name}|${it.type}" }

    private fun readItems(p: SharedPreferences, key: String): List<GachaItem> =
        p.getString(key, "").orEmpty().lines().mapNotNull { line ->
            val f = line.split("|")
            val grade = f.getOrNull(0)?.let { runCatching { Grade.valueOf(it) }.getOrNull() }
            if (grade != null && f.size == 3) GachaItem(grade, f[1], f[2]) else null
        }
}
