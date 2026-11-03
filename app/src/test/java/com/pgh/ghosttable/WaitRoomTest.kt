package com.pgh.ghosttable

import com.pgh.ghosttable.data.Gender
import com.pgh.ghosttable.data.Kind
import com.pgh.ghosttable.data.Player
import com.pgh.ghosttable.data.WaitRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 대기실 방장 규칙 테스트 */
class WaitRoomTest {

    private fun p(name: String, kind: Kind) = Player(name, Gender.MALE, kind)
    private fun room(host: Int, vararg players: Player) = WaitRoom("ABC123", "방", 10, host, players.toList())

    @Test
    fun `방장이 나가면 가장 먼저 들어온 사람에게 넘어간다`() {
        val r = room(0, p("방장", Kind.HUMAN), p("둘째", Kind.HUMAN), p("셋째", Kind.ME))
        val next = r.without(0)!!
        assertEquals("둘째", next.players[next.hostIndex].name)
    }

    @Test
    fun `먼저 들어온 AI 보다 사람이 방장을 받는다`() {
        val r = room(0, p("방장", Kind.ME), p("봇", Kind.AI), p("사람", Kind.HUMAN))
        val next = r.without(0)!!
        assertEquals("사람", next.players[next.hostIndex].name)
    }

    @Test
    fun `AI 만 남거나 아무도 없으면 방이 사라진다`() {
        assertNull(room(0, p("방장", Kind.ME), p("봇1", Kind.AI), p("봇2", Kind.AI)).without(0))
        assertNull(room(0, p("방장", Kind.ME)).without(0))
    }

    @Test
    fun `앞사람이 나가도 방장은 그대로다`() {
        val next = room(2, p("첫째", Kind.HUMAN), p("둘째", Kind.HUMAN), p("방장", Kind.ME)).without(0)!!
        assertEquals("방장", next.players[next.hostIndex].name)
        assertTrue(next.isHost)
    }

    @Test
    fun `방장이 다른 사람이면 나는 방장이 아니다`() {
        assertFalse(room(1, p("나", Kind.ME), p("봇", Kind.AI)).isHost)
    }
}
