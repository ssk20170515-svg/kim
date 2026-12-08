package com.kim.podlink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RpaTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // 블루투스 표준 문서 부록의 ah 함수 예시값
    private val irk = hex("ec0234a357c8ad05341010a60a397d9b")

    @Test
    fun specSample() {
        assertArrayEquals(hex("0dfbaa"), Rpa.ah(irk, hex("708194")))
    }

    @Test
    fun matchesAddress() {
        assertTrue(Rpa.matches("70:81:94:0D:FB:AA", irk))
        // 키가 거꾸로 저장돼 있어도
        assertTrue(Rpa.matches("70:81:94:0D:FB:AA", irk.reversedArray()))
    }

    @Test
    fun rejectsOthers() {
        assertFalse(Rpa.matches("70:81:94:0D:FB:AB", irk))
        assertFalse(Rpa.matches("F0:81:94:0D:FB:AA", irk)) // RPA 형식 아님
        assertFalse(Rpa.matches("garbage", irk))
    }
}
