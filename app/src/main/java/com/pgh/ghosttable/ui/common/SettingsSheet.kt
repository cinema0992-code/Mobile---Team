package com.pgh.ghosttable.ui.common

import android.widget.SeekBar
import androidx.appcompat.app.AlertDialog
import com.pgh.ghosttable.R
import com.pgh.ghosttable.data.AccountStore
import com.pgh.ghosttable.data.AppState
import com.pgh.ghosttable.data.SettingsStore
import com.pgh.ghosttable.data.Team
import com.pgh.ghosttable.databinding.SheetSettingsBinding

/**
 * 설정 시트의 동작을 담당하는 클래스.
 * 타이틀·로비 두 화면이 같은 시트를 쓰므로 처리 코드를 별도 클래스로 분리했다.
 * [Ch8 이벤트 구현법 ③ 별도 클래스로 분리 — 여러 곳에서 재사용]
 */
class SettingsSheet(private val b: SheetSettingsBinding, private val onSignedOut: () -> Unit = {}) {

    val isOpen get() = b.root.visibility == android.view.View.VISIBLE

    init {
        SettingsStore.load(b.root.context)       // 저장된 설정 불러오기 (타이틀 · 로비가 처음 열릴 때)
        b.root.setOnClickListener { close() }   // 어두운 바깥을 누르면 닫힘
        b.btnClose.setOnClickListener { close() }
        b.btnResetAccount.setOnClickListener { confirmReset() }
        b.btnLogout.setOnClickListener { confirmLogout() }

        // [Ch8 익명 객체] SeekBar 리스너는 메서드가 3개라 람다 대신 object 로 구현
        b.seekBgm.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                AppState.bgm = progress
                b.txtBgm.text = progress.toString()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        b.seekSfx.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                AppState.sfx = progress
                b.txtSfx.text = progress.toString()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // [Ch8 SAM 람다] 체크 상태가 바뀔 때
        b.switchVibrate.setOnCheckedChangeListener { _, checked -> AppState.vibrate = checked }

        b.groupTeam.setOnCheckedChangeListener { _, checkedId ->
            AppState.forceTeam = when (checkedId) {
                R.id.radioCitizen -> Team.CITIZEN
                R.id.radioMafia -> Team.MAFIA
                else -> null
            }
        }
        b.groupSpeed.setOnCheckedChangeListener { _, checkedId ->
            AppState.testSpeed = if (checkedId == R.id.radioSpeedFast) 4 else 1
        }
    }

    fun open() {
        // 저장된 값으로 화면을 채운 뒤 보여 준다
        b.seekBgm.progress = AppState.bgm
        b.seekSfx.progress = AppState.sfx
        b.txtBgm.text = AppState.bgm.toString()
        b.txtSfx.text = AppState.sfx.toString()
        b.switchVibrate.isChecked = AppState.vibrate
        b.groupTeam.check(
            when (AppState.forceTeam) {
                Team.CITIZEN -> R.id.radioCitizen
                Team.MAFIA -> R.id.radioMafia
                null -> R.id.radioRandom
            }
        )
        b.groupSpeed.check(if (AppState.testSpeed > 1) R.id.radioSpeedFast else R.id.radioSpeedNormal)
        b.btnResetAccount.show(AccountStore.load(b.root.context) != null)
        b.btnLogout.show(AppState.nick.isNotBlank())
        b.root.show(true)
    }

    /** [Ch10 AlertDialog] 되돌릴 수 없으므로 한 번 더 묻는다 */
    private fun confirmReset() {
        val context = b.root.context
        AlertDialog.Builder(context)
            .setTitle(R.string.reset_title)
            .setMessage(R.string.reset_message)
            .setPositiveButton(R.string.reset_ok) { _, _ ->
                AccountStore.reset(context)
                close()
                context.toast(context.getString(R.string.toast_reset_done))
                onSignedOut()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun confirmLogout() {
        AlertDialog.Builder(b.root.context)
            .setTitle(R.string.logout_title)
            .setMessage(R.string.logout_message)
            .setPositiveButton(R.string.logout) { _, _ ->
                AccountStore.logout(b.root.context)
                close()
                onSignedOut()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    /** 닫을 때 설정을 저장한다 */
    fun close() {
        SettingsStore.save(b.root.context)
        b.root.show(false)
    }
}
