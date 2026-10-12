package com.pgh.ghosttable.ui.game

import android.content.res.ColorStateList
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.EditorInfo
import android.widget.GridLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.pgh.ghosttable.R
import com.pgh.ghosttable.data.AppState
import com.pgh.ghosttable.data.GameData
import com.pgh.ghosttable.data.GamePhase
import com.pgh.ghosttable.data.GameSession
import com.pgh.ghosttable.data.Msg
import com.pgh.ghosttable.data.Rules
import com.pgh.ghosttable.data.SysKind
import com.pgh.ghosttable.data.Team
import com.pgh.ghosttable.databinding.ActivityGameBinding
import com.pgh.ghosttable.databinding.ItemChatMeBinding
import com.pgh.ghosttable.databinding.ItemChatOtherBinding
import com.pgh.ghosttable.databinding.ItemPlayerChipBinding
import com.pgh.ghosttable.databinding.ItemSysCardBinding
import com.pgh.ghosttable.databinding.ItemVoteCardBinding
import com.pgh.ghosttable.ui.common.applySystemBarPadding
import com.pgh.ghosttable.ui.common.color
import com.pgh.ghosttable.ui.common.dp
import com.pgh.ghosttable.ui.common.sdImage
import com.pgh.ghosttable.ui.common.show
import com.pgh.ghosttable.ui.common.toast
import kotlin.random.Random

