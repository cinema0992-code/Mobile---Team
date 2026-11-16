package com.pgh.ghosttable.data.remote

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.pgh.ghosttable.data.AccountStore
import com.pgh.ghosttable.data.Gender
import com.pgh.ghosttable.data.LevelRules
import com.pgh.ghosttable.data.Rules
import java.util.Locale

/** 회원가입 · 로그인 · 프로필 불러오기 결과 */
enum class AuthStatus {
    OK,
    INVALID_INPUT,      // 아이디 · 비밀번호 · 닉네임 형식이 규칙에 안 맞음
    ID_TAKEN,           // 이미 있는 아이디
    NICK_TAKEN,         // 이미 있는 닉네임
    WRONG_CREDENTIALS,  // 아이디 또는 비밀번호가 틀림
    NETWORK,            // 네트워크 문제 · 시간 초과
    TOO_MANY,           // 시도가 너무 많음 (Firebase 가 잠시 막음)
    NOT_ENABLED,        // 콘솔에서 이메일/비밀번호 로그인을 아직 안 켬
    NO_PROFILE,         // 가입이 중간에 끊겨 프로필이 없는 계정 (자동 삭제됨)
    PROFILE_LOAD,       // 프로필을 읽지 못함
    UNKNOWN
}

/** 가입 규칙: 아이디 · 비밀번호는 영문 소문자 8자 이상. 닉네임은 팀 기존 규칙(Rules.nickRegex)을 그대로 쓴다. */
object AuthRules {
    val idRegex = Regex("^[a-z]{8,16}$")
    val passwordRegex = Regex("^[a-z]{8,32}$")
}

/** 서버(users/{uid})에 저장된 내 프로필 */
data class ServerProfile(
    val uid: String,
    val loginId: String,
    val nick: String,
    val gender: Gender,
    val level: Int,
    val exp: Int,
    val coins: Int,
    val chips: Int,
    val pity: Int,
    val inventory: String,   // "등급|이름|종류" 를 줄바꿈으로 이은 문자열 (AccountStore 와 같은 형식)
    val equipped: String,
    val wins: Int,
    val losses: Int,
    val citizenWins: Int,
    val mafiaWins: Int
)

private sealed class ProfileFetch {
    data class Found(val profile: ServerProfile) : ProfileFetch()
    object Missing : ProfileFetch()
    object Failed : ProfileFetch()
}

/**
 * Firebase Auth + Realtime Database 와 통신한다. (비밀번호는 Auth 가 해시로 보관하고, DB 에는 넣지 않는다)
 *
 * Firebase 는 이메일 로그인만 지원하므로 아이디를 "아이디@ghosttable.app" 로 바꿔서 쓴다.
 * (가짜 도메인이라 비밀번호 재설정 메일은 쓸 수 없다)
 * 모든 콜백은 메인(UI) 스레드에서 불린다.
 */
object AuthRepository {

    /**
     * 콘솔에서 만든 DB 가 미국 외 지역(예: 싱가포르)이고 google-services.json 에 firebase_url 이 없을 때만
     * 여기에 DB 주소(https://....firebasedatabase.app)를 적는다. 비워 두면 json 값을 쓴다.
     */
    private const val DATABASE_URL = "https://ghosttable-default-rtdb.asia-southeast1.firebasedatabase.app"

    private const val EMAIL_DOMAIN = "ghosttable.app"
    private const val TIMEOUT_MS = 20_000L
    private const val SIGN_OUT_WAIT_MS = 4_000L
    private const val TAG = "AuthRepository"

    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** 로그아웃 처리 중(서버 저장을 마칠 때까지) 이면 true. 이 동안 currentUid 는 null 로 보인다 */
    @Volatile
    private var signingOut = false

    // ================= 준비 상태 =================

    /** google-services.json 이 적용됐고 DB 주소도 알 수 있으면 true. false 면 화면에서 안내만 한다 (앱이 죽지 않게) */
    fun isAvailable(context: Context): Boolean {
        if (FirebaseApp.getApps(context).isEmpty()) return false
        return try {
            database()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Realtime Database 를 열 수 없음", e)
            false
        }
    }

