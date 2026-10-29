package com.pgh.ghosttable.data

import android.content.Context

/**
 * 이 기기에 만든 계정(닉네임 · 성별)을 저장한다.
 * 성별은 가입할 때 한 번 정하면 바꿀 수 없으므로, 다음 로그인부터는 저장된 값을 그대로 쓴다.
 *
 * SharedPreferences = 앱 안에 작은 값(키-값)을 파일로 저장하는 안드로이드 기본 기능.
 * Firebase 를 붙이면 계정 정보는 서버(users/{uid})로 옮긴다.
 */
object AccountStore {

    private const val FILE = "account"
    private const val KEY_NICK = "nick"
    private const val KEY_GENDER = "gender"

    data class Account(val nick: String, val gender: Gender)

    /** 저장된 계정 (없으면 null) */
    fun load(context: Context): Account? {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val nick = prefs.getString(KEY_NICK, null) ?: return null
        val gender = prefs.getString(KEY_GENDER, null)?.let { runCatching { Gender.valueOf(it) }.getOrNull() } ?: return null
        return Account(nick, gender)
    }

    /** 처음 가입할 때 한 번만 저장한다 */
    fun save(context: Context, nick: String, gender: Gender) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY_NICK, nick)
            .putString(KEY_GENDER, gender.name)
            .apply()
    }
}
