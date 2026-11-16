package com.pgh.ghosttable.ui.room

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.widget.GridLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.pgh.ghosttable.R
import com.pgh.ghosttable.data.AppState
import com.pgh.ghosttable.data.Gender
import com.pgh.ghosttable.data.Kind
import com.pgh.ghosttable.data.Player
import com.pgh.ghosttable.data.Rules
import com.pgh.ghosttable.data.WaitRoom
import com.pgh.ghosttable.data.remote.GameSession
import com.pgh.ghosttable.data.remote.RoomEnd
import com.pgh.ghosttable.data.remote.RoomRepository
import com.pgh.ghosttable.data.remote.RoomWatcher
import com.pgh.ghosttable.databinding.ActivityWaitingRoomBinding
import com.pgh.ghosttable.databinding.ItemSlotBinding
import com.pgh.ghosttable.ui.common.applySystemBarPadding
import com.pgh.ghosttable.ui.common.color
import com.pgh.ghosttable.ui.common.dp
import com.pgh.ghosttable.ui.common.sdImage
import com.pgh.ghosttable.ui.common.show
import com.pgh.ghosttable.ui.common.toast
import com.pgh.ghosttable.ui.role.RoleActivity

/** 04-1 대기실 (서버 rooms/{코드} 와 실시간으로 맞춰진다) */
class WaitingRoomActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWaitingRoomBinding
    private var starting = false   // 방장이 '게임 시작'을 누르고 서버 응답을 기다리는 중

    /** 다른 사람이 들어오고 나가거나 준비를 바꾸면 RoomRepository 가 알려 준다 */
    private val roomWatcher = object : RoomWatcher {
        override fun onRoomChanged() {
            if (AppState.room == null) finish() else render()
        }

        override fun onRoomEnded(reason: RoomEnd) {
            toast(
                getString(
                    when (reason) {
                        RoomEnd.KICKED -> R.string.toast_room_kicked
                        RoomEnd.CLOSED -> R.string.toast_room_closed
                        RoomEnd.FULL -> R.string.toast_room_full
                    }
                )
            )
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityWaitingRoomBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()

        binding.btnLeave.setOnClickListener { confirmLeave() }
        // [Ch8 뒤로 가기] 버튼·제스처 모두 '방 나가기'로 처리
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = confirmLeave()
        })
        binding.btnFillAi.setOnClickListener {
            val added = AppState.fillAI()
            toast(if (added == 0) getString(R.string.toast_no_empty) else getString(R.string.toast_ai_joined, added))
            render()
        }
        binding.btnClearAi.setOnClickListener {
            AppState.clearAI()
            render()
        }
        binding.btnMain.setOnClickListener { onMainButton() }
    }

    override fun onResume() {
        super.onResume()
        // 게임에서 '로비로 나가기'를 누르면 방 정보가 지워진 채로 돌아온다 → 이 화면도 닫는다
        if (AppState.room == null) {
            finish()
            return
        }
        RoomRepository.watcher = roomWatcher
        // 방장이 게임을 시작하면 참가자 기기는 서버에서 내 역할을 읽어 와서 알려 준다 → 역할 배정 화면으로
        GameSession.onGameStart = { openRoleForGuest() }
        render()
        openRoleForGuest()   // 화면이 가려져 있는 동안 역할을 이미 받아 왔다면 지금 연다
    }

    override fun onPause() {
        if (RoomRepository.watcher === roomWatcher) RoomRepository.watcher = null
        GameSession.onGameStart = null
        super.onPause()
    }

    private fun openRoleForGuest() {
        if (!GameSession.isGuest || AppState.role == null || AppState.game != null) return
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        startActivity(Intent(this, RoleActivity::class.java))
    }

    /**
     * [Ch10 AlertDialog] 방 나가기 확인. 방장은 방장 권한이 다음 참가자에게 넘어간다는 안내를 함께 보여 준다.
     */
    private fun confirmLeave() {
        val room = AppState.room
        val message = when {
            room?.isHost != true -> R.string.leave_message
            room.without(room.hostIndex) == null -> R.string.leave_message_close   // AI 만 남으면 방이 사라진다
            else -> R.string.leave_message_host
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.leave_title)
            .setMessage(message)
            .setPositiveButton(R.string.leave_ok) { _, _ -> leave() }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun leave() {
        AppState.leaveRoom()
        finish()
    }

    /**
     * [Ch10 목록 다이얼로그 setItems()] 다른 사람 프로필을 누르면 나오는 메뉴.
     *   방장: 퇴장시키기 · 방장 넘기기(사람만) · 정보 보기 · 나가기   /   참가자: 정보 보기 · 나가기
     * (여기서 '나가기'는 메뉴 닫기)
     */
    private fun showProfileMenu(room: WaitRoom, index: Int) {
        val p = room.players.getOrNull(index) ?: return
        val items = if (room.isHost && p.kind == Kind.HUMAN) {
            arrayOf(getString(R.string.menu_kick), getString(R.string.menu_transfer), getString(R.string.menu_info), getString(R.string.menu_close))
        } else if (room.isHost) {
            arrayOf(getString(R.string.menu_kick), getString(R.string.menu_info), getString(R.string.menu_close))
        } else {
            arrayOf(getString(R.string.menu_info), getString(R.string.menu_close))
        }
        AlertDialog.Builder(this)
            .setTitle(p.name)
            .setItems(items) { _, which ->
                when (items[which]) {
                    getString(R.string.menu_kick) -> confirmKick(index, p)
                    getString(R.string.menu_transfer) -> confirmTransfer(index, p)
                    getString(R.string.menu_info) -> showProfileInfo(room, index, p)
                }
            }
            .show()
    }

    private fun confirmKick(index: Int, p: Player) {
        AlertDialog.Builder(this)
            .setTitle(R.string.kick_title)
            .setMessage(getString(R.string.kick_message, p.name))
            .setPositiveButton(R.string.menu_kick) { _, _ ->
                AppState.kick(index)
                toast(getString(R.string.toast_kicked, p.name))
                render()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun confirmTransfer(index: Int, p: Player) {
        AlertDialog.Builder(this)
            .setTitle(R.string.transfer_title)
            .setMessage(getString(R.string.transfer_message, p.name))
            .setPositiveButton(R.string.dialog_confirm) { _, _ ->
                AppState.transferHost(index)
                toast(getString(R.string.toast_transferred, p.name))
                render()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    /** 정보 보기 — 사람은 서버에 저장된 레벨·전적, AI 는 이름으로 만든 샘플 값 */
    private fun showProfileInfo(room: WaitRoom, index: Int, p: Player) {
        val extra = AppState.roomExtras.getOrNull(index)
        val seed = p.name.hashCode().let { if (it < 0) -it else it }
        val real = p.kind != Kind.AI && extra != null
        val level = if (real) extra!!.level else 3 + seed % 28
        val plays = if (real) extra!!.wins + extra.losses else 10 + seed % 90
        val rate = if (real) (if (plays == 0) 0 else extra!!.wins * 100 / plays) else 35 + seed % 30
        val type = when {
            p.kind == Kind.AI -> getString(R.string.info_type_ai, p.persona)
            index == room.hostIndex -> getString(R.string.slot_host)
            else -> getString(R.string.slot_player)
        }
        val gender = getString(if (p.gender == Gender.MALE) R.string.male_ko else R.string.female_ko)
        AlertDialog.Builder(this)
            .setTitle(p.name)
            .setMessage(getString(R.string.profile_info, type, gender, level, plays, rate))
            .setPositiveButton(R.string.dialog_close, null)
            .show()
    }

    // ---------------- 화면 그리기 ----------------
    private fun render() {
        val room = AppState.room ?: return
        val count = room.players.size
        val enough = count >= Rules.MIN_PLAYERS

        binding.txtRoomName.text = room.name
        binding.txtRoomCode.text = getString(if (room.locked) R.string.room_code_private else R.string.room_code, room.code)
        binding.txtCount.text = getString(R.string.room_people, count, room.capacity)
        binding.txtCount.setTextColor(color(if (enough) R.color.cyan else R.color.amber))
        binding.hostTools.show(room.isHost)

        renderSlots(room)

        val aiCount = room.players.count { it.kind == Kind.AI }
        binding.txtJoined.text = getString(R.string.room_joined, AppState.shownNick)
        binding.txtAiCount.text = getString(R.string.room_ai_count, aiCount)
        binding.txtAiCount.show(aiCount > 0)

        // 아래 큰 버튼: 방장은 '게임 시작', 참가자는 '준비 완료/취소' (방장이 게임 중이면 기다리기만)
        if (room.isHost) {
            binding.btnMain.text = if (enough) getString(R.string.room_start, count) else getString(R.string.room_start_wait, count)
            binding.btnMain.isEnabled = true
            binding.btnMain.alpha = if (enough) 1f else 0.55f
        } else if (AppState.roomPlaying) {
            binding.btnMain.setText(R.string.room_in_game)
            binding.btnMain.isEnabled = false
            binding.btnMain.alpha = 0.55f
        } else {
            binding.btnMain.setText(if (AppState.ready) R.string.room_ready_cancel else R.string.room_ready)
            binding.btnMain.isEnabled = true
            binding.btnMain.alpha = 1f
        }
    }

    /** item_slot.xml 을 정원 수만큼 GridLayout 에 추가 (4열, 칸 너비는 균등) */
    private fun renderSlots(room: WaitRoom) {
        val grid = binding.slotGrid
        grid.removeAllViews()
        for (i in 0 until room.capacity) {
            val slot = ItemSlotBinding.inflate(layoutInflater, grid, false)
            bindSlot(slot, room, i)
            val lp = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)   // 가로 비율 1 → 4칸이 똑같은 너비
            )
            lp.width = 0
            lp.height = dp(104)
            lp.setMargins(dp(4), dp(4), dp(4), dp(4))
            grid.addView(slot.root, lp)
        }
    }

    private fun bindSlot(s: ItemSlotBinding, room: WaitRoom, index: Int) {
        val p: Player? = room.players.getOrNull(index)

        if (p == null) {
            // 빈 자리: 방장은 눌러서 AI 추가
            s.empty.show(true)
            s.filled.show(false)
            s.txtTag.show(false)
            s.txtRemove.show(false)
            s.txtPlus.show(room.isHost)
            s.txtEmpty.setText(if (room.isHost) R.string.slot_add_ai else R.string.slot_empty)
            s.txtEmpty.setTextColor(color(if (room.isHost) R.color.cyan else R.color.line))
            s.root.setBackgroundResource(if (room.isHost) R.drawable.bg_slot_empty_host else R.drawable.bg_slot_empty)
            if (room.isHost) s.root.setOnClickListener {
                AppState.addAI()
                render()
            }
            return
        }

        val me = p.kind == Kind.ME
        val ai = p.kind == Kind.AI
        val isHostPlayer = index == room.hostIndex

        s.empty.show(false)
        s.filled.show(true)
        s.imgCharacter.setImageResource(sdImage(p.gender))
        s.imgCharacter.alpha = if (ai) 0.85f else 1f
        s.txtName.text = p.name
        s.txtSub.text = when {
            ai -> p.persona
            me -> getString(R.string.slot_me)
            isHostPlayer -> getString(R.string.slot_host)
            else -> getString(R.string.slot_player)
        }
        s.root.setBackgroundResource(
            when {
                me -> R.drawable.bg_slot_me
                ai -> R.drawable.bg_slot_ai
                else -> R.drawable.bg_slot
            }
        )

        // 왼쪽 위 태그
        val (tag, bg, fg) = when {
            isHostPlayer -> Triple(R.string.tag_host, R.color.amber, R.color.on_amber)
            ai -> Triple(R.string.tag_ai, R.color.cyan_light, R.color.on_cyan)
            me -> Triple(if (AppState.ready) R.string.tag_ready else R.string.tag_you, R.color.cyan, R.color.on_cyan)
            AppState.roomExtras.getOrNull(index)?.ready == true -> Triple(R.string.tag_ready, R.color.green, R.color.on_green)
            else -> Triple(R.string.tag_wait, R.color.line, R.color.muted)
        }
        s.txtTag.show(true)
        s.txtTag.setText(tag)
        s.txtTag.setTextColor(color(fg))
        s.txtTag.backgroundTintList = ColorStateList.valueOf(color(bg))

        // 다른 사람 칸을 누르면 프로필 메뉴 (방장: 퇴장시키기 · 정보 보기 · 나가기)
        s.txtRemove.show(false)
        if (!me) s.root.setOnClickListener { showProfileMenu(room, index) }
    }

    // ---------------- 시작 / 준비 ----------------
    private fun onMainButton() {
        val room = AppState.room ?: return
        val count = room.players.size
        if (room.isHost) {
            if (count < Rules.MIN_PLAYERS) {
                toast(getString(R.string.toast_need_players, count))
                return
            }
            if (starting) return
            // 준비하지 않은 참가자가 있으면 시작하지 않는다 (게임 도중에 갑자기 끌려 들어오지 않도록)
            val notReady = AppState.roomExtras.withIndex().any { (i, e) ->
                room.players.getOrNull(i)?.kind == Kind.HUMAN && !e.ready
            }
            if (notReady) {
                toast(getString(R.string.toast_not_all_ready))
                return
            }
            startRole()
        } else {
            if (AppState.roomPlaying) return
            AppState.changeReady(!AppState.ready)
            render()
            if (AppState.ready && count < Rules.MIN_PLAYERS) {
                toast(getString(R.string.toast_waiting_more, Rules.MIN_PLAYERS - count))
            }
        }
    }

    private fun startRole() {
        starting = true
        binding.btnMain.isEnabled = false
        AppState.startRole { ok ->
            starting = false
            if (isFinishing || isDestroyed) return@startRole
            if (ok) {
                startActivity(Intent(this, RoleActivity::class.java))
            } else {
                toast(getString(R.string.toast_start_failed))
                render()
            }
        }
    }
}