    private fun auth(): FirebaseAuth = FirebaseAuth.getInstance()

    private fun database(): FirebaseDatabase =
        if (DATABASE_URL.isBlank()) FirebaseDatabase.getInstance() else FirebaseDatabase.getInstance(DATABASE_URL)

    /** 방(RoomRepository) 등 다른 클래스가 같은 데이터베이스를 쓰도록 공개한다 */
    internal fun root(): DatabaseReference = database().reference

    /** 로그인된 사용자의 uid (로그인 안 했거나 Firebase 가 준비 안 됐으면 null) */
    val currentUid: String?
        get() = if (signingOut) null else try {
            auth().currentUser?.uid
        } catch (e: IllegalStateException) {
            null
        }

    /** 로그인된 사용자의 아이디 (이메일 앞부분) */
    fun currentLoginId(): String? = try {
        auth().currentUser?.email?.substringBefore("@")
    } catch (e: IllegalStateException) {
        null
    }

    private fun email(id: String) = "$id@$EMAIL_DOMAIN"

    /** 닉네임 중복 검사용 키: 대소문자를 구분하지 않는다 (Neon_Kim 과 neon_kim 은 같은 닉네임) */
    private fun nickKey(nick: String) = nick.lowercase(Locale.ROOT)

    /** 결과를 딱 한 번만 돌려주고, 시간 초과(TIMEOUT_MS)면 NETWORK 로 끝낸다 */
    private fun guarded(onResult: (AuthStatus, ServerProfile?) -> Unit): (AuthStatus, ServerProfile?) -> Unit {
        var finished = false
        lateinit var timeout: Runnable
        val finish: (AuthStatus, ServerProfile?) -> Unit = { status, profile ->
            if (!finished) {
                finished = true
                main.removeCallbacks(timeout)
                onResult(status, profile)
            }
        }
        timeout = Runnable { finish(AuthStatus.NETWORK, null) }
        main.postDelayed(timeout, TIMEOUT_MS)
        return finish
    }

    // ================= 회원가입 =================

    /**
     * 1) Auth 계정 만들기  2) users/{uid} 와 nicknames/{닉네임} 을 한 번에 저장 (둘 다 성공하거나 둘 다 실패)
     * 닉네임을 다른 사람이 먼저 가져갔으면 2)가 실패하므로, 방금 만든 계정을 지우고 NICK_TAKEN 을 돌려준다.
     */
    fun signUp(
        id: String,
        password: String,
        nick: String,
        gender: Gender,
        onResult: (AuthStatus, ServerProfile?) -> Unit
    ) {
        if (!AuthRules.idRegex.matches(id) || !AuthRules.passwordRegex.matches(password) || !Rules.nickRegex.matches(nick)) {
            onResult(AuthStatus.INVALID_INPUT, null)
            return
        }
        val finish = guarded(onResult)
        auth().createUserWithEmailAndPassword(email(id), password)
            .addOnSuccessListener { created ->
                val user = created.user
                if (user == null) {
                    finish(AuthStatus.UNKNOWN, null)
                    return@addOnSuccessListener
                }
                val uid = user.uid
                val key = nickKey(nick)
                val profile = newProfile(uid, id, nick, gender)
                val updates = HashMap<String, Any>()
                updates["${DbPaths.USERS}/$uid"] = profileToMap(profile)
                updates["${DbPaths.NICKNAMES}/$key"] = uid
                root().updateChildren(updates)
                    .addOnSuccessListener { finish(AuthStatus.OK, profile) }
                    .addOnFailureListener { e ->
                        Log.w(TAG, "프로필 저장 실패", e)
                        root().child(DbPaths.NICKNAMES).child(key).get().addOnCompleteListener { check ->
                            val owner = if (check.isSuccessful) check.result?.value as? String else null
                            val taken = owner != null && owner != uid
                            user.delete().addOnCompleteListener {
                                finish(if (taken) AuthStatus.NICK_TAKEN else AuthStatus.UNKNOWN, null)
                            }
                        }
                    }
            }
            .addOnFailureListener { e -> finish(mapError(e), null) }
    }

