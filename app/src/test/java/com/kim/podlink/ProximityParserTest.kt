package com.kim.podlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProximityParserTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() } + ByteArray(18)

    @Test
    fun airPods3_bothChargingInCase() {
        // 0x07 0x19 0x01 | 모델 0x1320 | 상태 0x55 (0x20 비트 없음 → 뒤집힘) | 배터리 0xAA | 0x39 = 충전(L,R) + 케이스 9
        val s = ProximityParser.parse(bytes(0x07, 0x19, 0x01, 0x13, 0x20, 0x55, 0xAA, 0x39, 0x00), -50, 0)!!
        assertEquals("AirPods 3", s.model)
        assertEquals(100, s.left)
        assertEquals(100, s.right)
        assertEquals(90, s.case)
        assertTrue(s.leftCharging)
        assertTrue(s.rightCharging)
        assertFalse(s.caseCharging)
    }

    @Test
    fun leftRightOrderFollowsFlipBit() {
        // 상위 니블 8, 하위 니블 5
        // 0x20 비트 꺼짐 → 상위 니블이 왼쪽
        val flipped = ProximityParser.parse(bytes(0x07, 0x19, 0x01, 0x0E, 0x20, 0x00, 0x85, 0x0F, 0x00), -50, 0)!!
        assertEquals(80, flipped.left)
        assertEquals(50, flipped.right)
        assertNull(flipped.case)

        // 0x20 비트 켜짐 → 하위 니블이 왼쪽
        val normal = ProximityParser.parse(bytes(0x07, 0x19, 0x01, 0x0E, 0x20, 0x20, 0x85, 0x0F, 0x00), -50, 0)!!
        assertEquals(50, normal.left)
        assertEquals(80, normal.right)
        assertEquals("AirPods Pro", normal.model)

        // 수동 바꾸기
        val sw = normal.swapped()
        assertEquals(80, sw.left)
        assertEquals(50, sw.right)
    }

    @Test
    fun unknownBatteryIsNull() {
        val s = ProximityParser.parse(bytes(0x07, 0x19, 0x01, 0x14, 0x20, 0x20, 0xF7, 0x4F, 0x00), -50, 0)!!
        assertEquals(70, s.left)
        assertNull(s.right)
        assertTrue(s.caseCharging)
    }

    @Test
    fun rejectsOtherLengths() {
        // 같은 0x07 타입이어도 길이가 0x19 가 아니면 배터리 형식이 아니다
        assertNull(ProximityParser.parse(bytes(0x07, 0x11, 0x06, 0x13, 0x20, 0x2B, 0x0F, 0x9F, 0x00), -50, 0))
    }

    @Test
    fun chargingPodIsNotInEar() {
        // 상태 0x2B: 0x20(순서) + 0x08,0x02(착용 비트) / 충전 플래그 둘 다
        val s = ProximityParser.parse(bytes(0x07, 0x19, 0x01, 0x1B, 0x20, 0x2B, 0x88, 0x38, 0x00), -50, 0)!!
        assertFalse(s.leftInEar)
        assertFalse(s.rightInEar)
        assertEquals("AirPods 4 (ANC)", s.model)
    }

    @Test
    fun rejectsOtherAppleMessages() {
        assertNull(ProximityParser.parse(bytes(0x10, 0x05, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00), -50, 0))
        assertNull(ProximityParser.parse(byteArrayOf(0x07, 0x19), -50, 0))
    }
}
