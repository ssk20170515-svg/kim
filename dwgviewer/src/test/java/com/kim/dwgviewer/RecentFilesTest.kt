package com.kim.dwgviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentFilesTest {

    @Test
    fun safeFileName_replacesForbiddenCharacters() {
        assertEquals("a_b_c.dwg", RecentFiles.safeFileName("a/b\\c.dwg"))
        assertEquals("평면도_1층_.dwg", RecentFiles.safeFileName("평면도:1층?.dwg"))
        assertEquals("50_ 도면.dwg", RecentFiles.safeFileName("50% 도면.dwg"))
        assertEquals("hidden.dwg", RecentFiles.safeFileName("..hidden.dwg"))
        assertEquals("drawing", RecentFiles.safeFileName("   "))
    }

    @Test
    fun safeFileName_keepsEndOfLongNames() {
        val long = "가".repeat(100) + ".dwg"
        val safe = RecentFiles.safeFileName(long)
        assertEquals(80, safe.length)
        assertTrue(safe.endsWith(".dwg"))
    }

    @Test
    fun isSafeId_rejectsPaths() {
        assertTrue(RecentFiles.isSafeId("1700000000_도면.dwg"))
        assertFalse(RecentFiles.isSafeId("../secret"))
        assertFalse(RecentFiles.isSafeId("a/b.dwg"))
        assertFalse(RecentFiles.isSafeId(".."))
        assertFalse(RecentFiles.isSafeId(""))
    }

    @Test
    fun keepWithinLimits_respectsCountAndSize() {
        val list = (1..15).map { RecentFiles.Entry("id$it", "n$it", 10L, it.toLong()) }
        assertEquals(10, RecentFiles.keepWithinLimits(list, 10, 1000L).size)
        val sized = listOf(
            RecentFiles.Entry("a", "a", 500L, 3),
            RecentFiles.Entry("b", "b", 400L, 2),
            RecentFiles.Entry("c", "c", 200L, 1),
        )
        // a(500) + b(400) = 900 → c(200) 은 1000 초과라 빠짐
        assertEquals(listOf("a", "b"), RecentFiles.keepWithinLimits(sized, 10, 1000L).map { it.id })
        // 가장 최근 파일은 한도보다 커도 남김
        val huge = listOf(RecentFiles.Entry("big", "big", 5000L, 1))
        assertEquals(listOf("big"), RecentFiles.keepWithinLimits(huge, 10, 1000L).map { it.id })
    }
}
