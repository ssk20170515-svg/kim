package com.kim.keyboard

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections

/**
 * Groq (무료 키, 아주 빠른 AI 서버) 호출. OpenAI 와 같은 방식의 주소.
 * 무료 한도는 모델마다 따로라서 여러 모델에 나눠 보냄. 백그라운드 스레드에서만.
 */
object Groq {

    private const val BASE = "https://api.groq.com/openai/v1"

    /** 한국어를 잘하는 순서. 없어진 모델은 알아서 건너뛰고, 새 모델은 목록 끝에 붙음 */
    private val PREFERRED = listOf(
        "moonshotai/kimi-k2-instruct-0905", "moonshotai/kimi-k2-instruct",
        "openai/gpt-oss-120b", "qwen/qwen3-32b",
        "meta-llama/llama-4-maverick-17b-128e-instruct", "llama-3.3-70b-versatile",
        "openai/gpt-oss-20b", "meta-llama/llama-4-scout-17b-16e-instruct",
    )
    /** 글 고치기에 안 맞는 모델 (음성·검열용 등) */
    private val NOT_CHAT = listOf("whisper", "tts", "guard", "playai", "orpheus", "compound", "allam", "distil", "embed", "8b", "instant")

    class GroqError(val code: Int, message: String, val raw: String, val retryAfterSec: Double?) : IOException(message)

    @Volatile private var available: List<String>? = null
    @Volatile var lastModel: String = ""
        private set
    private val pool = ModelPool(perMin = 20)
    private val noReasonParam = Collections.synchronizedSet(HashSet<String>())

    /** 지금 쓸 모델 순서 */
    fun models(): List<String> {
        val av = available ?: return PREFERRED
        val good = PREFERRED.filter { it in av }
        val extra = av.filter { id -> id !in PREFERRED && NOT_CHAT.none { id.contains(it, true) } }.sorted()
        return (good + extra).ifEmpty { PREFERRED }
    }

    /** 실시간 검사: 늦으면 다른 모델에도 같이 */
    fun generateLive(key: String, system: String, text: String): String = run(key, system, text, hedgeMs = 1200)

    /** 버튼으로 할 때 */
    fun generate(key: String, system: String, text: String): String = run(key, system, text, hedgeMs = 3000)

    private fun run(key: String, system: String, text: String, hedgeMs: Long): String {
        if (key.isBlank()) throw IOException("Groq 키를 넣어 주세요")
        val (m, out) = pool.race(models(), hedgeMs, maxTries = 6, call = { request(key, it, system, text) }, judge = { judge(it) })
        lastModel = m
        return out
    }

    private fun judge(e: Throwable): ModelPool.Verdict = when {
        e !is GroqError -> ModelPool.Verdict.Skip
        e.code == 401 -> ModelPool.Verdict.Fatal
        e.code == 403 -> if (e.raw.contains("model", true)) ModelPool.Verdict.Dead else ModelPool.Verdict.Fatal
        e.code == 404 -> ModelPool.Verdict.Dead
        e.code == 400 ->
            if (Regex("decommission|does not exist|not found|model_not_found|not supported", RegexOption.IGNORE_CASE).containsMatchIn(e.raw))
                ModelPool.Verdict.Dead
            else ModelPool.Verdict.Skip
        e.code == 413 -> ModelPool.Verdict.Cool(60_000) // 이 모델 1분 한도보다 글이 큼
        e.code == 429 -> ModelPool.Verdict.Cool(parseWait(e.raw) ?: e.retryAfterSec?.let { (it * 1000).toLong() } ?: 60_000)
        else -> ModelPool.Verdict.Cool(15_000) // 서버 붐빔 등
    }

    /** "Please try again in 7m12.5s" 같은 대기 시간 → ms */
    internal fun parseWait(raw: String): Long? {
        val m = Regex("try again in ([0-9hms.]+)", RegexOption.IGNORE_CASE).find(raw) ?: return null
        var total = 0.0
        var found = false
        for (g in Regex("([0-9]+(?:\\.[0-9]+)?)(ms|h|m|s)").findAll(m.groupValues[1])) {
            val v = g.groupValues[1].toDoubleOrNull() ?: continue
            found = true
            total += when (g.groupValues[2]) {
                "h" -> v * 3_600_000
                "m" -> v * 60_000
                "s" -> v * 1000
                else -> v
            }
        }
        return if (found) total.toLong() + 500 else null
    }