    private fun newProfile(uid: String, loginId: String, nick: String, gender: Gender) = ServerProfile(
        uid = uid, loginId = loginId, nick = nick, gender = gender,
        level = 1, exp = 0,
        coins = AccountStore.START_COINS, chips = 0, pity = AccountStore.START_PITY,
        inventory = "", equipped = "",
        wins = 0, losses = 0, citizenWins = 0, mafiaWins = 0
    )

    private fun profileToMap(p: ServerProfile): Map<String, Any> = mapOf<String, Any>(
        UserKey.LOGIN_ID to p.loginId,
        UserKey.NICK to p.nick,
        UserKey.GENDER to p.gender.name,
        UserKey.LEVEL to p.level,
        UserKey.EXP to p.exp,
        UserKey.COINS to p.coins,
        UserKey.CHIPS to p.chips,
        UserKey.PITY to p.pity,
        UserKey.INVENTORY to p.inventory,
        UserKey.EQUIPPED to p.equipped,
        UserKey.WINS to p.wins,
        UserKey.LOSSES to p.losses,
        UserKey.CITIZEN_WINS to p.citizenWins,
        UserKey.MAFIA_WINS to p.mafiaWins,
        UserKey.CREATED_AT to ServerValue.TIMESTAMP
    )

    // ================= 로그인 =================

    fun login(id: String, password: String, onResult: (AuthStatus, ServerProfile?) -> Unit) {
        if (!AuthRules.idRegex.matches(id) || !AuthRules.passwordRegex.matches(password)) {
            onResult(AuthStatus.INVALID_INPUT, null)
            return
        }
        val finish = guarded(onResult)
        auth().signInWithEmailAndPassword(email(id), password)
            .addOnSuccessListener { signedIn ->
                val uid = signedIn.user?.uid
                if (uid == null) finish(AuthStatus.UNKNOWN, null) else resolveProfile(uid, finish)
            }
            .addOnFailureListener { e -> finish(mapError(e), null) }
    }

    /** 이미 로그인돼 있는 계정의 최신 프로필을 서버에서 읽는다 ("○○ 계정으로 계속하기") */
    fun loadProfile(onResult: (AuthStatus, ServerProfile?) -> Unit) {
        val uid = currentUid
        if (uid == null) {
            onResult(AuthStatus.WRONG_CREDENTIALS, null)
            return
        }
        resolveProfile(uid, guarded(onResult))
    }

    private fun resolveProfile(uid: String, finish: (AuthStatus, ServerProfile?) -> Unit) {
        fetchProfile(uid) { result ->
            when (result) {
                is ProfileFetch.Found -> finish(AuthStatus.OK, result.profile)
                ProfileFetch.Missing -> deleteIncompleteAccount { finish(AuthStatus.NO_PROFILE, null) }
                ProfileFetch.Failed -> finish(AuthStatus.PROFILE_LOAD, null)
            }
        }
    }

    private fun fetchProfile(uid: String, onDone: (ProfileFetch) -> Unit) {
        root().child(DbPaths.USERS).child(uid).get()
            .addOnSuccessListener { snap -> onDone(parseProfile(uid, snap)) }
            .addOnFailureListener { e ->
                Log.w(TAG, "프로필 읽기 실패", e)
                onDone(ProfileFetch.Failed)
            }
    }

