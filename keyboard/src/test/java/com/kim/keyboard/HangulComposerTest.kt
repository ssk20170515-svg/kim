package com.kim.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HangulComposerTest {

    /** 자모를 차례로 넣어 입력창에 보일 전체 글자를 돌려준다. */
    private fun type(jamo: String): String {
        val h = HangulComposer()
        val sb = StringBuilder()
        jamo.forEach { sb.append(h.input(it)) }
        return sb.append(h.flush()).toString()
    }

    @Test fun simpleSyllables() {
        assertEquals("한글", type("ㅎㅏㄴㄱㅡㄹ"))
        assertEquals("안녕하세요", type("ㅇㅏㄴㄴㅕㅇㅎㅏㅅㅔㅇㅛ"))
    }

    @Test fun finalMovesToNextSyllable() {
        assertEquals("갤럭시", type("ㄱㅐㄹㄹㅓㄱㅅㅣ"))
        assertEquals("가라", type("ㄱㅏㄹㅏ"))
    }

    @Test fun compoundVowels() {
        assertEquals("과외", type("ㄱㅗㅏㅇㅗㅣ"))
        assertEquals("의사", type("ㅇㅡㅣㅅㅏ"))
        assertEquals("뭐", type("ㅁㅜㅓ"))
    }

    @Test fun compoundFinals() {
        assertEquals("닭", type("ㄷㅏㄹㄱ"))
        assertEquals("닭이", type("ㄷㅏㄹㄱㅇㅣ"))
        assertEquals("달가", type("ㄷㅏㄹㄱㅏ"))
        assertEquals("없어", type("ㅇㅓㅂㅅㅇㅓ"))
    }

    @Test fun doubleConsonantCannotBeFinalOfThatKind() {
        // ㄸ 은 받침이 될 수 없음
        assertEquals("아따", type("ㅇㅏㄸㅏ"))
        assertEquals("있다", type("ㅇㅣㅆㄷㅏ"))
    }

    @Test fun loneJamo() {
        assertEquals("ㅋㅋㅋ", type("ㅋㅋㅋ"))
        assertEquals("ㅠㅠ", type("ㅠㅠ"))
    }

    @Test fun nonJamoFlushes() {
        assertEquals("가 나", type("ㄱㅏ ㄴㅏ"))
    }

    @Test fun backspaceStepByStep() {
        val h = HangulComposer()
        "ㄷㅏㄹㄱ".forEach { h.input(it) }
        assertEquals("닭", h.composing)
        assertTrue(h.backspace()); assertEquals("달", h.composing)
        assertTrue(h.backspace()); assertEquals("다", h.composing)
        assertTrue(h.backspace()); assertEquals("ㄷ", h.composing)
        assertTrue(h.backspace()); assertEquals("", h.composing)
        assertFalse(h.backspace())
    }

    @Test fun backspaceCompoundVowel() {
        val h = HangulComposer()
        "ㄱㅗㅏ".forEach { h.input(it) }
        assertEquals("과", h.composing)
        h.backspace()
        assertEquals("고", h.composing)
    }
}

class HangulComposerLoadTest {
    @Test fun loadThenContinue() {
        val h = HangulComposer()
        assertTrue(h.load('가'))
        assertEquals("", h.input('ㄴ'))
        assertEquals("간", h.composing)
        assertEquals("가", h.input('ㅏ')) // 간+ㅏ → 가나
        assertEquals("나", h.composing)
    }

    @Test fun loadCompoundFinalThenBackspace() {
        val h = HangulComposer()
        assertTrue(h.load('닭'))
        h.backspace()
        assertEquals("달", h.composing)
    }

    @Test fun loadNonHangulFails() {
        assertFalse(HangulComposer().load('a'))
    }
}
