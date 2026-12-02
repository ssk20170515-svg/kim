package com.kim.keyboard

/**
 * 두벌식 한글 조합기.
 *
 * 자모(ㄱ, ㅏ …)를 하나씩 넣으면 완성된 글자는 [input] 의 반환값으로 내보내고,
 * 아직 조합 중인 글자는 [composing] 으로 보여 준다.
 */
class HangulComposer {

    private var cho: Char? = null
    private var jung: Char? = null
    private var jong: Char? = null

    val isComposing: Boolean get() = cho != null || jung != null

    /** 지금 조합 중인 글자 (없으면 빈 문자열) */
    val composing: String
        get() {
            val c = cho
            val v = jung
            return when {
                c != null && v != null -> syllable(c, v, jong).toString()
                c != null -> c.toString()
                v != null -> v.toString()
                else -> ""
            }
        }

    /** 자모 하나를 넣는다. 반환값은 확정되어 입력창에 넣어야 할 글자들. */
    fun input(jamo: Char): String = when {
        isConsonant(jamo) -> inputConsonant(jamo)
        isVowel(jamo) -> inputVowel(jamo)
        else -> flush() + jamo
    }

    private fun inputConsonant(c: Char): String {
        val curCho = cho
        val curJung = jung
        val curJong = jong
        return when {
            curCho == null && curJung == null -> { cho = c; "" }
            // 자음만 있거나 모음만 있으면 새 글자로
            curJung == null || curCho == null -> commitThen { cho = c }
            curJong == null ->
                if (c in JONG) { jong = c; "" } else commitThen { cho = c }
            else -> {
                val combined = JONG_COMBINE[curJong to c]
                if (combined != null) { jong = combined; "" } else commitThen { cho = c }
            }
        }
    }

    private fun inputVowel(v: Char): String {
        val curCho = cho
        val curJung = jung
        val curJong = jong
        return when {
            curJung == null -> { jung = v; "" }
            curJong == null -> {
                val combined = JUNG_COMBINE[curJung to v]
                if (combined != null) { jung = combined; "" } else commitThen { jung = v }
            }
            else -> {
                // 받침이 다음 글자의 첫소리로 넘어감 (갈+ㅏ → 가라, 닭+ㅏ → 달가)
                val split = JONG_SPLIT[curJong]
                val keep: Char?
                val moved: Char
                if (split != null) { keep = split.first; moved = split.second } else { keep = null; moved = curJong }
                val done = syllable(curCho!!, curJung, keep).toString()
                cho = moved; jung = v; jong = null
                done
            }
        }
    }

    /** 지우기. 조합 중이었으면 true (한 단계만 지움), 아니면 false. */
    fun backspace(): Boolean {
        val curJong = jong
        val curJung = jung
        when {
            curJong != null -> jong = JONG_SPLIT[curJong]?.first
            curJung != null -> jung = JUNG_SPLIT[curJung]
            cho != null -> cho = null
            else -> return false
        }
        return true
    }

    /** 조합 중인 글자를 확정하고 비운다. */
    fun flush(): String {
        val s = composing
        reset()
        return s
    }

    /** 이미 입력된 글자 하나를 다시 조합 상태로 (자동 고침 뒤 이어서 쓸 수 있게). 성공하면 true */
    fun load(ch: Char): Boolean {
        reset()
        when {
            ch in '가'..'힣' -> {
                val i = ch - '가'
                cho = CHO[i / 588]
                jung = JUNG_LIST[(i % 588) / 28]
                jong = (i % 28).takeIf { it > 0 }?.let { JONG[it] }
            }
            isConsonant(ch) -> cho = ch
            isVowel(ch) -> jung = ch
            else -> return false
        }
        return true
    }

    fun reset() {
        cho = null; jung = null; jong = null
    }

    private inline fun commitThen(next: () -> Unit): String {
        val s = flush()
        next()
        return s
    }

    companion object {
        private const val CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
        private const val JUNG_LIST = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
        // 0번은 받침 없음
        private const val JONG = "\u0000ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"

        private val JUNG_COMBINE = mapOf(
            ('ㅗ' to 'ㅏ') to 'ㅘ', ('ㅗ' to 'ㅐ') to 'ㅙ', ('ㅗ' to 'ㅣ') to 'ㅚ',
            ('ㅜ' to 'ㅓ') to 'ㅝ', ('ㅜ' to 'ㅔ') to 'ㅞ', ('ㅜ' to 'ㅣ') to 'ㅟ',
            ('ㅡ' to 'ㅣ') to 'ㅢ',
        )
        private val JUNG_SPLIT = JUNG_COMBINE.entries.associate { it.value to it.key.first }

        private val JONG_COMBINE = mapOf(
            ('ㄱ' to 'ㅅ') to 'ㄳ', ('ㄴ' to 'ㅈ') to 'ㄵ', ('ㄴ' to 'ㅎ') to 'ㄶ',
            ('ㄹ' to 'ㄱ') to 'ㄺ', ('ㄹ' to 'ㅁ') to 'ㄻ', ('ㄹ' to 'ㅂ') to 'ㄼ',
            ('ㄹ' to 'ㅅ') to 'ㄽ', ('ㄹ' to 'ㅌ') to 'ㄾ', ('ㄹ' to 'ㅍ') to 'ㄿ',
            ('ㄹ' to 'ㅎ') to 'ㅀ', ('ㅂ' to 'ㅅ') to 'ㅄ',
        )
        private val JONG_SPLIT = JONG_COMBINE.entries.associate { it.value to it.key }

        fun isConsonant(c: Char) = c in CHO
        fun isVowel(c: Char) = c in JUNG_LIST
        fun isJamo(c: Char) = isConsonant(c) || isVowel(c)

        private fun syllable(c: Char, v: Char, j: Char?): Char {
            val ci = CHO.indexOf(c)
            val vi = JUNG_LIST.indexOf(v)
            val ji = if (j == null) 0 else JONG.indexOf(j)
            return (0xAC00 + (ci * 21 + vi) * 28 + ji).toChar()
        }
    }
}
