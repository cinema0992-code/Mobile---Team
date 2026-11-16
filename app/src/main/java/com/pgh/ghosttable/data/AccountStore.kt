package com.pgh.ghosttable.data

import android.content.Context
import android.content.SharedPreferences
import com.pgh.ghosttable.data.remote.AuthRepository
import com.pgh.ghosttable.data.remote.ServerProfile
import com.pgh.ghosttable.data.remote.UserKey

/**
 * 내 계정(아이디 · 닉네임 · 성별)과 성장 기록(레벨 · 경험치 · 전적 · 코인 · 뽑은 아이템)을 다룬다.
 *
 * 진짜 데이터는 서버(users/{uid})에 있다. 이 기기의 SharedPreferences 에는
 *  ① 서버 기록의 사본(앱이 죽었다 살아나도 바로 쓰고, 통신이 잠깐 끊겨도 화면이 비지 않게)
 *  ② 탈주 표시 · 게임 참가 금지 시간(기기에 남기는 규칙)
 * 만 둔다. 로그인할 때마다 서버 값이 사본을 덮어쓴다.
 * 비밀번호는 어디에도 저장하지 않는다 (Firebase Auth 가 보관).
 */
object AccountStore {

    private const val FILE = "account"
    private const val KEY_UID = "uid"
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

    /** 지금 로그인한 계정의 사본이면 그 값을, 아니면(다른 계정이거나 로그아웃 상태) null */
    private fun cachedFor(context: Context): SharedPreferences? {
        val uid = AuthRepository.currentUid ?: return null
        val p = prefs(context)
        return if (p.getString(KEY_UID, null) == uid) p else null
    }

    /** 로그인한 계정 (없으면 null) */
    fun load(context: Context): Account? {
        val p = cachedFor(context) ?: return null
        val nick = p.getString(KEY_NICK, null) ?: return null
        val gender = p.getString(KEY_GENDER, null)?.let { runCatching { Gender.valueOf(it) }.getOrNull() } ?: return null
        return Account(nick, gender)
    }

    /**
     * 서버에서 받은 프로필을 AppState 에 반영하고 기기 사본도 갱신한다. (로그인 · 회원가입 직후 한 번)
     * 예전 기기 계정 데이터는 이때 지워진다. 탈주 표시와 참가 금지 시간은 그대로 남긴다.
     */
    fun applyProfile(context: Context, profile: ServerProfile) {
        checkDesertion(context)
        AppState.nick = profile.nick
        AppState.gender = profile.gender
        AppState.progress = Progress(
            level = profile.level,
            exp = profile.exp,
            wins = profile.wins,
            losses = profile.losses,
            citizenWins = profile.citizenWins,
            mafiaWins = profile.mafiaWins
        )
        AppState.coins = profile.coins
        AppState.pity = profile.pity
        AppState.chips = profile.chips
        AppState.inventory.clear()
        AppState.inventory += parseItems(profile.inventory)
        AppState.equipped.clear()
        parseItems(profile.equipped).forEach { AppState.equipped[it.slot] = it }

        wipeCache(context)
        prefs(context).edit()
            .putString(KEY_UID, profile.uid)
            .putString(KEY_NICK, profile.nick)
            .putString(KEY_GENDER, profile.gender.name)
            .apply()
        writeProgressCache(context)
    }

    /**
     * 계정 초기화: 레벨 · 전적 · 코인 · 칩 · 아이템을 처음 상태로 되돌린다.
     * 아이디 · 닉네임 · 성별은 그대로이고(닉네임은 서버에 묶여 있다), 서버에도 반영한 뒤 로그아웃한다.
     * 탈주 패널티는 피할 수 없게 남긴다.
     */
    fun reset(context: Context) {
        checkDesertion(context)
        val uid = AuthRepository.currentUid
        val fresh = progressValues(Progress(), START_COINS, 0, START_PITY, "", "")
        AuthRepository.signOutAfterPush(uid, fresh)
        wipeCache(context)
        clearAppState()
    }

