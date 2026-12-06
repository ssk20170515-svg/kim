package com.kim.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CmdTest {
    @Test fun parsesCommand() {
        assertEquals("내일 늦을 듯" to "공손하게", Cmd.parse("내일 늦을 듯 //공손하게"))
        assertEquals("" to "생일 축하 메시지 써줘", Cmd.parse("// 생일 축하 메시지 써줘"))
        assertEquals("안녕" to "", Cmd.parse("안녕 //"))
    }

    @Test fun ignoresLinks() {
        assertNull(Cmd.parse("이거 봐 https://example.com/a"))
        assertEquals("https://a.com 봐봐" to "짧게", Cmd.parse("https://a.com 봐봐 //짧게"))
    }
}
