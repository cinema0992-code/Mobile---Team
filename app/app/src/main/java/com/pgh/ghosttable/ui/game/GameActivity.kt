package com.pgh.ghosttable.ui.game

import android.content.res.ColorStateList
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.GridLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.pgh.ghosttable.R
import com.pgh.ghosttable.data.AccountStore
import com.pgh.ghosttable.data.AppState
import com.pgh.ghosttable.data.GameData
import com.pgh.ghosttable.data.Grade
import com.pgh.ghosttable.data.LevelRules
import com.pgh.ghosttable.data.Team
import com.pgh.ghosttable.data.game.ActionType
import com.pgh.ghosttable.data.game.Augment
import com.pgh.ghosttable.data.game.AugmentId
import com.pgh.ghosttable.data.game.AugmentRepo
import com.pgh.ghosttable.data.game.Channel
import com.pgh.ghosttable.data.game.GameEngine
import com.pgh.ghosttable.data.game.GameInput
import com.pgh.ghosttable.data.game.Msg
import com.pgh.ghosttable.data.game.Notice
import com.pgh.ghosttable.data.game.Phase
import com.pgh.ghosttable.data.llm.BotTalker
import com.pgh.ghosttable.data.llm.LlmFactory
import com.pgh.ghosttable.data.remote.GameSession
import com.pgh.ghosttable.databinding.ActivityGameBinding
import com.pgh.ghosttable.databinding.ItemAugmentCardBinding
import com.pgh.ghosttable.databinding.ItemAugmentToggleBinding
import com.pgh.ghosttable.databinding.ItemChatMeBinding
import com.pgh.ghosttable.databinding.ItemChatOtherBinding
import com.pgh.ghosttable.databinding.ItemEndRoleBinding
import com.pgh.ghosttable.databinding.ItemPlayerChipBinding
import com.pgh.ghosttable.databinding.ItemSysCardBinding
import com.pgh.ghosttable.databinding.ItemVoteCardBinding
import com.pgh.ghosttable.ui.common.applySystemBarPadding
import com.pgh.ghosttable.ui.common.color
import com.pgh.ghosttable.ui.common.dp
import com.pgh.ghosttable.ui.common.sdImage
import com.pgh.ghosttable.ui.common.show
import com.pgh.ghosttable.ui.common.toast
import com.pgh.ghosttable.ui.common.vibrate
import kotlin.random.Random

/**
 * 07 인게임 — 기획서 1-2 진행 루프를 한 판 끝까지 진행한다.
 * 게임 규칙은 GameEngine(data/game)이 맡고, 이 화면은 그리기와 내 입력 전달만 한다.
 *
 * 여러 기기로 할 때: 방장 기기만 단계를 넘기고 AI 를 움직인다(엔진을 돌린다). 참가자 기기의 엔진은 서버 상태를 비추는 거울이라
 * 단계 넘기기 · AI 채팅 · 일찍 끝내기는 하지 않고, 서버에서 새 상태가 오면 다시 그리기만 한다. (GameSession 참고)
 */
class GameActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGameBinding
    private lateinit var text: NoticeText
    private val handler = Handler(Looper.getMainLooper())
    private var timer: CountDownTimer? = null
    private var timeLeft = 0
    private var phaseSeconds = 1

    /** AI 대사 담당 (방장 · 혼자 하는 판만). 키가 없으면 미리 써 둔 문장으로 대신한다 */
    private var botTalker: BotTalker? = null

    private var tab = 0                  // 0 = 진행 화면, 1 = 마피아 채팅 / 사망자 채팅
    private var killMode = true          // 마피아 로봇의 밤: 킬 투표 고르는 중인지
    private var pickSel: Int? = null     // 대표 선출 · 투표에서 고른 대상
    private var useDouble = false        // 이번 투표에 이중 투표권 사용
    private var bribeTarget: Int? = null // 이번 투표에 매수 대상

    private val g: GameEngine? get() = AppState.game

    /** 참가자 기기인지 (방장 · 혼자 하는 판이면 false) */
    private val isGuest get() = GameSession.isGuest

    private val sessionListener = object : GameSession.Listener {
        /** 참가자: 서버 상태가 새로 왔다. 새 단계면 타이머부터 다시 시작한다 */
        override fun onChanged(phaseChanged: Boolean) {
            if (phaseChanged) enterPhase() else render()
        }

        /** 방장: 참가자가 한 행동이 반영됐다 */
        override fun onRemoteInput(seat: Int, input: GameInput) {
            val game = g ?: return
            if (input is GameInput.Chat && input.channel == Channel.PUBLIC) botReplyAfterChat(game, seat, input.text)
            if (binding.chatContainer.isShown) renderChat(game)
            checkEarlyEnd()
        }

        /** 방장: 사람이 나가서 AI 가 이어받았다 → 남은 사람이 모두 끝냈는지 다시 본다 */
        override fun onHumansChanged() = checkEarlyEnd()

        /** 방장이 나갔거나 방이 사라졌다: 이 판은 중단. 보상도 벌칙도 없다 */
        override fun onAborted() {
            timer?.cancel()
            botTalker?.cancel()
            handler.removeCallbacksAndMessages(null)
            AccountStore.setInGame(this@GameActivity, false)
            toast(getString(if (AppState.room == null) R.string.toast_game_aborted_room else R.string.toast_game_aborted))
            AppState.exitGame()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityGameBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()
        text = NoticeText(this)

        val game = g ?: run { finish(); return }

        if (!isGuest) {
            botTalker = BotTalker(
                client = LlmFactory.create(this),
                emit = { channel, msg ->
                    val cur = g
                    if (cur != null && cur === game) {
                        cur.postBot(channel, msg)
                        GameSession.markDirty()   // AI 가 한 말도 참가자에게 보낸다
                        if (binding.chatContainer.isShown) renderChat(cur)
                    }
                },
                log = { android.util.Log.w("BotTalker", it) }
            )
        }

        binding.btnMyRole.setOnClickListener { showMyRoleDialog(game) }
        binding.btnDeadLeave.setOnClickListener { confirmDeadLeave(game) }
        binding.btnSkipTime.setOnClickListener { advance() }   // 테스트용
        if (isGuest) binding.btnSkipTime.show(false)           // 단계는 방장만 넘긴다
        binding.tabFirst.setOnClickListener { tab = 0; render() }
        binding.tabSecond.setOnClickListener { tab = 1; render() }
        binding.groupPickMode.setOnCheckedChangeListener { _, id ->
            killMode = id == R.id.radioKill
            renderPick(game)
        }
        binding.btnPickPrimary.setOnClickListener { onPrimary(game) }
        binding.btnPickSecondary.setOnClickListener { onSecondary(game) }

        // 채팅
        binding.editChat.doAfterTextChanged { updateSendButton(game) }
        binding.editChat.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { send(game); true } else false
        }
        binding.btnSend.setOnClickListener { send(game) }

        // 방출 연출 · 종료
        binding.ejectOverlay.btnNext.setOnClickListener { advance() }
        binding.endOverlay.btnToRoom.setOnClickListener {
            AppState.exitGame()
            finish()
        }
        binding.endOverlay.btnToLobby.setOnClickListener {
            AppState.leaveRoom()   // 방 정보까지 지우면 대기실 화면도 스스로 닫힌다
            finish()
        }

        // [Ch8 뒤로 가기] 살아 있으면 게임 도중에 나갈 수 없다. 게임이 끝나면 대기실로.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    g?.phase == Phase.END -> {
                        AppState.exitGame()
                        finish()
                    }
                    !game.me.alive -> confirmDeadLeave(game)
                    else -> toast(getString(R.string.game_no_back))
                }
            }
        })

        enterPhase()
        GameSession.attach(sessionListener)   // 화면이 다 준비된 뒤에 연결한다 (중단 알림이 바로 올 수도 있다)
    }

    // ================= 단계 진행 =================

    /** 새 단계에 들어갈 때: 타이머 시작 · 화면 초기화 · AI 채팅 예약 */
    private fun enterPhase() {
        val game = g ?: return
        timer?.cancel()
        handler.removeCallbacksAndMessages(null)
        tab = 0
        pickSel = null
        useDouble = false
        bribeTarget = null
        killMode = true
        binding.groupPickMode.check(R.id.radioKill)

        binding.blackoutOverlay.root.show(false)

        if (game.phase != Phase.END) {
            // 참가자는 방장이 정한 시간(방장의 진행 속도 설정 반영)을 그대로 쓴다
            phaseSeconds = if (isGuest) GameSession.phaseSeconds else maxOf(1, game.phase.seconds / AppState.testSpeed)
            timeLeft = phaseSeconds
            if (!isGuest) scheduleChatter()
        }
        if (!isGuest) GameSession.hostPhaseStarted(phaseSeconds)   // 방장: 새 단계를 서버에 올린다 (참가자 화면이 따라온다)
        if (AppState.vibrate) vibrate(150)   // [Ch10 진동] 단계가 바뀌면 짧게 진동
        render()
        // 밤은 정전 연출이 끝난 뒤부터 시간을 잰다
        if (game.phase == Phase.NIGHT) playBlackout { beginPhase(game) } else beginPhase(game)
    }

    private fun beginPhase(game: GameEngine) {
        if (game.phase != Phase.END) {
            timer = object : CountDownTimer(phaseSeconds * 1000L, 1000L) {
                override fun onTick(millisUntilFinished: Long) {
                    timeLeft = ((millisUntilFinished + 999) / 1000).toInt()
                    renderTopBar(game)
                }
                override fun onFinish() {
                    if (!isGuest) advance()   // 참가자는 방장이 단계를 넘겨 줄 때까지 기다린다
                }
            }.start()
        }
        checkEarlyEnd()
    }

    /** 밤 시작 연출: 정전처럼 검은 화면이 깜빡이다가 "밤이 되었습니다" 문구를 보여 주고 걷힌다 */
    private fun playBlackout(onDone: () -> Unit) {
        val b = binding.blackoutOverlay
        b.txtNightFall.show(false)
        b.root.alpha = 0f
        b.root.show(true)
        var at = 0L
        for ((alpha, wait) in listOf(1f to 90L, 0.1f to 70L, 1f to 120L, 0.25f to 60L, 0.9f to 80L, 0.05f to 110L, 1f to 150L)) {
            handler.postDelayed({ b.root.alpha = alpha }, at)
            at += wait
        }
        handler.postDelayed({ b.txtNightFall.show(true) }, at)
        at += 1400L
        for (alpha in listOf(0.7f, 0.4f, 0.15f)) {
            handler.postDelayed({ b.root.alpha = alpha }, at)
            at += 100L
        }
        handler.postDelayed({
            b.root.show(false)
            onDone()
        }, at)
    }

    /** 현재 단계를 끝내고 다음 단계로 */
    private fun advance() {
        if (isGuest) return
        val game = g ?: return
        if (game.phase == Phase.END) return
        game.endPhase()
        enterPhase()
    }

    /** 내 입력이 끝났으면 남은 시간을 기다리지 않고 넘어간다 (기획서 2-3 '전원이 제출하면 즉시 넘김') */
    private fun checkEarlyEnd() {
        if (isGuest) return   // 방장이 판단한다
        val game = g ?: return
        if (game.phase !in listOf(Phase.REP_VOTE, Phase.NIGHT, Phase.MORNING, Phase.VOTE)) return
        if (!game.humanDone()) return
        val phase = game.phase
        handler.postDelayed({ if (g?.phase == phase) advance() }, if (game.me.alive) 1200L else 2500L)
    }

    /** AI 채팅 (낮 토론 · 밤 마피아 채팅 · 사망자 채팅) */
    private fun scheduleChatter() {
        handler.postDelayed({
            val game = g ?: return@postDelayed
            when (game.phase) {
                Phase.REP_TALK, Phase.DAY -> botTalker?.talkDay(game)
                Phase.NIGHT -> if (Random.nextDouble() < 0.35) botTalker?.talkMafia(game)
                else -> {}
            }
            if (Random.nextDouble() < 0.12) game.bots.deadChatter()?.let { game.postBot(Channel.DEAD, it) }
            GameSession.markDirty()   // AI 가 한 말도 참가자에게 보낸다
            if (binding.chatContainer.isShown) renderChat(game)
            if (game.phase.isTalk || game.phase == Phase.NIGHT) scheduleChatter()
        }, 1700L + Random.nextLong(1800L))
    }

    // ================= 버튼 =================

    private fun onPrimary(game: GameEngine) {
        val me = game.meIndex
        when (game.phase) {
            Phase.REP_VOTE -> {
                val sel = pickSel ?: return toast(getString(R.string.toast_pick_target))
                game.voteRep(me, sel)
            }
            Phase.NIGHT -> game.submitNight(me)
            Phase.VOTE -> {
                val sel = pickSel ?: return toast(getString(R.string.toast_pick_target))
                if (useDouble) game.useDoubleVote(me)
                bribeTarget?.let { game.useBribe(me, it) }
                game.vote(me, sel)
            }
            else -> {}
        }
        render()
        checkEarlyEnd()
    }

    private fun onSecondary(game: GameEngine) {
        when (game.phase) {
            Phase.REP_VOTE -> game.voteRep(game.meIndex, null)
            Phase.VOTE -> game.vote(game.meIndex, null)
            else -> return
        }
        render()
        checkEarlyEnd()
    }

    private fun send(game: GameEngine) {
        val channel = currentChannel(game) ?: return
        val said = binding.editChat.text.toString()
        if (!game.send(game.meIndex, said, channel)) return
        binding.editChat.setText("")
        renderChat(game)   // 참가자 기기는 방장이 되돌려 준 뒤에 내 말이 나타난다
        if (!isGuest && channel == Channel.PUBLIC) botReplyAfterChat(game, game.meIndex, said)
    }

    /** 사람이 공개 채팅을 하면 AI 가 가끔 대답한다 (방장 기기만 AI 를 움직인다) */
    private fun botReplyAfterChat(game: GameEngine, humanSeat: Int, said: String) {
        if (isGuest || Random.nextDouble() >= 0.6) return
        handler.postDelayed({
            if (g === game && game.phase.isTalk) botTalker?.replyTo(game, humanSeat, said)
        }, 900)
    }

    // ================= 화면 그리기 =================

    private fun render() {
        val game = g ?: return
        renderTopBar(game)
        renderPlayers(game)
        binding.btnDeadLeave.show(!game.me.alive && game.phase != Phase.END)
        binding.root.setBackgroundColor(color(if (game.phase == Phase.NIGHT) R.color.night_bg else R.color.nav_bg))

        // 탭: 마피아의 밤 → 행동/마피아 채팅, 사망자 → 진행/사망자 채팅
        val tabs: Pair<Int, Int>? = when {
            game.phase == Phase.END -> null
            !game.me.alive && game.phase.isTalk -> R.string.game_tab_all to R.string.game_tab_dead
            !game.me.alive -> R.string.game_tab_progress to R.string.game_tab_dead
            game.phase == Phase.NIGHT && game.me.isMafia -> R.string.game_tab_action to R.string.game_tab_mafia
            else -> null
        }
        binding.tabs.show(tabs != null)
        if (tabs == null) tab = 0 else {
            binding.tabFirst.setText(tabs.first)
            binding.tabSecond.setText(tabs.second)
            binding.tabFirst.isSelected = tab == 0
            binding.tabSecond.isSelected = tab == 1
        }

        val showChat = tab == 1 || game.phase.isTalk
        binding.chatContainer.show(showChat)
        binding.morningContainer.show(!showChat && game.phase == Phase.MORNING)
        binding.pickContainer.show(!showChat && game.phase in listOf(Phase.REP_VOTE, Phase.NIGHT, Phase.VOTE, Phase.EJECT))

        when {
            showChat -> renderChat(game)
            game.phase == Phase.MORNING -> renderMorning(game)
            binding.pickContainer.isShown -> renderPick(game)
        }

        binding.ejectOverlay.root.show(game.phase == Phase.EJECT)
        if (game.phase == Phase.EJECT) renderEject(game)
        binding.endOverlay.root.show(game.phase == Phase.END)
        if (game.phase == Phase.END) renderEnd(game)
    }

    private fun renderTopBar(game: GameEngine) {
        val day = game.day
        val (en, title) = when (game.phase) {
            Phase.REP_TALK -> getString(R.string.phase_rep_talk_en) to getString(R.string.phase_rep_talk)
            Phase.REP_VOTE -> getString(R.string.phase_rep_en) to getString(R.string.phase_rep)
            Phase.NIGHT -> getString(R.string.phase_night_en, day) to getString(R.string.phase_night, day)
            Phase.MORNING -> getString(R.string.phase_morning_en, day) to getString(R.string.phase_morning, day)
            Phase.DAY -> getString(R.string.game_day_discussion, day) to getString(R.string.game_day_title, day, game.aliveList().size)
            Phase.VOTE -> getString(R.string.game_day_vote, day) to getString(R.string.game_vote_title)
            Phase.EJECT -> getString(R.string.result_eject_en) to getString(R.string.phase_eject)
            Phase.END -> getString(R.string.phase_end_en) to getString(R.string.phase_end)
        }
        val night = game.phase == Phase.NIGHT
        val vote = game.phase == Phase.VOTE || game.phase == Phase.REP_VOTE
        val warn = game.phase != Phase.END && timeLeft <= 10

        binding.topBar.setBackgroundColor(color(if (night) R.color.night_bar else if (vote) R.color.vote_bar else R.color.day_bar))
        binding.txtPhaseEn.text = en
        binding.txtPhaseEn.setTextColor(color(if (night || vote) R.color.mag else R.color.cyan))
        binding.txtPhaseTitle.text = title

        binding.txtTimer.text = if (game.phase == Phase.END) getString(R.string.game_timer_none) else getString(R.string.game_timer_full, timeLeft / 60, timeLeft % 60)
        binding.txtTimer.setTextColor(color(if (warn) R.color.mag else R.color.text))
        binding.progressTimer.max = phaseSeconds
        binding.progressTimer.progress = timeLeft
        binding.progressTimer.progressTintList = ColorStateList.valueOf(color(if (warn) R.color.mag else R.color.text))

        val roleColor = color(if (game.me.isMafia) R.color.mag else R.color.cyan)
        binding.btnMyRole.setBackgroundResource(if (game.me.isMafia) R.drawable.bg_role_chip_mafia else R.drawable.bg_role_chip)
        binding.txtMyRoleEn.setTextColor(roleColor)
        binding.txtMyRole.text = game.me.jobName
        binding.txtMyRole.setTextColor(roleColor)
    }

    /** 상단 참가자 줄. 누르면 정보 보기 다이얼로그 */
    private fun renderPlayers(game: GameEngine) {
        binding.playerRow.removeAllViews()
        game.seats.forEachIndexed { i, s ->
            val chip = ItemPlayerChipBinding.inflate(layoutInflater, binding.playerRow, false)
            chip.imgAvatar.setImageResource(sdImage(s.player.gender))
            chip.imgAvatar.setBackgroundResource(
                when {
                    i == game.meIndex -> if (game.me.isMafia) R.drawable.bg_avatar_mag else R.drawable.bg_avatar_cyan
                    game.me.isMafia && s.isMafia -> R.drawable.bg_avatar_team   // 마피아에게만 팀원이 보인다
                    else -> R.drawable.bg_avatar
                }
            )
            chip.txtOut.show(!s.alive)
            chip.root.alpha = if (s.alive) 1f else 0.5f
            chip.txtNick.text = s.nick
            chip.txtNick.setTextColor(color(if (i == game.meIndex) R.color.text else R.color.muted))
            val badge = when {
                game.rep == i -> R.string.badge_rep
                i in game.revealedReporter -> R.string.badge_reporter
                else -> 0
            }
            chip.txtBadge.show(badge != 0)
            if (badge != 0) chip.txtBadge.setText(badge)
            chip.root.setOnClickListener { showPlayerInfo(game, i) }
            binding.playerRow.addView(chip.root)
        }
    }

    // ---------- 대상 고르기 (대표 선출 · 밤 · 투표) ----------
    private fun renderPick(game: GameEngine) {
        val me = game.meIndex
        val alive = game.me.alive
        binding.groupPickMode.show(false)
        binding.txtPickSummary.show(false)
        binding.btnPickSecondary.show(false)
        binding.btnPickPrimary.show(alive)

        var candidates: List<Int> = emptyList()
        var selected: Int? = null
        var locked = false
        val onPick: (Int) -> Unit

        when (game.phase) {
            Phase.REP_VOTE -> {
                binding.txtPickGuide.setText(if (alive) R.string.guide_rep else R.string.guide_spectate)
                locked = me in game.repVotes
                candidates = game.aliveList().filter { it != me }
                selected = if (locked) game.repVotes[me] else pickSel
                binding.btnPickSecondary.show(alive && !locked)
                binding.btnPickPrimary.text = when {
                    locked -> getString(R.string.pick_done)
                    pickSel != null -> getString(R.string.rep_vote_for, game.seats[pickSel!!].nick)
                    else -> getString(R.string.game_vote_pick)
                }
                onPick = { pickSel = if (pickSel == it) null else it }
            }
            Phase.NIGHT -> {
                locked = me in game.nightDone
                val canKill = me in game.killers()
                val ability = game.actionTypeOf(me)
                if (canKill && ability != null) {
                    binding.groupPickMode.show(true)
                    binding.radioAbility.text = getString(abilityName(ability))
                } else killMode = canKill
                binding.txtPickGuide.text = when {
                    !alive -> getString(R.string.guide_spectate)
                    killMode && canKill -> getString(R.string.guide_kill)
                    ability != null -> getString(abilityGuide(ability))
                    game.me.job == "기자" -> getString(R.string.guide_report_odd)
                    else -> getString(R.string.guide_no_action)
                }
                if (killMode && canKill) {
                    candidates = game.killTargets()
                    selected = game.killVotes[me]
                } else if (ability != null) {
                    candidates = game.validTargets(me, ability)
                    selected = game.nightActions[me]?.target
                }
                // 고른 내용 요약
                val parts = mutableListOf<String>()
                game.killVotes[me]?.let { parts += getString(R.string.summary_kill, game.seats[it].nick) }
                game.nightActions[me]?.let { parts += getString(R.string.summary_ability, getString(abilityName(it.type)), game.seats[it.target].nick) }
                binding.txtPickSummary.show(parts.isNotEmpty())
                binding.txtPickSummary.text = parts.joinToString(" · ")
                binding.btnPickPrimary.setText(if (locked) R.string.pick_done else R.string.night_confirm)
                onPick = { t -> if (killMode && canKill) game.setKillVote(me, t) else game.setNightAction(me, t) }
            }
            Phase.VOTE -> {
                binding.txtPickGuide.text = if (alive) getString(R.string.game_vote_desc) else getString(R.string.guide_spectate)
                locked = me in game.votes
                candidates = game.aliveList().filter { it != me }
                selected = if (locked) game.votes[me] else pickSel
                binding.btnPickSecondary.show(alive && !locked)
                binding.btnPickPrimary.text = when {
                    locked -> getString(R.string.pick_done)
                    pickSel != null -> getString(R.string.game_vote_for, game.seats[pickSel!!].nick) +
                        if (game.voteWeight(me) + (if (useDouble) 1 else 0) > 1) getString(R.string.vote_weight, game.voteWeight(me) + (if (useDouble) 1 else 0)) else ""
                    else -> getString(R.string.game_vote_pick)
                }
                onPick = { pickSel = if (pickSel == it) null else it }
            }
            else -> {
                binding.txtPickGuide.text = ""
                onPick = {}
            }
        }
        binding.btnPickPrimary.alpha = if (locked) 0.55f else 1f
        binding.btnPickPrimary.isEnabled = !locked

        renderTargetGrid(game, if (alive) candidates else emptyList(), selected, enabled = alive && !locked, onPick = onPick)
        renderAugmentRow(game, locked)
    }

    /** 대상 카드: item_vote_card.xml 을 3열 GridLayout 에 */
    private fun renderTargetGrid(game: GameEngine, candidates: List<Int>, selected: Int?, enabled: Boolean, onPick: (Int) -> Unit) {
        val grid = binding.targetGrid
        grid.removeAllViews()
        for (i in candidates) {
            val s = game.seats[i]
            val card = ItemVoteCardBinding.inflate(layoutInflater, grid, false)
            card.imgCharacter.setImageResource(sdImage(s.player.gender))
            card.txtNick.text = s.nick
            card.root.isSelected = selected == i   // selector → 마젠타 테두리
            val tag = when {
                i == game.meIndex -> R.string.tag_you
                game.me.isMafia && s.isMafia -> R.string.tag_team
                game.rep == i -> R.string.badge_rep
                else -> 0
            }
            card.txtTag.show(tag != 0)
            if (tag != 0) {
                card.txtTag.setText(tag)
                card.txtTag.setTextColor(color(if (tag == R.string.tag_team) R.color.mag else R.color.cyan))
            }
            if (enabled) card.root.setOnClickListener {
                onPick(i)
                renderPick(game)
            }
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f))
            lp.width = 0
            lp.height = dp(118)
            lp.setMargins(dp(4), dp(4), dp(4), dp(4))
            grid.addView(card.root, lp)
        }
    }

    /** 이번 단계에 쓸 수 있는 내 증강 (밤: 소음기·방화벽·에너지 드링크 / 투표: 이중 투표권·매수) */
    private fun renderAugmentRow(game: GameEngine, locked: Boolean) {
        val me = game.meIndex
        val row = binding.augmentRow
        row.removeAllViews()
        val timing = when (game.phase) {
            Phase.NIGHT -> Augment.Timing.NIGHT
            Phase.VOTE -> Augment.Timing.VOTE
            else -> null
        }
        val usable = if (timing == null || !game.me.alive) emptyList()
        else game.ownedOf(me).distinct().map { AugmentRepo.get(it) }.filter { it.timing == timing }
        binding.txtAugmentLabel.show(usable.isNotEmpty())

        for (a in usable) {
            val item = ItemAugmentToggleBinding.inflate(layoutInflater, row, false)
            item.txtName.text = a.name
            item.txtDesc.text = a.desc
            val on = when (a.id) {
                AugmentId.DOUBLE_VOTE -> useDouble
                AugmentId.BRIBE -> bribeTarget != null
                else -> game.activeTonight[me]?.contains(a.id) == true
            }
            item.btnUse.isSelected = on
            item.btnUse.text = when {
                a.id == AugmentId.BRIBE && bribeTarget != null -> getString(R.string.augment_bribe_target, game.seats[bribeTarget!!].nick)
                a.id == AugmentId.TRACE_WIPE && on -> getString(R.string.augment_bribe_target, game.seats[game.augmentTargets[me] ?: me].nick)
                on -> getString(R.string.augment_using)
                else -> getString(R.string.augment_use)
            }
            if (!locked) item.btnUse.setOnClickListener {
                when {
                    a.id == AugmentId.DOUBLE_VOTE -> useDouble = !useDouble
                    a.id == AugmentId.BRIBE && bribeTarget != null -> bribeTarget = null
                    a.id == AugmentId.BRIBE -> return@setOnClickListener chooseBribeTarget(game)
                    a.id == AugmentId.TRACE_WIPE && !on -> return@setOnClickListener chooseWipeHouse(game)
                    a.id == AugmentId.OFFERING -> return@setOnClickListener chooseOffering(game)
                    else -> game.toggleNightAugment(me, a.id)
                }
                renderPick(game)
            }
            row.addView(item.root)
        }
    }

    /** [Ch10 목록 다이얼로그] 흔적 청소: 기록을 지울 집 고르기 */
    private fun chooseWipeHouse(game: GameEngine) {
        val targets = game.aliveList()
        AlertDialog.Builder(this)
            .setTitle(R.string.augment_wipe_title)
            .setItems(targets.map { game.seats[it].nick }.toTypedArray()) { _, which ->
                game.useTraceWipe(game.meIndex, targets[which])
                renderPick(game)
            }
            .setNegativeButton(R.string.dialog_close, null)
            .show()
    }

    /** [Ch10 목록 다이얼로그 두 번] 헌금: 넘길 증강 → 받을 팀원 */
    private fun chooseOffering(game: GameEngine) {
        val me = game.meIndex
        val gifts = game.giftable(me)
        val mates = game.giftTargets(me)
        if (gifts.isEmpty() || mates.isEmpty()) return toast(getString(R.string.augment_offering_none))
        AlertDialog.Builder(this)
            .setTitle(R.string.augment_offering_pick)
            .setItems(gifts.map { AugmentRepo.get(it).name }.toTypedArray()) { _, gi ->
                AlertDialog.Builder(this)
                    .setTitle(R.string.augment_offering_to)
                    .setItems(mates.map { game.seats[it].nick }.toTypedArray()) { _, mi ->
                        game.giveAugment(me, mates[mi], gifts[gi])
                        toast(getString(R.string.augment_offering_done, game.seats[mates[mi]].nick, AugmentRepo.get(gifts[gi]).name))
                        renderPick(game)
                    }
                    .setNegativeButton(R.string.dialog_close, null)
                    .show()
            }
            .setNegativeButton(R.string.dialog_close, null)
            .show()
    }

    /** [Ch10 목록 다이얼로그] 매수 대상 고르기 — setItems() */
    private fun chooseBribeTarget(game: GameEngine) {
        val targets = game.aliveList()
        AlertDialog.Builder(this)
            .setTitle(R.string.augment_bribe_title)
            .setItems(targets.map { game.seats[it].nick }.toTypedArray()) { _, which ->
                bribeTarget = targets[which]
                renderPick(game)
            }
            .setNegativeButton(R.string.dialog_close, null)
            .show()
    }

    // ---------- 아침: 공지 + 증강 3택1 ----------
    private fun renderMorning(game: GameEngine) {
        val me = game.meIndex
        val list = binding.reportList
        list.removeAllViews()
        game.morningPublic.forEach { addSysCard(list, it, private = false) }
        game.morningPrivate[me].orEmpty().forEach { addSysCard(list, it, private = true) }

        val offers = game.offers[me].orEmpty()
        val pickedId = game.picked[me]
        binding.txtOfferTitle.show(offers.isNotEmpty())
        binding.offerList.removeAllViews()
        offers.forEachIndexed { k, id ->
            val a = AugmentRepo.get(id)
            val card = ItemAugmentCardBinding.inflate(layoutInflater, binding.offerList, false)
            card.root.setBackgroundResource(
                when (a.grade) {
                    Grade.COMMON -> R.drawable.bg_item_common
                    Grade.RARE -> R.drawable.bg_item_rare
                    Grade.SPECIAL -> R.drawable.bg_item_special
                }
            )
            card.txtGrade.text = a.grade.label
            card.txtGrade.setTextColor(color(a.grade.colorRes))
            card.diamond.backgroundTintList = ColorStateList.valueOf(color(a.grade.colorRes))
            card.txtName.text = a.name
            card.txtUses.setText(if (a.uses == Augment.Uses.ONCE) R.string.augment_once else R.string.augment_persist)
            card.txtDesc.text = a.desc
            card.root.alpha = if (pickedId == null || pickedId == id) 1f else 0.35f
            if (pickedId == null) card.root.setOnClickListener {
                game.pick(me, id)
                renderMorning(game)
                checkEarlyEnd()
            }
            val lp = card.root.layoutParams as android.widget.LinearLayout.LayoutParams
            if (k > 0) lp.marginStart = dp(8)
            binding.offerList.addView(card.root, lp)
        }
        binding.txtOfferInfo.text = when {
            !game.me.alive -> getString(R.string.guide_spectate)
            pickedId != null -> getString(R.string.morning_picked, AugmentRepo.get(pickedId).name)
            else -> getString(R.string.morning_pick_hint)
        }
    }

    // ---------- 채팅 ----------
    private fun currentChannel(game: GameEngine): Channel? = when {
        tab == 1 && game.me.alive -> Channel.MAFIA
        tab == 1 -> Channel.DEAD
        game.phase.isTalk -> Channel.PUBLIC
        else -> null
    }

    private fun renderChat(game: GameEngine) {
        val channel = currentChannel(game) ?: Channel.PUBLIC
        val msgs = when (channel) {
            Channel.PUBLIC -> game.publicMsgs
            Channel.MAFIA -> game.mafiaMsgs
            Channel.DEAD -> game.deadMsgs
        }
        val box = binding.chatList
        box.removeAllViews()
        binding.chatScroll.setBackgroundColor(color(if (channel == Channel.MAFIA) R.color.maf_chat_bg else R.color.nav_bg))
        if (msgs.isEmpty()) {
            val (label, body) = if (channel == Channel.DEAD) R.string.game_dead_channel_label to R.string.game_dead_channel
            else R.string.game_mafia_channel_label to R.string.game_mafia_channel
            val b = ItemSysCardBinding.inflate(layoutInflater, box, false)
            b.root.setBackgroundResource(R.drawable.bg_sys_mag)
            b.txtLabel.setText(label)
            b.txtLabel.setTextColor(color(R.color.mag))
            b.txtMessage.setText(body)
            box.addView(b.root)
        }
        msgs.forEach { m -> if (m.notice != null) addSysCard(box, m.notice, private = false) else addBubble(game, m, channel) }

        val canSend = game.channelFor(game.meIndex) == channel
        binding.editChat.isEnabled = canSend
        binding.editChat.setHint(
            when {
                !canSend -> R.string.game_hint_readonly
                channel == Channel.MAFIA -> R.string.game_hint_mafia
                channel == Channel.DEAD -> R.string.game_hint_dead_chat
                else -> R.string.game_hint_chat
            }
        )
        binding.editChat.setBackgroundResource(if (channel == Channel.MAFIA) R.drawable.bg_input_mafia else R.drawable.bg_input_chat)
        updateSendButton(game)
        binding.chatScroll.post { binding.chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun addBubble(game: GameEngine, m: Msg, channel: Channel) {
        val s = game.seats[m.who]
        val maf = channel == Channel.MAFIA
        if (m.who == game.meIndex) {
            val b = ItemChatMeBinding.inflate(layoutInflater, binding.chatList, false)
            b.txtName.text = getString(R.string.game_me_suffix, s.nick)
            b.txtName.setTextColor(color(if (game.me.isMafia) R.color.mag else R.color.cyan))
            b.txtMessage.text = m.text
            b.txtMessage.setBackgroundResource(if (maf) R.drawable.bg_bubble_maf_me else R.drawable.bg_bubble_me)
            b.imgAvatar.setImageResource(sdImage(s.player.gender))
            b.imgAvatar.setBackgroundResource(if (game.me.isMafia) R.drawable.bg_avatar_mag else R.drawable.bg_avatar_cyan)
            binding.chatList.addView(b.root)
        } else {
            val b = ItemChatOtherBinding.inflate(layoutInflater, binding.chatList, false)
            b.txtName.text = if (game.rep == m.who) getString(R.string.chat_rep_suffix, s.nick) else s.nick
            b.txtName.setTextColor(color(if (maf) R.color.maf_name else R.color.sub))
            b.txtMessage.text = m.text
            b.txtMessage.setBackgroundResource(if (maf) R.drawable.bg_bubble_maf_other else R.drawable.bg_bubble_other)
            b.imgAvatar.setImageResource(sdImage(s.player.gender))
            binding.chatList.addView(b.root)
        }
    }

    /** 공지 카드 (전체 공지 = 호박색/청록색, 개인 알림 = 마젠타) */
    private fun addSysCard(parent: android.widget.LinearLayout, n: Notice, private: Boolean) {
        val body = text.of(n) ?: return
        val b = ItemSysCardBinding.inflate(layoutInflater, parent, false)
        val (label, bg, c) = when {
            private -> Triple(R.string.label_private, R.drawable.bg_sys_mag, R.color.mag)
            n is Notice.Broadcast -> Triple(R.string.game_broadcast_label, R.drawable.bg_sys_amber, R.color.amber)
            n is Notice.Death || n is Notice.Ejected || n is Notice.Win || n is Notice.Scoop || n is Notice.BribeUsed ->
                Triple(R.string.label_announce, R.drawable.bg_sys_amber, R.color.amber)
            else -> Triple(R.string.game_system_label, R.drawable.bg_sys_cyan, R.color.cyan)
        }
        b.root.setBackgroundResource(bg)
        b.txtLabel.setText(label)
        b.txtLabel.setTextColor(color(c))
        b.txtMessage.text = body
        parent.addView(b.root)
    }

    private fun updateSendButton(game: GameEngine) {
        val limit = game.chatLimit(game.meIndex)
        val len = binding.editChat.text.length
        binding.txtChatCount.text = getString(R.string.game_chat_count_limit, len, limit)
        binding.btnSend.isEnabled = binding.editChat.isEnabled && binding.editChat.text.isNotBlank() && len <= limit
        binding.btnSend.setBackgroundResource(if (currentChannel(game) == Channel.MAFIA) R.drawable.btn_mag else R.drawable.btn_cyan)
    }

    // ---------- 방출 연출 · 종료 ----------
    private fun renderEject(game: GameEngine) {
        val r = binding.ejectOverlay
        val e = game.lastEject ?: return
        val out = e.out?.let { game.seats[it] }
        val c = color(if (out == null) R.color.muted else if (e.robot) R.color.mag else R.color.cyan)
        r.txtLabel.setText(if (out != null) R.string.result_eject_en else R.string.result_none_en)
        r.txtLabel.setTextColor(c)
        r.outCard.show(out != null)
        if (out != null) {
            r.outCard.setBackgroundResource(if (e.robot) R.drawable.bg_role_card_mafia else R.drawable.bg_role_card)
            r.imgOut.setImageResource(sdImage(out.player.gender))
        }
        r.txtWho.text = if (out != null) getString(R.string.result_who, out.nick) else getString(R.string.result_tie)
        r.txtVerdict.setText(if (out == null) R.string.result_none else if (e.robot) R.string.result_robot else R.string.result_human)
        r.txtVerdict.setShadowLayer(22f, 0f, 0f, c)
        val parts = mutableListOf<String>()
        if (e.out != null) parts += getString(R.string.result_votes, e.tally[e.out])
        if (e.abstain > 0) parts += getString(R.string.result_abstain, e.abstain)
        if (e.bribeUsed) parts += getString(R.string.result_bribe)
        if (e.out == game.meIndex) parts += getString(R.string.result_me_out)
        r.txtTally.text = parts.joinToString(" · ")
        r.btnNext.setText(if (game.winner != null) R.string.result_see_end else R.string.result_to_night)
        r.btnNext.show(!isGuest)   // 다음 단계로는 방장만 넘긴다
    }

    private fun grantReward(game: GameEngine, winner: Team) =
        AppState.lastReward ?: AppState.recordGame(game.me.team == winner, game.me.team, game.me.alive).also {
            AppState.lastReward = it
            AccountStore.saveState(this)
            AccountStore.setInGame(this, false)   // 끝까지 마쳤으니 탈주 아님
        }

    /**
     * 사망 후 나가기.
     *  - 혼자(AI 와) 하는 판: 남은 판을 끝까지 진행해 전적 · 경험치를 반영하고 로비로
     *  - 방장이고 다른 사람이 있다: 모두에게 판이 중단된다 (보상 · 벌칙 없음)
     *  - 참가자: 탈주로 처리 (5분 참가 금지, 보상 없음)
     */
    private fun confirmDeadLeave(game: GameEngine) {
        val builder = AlertDialog.Builder(this).setTitle(R.string.dead_leave_title).setNegativeButton(R.string.dialog_cancel, null)
        when {
            isGuest -> builder
                .setMessage(R.string.dead_leave_guest_message)
                .setPositiveButton(R.string.dead_leave_guest_ok) { _, _ ->
                    timer?.cancel()
                    handler.removeCallbacksAndMessages(null)
                    AccountStore.desert(this)
                    toast(getString(R.string.toast_deserted))
                    AppState.leaveRoom()
                    finish()
                }
            game.humans.any { it != game.meIndex } -> builder
                .setMessage(R.string.dead_leave_host_message)
                .setPositiveButton(R.string.dead_leave_host_ok) { _, _ ->
                    timer?.cancel()
                    handler.removeCallbacksAndMessages(null)
                    AccountStore.setInGame(this, false)
                    AppState.leaveRoom()   // 방장 권한은 다른 사람에게 넘어가고, 남은 사람들의 화면에는 '중단' 이 알려진다
                    finish()
                }
            else -> builder
                .setMessage(R.string.dead_leave_message)
                .setPositiveButton(R.string.leave_ok) { _, _ ->
                    timer?.cancel()
                    handler.removeCallbacksAndMessages(null)
                    game.playToEnd()
                    val reward = game.winner?.let { grantReward(game, it) }
                    if (reward != null) {
                        toast(getString(if (reward.win) R.string.dead_leave_win else R.string.dead_leave_lose, reward.exp))
                    }
                    AppState.leaveRoom()
                    finish()
                }
        }
        builder.show()
    }

    private fun renderEnd(game: GameEngine) {
        val e = binding.endOverlay
        val w = game.winner ?: return
        val c = color(if (w == Team.CITIZEN) R.color.cyan else R.color.mag)
        e.txtWinEn.setText(if (w == Team.CITIZEN) R.string.end_citizen_en else R.string.end_mafia_en)
        e.txtWinEn.setTextColor(c)
        e.txtWin.setText(if (w == Team.CITIZEN) R.string.result_citizen_win else R.string.result_mafia_win)
        e.txtWin.setShadowLayer(22f, 0f, 0f, c)
        e.txtMyResult.setText(if (game.me.team == w) R.string.end_you_win else R.string.end_you_lose)

        // 경험치 · 레벨업 보상 — 판이 끝날 때 한 번만 지급하고 기기에 저장
        val reward = grantReward(game, w)
        e.txtRewardExp.text = getString(R.string.end_reward_exp, reward.exp)
        e.txtRewardDetail.text = getString(
            R.string.end_reward_detail, LevelRules.EXP_PLAY,
            if (reward.win) LevelRules.EXP_WIN else 0, if (reward.survived) LevelRules.EXP_SURVIVE else 0
        )
        val r = reward.result
        e.txtRewardLevel.text = if (r.levelsGained > 0) getString(R.string.end_level_up, r.level, r.coins)
        else getString(R.string.end_level_now, r.level, LevelRules.expToNext(r.level) - r.exp)
        e.txtRewardLevel.setTextColor(color(if (r.levelsGained > 0) R.color.amber else R.color.sub))

        e.roleList.removeAllViews()
        game.seats.forEachIndexed { i, s ->
            val item = ItemEndRoleBinding.inflate(layoutInflater, e.roleList, false)
            item.imgAvatar.setImageResource(sdImage(s.player.gender))
            item.imgAvatar.setBackgroundResource(if (s.isMafia) R.drawable.bg_avatar_mag else R.drawable.bg_avatar_cyan)
            item.txtNick.text = if (i == game.meIndex) getString(R.string.game_me_suffix, s.nick) else s.nick
            item.txtName.text = s.player.name
            item.txtJob.text = getString(R.string.end_role_job, getString(if (s.isMafia) R.string.team_mafia else R.string.team_citizen), s.jobName)
            item.txtJob.setTextColor(color(if (s.isMafia) R.color.mag else R.color.cyan))
            item.txtAlive.setText(if (s.alive) R.string.end_alive else R.string.end_dead)
            e.roleList.addView(item.root)
        }
    }

    // ================= 다이얼로그 [Ch10 AlertDialog] =================

    /** 참가자 정보 보기 — 게임 중에는 정보 보기 / 나가기만 */
    private fun showPlayerInfo(game: GameEngine, i: Int) {
        val s = game.seats[i]
        val lines = mutableListOf<String>()
        lines += getString(if (s.alive) R.string.info_alive else R.string.info_dead)
        game.ejectedRobot[i]?.let { lines += getString(if (it) R.string.info_ejected_robot else R.string.info_ejected_human) }
        if (game.rep == i) lines += getString(R.string.info_rep)
        if (i in game.revealedReporter) lines += getString(R.string.info_reporter)
        if (i in game.revealedJob) lines += getString(R.string.info_dog_tag, s.jobName)
        if (i == game.meIndex || (game.me.isMafia && s.isMafia)) lines += getString(R.string.info_job, s.jobName)
        AlertDialog.Builder(this)
            .setTitle(if (i == game.meIndex) getString(R.string.game_me_suffix, s.nick) else s.nick)
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton(R.string.dialog_close, null)
            .show()
    }

    /** 내 역할 · 보유 증강 · 지금까지 받은 개인 알림 */
    private fun showMyRoleDialog(game: GameEngine) {
        val me = game.me
        val job = GameData.jobOf(me)
        val owned = game.ownedOf(game.meIndex).map { AugmentRepo.get(it).name }
        val notes = game.history[game.meIndex].orEmpty().mapNotNull { text.of(it) }
        val msg = buildString {
            append(getString(R.string.role_ability)).append(" — ").append(job.ability).append("\n\n")
            append(getString(R.string.role_note)).append(" — ").append(job.note).append("\n\n")
            append(getString(R.string.my_augments_title)).append("\n")
            append(if (owned.isEmpty()) getString(R.string.none) else owned.joinToString(", ")).append("\n\n")
            append(getString(R.string.my_notes_title)).append("\n")
            append(if (notes.isEmpty()) getString(R.string.none) else notes.joinToString("\n• ", prefix = "• "))
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.my_role_title, getString(if (me.isMafia) R.string.team_mafia else R.string.team_citizen), me.jobName))
            .setMessage(msg)
            .setPositiveButton(R.string.dialog_close, null)
            .show()
    }

    // ================= 밤 능력 이름 · 안내 =================
    private fun abilityName(t: ActionType) = when (t) {
        ActionType.INVESTIGATE -> R.string.ability_investigate
        ActionType.PROTECT -> R.string.ability_protect
        ActionType.REPORT -> R.string.ability_report
        ActionType.WATCH -> R.string.ability_watch
        ActionType.JAM -> R.string.ability_jam
        ActionType.FORGE -> R.string.ability_forge
    }

    private fun abilityGuide(t: ActionType) = when (t) {
        ActionType.INVESTIGATE -> R.string.guide_investigate
        ActionType.PROTECT -> R.string.guide_protect
        ActionType.REPORT -> R.string.guide_report
        ActionType.WATCH -> R.string.guide_watch
        ActionType.JAM -> R.string.guide_jam
        ActionType.FORGE -> R.string.guide_forge
    }

    override fun onDestroy() {
        GameSession.detach(sessionListener)
        botTalker?.cancel()
        timer?.cancel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