    private fun request(key: String, model: String, system: String, text: String): String {
        val withReason = model !in noReasonParam
        try {
            return send(key, model, system, text, withReason)
        } catch (e: GroqError) {
            // 생각(reasoning) 설정을 안 받는 모델이면 빼고 다시
            if (withReason && e.code == 400 && e.raw.contains("reasoning", true)) {
                noReasonParam += model
                return send(key, model, system, text, false)
            }
            throw e
        }
    }

    private fun send(key: String, model: String, system: String, text: String, reasoning: Boolean): String {
        val thinks = model.contains("gpt-oss")
        val body = JSONObject()
            .put("model", model)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", text)))
            .put("temperature", 0.1)
            .put("max_completion_tokens", (text.length * 3 + 256 + if (thinks) 1024 else 0).coerceAtMost(8192))
        if (reasoning) when {
            thinks -> body.put("reasoning_effort", "low")      // 짧게 생각하고 바로 답
            model.contains("qwen3") -> body.put("reasoning_effort", "none") // 생각 끄기
        }
        val conn = URL("$BASE/chat/completions").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10000
            conn.readTimeout = 30000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Authorization", "Bearer $key")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(raw).getJSONObject("error").optString("message") }.getOrNull()
                throw GroqError(code, friendlyError(code, msg), raw, conn.getHeaderField("retry-after")?.toDoubleOrNull())
            }
            val content = JSONObject(raw).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").optString("content")
            val out = content.replace(Regex("(?s)<think>.*?</think>"), "").trim()
            if (out.isEmpty()) throw IOException("Groq 결과가 비어 있어요")
            return out
        } catch (e: IOException) {
            if (e !is GroqError) conn.disconnect()
            throw e
        }
    }

    private fun friendlyError(code: Int, msg: String?): String = when (code) {
        401 -> "Groq 키가 올바르지 않아요. 설정에서 키를 확인하세요."
        403 -> "Groq 키 권한이 없어요 (403). ${msg.orEmpty()}".trim()
        413 -> "글이 너무 길어요 (Groq 413)"
        429 -> "Groq 무료 사용량을 넘었어요 (429). 잠시 뒤 다시 해 보세요."
        in 500..599, 498 -> "Groq 서버가 지금 붐벼요 ($code). 잠시 뒤 다시 해 보세요."
        else -> "Groq 오류 ($code) ${msg.orEmpty()}".trim()
    }

    // ---- 모델 목록 받기 + 미리 연결 ----
    @Volatile private var refreshedAt = 0L

    /** 쓸 수 있는 모델 목록을 받아 둠 (설정 테스트·키보드 올라올 때) */
    fun refreshModels(key: String): List<String> {
        val conn = URL("$BASE/models").openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("Authorization", "Bearer $key")
        val code = conn.responseCode
        val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(raw).getJSONObject("error").optString("message") }.getOrNull()
            throw GroqError(code, friendlyError(code, msg), raw, null)
        }
        val data = JSONObject(raw).optJSONArray("data") ?: JSONArray()
        val ids = (0 until data.length()).mapNotNull { i ->
            data.optJSONObject(i)?.takeIf { it.optBoolean("active", true) }?.optString("id")?.takeIf { it.isNotBlank() }
        }
        if (ids.isNotEmpty()) available = ids
        refreshedAt = System.currentTimeMillis()
        return ids
    }

    /** 키보드가 올라올 때: 미리 연결해 두고(첫 검사가 빨라짐) 모델 목록도 가끔 새로 받음 */
    @Volatile private var warmedAt = 0L
    fun warmUp(key: String) {
        val now = System.currentTimeMillis()
        if (key.isBlank() || now - warmedAt < 60_000) return
        warmedAt = now
        Thread { runCatching { refreshModels(key) } }.start()
    }
}
