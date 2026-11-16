package com.pgh.ghosttable.ui.role

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.animation.AnimationUtils
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.pgh.ghosttable.R
import com.pgh.ghosttable.data.AccountStore
import com.pgh.ghosttable.data.AppState
import com.pgh.ghosttable.data.GameData
import com.pgh.ghosttable.data.RolePhase
import com.pgh.ghosttable.data.RoleSession
import com.pgh.ghosttable.data.remote.GameSession
import com.pgh.ghosttable.databinding.ActivityRoleBinding
import com.pgh.ghosttable.databinding.ItemTeammateBinding
import com.pgh.ghosttable.ui.common.applySystemBarPadding
import com.pgh.ghosttable.ui.common.color
import com.pgh.ghosttable.ui.common.loadAugments
import com.pgh.ghosttable.ui.common.show
import com.pgh.ghosttable.ui.common.toast
import com.pgh.ghosttable.ui.game.GameActivity

/** 06 역할 배정 */
class RoleActivity : AppCompatActivity() {

    private companion object {
        const val CONFIRM_TIMEOUT_MS = 45_000L   // 방장은 이만큼 기다려도 확인 안 한 사람이 있으면 그냥 시작한다
    }

    private lateinit var binding: ActivityRoleBinding
    private val handler = Handler(Looper.getMainLooper())

    private val session get() = AppState.role
    private var teamRevealed = false
    private var waitStartedAt = 0L

    /** 방장이 나가거나 방이 사라져서 이 판이 중단되면 대기실(또는 로비)로 돌아간다 */
    private val sessionListener = object : GameSession.Listener {
        override fun onAborted() {
            AccountStore.setInGame(this@RoleActivity, false)   // 중단된 판이라 탈주가 아니다
            toast(getString(if (AppState.room == null) R.string.toast_game_aborted_room else R.string.toast_game_aborted))
            AppState.exitGame()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityRoleBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()

        if (session != null) AccountStore.setInGame(this, true)   // 이제부터 앱을 끄면 탈주
        GameSession.attach(sessionListener)

        // 연출이 끝나 직업 이름이 나온 뒤에만 넘어갈 수 있다
        binding.phaseTeam.setOnClickListener { if (teamRevealed) setPhase(RolePhase.JOB) }
        binding.btnConfirm.setOnClickListener {
            GameSession.confirmRole()   // 서버에 '확인했어요' 를 알린다
            AppState.role = session?.copy(phase = RolePhase.WAIT, confirmed = 1)
            render()
        }

        // 역할 배정 중에는 뒤로 갈 수 없다
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {}
        })

