package com.pgh.ghosttable.ui.room

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.GridLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.pgh.ghosttable.R
import com.pgh.ghosttable.data.AppState
import com.pgh.ghosttable.data.Kind
import com.pgh.ghosttable.data.Player
import com.pgh.ghosttable.data.Rules
import com.pgh.ghosttable.data.WaitRoom
import com.pgh.ghosttable.databinding.ActivityWaitingRoomBinding
import com.pgh.ghosttable.databinding.ItemSlotBinding
import com.pgh.ghosttable.ui.common.applySystemBarPadding
import com.pgh.ghosttable.ui.common.color
import com.pgh.ghosttable.ui.common.dp
import com.pgh.ghosttable.ui.common.sdImage
import com.pgh.ghosttable.ui.common.show
import com.pgh.ghosttable.ui.common.toast
import com.pgh.ghosttable.ui.role.RoleActivity

/** 04-1 대기실 */
class WaitingRoomActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWaitingRoomBinding
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityWaitingRoomBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()

        binding.btnLeave.setOnClickListener { leave() }
        // [Ch8 뒤로 가기] 버튼·제스처 모두 '방 나가기'로 처리
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leave()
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
        render()
    }

    private fun leave() {
        AppState.leaveRoom()
        finish()
    }

    // ---------------- 화면 그리기 ----------------
    private fun render() {
        val room = AppState.room ?: return
        val count = room.players.size
        val enough = count >= Rules.MIN_PLAYERS

        binding.txtRoomName.text = room.name
        binding.txtRoomCode.text = getString(R.string.room_code, room.code)
        binding.txtCount.text = getString(R.string.room_people, count, room.capacity)
        binding.txtCount.setTextColor(color(if (enough) R.color.cyan else R.color.amber))
        binding.hostTools.show(room.isHost)

        renderSlots(room)

        val aiCount = room.players.count { it.kind == Kind.AI }
        binding.txtJoined.text = getString(R.string.room_joined, AppState.shownNick)
        binding.txtAiCount.text = getString(R.string.room_ai_count, aiCount)
        binding.txtAiCount.show(aiCount > 0)

        // 아래 큰 버튼: 방장은 '게임 시작', 참가자는 '준비 완료/취소'
        if (room.isHost) {
            binding.btnMain.text = if (enough) getString(R.string.room_start, count) else getString(R.string.room_start_wait, count)
            binding.btnMain.isEnabled = true
            binding.btnMain.alpha = if (enough) 1f else 0.55f
        } else {
            binding.btnMain.setText(if (AppState.ready) R.string.room_ready_cancel else R.string.room_ready)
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
        val isHostPlayer = if (room.isHost) me else index == 0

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
            ai -> Triple(R.string.tag_ai, R.color.cyan_light, R.color.on_cyan)
            isHostPlayer -> Triple(R.string.tag_host, R.color.amber, R.color.on_amber)
            me -> Triple(if (AppState.ready) R.string.tag_ready else R.string.tag_you, R.color.cyan, R.color.on_cyan)
            else -> Triple(R.string.tag_ready, R.color.green, R.color.on_green)
        }
        s.txtTag.show(true)
        s.txtTag.setText(tag)
        s.txtTag.setTextColor(color(fg))
        s.txtTag.backgroundTintList = ColorStateList.valueOf(color(bg))

        // 방장은 AI 칸을 눌러서 뺄 수 있음
        val removable = room.isHost && ai
        s.txtRemove.show(removable)
        if (removable) s.root.setOnClickListener {
            AppState.removeAI(index)
            render()
        }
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
            startRole()
        } else {
            AppState.ready = !AppState.ready
            render()
            handler.removeCallbacksAndMessages(null)
            if (AppState.ready) {
                if (count < Rules.MIN_PLAYERS) {
                    toast(getString(R.string.toast_waiting_more, Rules.MIN_PLAYERS - count))
                } else {
                    // 참가자 시점: 잠시 후 방장이 시작한 것처럼 진행 (서버 연동 전 시뮬레이션)
                    handler.postDelayed({
                        toast(getString(R.string.toast_host_started))
                        startRole()
                    }, 1400)
                }
            }
        }
    }

    private fun startRole() {
        AppState.startRole()
        startActivity(Intent(this, RoleActivity::class.java))
    }

    override fun onPause() {
        handler.removeCallbacksAndMessages(null)
        super.onPause()
    }
}
