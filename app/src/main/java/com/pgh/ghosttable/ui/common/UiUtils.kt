package com.pgh.ghosttable.ui.common

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import android.widget.Toast
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.pgh.ghosttable.R
import com.pgh.ghosttable.data.Gender
import com.pgh.ghosttable.data.game.AugmentRepo

// 여러 화면에서 같이 쓰는 작은 도우미 함수 모음 [Ch5 확장 함수]

/** SD(작은) 캐릭터 그림 */
@DrawableRes
fun sdImage(g: Gender) = if (g == Gender.MALE) R.drawable.male_sd else R.drawable.female_sd

/** 전신 캐릭터 그림 */
@DrawableRes
fun fullImage(g: Gender) = if (g == Gender.MALE) R.drawable.male_full else R.drawable.female_full

fun Context.color(@ColorRes id: Int) = ContextCompat.getColor(this, id)

/**
 * [Ch9 dp] 코드에서 크기를 정할 때는 픽셀(px)을 써야 하므로 dp 를 px 로 바꾼다.
 * px = dp × density (화면 밀도. mdpi 1.0, xhdpi 2.0 …)
 */
fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

fun Context.toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

/**
 * [Ch10 진동] API 26 이상은 VibrationEffect, 그 아래는 옛 방식.
 * API 31 부터는 VibratorManager 로 진동 장치를 얻는다. (매니페스트에 VIBRATE 퍼미션 필요)
 */
fun Context.vibrate(millis: Long) {
    val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        vibrator.vibrate(VibrationEffect.createOneShot(millis, VibrationEffect.DEFAULT_AMPLITUDE))
    } else {
        @Suppress("DEPRECATION")
        vibrator.vibrate(millis)
    }
}

/** assets/augments.json 을 한 번만 읽어 둔다 */
fun Context.loadAugments() {
    if (AugmentRepo.all.isEmpty()) {
        AugmentRepo.load(assets.open("augments.json").bufferedReader().use { it.readText() })
    }
}

/** true 면 보이고 false 면 자리까지 사라진다 [Ch6 visibility] */
fun View.show(visible: Boolean) {
    visibility = if (visible) View.VISIBLE else View.GONE
}

/**
 * 상태바·내비게이션 바·키보드 높이만큼 안쪽 여백을 준다.
 * (targetSdk 35 이상은 화면이 상태바 밑까지 그려지기 때문에 필요)
 */
fun View.applySystemBarPadding() {
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
        v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
        insets
    }
}