    private fun parseProfile(uid: String, snap: DataSnapshot): ProfileFetch {
        if (!snap.exists()) return ProfileFetch.Missing
        val loginId = snap.child(UserKey.LOGIN_ID).value as? String ?: return ProfileFetch.Failed
        val nick = snap.child(UserKey.NICK).value as? String ?: return ProfileFetch.Failed
        val gender = (snap.child(UserKey.GENDER).value as? String)
            ?.let { name -> Gender.values().firstOrNull { it.name == name } }
            ?: return ProfileFetch.Failed

        fun num(key: String, default: Int): Int = (snap.child(key).value as? Number)?.toInt() ?: default

        return ProfileFetch.Found(
            ServerProfile(
                uid = uid, loginId = loginId, nick = nick, gender = gender,
                level = num(UserKey.LEVEL, 1).coerceIn(1, LevelRules.MAX_LEVEL),
                exp = num(UserKey.EXP, 0).coerceAtLeast(0),
                coins = num(UserKey.COINS, AccountStore.START_COINS).coerceAtLeast(0),
                chips = num(UserKey.CHIPS, 0).coerceAtLeast(0),
                pity = num(UserKey.PITY, AccountStore.START_PITY).coerceIn(0, AccountStore.START_PITY),
                inventory = snap.child(UserKey.INVENTORY).value as? String ?: "",
                equipped = snap.child(UserKey.EQUIPPED).value as? String ?: "",
                wins = num(UserKey.WINS, 0).coerceAtLeast(0),
                losses = num(UserKey.LOSSES, 0).coerceAtLeast(0),
                citizenWins = num(UserKey.CITIZEN_WINS, 0).coerceAtLeast(0),
                mafiaWins = num(UserKey.MAFIA_WINS, 0).coerceAtLeast(0)
            )
        )
    }

    /** 가입이 중간에 끊겨 프로필이 없는 계정은 지운다 (같은 아이디로 다시 가입할 수 있게) */
    private fun deleteIncompleteAccount(onDone: () -> Unit) {
        val user = try {
            auth().currentUser
        } catch (e: IllegalStateException) {
            null
        }
        if (user == null) {
            onDone()
            return
        }
        user.delete().addOnCompleteListener {
            try {
                auth().signOut()
            } catch (e: IllegalStateException) {
                Log.w(TAG, "로그아웃 실패", e)
            }
            onDone()
        }
    }

    // ================= 저장 · 로그아웃 =================

    /** 내 진행 기록(레벨 · 코인 · 아이템 · 전적 …)을 서버에 덮어쓴다. 다른 사람의 uid 로는 쓰지 않는다. */
    fun pushProgress(uid: String, values: Map<String, Any>) {
        if (uid != currentUid) return
        root().child(DbPaths.USERS).child(uid).updateChildren(values)
            .addOnFailureListener { e -> Log.w(TAG, "서버 저장 실패", e) }
    }

    /**
     * 마지막 기록을 서버에 올린 뒤 로그아웃한다. (로그아웃하면 서버 쓰기 권한이 사라지므로 올리는 게 먼저다)
     * 네트워크가 안 되면 SIGN_OUT_WAIT_MS 뒤에 그냥 로그아웃한다.
     */
    fun signOutAfterPush(uid: String?, values: Map<String, Any>) {
        var done = false
        fun signOutNow() {
            if (done) return
            done = true
            signingOut = false
            try {
                // 그 사이 다른 계정으로 로그인했다면 새 세션은 건드리지 않는다
                if (uid == null || auth().currentUser?.uid == uid) auth().signOut()
            } catch (e: IllegalStateException) {
                Log.w(TAG, "로그아웃 실패", e)
            }
        }
        if (uid == null || uid != currentUid) {
            signOutNow()
            return
        }
        signingOut = true
        main.postDelayed({ signOutNow() }, SIGN_OUT_WAIT_MS)
        root().child(DbPaths.USERS).child(uid).updateChildren(values).addOnCompleteListener { signOutNow() }
    }

    // ================= 오류 변환 =================

    private fun mapError(e: Exception): AuthStatus = when (e) {
        is FirebaseAuthUserCollisionException -> AuthStatus.ID_TAKEN
        is FirebaseNetworkException -> AuthStatus.NETWORK
        is FirebaseTooManyRequestsException -> AuthStatus.TOO_MANY
        is FirebaseAuthWeakPasswordException -> AuthStatus.INVALID_INPUT   // InvalidCredentials 의 하위 클래스라 먼저 검사
        is FirebaseAuthInvalidUserException -> AuthStatus.WRONG_CREDENTIALS
        is FirebaseAuthInvalidCredentialsException -> AuthStatus.WRONG_CREDENTIALS
        is FirebaseAuthException ->
            if (e.errorCode == "ERROR_OPERATION_NOT_ALLOWED") AuthStatus.NOT_ENABLED else AuthStatus.UNKNOWN
        else -> AuthStatus.UNKNOWN
    }
}
