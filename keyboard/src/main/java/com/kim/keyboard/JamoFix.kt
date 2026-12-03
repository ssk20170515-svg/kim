package com.kim.keyboard

/**
 * 자판 입력이 덜 합쳐진 글자 고치기: 머ㄱ어 → 먹어, 아ㄴ녕 → 안녕.
 * 받침 없는 글자 + 따로 떨어진 자음 하나 + 한글 글자 일 때만 붙인다.
 * (ㅋㅋ ㅎㅎ ㅇㅇ 처럼 일부러 쓴 자음은 앞뒤가 글자가 아니라서 건드리지 않음)
 */
object JamoFix {
    /** 받침이 될 수 있는 홑자음 → 받침 번호 */
    private val FINAL = mapOf(
        'ㄱ' to 1, 'ㄲ' to 2, 'ㄴ' to 4, 'ㄷ' to 7, 'ㄹ' to 8, 'ㅁ' to 16, 'ㅂ' to 17,
        'ㅅ' to 19, 'ㅆ' to 20, 'ㅇ' to 21, 'ㅈ' to 22, 'ㅊ' to 23, 'ㅋ' to 24, 'ㅌ' to 25,
        'ㅍ' to 26, 'ㅎ' to 27,
    )

    private fun isSyllable(c: Char) = c in '가'..'힣'
    private fun hasFinal(c: Char) = (c - '가') % 28 != 0

    fun repair(text: String): String {
        if (text.length < 3) return text
        val sb = StringBuilder(text)
        var i = 1
        while (i < sb.length - 1) {
            val prev = sb[i - 1]
            val c = sb[i]
            val next = sb[i + 1]
            val fin = FINAL[c]
            val loneBefore = i < 2 || !isJamo(sb[i - 2]) // 앞이 자모 덩어리가 아니어야
            if (fin != null && isSyllable(prev) && !hasFinal(prev) && isSyllable(next) && loneBefore &&
                (i + 2 >= sb.length || !isJamo(sb[i + 2]) || isSyllable(sb[i + 2]))
            ) {
                sb.setCharAt(i - 1, prev + fin)
                sb.deleteCharAt(i)
                continue
            }
            i++
        }
        return sb.toString()
    }

    private fun isJamo(c: Char) = c in 'ㄱ'..'ㅣ'
}
