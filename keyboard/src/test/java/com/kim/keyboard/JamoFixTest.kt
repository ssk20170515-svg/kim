package com.kim.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class JamoFixTest {
    @Test fun joinsStrayFinal() {
        assertEquals("그만 먹어", JamoFix.repair("그만 머ㄱ어"))
        assertEquals("안녕하세요", JamoFix.repair("아ㄴ녕하세요"))
        assertEquals("바ㅂ 먹었어", JamoFix.repair("바ㅂ 머ㄱ었어")) // 끝에 떨어진 자음은 애매해서 그대로
    }

    @Test fun leavesIntentionalJamo() {
        assertEquals("좋아ㅋㅋ", JamoFix.repair("좋아ㅋㅋ"))
        assertEquals("ㅇㅇ 알겠어", JamoFix.repair("ㅇㅇ 알겠어"))
        assertEquals("하ㅠㅠ 진짜", JamoFix.repair("하ㅠㅠ 진짜"))
        assertEquals("헐ㄷㄷ", JamoFix.repair("헐ㄷㄷ"))
        assertEquals("가ㅋ", JamoFix.repair("가ㅋ"))
        assertEquals("닭ㄱ이", JamoFix.repair("닭ㄱ이")) // 받침 있는 글자는 그대로
    }
}
