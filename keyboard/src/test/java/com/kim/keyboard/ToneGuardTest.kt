package com.kim.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class ToneGuardTest {
    @Test fun keepsSlang() {
        assertEquals("오늘 넘 피곤했어 낼 봐", ToneGuard.keep("오늘 넘 피곤햇어 낼 봐", "오늘 너무 피곤했어 내일 봐"))
        assertEquals("걍 내가 갈게ㅋㅋ", ToneGuard.keep("걍 내가 갈께ㅋㅋ", "그냥 내가 갈게ㅋㅋ"))
        assertEquals("늦을 거 같애ㅠㅠ", ToneGuard.keep("늦을꺼 같애ㅠㅠ", "늦을 거 같아ㅠㅠ"))
    }

    @Test fun leavesRealWordsAlone() {
        // 원문에 '너무' 가 있었으면 그대로
        assertEquals("너무 좋아", ToneGuard.keep("너무 좋아", "너무 좋아"))
        // '낼게'(돈 낼게) 같은 다른 말은 줄임말이 아님
        assertEquals("내가 낼게", ToneGuard.keep("내가 낼께", "내가 낼게"))
    }

    @Test fun dropsAddedFinalPeriod() {
        assertEquals("밥 먹었어", ToneGuard.keep("밥먹었어", "밥 먹었어."))
        assertEquals("했어. 지금 갈게", ToneGuard.keep("했어 지금갈께", "했어. 지금 갈게."))
        assertEquals("알겠습니다.", ToneGuard.keep("알겟습니다.", "알겠습니다."))
        assertEquals("음...", ToneGuard.keep("음...", "음..."))
    }
}
