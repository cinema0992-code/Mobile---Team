package com.pgh.ghosttable.ui.role

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import com.pgh.ghosttable.databinding.ActivityRoleBinding
import com.pgh.ghosttable.databinding.ItemTeammateBinding
import com.pgh.ghosttable.ui.common.applySystemBarPadding
import com.pgh.ghosttable.ui.common.color
import com.pgh.ghosttable.ui.common.loadAugments
import com.pgh.ghosttable.ui.common.show
import com.pgh.ghosttable.ui.game.GameActivity

/** 06 역할 배정 */
class RoleActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRoleBinding
    private val handler = Handler(Looper.getMainLooper())

    private val session get() = AppState.role
    private var teamRevealed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityRoleBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()

        if (session != null) AccountStore.setInGame(this, true)   // 이제부터 앱을 끄면 탈주

        // 연출이 끝나 직업 이름이 나온 뒤에만 넘어갈 수 있다
        binding.phaseTeam.setOnClickListener { if (teamRevealed) setPhase(RolePhase.JOB) }
        binding.btnConfirm.setOnClickListener {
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

    // ④ 다른 플레이어 확인 대기 (0.26초마다 1명씩 확인한 것처럼). 전원이 확인하면 자동으로 게임 시작
    private fun renderWait(rs: RoleSession) {
        val total = rs.seats.size
        val done = rs.confirmed >= total
        binding.txtWaitEn.setText(if (done) R.string.role_ready_en else R.string.role_waiting_en)
        binding.txtWait.setText(if (done) R.string.role_ready else R.string.role_waiting)
        binding.progressWait.max = total
        binding.progressWait.progress = rs.confirmed
        binding.txtWaitCount.text = getString(R.string.role_progress, rs.confirmed, total)
        if (done) {
            handler.postDelayed({ enterGame() }, 900)
        } else handler.postDelayed({
            AppState.role = session?.let { it.copy(confirmed = it.confirmed + 1) }
            render()
        }, 260)
    }

    private fun enterGame() {
        if (session == null) return
        loadAugments()          // assets/augments.json
        AppState.startGame()    // 게임 엔진 생성 → 첫날 아침 대표 선출부터
        startActivity(Intent(this, GameActivity::class.java))
        finish()   // 게임 화면에서 뒤로 가도 역할 배정으로 돌아오지 않게
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
