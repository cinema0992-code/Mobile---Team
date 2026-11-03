package com.pgh.ghosttable.data

/**
 * 레벨 · 경험치 규칙 (화면과 상관없는 순수 계산 → 단위 테스트 LevelRulesTest).
 * 기획서에 없는 수치라 팀장 확인 전 임시값이다. 바꿀 때는 이 파일의 상수만 고치면 된다.
 *
 *  - 한 판 경험치 = 참여 50 + 승리 50 + 끝까지 생존 20   (최소 50, 최대 120)
 *  - 다음 레벨까지 필요 경험치 = 100 + (현재 레벨 - 1) × 50   (Lv.1→2: 100, Lv.2→3: 150 …)
 *  - 레벨이 오를 때마다 코인 200 지급, 최고 레벨 50
 */
object LevelRules {

    const val EXP_PLAY = 50
    const val EXP_WIN = 50
    const val EXP_SURVIVE = 20
    const val COIN_PER_LEVEL = 200
    const val MAX_LEVEL = 50

    fun expToNext(level: Int) = 100 + (level - 1) * 50

    fun expForGame(win: Boolean, survived: Boolean) =
        EXP_PLAY + (if (win) EXP_WIN else 0) + (if (survived) EXP_SURVIVE else 0)

    data class Result(val level: Int, val exp: Int, val levelsGained: Int, val coins: Int)

    /** 경험치를 더하고 레벨업을 처리한다 (한 번에 여러 레벨이 오를 수도 있음) */
    fun addExp(level: Int, exp: Int, gain: Int): Result {
        var lv = level
        var e = exp + gain
        var gained = 0
        while (lv < MAX_LEVEL && e >= expToNext(lv)) {
            e -= expToNext(lv)
            lv++
            gained++
        }
        if (lv >= MAX_LEVEL) e = 0   // 최고 레벨이면 경험치는 더 쌓지 않음
        return Result(lv, e, gained, gained * COIN_PER_LEVEL)
    }
}
