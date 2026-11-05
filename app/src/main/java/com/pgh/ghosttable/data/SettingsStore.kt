package com.pgh.ghosttable.data

import android.content.Context

/**
 * 기기 설정(배경음 · 효과음 · 진동)을 SharedPreferences 에 저장한다.
 * 계정과 상관없는 기기 설정이라 AccountStore 와 다른 파일에 둔다.
 * 테스트용 설정(진영 고정 · 진행 속도)은 저장하지 않는다.
 */
object SettingsStore {

    private const val FILE = "settings"
    private const val KEY_BGM = "bgm"
    private const val KEY_SFX = "sfx"
    private const val KEY_VIBRATE = "vibrate"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun load(context: Context) {
        val p = prefs(context)
        AppState.bgm = p.getInt(KEY_BGM, AppState.bgm)
        AppState.sfx = p.getInt(KEY_SFX, AppState.sfx)
        AppState.vibrate = p.getBoolean(KEY_VIBRATE, AppState.vibrate)
    }

    fun save(context: Context) {
        prefs(context).edit()
            .putInt(KEY_BGM, AppState.bgm)
            .putInt(KEY_SFX, AppState.sfx)
            .putBoolean(KEY_VIBRATE, AppState.vibrate)
            .apply()
    }
}
