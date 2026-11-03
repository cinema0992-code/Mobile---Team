package com.pgh.ghosttable

import com.pgh.ghosttable.data.LevelRules
import org.junit.Assert.assertEquals
import org.junit.Test

/** 레벨 · 경험치 규칙 테스트 */
class LevelRulesTest {

    @Test
    fun `한 판 경험치 - 참여 50 · 승리 50 · 생존 20`() {
        assertEquals(50, LevelRules.expForGame(win = false, survived = false))
        assertEquals(70, LevelRules.expForGame(win = false, survived = true))
        assertEquals(100, LevelRules.expForGame(win = true, survived = false))
        assertEquals(120, LevelRules.expForGame(win = true, survived = true))
    }

    @Test
    fun `필요 경험치는 레벨마다 50씩 늘어난다`() {
        assertEquals(100, LevelRules.expToNext(1))
        assertEquals(150, LevelRules.expToNext(2))
        assertEquals(550, LevelRules.expToNext(10))
    }

    @Test
    fun `새 계정 Lv1 - 승리하고 생존하면 Lv2 달성 + 코인 200`() {
        val r = LevelRules.addExp(level = 1, exp = 0, gain = 120)
        assertEquals(2, r.level)
        assertEquals(20, r.exp)
        assertEquals(1, r.levelsGained)
        assertEquals(200, r.coins)
    }

    @Test
    fun `경험치가 모자라면 레벨 그대로`() {
        val r = LevelRules.addExp(level = 1, exp = 0, gain = 50)
        assertEquals(1, r.level)
        assertEquals(50, r.exp)
        assertEquals(0, r.coins)
    }

    @Test
    fun `한 번에 여러 레벨이 오를 수 있다`() {
        val r = LevelRules.addExp(level = 1, exp = 90, gain = 200)   // 100 넘김 → Lv2(남은 190) → 150 넘김 → Lv3(40)
        assertEquals(3, r.level)
        assertEquals(40, r.exp)
        assertEquals(400, r.coins)
    }

    @Test
    fun `최고 레벨 50에서는 더 오르지 않는다`() {
        val r = LevelRules.addExp(level = 50, exp = 0, gain = 120)
        assertEquals(50, r.level)
        assertEquals(0, r.exp)
        assertEquals(0, r.coins)
    }
}