        render()
    }

    private fun setPhase(phase: RolePhase) {
        AppState.role = session?.copy(phase = phase)
        render()
    }

    private fun render() {
        val rs = session ?: run { finish(); return }
        handler.removeCallbacksAndMessages(null)
        binding.phaseShuffle.show(rs.phase == RolePhase.SHUFFLE)
        binding.phaseTeam.show(rs.phase == RolePhase.TEAM)
        binding.phaseJob.show(rs.phase == RolePhase.JOB)
        binding.phaseWait.show(rs.phase == RolePhase.WAIT)
        when (rs.phase) {
            RolePhase.SHUFFLE -> renderShuffle(rs)
            RolePhase.TEAM -> renderTeam(rs)
            RolePhase.JOB -> renderJob(rs)
            RolePhase.WAIT -> renderWait(rs)
        }
    }

    // ① 판독: 직업 이름이 0.09초마다 바뀌고, 1.7초 뒤 진영 공개로
    private fun renderShuffle(rs: RoleSession) {
        binding.txtScanDesc.text = getString(R.string.role_scan_desc, rs.seats.size)
        binding.scanLine.startAnimation(AnimationUtils.loadAnimation(this, R.anim.scan))
        var tick = 0
        val ticker = object : Runnable {
            override fun run() {
                binding.txtScanName.text = GameData.scanNames[tick % GameData.scanNames.size]
                binding.progressScan.progress = (tick * 100 / 18).coerceAtMost(100)
                tick++
                if (tick <= 19) handler.postDelayed(this, 90) else {
                    binding.scanLine.clearAnimation()
                    setPhase(RolePhase.TEAM)
                }
            }
        }
        handler.post(ticker)
    }

    // ② 진영 공개
    private fun renderTeam(rs: RoleSession) {
        val me = rs.me
        val accent = color(if (me.isMafia) R.color.mag else R.color.cyan)
        binding.teamGlow.setBackgroundResource(if (me.isMafia) R.drawable.glow_mag else R.drawable.glow_cyan)
        binding.imgRoleIcon.setImageResource(GameData.jobOf(me).icon)

        val (en, title, desc) = when {
            !me.isMafia -> Triple(R.string.role_citizen_en, R.string.role_citizen, R.string.role_citizen_desc)
            me.isZealot -> Triple(R.string.role_zealot_en, R.string.role_zealot, R.string.role_zealot_desc)
            else -> Triple(R.string.role_robot_en, R.string.role_robot, R.string.role_robot_desc)
        }
        binding.txtTeamEn.setText(en)
        binding.txtTeamEn.setTextColor(accent)
        binding.txtTeam.setText(title)
        binding.txtTeam.setShadowLayer(24f, 0f, 0f, accent)
        binding.txtTeamDesc.setText(desc)
        binding.txtTapEn.setTextColor(accent)
        binding.txtRevealJob.text = me.jobName
        binding.txtRevealJob.setShadowLayer(20f, 0f, 0f, accent)
        playTeamReveal()
    }

    /** 아이콘만 먼저 보여 주고 → 살짝 아래로 내려간 뒤 → 직업 이름 · 진영 설명이 나타난다 */
    private fun playTeamReveal() {
        val icon = binding.imgRoleIcon
        val texts = listOf(binding.txtRevealJob, binding.teamTextBlock, binding.teamTapBlock)
        teamRevealed = false
        texts.forEach { it.alpha = 0f }
        icon.alpha = 0f
        icon.translationY = 0f
        icon.scaleX = 0.8f
        icon.scaleY = 0.8f
        icon.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(400)
        handler.postDelayed({
            icon.animate().translationY(resources.getDimension(R.dimen.role_icon_drop)).setDuration(350)
        }, 1300)
        handler.postDelayed({
            texts.forEach { it.animate().alpha(1f).setDuration(350) }
            binding.txtTap.startAnimation(AnimationUtils.loadAnimation(this, R.anim.blink))
            teamRevealed = true
        }, 1700)
    }

    // ③ 직업 카드
    private fun renderJob(rs: RoleSession) {
        binding.txtTap.clearAnimation()
        val me = rs.me
        val job = GameData.jobOf(me)
        val maf = me.isMafia
        val accent = color(if (maf) R.color.mag else R.color.cyan)

        binding.txtCardLabel.setTextColor(accent)
        binding.roleCard.setBackgroundResource(if (maf) R.drawable.bg_role_card_mafia else R.drawable.bg_role_card)
        binding.cardTop.setBackgroundColor(color(if (maf) R.color.role_mafia_bg else R.color.role_citizen_bg))
        binding.imgJobIcon.setImageResource(job.icon)
        binding.txtTeamTag.setText(if (maf) R.string.role_team_mafia else R.string.role_team_citizen)
        binding.txtTeamTag.backgroundTintList = ColorStateList.valueOf(accent)
        binding.txtJob.text = me.jobName
        binding.txtJobEn.text = job.en
        binding.txtAbility.text = job.ability
        binding.txtNote.text = job.note
        binding.txtNick.text = me.nick
        binding.txtWin.setText(if (maf) R.string.role_win_mafia else R.string.role_win_citizen)
        binding.txtWin.setTextColor(accent)
        binding.btnConfirm.setBackgroundResource(if (maf) R.drawable.btn_mag else R.drawable.btn_cyan)

        // 마피아라면 팀원 목록을 보여 준다
        binding.teammates.show(maf)
        binding.teammateList.removeAllViews()
        if (maf) {
            rs.seats.filterIndexed { i, s -> s.isMafia && i != rs.meIndex }.forEach { s ->
                val row = ItemTeammateBinding.inflate(layoutInflater, binding.teammateList, false)
                row.txtNick.text = s.nick
                row.txtJob.text = s.jobName
                binding.teammateList.addView(row.root)
            }
        }
    }

    // ④ 다른 플레이어 확인 대기. 사람은 서버에서 '확인했어요' 가 올 때, AI 는 처음부터 확인한 것으로 센다.
    //    방장: 모두 확인하면(또는 45초가 지나면) 자동으로 게임 시작 / 참가자: 방장이 게임을 시작하면 들어간다
    private fun renderWait(rs: RoleSession) {
        val total = rs.seats.size
        if (waitStartedAt == 0L) waitStartedAt = SystemClock.elapsedRealtime()
        val done = rs.confirmed >= total
        binding.txtWaitEn.setText(if (done) R.string.role_ready_en else R.string.role_waiting_en)
        binding.txtWait.setText(if (done) R.string.role_ready else R.string.role_waiting)
        binding.progressWait.max = total
        binding.progressWait.progress = rs.confirmed
        binding.txtWaitCount.text = getString(R.string.role_progress, rs.confirmed, total)
        if (done) handler.postDelayed({ tryEnterGame() }, 900) else handler.postDelayed({ stepWait() }, 260)
    }

    /** 0.26초마다 한 칸씩 채운다 (서버에서 확인된 인원까지) */
    private fun stepWait() {
        val rs = session ?: return
        val total = rs.seats.size
        val real = GameSession.confirmedCount(total)
        val timedOut = !GameSession.isGuest && SystemClock.elapsedRealtime() - waitStartedAt > CONFIRM_TIMEOUT_MS
        val next = when {
            timedOut || (GameSession.isGuest && GameSession.guestStarted) -> total   // 방장이 이미 시작했다
            rs.confirmed < real -> rs.confirmed + 1
            else -> rs.confirmed
        }
        if (next != rs.confirmed) AppState.role = rs.copy(confirmed = next)
        render()
    }

    private fun tryEnterGame() {
        if (session == null) return
        if (GameSession.isGuest && !GameSession.guestStarted) {   // 방장이 시작하기를 기다린다
            handler.postDelayed({ tryEnterGame() }, 300)
            return
        }
        enterGame()
    }

    private fun enterGame() {
        if (session == null) return
        loadAugments()          // assets/augments.json
        AppState.startGame()    // 게임 엔진 생성 → 첫날 아침 대표 선출부터
        startActivity(Intent(this, GameActivity::class.java))
        finish()   // 게임 화면에서 뒤로 가도 역할 배정으로 돌아오지 않게
    }

    override fun onDestroy() {
        GameSession.detach(sessionListener)
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