    /** 로그아웃: 마지막 기록을 서버에 올리고(올리는 데 실패해도 로그아웃은 한다) 이 기기의 접속 상태를 비운다 */
    fun logout(context: Context) {
        val uid = AuthRepository.currentUid
        val values = if (uid != null && AppState.nick.isNotBlank() && cachedFor(context) != null) currentValues() else null
        if (values != null) AuthRepository.signOutAfterPush(uid, values) else AuthRepository.signOutAfterPush(null, emptyMap())
        wipeCache(context)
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

    /** 서버 사본만 지운다. 탈주 표시 · 참가 금지 시간은 남긴다 */
    private fun wipeCache(context: Context) {
        val p = prefs(context)
        val inGame = p.getBoolean(KEY_IN_GAME, false)
        val banUntil = p.getLong(KEY_BAN_UNTIL, 0L)
        p.edit().clear().putBoolean(KEY_IN_GAME, inGame).putLong(KEY_BAN_UNTIL, banUntil).apply()
    }

    /** 역할 배정부터 게임이 끝날 때까지 true. 이 표시가 남은 채 앱이 다시 시작되면 탈주다 */
    fun setInGame(context: Context, inGame: Boolean) {
        prefs(context).edit().putBoolean(KEY_IN_GAME, inGame).apply()
    }

    /** 게임 도중에 스스로 나갔다 (사망 후 나가기 등): 탈주로 처리해 지금부터 5분 동안 게임에 참가할 수 없다 */
    fun desert(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_IN_GAME, false)
            .putLong(KEY_BAN_UNTIL, System.currentTimeMillis() + PENALTY_MILLIS)
            .apply()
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

    /**
     * 기기 사본을 AppState 로 불러온다. (앱이 죽었다 로비부터 되살아났을 때 등)
     * @return 지금 로그인한 계정의 사본이 없으면 false
     */
    fun restore(context: Context): Boolean {
        checkDesertion(context)
        val account = load(context) ?: return false
        val p = cachedFor(context) ?: return false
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
        AppState.inventory += parseItems(p.getString(KEY_INVENTORY, ""))
        AppState.equipped.clear()
        parseItems(p.getString(KEY_EQUIPPED, "")).forEach { AppState.equipped[it.slot] = it }
        return true
    }

    /** 지금 AppState 의 기록을 기기 사본과 서버에 저장한다 (게임이 끝났을 때 · 뽑기 · 옷장 장착) */
    fun saveState(context: Context) {
        val uid = AuthRepository.currentUid ?: return
        // 아직 내 기록을 불러오지 못한 빈 AppState 로 서버 기록을 덮어쓰는 사고를 막는다
        if (AppState.nick.isBlank() || cachedFor(context) == null) return
        writeProgressCache(context)
        AuthRepository.pushProgress(uid, currentValues())
    }

    private fun writeProgressCache(context: Context) {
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

    /** 서버에 올릴 값. 키 이름은 database.rules.json 과 같아야 한다 (UserKey) */
    private fun currentValues(): Map<String, Any> = progressValues(
        AppState.progress, AppState.coins, AppState.chips, AppState.pity,
        writeItems(AppState.inventory), writeItems(AppState.equipped.values)
    )

    private fun progressValues(
        pr: Progress, coins: Int, chips: Int, pity: Int, inventory: String, equipped: String
    ): Map<String, Any> = mapOf<String, Any>(
        UserKey.LEVEL to pr.level,
        UserKey.EXP to pr.exp,
        UserKey.WINS to pr.wins,
        UserKey.LOSSES to pr.losses,
        UserKey.CITIZEN_WINS to pr.citizenWins,
        UserKey.MAFIA_WINS to pr.mafiaWins,
        UserKey.COINS to coins,
        UserKey.CHIPS to chips,
        UserKey.PITY to pity,
        UserKey.INVENTORY to inventory,
        UserKey.EQUIPPED to equipped
    )

    // 아이템 한 개 = "등급|이름|종류", 여러 개는 줄바꿈으로 구분 (서버에도 같은 형식으로 저장)
    private fun writeItems(items: Collection<GachaItem>) =
        items.joinToString("\n") { "${it.grade.name}|${it.name}|${it.type}" }

    private fun parseItems(text: String?): List<GachaItem> =
        text.orEmpty().lines().mapNotNull { line ->
            val f = line.split("|")
            val grade = f.getOrNull(0)?.let { runCatching { Grade.valueOf(it) }.getOrNull() }
            if (grade != null && f.size == 3) GachaItem(grade, f[1], f[2]) else null
        }
}
