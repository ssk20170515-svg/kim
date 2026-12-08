package com.kim.podlink

import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * 블루투스 '바뀌는 주소'(RPA)가 내 에어팟 것인지 확인.
 * 에어팟은 주소를 계속 바꾸지만, 에어팟에게서 받은 키(IRK)가 있으면 그 주소가 누구 것인지 알 수 있다.
 * (블루투스 표준 ah 함수: 주소 뒤 3바이트 == AES(IRK, 앞 3바이트) 의 마지막 3바이트)
 */
object Rpa {
    fun matches(address: String, irk: ByteArray): Boolean {
        if (irk.size != 16) return false
        val b = try {
            address.split(":").map { it.toInt(16).toByte() }.toByteArray()
        } catch (_: NumberFormatException) {
            return false
        }
        if (b.size != 6 || (b[0].toInt() and 0xC0) != 0x40) return false
        val prand = b.copyOfRange(0, 3)
        val hash = b.copyOfRange(3, 6)
        // 키 바이트 순서가 기기마다 달라서 두 방향 모두 확인
        return ah(irk, prand).contentEquals(hash) || ah(irk.reversedArray(), prand).contentEquals(hash)
    }

    fun ah(irk: ByteArray, prand: ByteArray): ByteArray {
        val block = ByteArray(16)
        prand.copyInto(block, 13)
        val c = Cipher.getInstance("AES/ECB/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(irk, "AES"))
        return c.doFinal(block).copyOfRange(13, 16)
    }
}
