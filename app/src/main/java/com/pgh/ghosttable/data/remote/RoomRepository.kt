package com.pgh.ghosttable.data.remote

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.pgh.ghosttable.data.AppState
import com.pgh.ghosttable.data.Gender
import com.pgh.ghosttable.data.Kind
import com.pgh.ghosttable.data.Player
import com.pgh.ghosttable.data.RoomInfo
import com.pgh.ghosttable.data.Rules
import com.pgh.ghosttable.data.WaitRoom

/** 대기실에 있는 사람 · AI 한 명의 서버 정보 (AppState.room.players 와 같은 순서로 AppState.roomExtras 에 담긴다) */
data class PlayerExtra(val id: String, val ready: Boolean, val level: Int, val wins: Int, val losses: Int)

/** 내가 방에서 나오게 된 이유 */
enum class RoomEnd {
    KICKED,   // 방장이 내보냈거나, 연결이 끊겨 서버가 나를 방에서 지웠다
    CLOSED,   // 방이 사라졌다
    FULL      // 동시에 입장해서 정원이 넘쳤고, 내가 가장 늦게 들어와서 나오게 됐다
}

/** 대기실 화면이 방 변화를 받는 통로. 화면이 보이는 동안만 RoomRepository.watcher 에 등록한다 */
interface RoomWatcher {
    fun onRoomChanged()
    fun onRoomEnded(reason: RoomEnd)
}

/** 방 목록 구독 핸들. 화면이 안 보이면 stop() 으로 끈다 */
class RoomsWatch internal constructor(
    private val ref: DatabaseReference,
    private val listener: ValueEventListener
) {
    fun stop() = ref.removeEventListener(listener)
}

private class Entry(
    val id: String,          // 사람이면 uid, AI 면 aiId
    val human: Boolean,
    val joinedAt: Long,
    val name: String,
    val gender: Gender,
    val persona: String,
    val ready: Boolean,
    val level: Int,
    val wins: Int,
    val losses: Int
)

private class Snap(
    val code: String,
    val name: String,
    val capacity: Int,
    val locked: Boolean,
    val playing: Boolean,
    val hostUid: String,
    val createdAt: Long,
    val entries: List<Entry>   // 들어온 순서
)

/**
 * 게임방(rooms/{코드})을 서버와 주고받는다. 서버 상태는 AppState.room 에 그대로 비춰 주고,
 * 화면은 AppState 만 보면 된다. 모든 콜백은 메인(UI) 스레드에서 불린다.
 *
 * 서버 구조: rooms/{코드} = { name, capacity, locked, status, hostUid, createdAt,
 *                            members/{uid} = { nick, gender, level, wins, losses, ready, joinedAt },
 *                            ais/{aiId}    = { name, gender, persona, joinedAt } }
 *
 * 규칙으로 막을 수 없는 부분(정원, 방장 이탈)은 이 클래스가 맡는다:
 *  - 방장이 정상적으로 나가면 가장 먼저 들어온 사람에게 방장을 넘기고, 사람이 없으면 방을 지운다
 *  - 방장 앱이 갑자기 꺼지면 서버가 방장을 members 에서 지우고(onDisconnect),
 *    남은 사람 중 가장 먼저 들어온 사람이 스스로 방장이 된다
 *  - 동시에 들어와 정원이 넘치면 가장 늦게 들어온 사람이 스스로 나온다
 */
object RoomRepository {

    private const val TAG = "RoomRepository"
    private const val TIMEOUT_MS = 15_000L

    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** 대기실 화면이 등록한다 (없으면 AppState 만 갱신) */
    var watcher: RoomWatcher? = null

    private var roomRef: DatabaseReference? = null
    private var roomListener: ValueEventListener? = null
    private var myUid: String? = null
    private var current: Snap? = null
    private var takeoverFor: String? = null

    private fun rooms(): DatabaseReference = AuthRepository.root().child(DbPaths.ROOMS)