/** 07 인게임 — 낮 토론 채팅(60초) → 방출 투표 → 결과 → 다음 날 */
class GameActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGameBinding
    private val handler = Handler(Looper.getMainLooper())
    private var timer: CountDownTimer? = null
    private var timeLeft = Rules.DAY_SECONDS
    private var mafiaTab = false   // 마피아 채팅 탭을 보고 있는지

    private val game: GameSession? get() = AppState.game

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityGameBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()

        binding.btnMyRole.setOnClickListener { showMyRole() }
        binding.tabAll.setOnClickListener { selectTab(false) }
        binding.tabMafia.setOnClickListener { selectTab(true) }

        // 채팅 입력
        binding.editChat.doAfterTextChanged { updateSendButton() }
        binding.editChat.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { send(); true } else false
        }
        binding.btnSend.setOnClickListener { send() }

        // 투표
        binding.btnAbstain.setOnClickListener { castVote(null) }
        binding.btnVote.setOnClickListener {
            val g = game ?: return@setOnClickListener
            if (g.vote == null && g.me.alive) toast(getString(R.string.toast_pick_target)) else castVote(g.vote)
        }

        // 결과
        val r = binding.resultOverlay
        r.btnNext.setOnClickListener { nextDay() }
        r.btnToRoom.setOnClickListener { exitToRoom() }
        r.btnToLobby.setOnClickListener {
            AppState.leaveRoom()   // 방 정보까지 지우면 대기실 화면도 스스로 닫힌다
            finish()
        }

        // 게임 중 뒤로 가기 = 대기실로
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = exitToRoom()
        })

        if (game == null) finish() else startDay()
    }

    // ================= 단계 진행 =================

    private fun startDay() {
        timeLeft = Rules.DAY_SECONDS
        render()
        timer?.cancel()
        // 1초마다 onTick, 60초가 지나면 onFinish → 투표로
        timer = object : CountDownTimer(Rules.DAY_SECONDS * 1000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                timeLeft = ((millisUntilFinished + 999) / 1000).toInt()
                renderTopBar()
            }
            override fun onFinish() {
                timeLeft = 0
                handler.removeCallbacksAndMessages(null)
                AppState.startVote()
                render()
            }
        }.start()
        scheduleBot()
    }

    /** AI 가 1.7~3.5초 간격으로 한마디씩 */
    private fun scheduleBot() {
        handler.postDelayed({
            if (game?.phase == GamePhase.DAY) {
                AppState.botSay(reply = false)
                renderChat()
                scheduleBot()
            }
        }, 1700L + Random.nextLong(1800L))
    }

    private fun send() {
        val text = binding.editChat.text.toString()
        if (!AppState.send(text, mafiaTab)) return
        binding.editChat.setText("")
        renderChat()
        // 전체 채팅에 말하면 60% 확률로 AI 가 대답
        if (!mafiaTab && Random.nextDouble() < 0.6) handler.postDelayed({
            AppState.botSay(reply = true)
            renderChat()
        }, 900)
    }

    private fun castVote(choice: Int?) {
        AppState.castVote(choice)
        render()
    }

    private fun nextDay() {
        val g = game ?: return
        if (g.winner != null) {
            exitToRoom()
            return
        }
        AppState.nextDay(
            nightPassed = getString(R.string.game_night_passed, g.day),
            dayStart = getString(R.string.game_day_start, g.day + 1)
        )
        startDay()
    }

    private fun exitToRoom() {
        AppState.exitGame()
        finish()
    }

    // ================= 화면 그리기 =================

    private fun render() {
        val g = game ?: return
        val isDay = g.phase == GamePhase.DAY
        renderTopBar()
        renderPlayers(g)

        // 마피아만 채팅 탭이 보인다
        binding.chatTabs.show(g.me.isMafia && isDay)
        if (!g.me.isMafia) mafiaTab = false
        binding.tabAll.isSelected = !mafiaTab
        binding.tabMafia.isSelected = mafiaTab

        binding.dayContainer.show(isDay)
        binding.voteContainer.show(!isDay)
        if (isDay) renderChat() else renderVote(g)

        binding.resultOverlay.root.show(g.phase == GamePhase.RESULT)
        if (g.phase == GamePhase.RESULT) {
            timer?.cancel()
            renderResult(g)
        }
    }

    private fun renderTopBar() {
        val g = game ?: return
        val isVote = g.phase != GamePhase.DAY
        val warn = !isVote && timeLeft <= 10

        binding.topBar.setBackgroundColor(color(if (isVote) R.color.vote_bar else R.color.day_bar))
        binding.txtPhaseEn.text = getString(if (isVote) R.string.game_day_vote else R.string.game_day_discussion, g.day)
        binding.txtPhaseEn.setTextColor(color(if (isVote) R.color.mag else R.color.cyan))
        binding.txtPhaseTitle.text = if (isVote) getString(R.string.game_vote_title)
        else getString(R.string.game_day_title, g.day, g.seats.count { it.alive })

        binding.txtTimer.text = if (isVote) getString(R.string.game_timer_none) else getString(R.string.game_timer, timeLeft)
        binding.txtTimer.setTextColor(color(if (warn) R.color.mag else R.color.text))
        binding.progressTimer.progress = if (isVote) Rules.DAY_SECONDS else timeLeft
        binding.progressTimer.progressTintList = ColorStateList.valueOf(color(if (warn) R.color.mag else R.color.text))

        val roleColor = color(if (g.me.isMafia) R.color.mag else R.color.cyan)
        binding.btnMyRole.setBackgroundResource(if (g.me.isMafia) R.drawable.bg_role_chip_mafia else R.drawable.bg_role_chip)
        binding.txtMyRoleEn.setTextColor(roleColor)
        binding.txtMyRole.text = g.me.job
        binding.txtMyRole.setTextColor(roleColor)
    }

    /** 상단 참가자 줄: item_player_chip.xml 을 사람 수만큼 */
    private fun renderPlayers(g: GameSession) {
        binding.playerRow.removeAllViews()
        g.seats.forEachIndexed { i, s ->
            val chip = ItemPlayerChipBinding.inflate(layoutInflater, binding.playerRow, false)
            chip.imgAvatar.setImageResource(sdImage(s.player.gender))
            chip.imgAvatar.setBackgroundResource(
                when {
                    i == g.meIndex -> if (g.me.isMafia) R.drawable.bg_avatar_mag else R.drawable.bg_avatar_cyan
                    g.me.isMafia && s.isMafia -> R.drawable.bg_avatar_team   // 마피아에게만 팀원이 보인다
                    else -> R.drawable.bg_avatar
                }
            )
            chip.txtOut.show(!s.alive)
            chip.root.alpha = if (s.alive) 1f else 0.5f
            chip.txtNick.text = s.nick
            chip.txtNick.setTextColor(color(if (i == g.meIndex) R.color.text else R.color.muted))
            binding.playerRow.addView(chip.root)
        }
    }

    private fun selectTab(mafia: Boolean) {
        mafiaTab = mafia
        binding.tabAll.isSelected = !mafia
        binding.tabMafia.isSelected = mafia
        renderChat()
    }

    /** 채팅 목록: 메시지 종류에 따라 시스템 카드 / 내 말풍선 / 남의 말풍선 */
    private fun renderChat() {
        val g = game ?: return
        val list = if (mafiaTab) g.mafiaMessages else g.messages
        val box = binding.chatList
        box.removeAllViews()
        binding.chatScroll.setBackgroundColor(color(if (mafiaTab) R.color.maf_chat_bg else R.color.nav_bg))

        if (mafiaTab && list.isEmpty()) {
            addSysCard(getString(R.string.game_mafia_channel_label), getString(R.string.game_mafia_channel), R.drawable.bg_sys_mag, R.color.mag)
        }
        for (m in list) addMessage(g, m)

        // 입력창 안내 문구
        binding.editChat.isEnabled = g.me.alive
        binding.editChat.setHint(
            when {
                !g.me.alive -> R.string.game_hint_dead
                mafiaTab -> R.string.game_hint_mafia
                else -> R.string.game_hint_chat
            }
        )
        binding.editChat.setBackgroundResource(if (mafiaTab) R.drawable.bg_input_mafia else R.drawable.bg_input_chat)
        updateSendButton()

        // 맨 아래로 스크롤
        binding.chatScroll.post { binding.chatScroll.fullScroll(android.view.View.FOCUS_DOWN) }
    }

    private fun addMessage(g: GameSession, m: Msg) {
        when {
            m.sys == SysKind.BROADCAST ->
                addSysCard(getString(R.string.game_broadcast_label), m.text, R.drawable.bg_sys_amber, R.color.amber)
            m.sys != null ->
                addSysCard(getString(R.string.game_system_label), m.text, R.drawable.bg_sys_cyan, R.color.cyan)
            m.who == g.meIndex -> {
                val b = ItemChatMeBinding.inflate(layoutInflater, binding.chatList, false)
                val s = g.seats[m.who]
                b.txtName.text = getString(R.string.game_me_suffix, s.nick)
                b.txtName.setTextColor(color(if (g.me.isMafia) R.color.mag else R.color.cyan))
                b.txtMessage.text = m.text
                b.txtMessage.setBackgroundResource(if (mafiaTab) R.drawable.bg_bubble_maf_me else R.drawable.bg_bubble_me)
                b.imgAvatar.setImageResource(sdImage(s.player.gender))
                b.imgAvatar.setBackgroundResource(if (g.me.isMafia) R.drawable.bg_avatar_mag else R.drawable.bg_avatar_cyan)
                binding.chatList.addView(b.root)
            }
            else -> {
                val b = ItemChatOtherBinding.inflate(layoutInflater, binding.chatList, false)
                val s = g.seats[m.who]
                b.txtName.text = s.nick
                b.txtName.setTextColor(color(if (mafiaTab) R.color.maf_name else R.color.sub))
                b.txtMessage.text = m.text
                b.txtMessage.setBackgroundResource(if (mafiaTab) R.drawable.bg_bubble_maf_other else R.drawable.bg_bubble_other)
                b.imgAvatar.setImageResource(sdImage(s.player.gender))
                binding.chatList.addView(b.root)
            }
        }
    }

    private fun addSysCard(label: String, text: String, bgRes: Int, colorRes: Int) {
        val b = ItemSysCardBinding.inflate(layoutInflater, binding.chatList, false)
        b.root.setBackgroundResource(bgRes)
        b.txtLabel.text = label
        b.txtLabel.setTextColor(color(colorRes))
        b.txtMessage.text = text
        binding.chatList.addView(b.root)
    }

    private fun updateSendButton() {
        val g = game ?: return
        val len = binding.editChat.text.length
        binding.txtChatCount.text = getString(R.string.game_chat_count, len)
        val can = binding.editChat.text.isNotBlank() && g.me.alive
        binding.btnSend.isEnabled = can
        binding.btnSend.setBackgroundResource(if (mafiaTab) R.drawable.btn_mag else R.drawable.btn_cyan)
    }

    /** 투표 카드: item_vote_card.xml 을 3열 GridLayout 에 */
    private fun renderVote(g: GameSession) {
        val grid = binding.voteGrid
        grid.removeAllViews()
        g.seats.forEachIndexed { i, s ->
            val card = ItemVoteCardBinding.inflate(layoutInflater, grid, false)
            val isMe = i == g.meIndex
            val canPick = s.alive && !isMe && g.me.alive && g.phase == GamePhase.VOTE

            card.imgCharacter.setImageResource(sdImage(s.player.gender))
            card.imgCharacter.imageAlpha = if (s.alive) 255 else 110
            card.txtNick.text = s.nick
            card.root.alpha = if (!s.alive) 0.35f else if (isMe) 0.6f else 1f
            card.root.isSelected = g.vote == i   // selector → 마젠타 테두리

            val tag = if (isMe) R.string.tag_you else if (g.me.isMafia && s.isMafia) R.string.tag_team else 0
            card.txtTag.show(tag != 0)
            if (tag != 0) {
                card.txtTag.setText(tag)
                card.txtTag.setTextColor(color(if (isMe) R.color.cyan else R.color.mag))
            }
            if (canPick) card.root.setOnClickListener {
                AppState.game = g.copy(vote = if (g.vote == i) null else i)
                render()
            }

            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f))
            lp.width = 0
            lp.height = dp(118)
            lp.setMargins(dp(4), dp(4), dp(4), dp(4))
            grid.addView(card.root, lp)
        }

        val sel = g.vote
        binding.btnVote.text = when {
            !g.me.alive -> getString(R.string.game_vote_dead)
            sel != null -> getString(R.string.game_vote_for, g.seats[sel].nick)
            else -> getString(R.string.game_vote_pick)
        }
        binding.btnVote.alpha = if (sel != null || !g.me.alive) 1f else 0.55f
    }

    private fun renderResult(g: GameSession) {
        val r = binding.resultOverlay
        val out = g.out?.let { g.seats[it] }
        val robot = out != null && out.isMafia && !out.isZealot   // 광신도는 판독 시 "인간"
        val c = color(if (out == null) R.color.muted else if (robot) R.color.mag else R.color.cyan)

        r.txtLabel.setText(if (out != null) R.string.result_eject_en else R.string.result_none_en)
        r.txtLabel.setTextColor(c)
        r.outCard.show(out != null)
        if (out != null) {
            r.outCard.setBackgroundResource(if (robot) R.drawable.bg_role_card_mafia else R.drawable.bg_role_card)
            r.imgOut.setImageResource(sdImage(out.player.gender))
        }
        r.txtWho.text = if (out != null) getString(R.string.result_who, out.nick) else getString(R.string.result_tie)
        r.txtVerdict.setText(
            when {
                out == null -> R.string.result_none
                robot -> R.string.result_robot
                else -> R.string.result_human
            }
        )
        r.txtVerdict.setShadowLayer(22f, 0f, 0f, c)

        val parts = mutableListOf<String>()
        if (out != null && g.tally != null) parts += getString(R.string.result_votes, g.tally[g.out])
        if (g.abstain > 0) parts += getString(R.string.result_abstain, g.abstain)
        if (g.out == g.meIndex) parts += getString(R.string.result_me_out)
        r.txtTally.text = parts.joinToString(" · ")

        r.txtWinner.show(g.winner != null)
        g.winner?.let { w ->
            r.txtWinner.setText(if (w == Team.CITIZEN) R.string.result_citizen_win else R.string.result_mafia_win)
            r.txtWinner.backgroundTintList = ColorStateList.valueOf(color(if (w == Team.CITIZEN) R.color.cyan else R.color.mag))
        }
        r.btnNext.text = if (g.winner != null) getString(R.string.result_to_room) else getString(R.string.result_next, g.day + 1)
        r.btnToRoom.show(g.winner == null)
    }

    private fun showMyRole() {
        val g = game ?: return
        val team = getString(if (g.me.isMafia) R.string.team_mafia else R.string.team_citizen)
        toast(getString(R.string.game_role_toast, team, g.me.job, GameData.jobOf(g.me).ability))
    }

    override fun onDestroy() {
        timer?.cancel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
