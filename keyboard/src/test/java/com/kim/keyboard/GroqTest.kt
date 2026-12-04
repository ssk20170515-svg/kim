package com.kim.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GroqTest {
    @Test fun parsesWait() {
        assertEquals(432_500L + 500, Groq.parseWait("Rate limit reached ... Please try again in 7m12.5s. Need more tokens?"))
        assertEquals(2_300L + 500, Groq.parseWait("Please try again in 2.3s."))
        assertEquals(450L + 500, Groq.parseWait("Please try again in 450ms."))
        assertEquals(3_723_000L + 500, Groq.parseWait("try again in 1h2m3s"))
        assertNull(Groq.parseWait("no hint here"))
    }
}
