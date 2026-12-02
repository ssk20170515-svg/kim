package com.kim.keyboard

/** 고친 글에서 원문과 달라진 부분(글자 범위)을 찾는다 — 결과 창에서 색으로 표시용. */
object Diff {

    fun changed(old: String, new: String): List<IntRange> {
        var p = 0
        while (p < old.length && p < new.length && old[p] == new[p]) p++
        var s = 0
        while (s < old.length - p && s < new.length - p && old[old.length - 1 - s] == new[new.length - 1 - s]) s++
        val a = old.substring(p, old.length - s)
        val b = new.substring(p, new.length - s)
        if (b.isEmpty()) return emptyList()
        if (a.isEmpty() || a.length.toLong() * b.length > 1_000_000L) return listOf(p until p + b.length)

        // 가장 긴 공통 부분(LCS)에 들지 않는 글자 = 바뀐 글자
        val n = a.length
        val m = b.length
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val mark = BooleanArray(m)
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> { i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> i++
                else -> { mark[j] = true; j++ }
            }
        }
        while (j < m) mark[j++] = true

        val out = ArrayList<IntRange>()
        var k = 0
        while (k < m) {
            if (!mark[k]) { k++; continue }
            val start = k
            while (k < m && mark[k]) k++
            out += (p + start) until (p + k)
        }
        return out
    }
}
