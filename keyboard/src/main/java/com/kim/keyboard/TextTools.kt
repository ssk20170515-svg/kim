package com.kim.keyboard

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 맞춤법 검사(네이버 맞춤법 검사기)와 번역(구글 번역) — 둘 다 키 없이 쓰는 공개 주소.
 * 공식 API 가 아니어서 서비스 쪽이 바뀌면 동작이 멈출 수 있다.
 * 모든 함수는 네트워크를 쓰므로 백그라운드 스레드에서 호출해야 한다.
 */
object TextTools {

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    const val MAX_SPELL = 3000
    const val MAX_TRANSLATE = 4500

    data class SpellResult(val text: String, val fixes: Int)
    data class Translation(val text: String, val sourceLang: String)

    // ---------------- 맞춤법 ----------------

    @Volatile private var passportKey: String? = null

    fun checkSpelling(text: String): SpellResult {
        require(text.length <= MAX_SPELL) { "글이 너무 길어요 (${MAX_SPELL}자까지)" }
        var fixes = 0
        // 줄 단위로 나눠 검사해야 줄바꿈이 그대로 남는다
        val lines = text.split("\n").map { line ->
            if (line.isBlank()) line
            else chunk(line, 300).joinToString("") { part ->
                val r = checkChunk(part)
                fixes += r.fixes
                r.text
            }
        }
        return SpellResult(lines.joinToString("\n"), fixes)
    }

    private fun checkChunk(part: String): SpellResult {
        // 앞뒤 공백은 검사기가 지우므로 따로 붙여 둔다
        val lead = part.takeWhile { it.isWhitespace() }
        val trail = part.takeLastWhile { it.isWhitespace() }
        val body = part.trim()
        if (body.isEmpty()) return SpellResult(part, 0)

        repeat(2) { attempt ->
            val key = passportKey ?: fetchPassportKey().also { passportKey = it }
            val url = "https://m.search.naver.com/p/csearch/ocontent/util/SpellerProxy" +
                "?passportKey=$key&where=nexearch&color_blindness=0&q=${enc(body)}"
            val raw = httpGet(url, referer = "https://search.naver.com/")
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end < start) throw IOException("맞춤법 서버 응답을 읽지 못했어요")
            val message = JSONObject(raw.substring(start, end + 1)).optJSONObject("message")
            val result = message?.optJSONObject("result")
            if (result == null) {
                // 열쇠(passportKey)가 만료되면 error 가 온다 → 새로 받아 한 번 더
                passportKey = null
                if (attempt == 1) throw IOException("맞춤법 서버가 요청을 거절했어요")
                return@repeat
            }
            val fixed = unescapeHtml(result.optString("notag_html", body))
            return SpellResult(lead + fixed + trail, result.optInt("errata_count", 0))
        }
        throw IOException("맞춤법 검사에 실패했어요")
    }

    private fun fetchPassportKey(): String {
        val page = httpGet(
            "https://search.naver.com/search.naver?where=nexearch&sm=top_hty&fbm=0&ie=utf8&query=" +
                enc("맞춤법검사기")
        )
        return Regex("passportKey=([A-Za-z0-9]+)").find(page)?.groupValues?.get(1)
            ?: throw IOException("맞춤법 검사기 주소를 찾지 못했어요")
    }

    // ---------------- 번역 ----------------

    /** [target] 이 null 이면 한글이 있으면 영어로, 없으면 한국어로 번역. */
    fun translate(text: String, target: String?): Translation {
        require(text.length <= MAX_TRANSLATE) { "글이 너무 길어요 (${MAX_TRANSLATE}자까지)" }
        val tl = target ?: autoTarget(text)
        val url = "https://translate.googleapis.com/translate_a/single" +
            "?client=gtx&sl=auto&tl=$tl&dt=t&q=${enc(text)}"
        val arr = JSONArray(httpGet(url))
        val segments = arr.optJSONArray(0) ?: throw IOException("번역 결과가 비어 있어요")
        val sb = StringBuilder()
        for (i in 0 until segments.length()) {
            val seg = segments.optJSONArray(i) ?: continue
            if (!seg.isNull(0)) sb.append(seg.optString(0))
        }
        return Translation(sb.toString(), arr.optString(2, ""))
    }

    fun autoTarget(text: String): String =
        if (text.any { it in '가'..'힣' || it in 'ㄱ'..'ㅣ' }) "en" else "ko"

    // ---------------- 공통 ----------------

    private fun httpGet(url: String, referer: String? = null): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8000
            conn.readTimeout = 10000
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9")
            if (referer != null) conn.setRequestProperty("Referer", referer)
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("서버 오류 ($code)")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** 문장 경계(공백·마침표) 근처에서 [max] 글자 이하로 자른다. */
    internal fun chunk(s: String, max: Int): List<String> {
        if (s.length <= max) return listOf(s)
        val out = ArrayList<String>()
        var i = 0
        while (i < s.length) {
            var end = minOf(i + max, s.length)
            if (end < s.length) {
                val cut = s.lastIndexOfAny(charArrayOf('.', '?', '!', ' '), end - 1)
                if (cut > i) end = cut + 1
            }
            out += s.substring(i, end)
            i = end
        }
        return out
    }

    internal fun unescapeHtml(s: String): String = s
        .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("<[^>]+>"), "")
        .replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
}
