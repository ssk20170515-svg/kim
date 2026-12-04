package com.kim.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class HunkTest {
    private fun pairs(o: String, n: String) = Diff.hunks(o, n).map { it.old(o) + "→" + it.new(n) }

    @Test fun splitsByWord() {
        assertEquals(listOf("넘→너무", "피곤햇어→피곤했어", "낼→내일"),
            pairs("오늘 넘 피곤햇어 낼 봐", "오늘 너무 피곤했어 내일 봐"))
    }

    @Test fun spacingIsOneChunk() {
        assertEquals(listOf("밥먹었어→밥 먹었어"), pairs("밥먹었어", "밥 먹었어"))
        assertEquals(listOf("갈께→갈게", "할수있어→할 수 있어"), pairs("나 갈께 할수있어", "나 갈게 할 수 있어"))
    }

    @Test fun buildsPartial() {
        val o = "오늘 넘 피곤햇어 낼 봐"
        val n = "오늘 너무 피곤했어 내일 봐"
        val h = Diff.hunks(o, n)
        assertEquals(n, Diff.build(o, n, h, setOf(0, 1, 2)))
        assertEquals(o, Diff.build(o, n, h, emptySet()))
        assertEquals("오늘 넘 피곤했어 낼 봐", Diff.build(o, n, h, setOf(1)))
    }

    @Test fun addedEnding() {
        assertEquals(listOf("시간돼→시간 돼?"), pairs("혹시 내일 시간돼", "혹시 내일 시간 돼?"))
    }
}