    /** 결과를 한 번만 돌려주고 시간 초과를 처리한다 */
    private class Guard(private val onResult: (AppState.JoinResult) -> Unit) {
        var done = false
        var onTimeout: (() -> Unit)? = null
        private val timeout = Runnable {
            if (!done) {
                onTimeout?.invoke()
                finish(AppState.JoinResult.ERROR)
            }
        }

        fun start() = main.postDelayed(timeout, TIMEOUT_MS)

        fun finish(result: AppState.JoinResult) {
            if (done) return
            done = true
            main.removeCallbacks(timeout)
            onResult(result)
        }
    }

    // ================= 방 목록 =================

    /** 방 목록을 실시간으로 받는다. 사람이 한 명도 없는 방(앱이 꺼져서 남은 찌꺼기)은 숨기고 지운다 */
    fun observeRooms(onChange: (List<RoomInfo>) -> Unit, onError: () -> Unit): RoomsWatch {
        val ref = rooms()
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val found = mutableListOf<Snap>()
                for (child in snapshot.children) {
                    val code = child.key ?: continue
                    val snap = parse(code, child) ?: continue
                    if (snap.entries.none { it.human }) {
                        ref.child(code).removeValue()
                        AuthRepository.root().child(DbPaths.GAMES).child(code).removeValue()   // 방이 지워진 뒤에 게임 기록도 정리 (규칙이 허용)
                        continue
                    }
                    found += snap
                }
                // 대기 중인 방 먼저, 그 안에서는 새로 만든 방 먼저
                found.sortWith(compareBy<Snap> { it.playing }.thenByDescending { it.createdAt })
                onChange(found.map { RoomInfo(it.code, it.name, it.entries.size, it.capacity, it.locked, it.playing) })
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "방 목록 읽기 실패: ${error.message}")
                onError()
            }
        }
        ref.addValueEventListener(listener)
        return RoomsWatch(ref, listener)
    }

    // ================= 만들기 · 입장 =================

    fun create(name: String, capacity: Int, locked: Boolean, onResult: (AppState.JoinResult) -> Unit) {
        val uid = AuthRepository.currentUid
        if (uid == null || AppState.nick.isBlank()) {
            onResult(AppState.JoinResult.ERROR)
            return
        }
        if (current != null) leave()
        val guard = Guard(onResult)
        var lastCode: String? = null
        guard.onTimeout = {
            // 통신이 늦게 살아나도 유령 방이 남지 않게, 쓰려던 방을 지우는 요청을 뒤따라 보낸다
            lastCode?.let { rooms().child(it).removeValue() }
        }
        guard.start()
        attemptCreate(uid, name, capacity, locked, 0, guard) { lastCode = it }
    }

    private fun attemptCreate(
        uid: String, name: String, capacity: Int, locked: Boolean,
        attempt: Int, guard: Guard, onCode: (String) -> Unit
    ) {
        if (guard.done) return
        val code = Rules.randomCode()   // 이미 있는 코드면 규칙이 거부하므로 다른 코드로 다시 시도한다
        onCode(code)
        val data = HashMap<String, Any>()
        data[RoomKey.NAME] = name.trim().take(30)
        data[RoomKey.CAPACITY] = capacity.coerceIn(Rules.MIN_PLAYERS, 10)
        data[RoomKey.LOCKED] = locked
        data[RoomKey.STATUS] = RoomStatus.WAITING
        data[RoomKey.HOST_UID] = uid
        data[RoomKey.CREATED_AT] = ServerValue.TIMESTAMP
        data[RoomKey.MEMBERS] = mapOf(uid to memberMap())
        rooms().child(code).setValue(data)
            .addOnSuccessListener {
                if (!guard.done) startWatching(code, uid, guard)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "방 만들기 실패($attempt): ${e.message}")
                if (attempt < 4) attemptCreate(uid, name, capacity, locked, attempt + 1, guard, onCode)
                else guard.finish(AppState.JoinResult.ERROR)
            }
    }

    fun join(code: String, onResult: (AppState.JoinResult) -> Unit) {
        val uid = AuthRepository.currentUid
        if (uid == null || AppState.nick.isBlank()) {
            onResult(AppState.JoinResult.ERROR)
            return
        }
        if (current != null) leave()
        val guard = Guard(onResult)
        var wrote = false
        guard.onTimeout = {
            if (wrote) rooms().child(code).child(RoomKey.MEMBERS).child(uid).removeValue()
        }
        guard.start()
        rooms().child(code).get()
            .addOnSuccessListener { shot ->
                if (guard.done) return@addOnSuccessListener
                val snap = parse(code, shot)
                when {
                    snap == null -> guard.finish(AppState.JoinResult.NOT_FOUND)
                    snap.entries.none { it.human } -> {
                        rooms().child(code).removeValue()   // 사람이 없는 찌꺼기 방
                        guard.finish(AppState.JoinResult.NOT_FOUND)
                    }
                    snap.entries.any { it.human && it.id == uid } -> startWatching(code, uid, guard)   // 이미 들어와 있음
                    snap.playing -> guard.finish(AppState.JoinResult.PLAYING)
                    snap.entries.size >= snap.capacity -> guard.finish(AppState.JoinResult.FULL)
                    else -> {
                        wrote = true
                        rooms().child(code).child(RoomKey.MEMBERS).child(uid).setValue(memberMap())
                            .addOnSuccessListener { if (!guard.done) startWatching(code, uid, guard) }
                            .addOnFailureListener { e ->
                                Log.w(TAG, "입장 실패: ${e.message}")
                                guard.finish(AppState.JoinResult.ERROR)
                            }
                    }
                }
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "방 읽기 실패: ${e.message}")
                guard.finish(AppState.JoinResult.ERROR)
            }
    }

    /** 후보 방을 앞에서부터 차례로 시도한다. 하나도 못 들어가면 NOT_FOUND (서버 오류면 ERROR) */
    fun quickJoin(candidates: List<RoomInfo>, onResult: (AppState.JoinResult) -> Unit) {
        fun tryAt(i: Int, sawError: Boolean) {
            if (i >= candidates.size) {
                onResult(if (sawError) AppState.JoinResult.ERROR else AppState.JoinResult.NOT_FOUND)
                return
            }
            join(candidates[i].code) { result ->
                when (result) {
                    AppState.JoinResult.OK -> onResult(result)
                    AppState.JoinResult.ERROR -> tryAt(i + 1, true)
                    else -> tryAt(i + 1, sawError)   // 그 사이 찼거나 시작했거나 사라진 방이면 다음 방
                }
            }
        }
        tryAt(0, false)
    }

    private fun memberMap(): Map<String, Any> {
        val progress = AppState.progress
        return mapOf(
            MemberKey.NICK to AppState.nick,
            MemberKey.GENDER to AppState.gender.name,
            MemberKey.LEVEL to progress.level,
            MemberKey.WINS to progress.wins,
            MemberKey.LOSSES to progress.losses,
            MemberKey.READY to false,
            MemberKey.JOINED_AT to ServerValue.TIMESTAMP
        )
    }

    // ================= 방 구독 · AppState 반영 =================

    private fun startWatching(code: String, uid: String, guard: Guard?) {
        detach()
        myUid = uid
        takeoverFor = null
        val ref = rooms().child(code)
        roomRef = ref
        // 앱이 꺼지거나 연결이 끊기면 서버가 나를 방에서 지운다
        ref.child(RoomKey.MEMBERS).child(uid).onDisconnect().removeValue()

        var first = true
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val g = if (first) guard else null
                first = false
                handleSnapshot(code, snapshot, g)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "방 읽기 취소: ${error.message}")
                guard?.finish(AppState.JoinResult.ERROR)
                roomEnded(RoomEnd.CLOSED)
            }
        }
        roomListener = listener
        ref.addValueEventListener(listener)
    }

    private fun handleSnapshot(code: String, shot: DataSnapshot, guard: Guard?) {
        val uid = myUid ?: return
        val ref = roomRef ?: return
        val snap = parse(code, shot)
        if (snap == null) {
            guard?.finish(AppState.JoinResult.NOT_FOUND)
            roomEnded(RoomEnd.CLOSED)
            return
        }
        val me = snap.entries.firstOrNull { it.human && it.id == uid }
        if (me == null) {
            guard?.finish(AppState.JoinResult.ERROR)
            roomEnded(RoomEnd.KICKED)
            return
        }

        // 정원 초과 정리: 동시에 들어온 경우 가장 늦게 들어온 쪽이 물러난다
        val myIndex = snap.entries.indexOf(me)
        if (myIndex >= snap.capacity) {
            current = snap
            leave()
            guard?.finish(AppState.JoinResult.FULL)
            watcher?.onRoomEnded(RoomEnd.FULL)
            return
        }
        if (snap.hostUid == uid) {
            val excessAis = snap.entries.drop(snap.capacity).filter { !it.human }
            if (excessAis.isNotEmpty()) {
                val updates = HashMap<String, Any?>()
                excessAis.forEach { updates["${RoomKey.AIS}/${it.id}"] = null }
                ref.updateChildren(updates)
            }
        }

        // 방장 승계: 방장이 members 에서 사라졌으면 가장 먼저 들어온 사람이 스스로 방장이 된다
        val hostPresent = snap.entries.any { it.human && it.id == snap.hostUid }
        if (!hostPresent && snap.entries.firstOrNull { it.human }?.id == uid && takeoverFor != snap.hostUid) {
            takeoverFor = snap.hostUid
            ref.child(RoomKey.HOST_UID).setValue(uid)
        }

        // 새 방장이 됐는데 방이 '게임 중'으로 남아 있으면(이전 방장이 게임 중 나감) 대기 중으로 되돌리고, 그 판의 기록도 지운다.
        // (내가 방금 게임을 시작한 방장이면 GameSession.hostingGame 이 true 라서 건드리지 않는다)
        if (snap.hostUid == uid && snap.playing && !GameSession.hostingGame) {
            ref.child(RoomKey.STATUS).setValue(RoomStatus.WAITING)
            GameSession.removeGameRecord(code)
        }

        current = snap
        publish(snap, uid, me)
        guard?.finish(AppState.JoinResult.OK)
        GameSession.onRoomChanged(code, snap.hostUid, snap.playing, snap.entries.filter { it.human }.map { it.id }.toSet())
        watcher?.onRoomChanged()
    }

    private fun publish(snap: Snap, uid: String, me: Entry) {
        val players = snap.entries.map { e ->
            Player(
                e.name, e.gender,
                when {
                    !e.human -> Kind.AI
                    e.id == uid -> Kind.ME
                    else -> Kind.HUMAN
                },
                e.persona
            )
        }
        val hostIndex = snap.entries.indexOfFirst { it.human && it.id == snap.hostUid }.takeIf { it >= 0 }
            ?: snap.entries.indexOfFirst { it.human }.coerceAtLeast(0)
        AppState.room = WaitRoom(snap.code, snap.name, snap.capacity, hostIndex, players, snap.locked)
        AppState.roomExtras = snap.entries.map { PlayerExtra(it.id, it.ready, it.level, it.wins, it.losses) }
        AppState.roomPlaying = snap.playing
        AppState.ready = me.ready
    }

    private fun roomEnded(reason: RoomEnd) {
        detach()
        clearMirror()
        GameSession.onRoomLost()   // 게임 중이었다면 중단 처리 (화면이 알아서 로비로 돌아간다)
        watcher?.onRoomEnded(reason)
    }

    private fun clearMirror() {
        AppState.room = null
        AppState.roomExtras = emptyList()
        AppState.roomPlaying = false
        AppState.ready = false
    }

    private fun detach() {
        val ref = roomRef
        val listener = roomListener
        val uid = myUid
        if (ref != null && listener != null) ref.removeEventListener(listener)
        if (ref != null && uid != null) ref.child(RoomKey.MEMBERS).child(uid).onDisconnect().cancel()
        roomRef = null
        roomListener = null
        current = null
        myUid = null
        takeoverFor = null
        GameSession.forgetRoom()
    }

    // ================= 대기실 동작 (방장 · 참가자) =================

    /** 방에서 나간다. 방장이면 다음 사람에게 방장을 넘기고, 사람이 없으면 방을 지운다 */
    fun leave() {
        val snap = current
        val uid = myUid
        detach()
        clearMirror()
        if (snap == null || uid == null) return
        val others = snap.entries.filter { it.human && it.id != uid }
        val updates = HashMap<String, Any?>()
        if (snap.hostUid == uid) {
            if (others.isEmpty()) {
                updates[snap.code] = null   // 사람이 없으면(AI 만 남으면) 방이 사라진다
            } else {
                updates["${snap.code}/${RoomKey.MEMBERS}/$uid"] = null
                updates["${snap.code}/${RoomKey.HOST_UID}"] = others.first().id
            }
        } else {
            updates["${snap.code}/${RoomKey.MEMBERS}/$uid"] = null
        }
        rooms().updateChildren(updates).addOnFailureListener { Log.w(TAG, "나가기 실패: ${it.message}") }
    }

    /** index 번째 칸의 사람 · AI 를 내보낸다 (방장만) */
    fun kick(index: Int) {
        val snap = current ?: return
        val uid = myUid ?: return
        val ref = roomRef ?: return
        if (snap.hostUid != uid) return
        val target = snap.entries.getOrNull(index) ?: return
        if (target.human && target.id == uid) return
        val path = if (target.human) RoomKey.MEMBERS else RoomKey.AIS
        ref.child(path).child(target.id).removeValue().addOnFailureListener { Log.w(TAG, "퇴장 실패: ${it.message}") }
    }

    /** 방장을 index 번째 사람에게 넘기고, 나는 준비 해제 상태의 참가자가 된다 */
    fun transferHost(index: Int) {
        val snap = current ?: return
        val uid = myUid ?: return
        val ref = roomRef ?: return
        if (snap.hostUid != uid) return
        val target = snap.entries.getOrNull(index) ?: return
        if (!target.human || target.id == uid) return
        val updates = HashMap<String, Any?>()
        updates[RoomKey.HOST_UID] = target.id
        updates["${RoomKey.MEMBERS}/$uid/${MemberKey.READY}"] = false
        ref.updateChildren(updates).addOnFailureListener { Log.w(TAG, "방장 넘기기 실패: ${it.message}") }
    }

    /** 방장이 AI 를 추가한다 (정원은 AppState 가 이미 확인했다) */
    fun addAIs(ais: List<Player>) {
        val snap = current ?: return
        val uid = myUid ?: return
        val ref = roomRef ?: return
        if (snap.hostUid != uid || ais.isEmpty()) return
        val aisRef = ref.child(RoomKey.AIS)
        val updates = HashMap<String, Any?>()
        for (p in ais) {
            val key = aisRef.push().key ?: continue   // 시간순으로 커지는 키라서 추가한 순서가 유지된다
            updates["${RoomKey.AIS}/$key"] = mapOf<String, Any>(
                AiKey.NAME to p.name,
                AiKey.GENDER to p.gender.name,
                AiKey.PERSONA to p.persona,
                AiKey.JOINED_AT to ServerValue.TIMESTAMP
            )
        }
        ref.updateChildren(updates).addOnFailureListener { Log.w(TAG, "AI 추가 실패: ${it.message}") }
    }

    fun clearAIs() {
        val snap = current ?: return
        val uid = myUid ?: return
        val ref = roomRef ?: return
        if (snap.hostUid != uid) return
        val updates = HashMap<String, Any?>()
        snap.entries.filter { !it.human }.forEach { updates["${RoomKey.AIS}/${it.id}"] = null }
        if (updates.isEmpty()) return
        ref.updateChildren(updates).addOnFailureListener { Log.w(TAG, "AI 비우기 실패: ${it.message}") }
    }

    fun setReady(ready: Boolean) {
        val uid = myUid ?: return
        val ref = roomRef ?: return
        ref.child(RoomKey.MEMBERS).child(uid).child(MemberKey.READY).setValue(ready)
            .addOnFailureListener { Log.w(TAG, "준비 변경 실패: ${it.message}") }
    }

    /** 방장이 게임을 시작하면 '게임 중', 끝나고 대기실로 돌아오면 '대기 중' */
    fun setPlaying(playing: Boolean) {
        val snap = current ?: return
        val uid = myUid ?: return
        val ref = roomRef ?: return
        if (snap.hostUid != uid) return
        ref.child(RoomKey.STATUS).setValue(if (playing) RoomStatus.PLAYING else RoomStatus.WAITING)
            .addOnFailureListener { Log.w(TAG, "방 상태 변경 실패: ${it.message}") }
    }

    /** 게임을 마치고 대기실로 돌아올 때: 방장은 방을 '대기 중'으로 되돌리고 모두의 준비를 해제, 참가자는 내 준비만 해제 */
    fun endGame() {
        val snap = current ?: return
        val uid = myUid ?: return
        val ref = roomRef ?: return
        if (snap.hostUid != uid) {
            setReady(false)
            return
        }
        val updates = HashMap<String, Any?>()
        updates[RoomKey.STATUS] = RoomStatus.WAITING
        snap.entries.filter { it.human }.forEach { updates["${RoomKey.MEMBERS}/${it.id}/${MemberKey.READY}"] = false }
        ref.updateChildren(updates).addOnFailureListener { Log.w(TAG, "게임 종료 반영 실패: ${it.message}") }
    }

    // ================= 서버 값 읽기 =================

    private fun parse(code: String, shot: DataSnapshot): Snap? {
        if (!shot.exists()) return null
        val name = shot.child(RoomKey.NAME).value as? String ?: return null
        val capacity = (shot.child(RoomKey.CAPACITY).value as? Number)?.toInt() ?: return null
        val locked = shot.child(RoomKey.LOCKED).value as? Boolean ?: false
        val playing = (shot.child(RoomKey.STATUS).value as? String) == RoomStatus.PLAYING
        val hostUid = shot.child(RoomKey.HOST_UID).value as? String ?: ""
        val createdAt = num(shot.child(RoomKey.CREATED_AT))

        val entries = mutableListOf<Entry>()
        for (m in shot.child(RoomKey.MEMBERS).children) {
            val id = m.key ?: continue
            val nick = m.child(MemberKey.NICK).value as? String ?: continue
            val gender = genderOf(m.child(MemberKey.GENDER).value) ?: continue
            entries += Entry(
                id = id, human = true, joinedAt = num(m.child(MemberKey.JOINED_AT)),
                name = nick, gender = gender, persona = "",
                ready = m.child(MemberKey.READY).value as? Boolean ?: false,
                level = num(m.child(MemberKey.LEVEL)).toInt().coerceAtLeast(1),
                wins = num(m.child(MemberKey.WINS)).toInt().coerceAtLeast(0),
                losses = num(m.child(MemberKey.LOSSES)).toInt().coerceAtLeast(0)
            )
        }
        for (a in shot.child(RoomKey.AIS).children) {
            val id = a.key ?: continue
            val aiName = a.child(AiKey.NAME).value as? String ?: continue
            val gender = genderOf(a.child(AiKey.GENDER).value) ?: continue
            entries += Entry(
                id = id, human = false, joinedAt = num(a.child(AiKey.JOINED_AT)),
                name = aiName, gender = gender, persona = a.child(AiKey.PERSONA).value as? String ?: "",
                ready = true, level = 0, wins = 0, losses = 0
            )
        }
        entries.sortWith(compareBy<Entry> { it.joinedAt }.thenBy { it.id })
        return Snap(code, name, capacity, locked, playing, hostUid, createdAt, entries)
    }

    private fun num(shot: DataSnapshot): Long = (shot.value as? Number)?.toLong() ?: 0L

    private fun genderOf(value: Any?): Gender? = Gender.values().firstOrNull { it.name == value }
}
