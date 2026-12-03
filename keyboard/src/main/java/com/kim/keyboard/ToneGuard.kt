package com.kim.keyboard

/**
 * AI 가 말투를 표준어로 바꿔 버린 곳을 되돌린다 (말투 살리기 모드).
 * - 일부러 쓴 줄임말(넘, 낼, 걍 …)을 표준어(너무, 내일, 그냥 …)로 바꿨으면 원래대로
 * - 원문에 없던 마침표를 메시지 끝에 붙였으면 뗌 (채팅에서 끝 마침표는 딱딱하게 느껴짐)
 */
object ToneGuard {

    /** 줄임말 → AI 가 흔히 바꾸는 표준어 (긴 것부터) */
    private val SLANG = listOf(
        "넘넘" to "너무너무", "넘나" to "너무나", "넘" to "너무",
        "낼" to "내일", "젤" to "제일", "걍" to "그냥", "담에" to "다음에",
        "같애" to "같아", "글구" to "그리고", "어케" to "어떻게", "왜케" to "왜 이렇게",
        "암튼" to "아무튼", "첨" to "처음", "땜에" to "때문에", "쫌" to "좀",
        "머해" to "뭐해", "머해" to "뭐 해", "모해" to "뭐해", "모해" to "뭐 해",
        "어딨어" to "어디 있어", "몰겠어" to "모르겠어",
    )

    fun keep(original: String, fixed: String): String {
        var out = fixed
        for ((slang, std) in SLANG) {
            val need = count(original, slang) - count(out, slang)
            if (need <= 0) continue
            val extra = count(out, std) - count(original, std)
            repeat(minOf(need, extra)) { out = replaceFirst(out, std, slang) }
        }
        // 원문에 없던 끝 마침표 떼기 (… 나 .. 는 그대로)
        val o = original.trimEnd()
        val f = out.trimEnd()
        if (f.endsWith(".") && !f.endsWith("..") && !o.endsWith(".")) {
            out = f.dropLast(1) + out.substring(f.length)
        }
        return out
    }

    private fun isSyllable(c: Char) = c in '가'..'힣'

    /** 앞뒤가 한글 글자가 아닌 자리에서만 (낼게·넘어 같은 다른 말 속은 안 건드림) */
    private fun positions(s: String, word: String): List<Int> {
        val out = ArrayList<Int>()
        var i = s.indexOf(word)
        while (i >= 0) {
            val before = if (i > 0) s[i - 1] else ' '
            val end = i + word.length
            val after = if (end < s.length) s[end] else ' '
            if (!isSyllable(before) && !isSyllable(after)) out += i
            i = s.indexOf(word, i + 1)
        }
        return out
    }

    private fun count(s: String, word: String) = positions(s, word).size

    private fun replaceFirst(s: String, word: String, with: String): String {
        val i = positions(s, word).firstOrNull() ?: return s
        return s.substring(0, i) + with + s.substring(i + word.length)
    }
}
