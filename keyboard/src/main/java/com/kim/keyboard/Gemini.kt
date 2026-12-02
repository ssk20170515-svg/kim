package com.kim.keyboard

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Google Gemini API (generateContent) 호출. 백그라운드 스레드에서만. */
object Gemini {

    /** 서버가 붐비거나(503) 사용량을 넘으면(429) 잠깐 뒤 다시, 그래도 안 되면 다른 모델로. */
    private val FALLBACK_MODELS = listOf("gemini-flash-lite-latest", "gemini-2.5-flash", "gemini-2.5-flash-lite")

    private class HttpError(val code: Int, message: String) : IOException(message)

    /** 마지막으로 성공한 모델 (설정 화면 테스트에서 보여 주기용) */
    @Volatile var lastModel: String = ""
        private set

    fun generate(apiKey: String, model: String, system: String, text: String): String {
        val models = (listOf(model) + FALLBACK_MODELS).distinct()
        var lastError: IOException? = null
        for ((index, m) in models.withIndex()) {
            for (attempt in 0 until 2) {
                try {
                    val out = generateOnce(apiKey, m, system, text)
                    lastModel = m
                    return out
                } catch (e: HttpError) {
                    // 키가 틀린 것(400·401·403)은 다른 모델로 해도 똑같음 → 바로 알림
                    if (e.code == 400 || e.code == 401 || e.code == 403) throw e
                    // 내가 고른 모델이 없으면(404) 알려 주되, 예비 모델은 조용히 건너뜀
                    if (e.code == 404) { if (index == 0) lastError = e; break }
                    if (lastError == null || index == 0) lastError = e
                    if (e.code == 429) break // 이 모델 사용량 끝 → 다음 모델
                    if (attempt == 0) Thread.sleep(1200)
                } catch (e: java.net.SocketTimeoutException) {
                    lastError = IOException("Gemini 응답이 너무 늦어요. 잠시 뒤 다시 해 보세요.")
                    break
                }
            }
        }
        throw lastError ?: IOException("Gemini 가 응답하지 않아요")
    }

    private fun generateOnce(apiKey: String, model: String, system: String, text: String): String {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(
                JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))
            ))
            .put("generationConfig", JSONObject().put("temperature", 0.2))

        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10000
            conn.readTimeout = 30000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("x-goog-api-key", apiKey)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(raw).getJSONObject("error").optString("message") }.getOrNull()
                throw HttpError(code, friendlyError(code, msg))
            }
            val parts = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")
                ?: throw IOException("Gemini 가 답을 주지 않았어요 (안전 필터에 걸렸을 수 있어요)")
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                if (p.optBoolean("thought", false)) continue
                sb.append(p.optString("text"))
            }
            val out = sb.toString().trim()
            if (out.isEmpty()) throw IOException("Gemini 결과가 비어 있어요")
            return out
        } finally {
            conn.disconnect()
        }
    }

    private fun friendlyError(code: Int, msg: String?): String = when {
        code == 400 && msg?.contains("API key", true) == true -> "API 키가 올바르지 않아요. 설정에서 키를 확인하세요."
        code == 403 -> "API 키 권한이 없어요 (403). 설정에서 키를 확인하세요."
        code == 404 -> "모델 이름을 찾을 수 없어요 (404). 설정의 모델 이름을 확인하세요."
        code == 429 -> "무료 사용량을 넘었어요 (429). 잠시 뒤 다시 해 보세요."
        code == 503 || code == 500 || code == 502 || code == 504 ->
            "Gemini 서버가 지금 붐벼요 ($code). 키는 정상이에요 — 잠시 뒤 다시 눌러 주세요."
        else -> "Gemini 오류 ($code) ${msg.orEmpty()}".trim()
    }
}
