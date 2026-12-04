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

    /** 바뀐 덩어리: 원문 [oldStart, oldEnd) 가 고친 글 [newStart, newEnd) 로 */
    data class Hunk(val oldStart: Int, val oldEnd: Int, val newStart: Int, val newEnd: Int) {
        fun old(o: String) = o.substring(oldStart, oldEnd)
        fun new(n: String) = n.substring(newStart, newEnd)
    }

    /**
     * 고친 곳을 낱말 단위 덩어리로 나눈다 (하나씩 눌러서 바꾸기용).
     * 예) "오늘 넘 피곤햇어" → "오늘 너무 피곤했어" : [넘→너무] [피곤햇어→피곤했어]
     */
    fun hunks(old: String, new: String): List<Hunk> {
        if (old == new) return emptyList()
        var p = 0
        while (p < old.length && p < new.length && old[p] == new[p]) p++
        var s = 0
        while (s < old.length - p && s < new.length - p && old[old.length - 1 - s] == new[new.length - 1 - s]) s++
        val a = old.substring(p, old.length - s)
        val b = new.substring(p, new.length - s)
        val raw = ArrayList<Hunk>()
        if (a.isEmpty() || b.isEmpty() || a.length.toLong() * b.length > 1_000_000L) {
            raw += Hunk(p, old.length - s, p, new.length - s)
        } else {
            val n = a.length
            val m = b.length
            val dp = Array(n + 1) { IntArray(m + 1) }
            for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
                dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
            var i = 0
            var j = 0
            var oi = -1
            var nj = -1
            fun close() { if (oi >= 0) { raw += Hunk(p + oi, p + i, p + nj, p + j); oi = -1 } }
            while (i < n || j < m) {
                when {
                    i < n && j < m && a[i] == b[j] -> { close(); i++; j++ }
                    j >= m || (i < n && dp[i + 1][j] >= dp[i][j + 1]) -> { if (oi < 0) { oi = i; nj = j }; i++ }
                    else -> { if (oi < 0) { oi = i; nj = j }; j++ }
                }
            }
            close()
        }
        // 같은 낱말 안의 덩어리는 합치기 (사이에 띄어쓰기가 없으면)
        val merged = ArrayList<Hunk>()
        for (h in raw) {
            val last = merged.lastOrNull()
            if (last != null && old.substring(last.oldEnd, h.oldStart).none { it.isWhitespace() }) {
                merged[merged.size - 1] = Hunk(last.oldStart, h.oldEnd, last.newStart, h.newEnd)
            } else merged += h
        }
        // 낱말 끝까지 넓히기 (띄어쓰기에서 멈춤)
        return merged.map { h ->
            var os = h.oldStart; var ns = h.newStart; var oe = h.oldEnd; var ne = h.newEnd
            while (os > 0 && !old[os - 1].isWhitespace()) { os--; ns-- }
            while (oe < old.length && !old[oe].isWhitespace()) { oe++; ne++ }
            Hunk(os, oe, ns, ne)
        }
    }

    /** [applied] 에 든 덩어리만 고친 글로 바꾼 글 */
    fun build(old: String, new: String, hunks: List<Hunk>, applied: Set<Int>): String {
        val sb = StringBuilder()
        var pos = 0
        for ((k, h) in hunks.withIndex()) {
            sb.append(old, pos, h.oldStart)
            sb.append(if (k in applied) h.new(new) else h.old(old))
            pos = h.oldEnd
        }
        sb.append(old, pos, old.length)
        return sb.toString()
    }
}
