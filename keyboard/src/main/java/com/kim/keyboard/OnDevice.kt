package com.kim.keyboard

import android.content.Context
import com.google.mlkit.genai.common.DownloadCallback
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.proofreading.Proofreader
import com.google.mlkit.genai.proofreading.ProofreaderOptions
import com.google.mlkit.genai.proofreading.Proofreading
import com.google.mlkit.genai.proofreading.ProofreadingRequest
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 폰 안의 Gemini Nano(ML Kit GenAI 맞춤법)로 고치기 — 인터넷·API 키·횟수 제한 없음, 무료.
 * 지원하는 폰(AICore 가 있는 최신 갤럭시 등)에서만 동작하고, 아니면 다른 엔진으로 넘어간다.
 * 모든 함수는 백그라운드 스레드에서 불러야 한다 (결과를 기다림).
 */
object OnDevice {

    enum class Status { UNKNOWN, AVAILABLE, DOWNLOADABLE, DOWNLOADING, UNAVAILABLE }

    @Volatile var status = Status.UNKNOWN
        private set
    @Volatile var downloadedBytes = 0L
        private set
    @Volatile private var client: Proofreader? = null
    @Volatile private var checkedAt = 0L
    @Volatile private var downloadStarted = false

    private fun client(ctx: Context): Proofreader =
        client ?: synchronized(this) {
            client ?: Proofreading.getClient(
                ProofreaderOptions.builder(ctx.applicationContext)
                    .setInputType(ProofreaderOptions.InputType.KEYBOARD)
                    .setLanguage(ProofreaderOptions.Language.KOREAN)
                    .build()
            ).also { client = it }
        }

    /** 지원 여부를 확인 (10분마다 다시). 받을 수 있으면 [autoDownload] 일 때 내려받기를 시작. */
    fun check(ctx: Context, autoDownload: Boolean = true): Status {
        val now = System.currentTimeMillis()
        if (status == Status.AVAILABLE || (status != Status.UNKNOWN && now - checkedAt < 10 * 60_000)) return status
        checkedAt = now
        status = runCatching {
            when (client(ctx).checkFeatureStatus().get(10, TimeUnit.SECONDS)) {
                FeatureStatus.AVAILABLE -> Status.AVAILABLE
                FeatureStatus.DOWNLOADABLE -> Status.DOWNLOADABLE
                FeatureStatus.DOWNLOADING -> Status.DOWNLOADING
                else -> Status.UNAVAILABLE
            }
        }.getOrDefault(Status.UNAVAILABLE)
        if (status == Status.DOWNLOADABLE && autoDownload) download(ctx)
        return status
    }

    /** 모델 내려받기 시작 (한 번만). 끝나면 status 가 AVAILABLE 로 바뀐다. */
    fun download(ctx: Context) {
        if (downloadStarted) return
        downloadStarted = true
        status = Status.DOWNLOADING
        runCatching {
            client(ctx).downloadFeature(object : DownloadCallback {
                override fun onDownloadStarted(bytesToDownload: Long) {}
                override fun onDownloadProgress(totalBytesDownloaded: Long) { downloadedBytes = totalBytesDownloaded }
                override fun onDownloadCompleted() { status = Status.AVAILABLE }
                override fun onDownloadFailed(e: GenAiException) {
                    status = Status.DOWNLOADABLE; downloadStarted = false; checkedAt = 0
                }
            })
        }.onFailure { status = Status.UNAVAILABLE; downloadStarted = false }
    }

    fun ready(ctx: Context): Boolean = check(ctx) == Status.AVAILABLE

    /** 한 줄씩(긴 줄은 문장 단위로) 고친다. 모델 입력 한도가 짧아서. */
    fun proofread(ctx: Context, text: String): String {
        val p = client(ctx)
        return text.split('\n').joinToString("\n") { line ->
            if (line.isBlank()) line else chunks(line).joinToString("") { fix(p, it) }
        }
    }

    private fun fix(p: Proofreader, part: String): String {
        val core = part.trim()
        if (core.isEmpty() || core.none { it.isLetter() }) return part
        val out = try {
            p.runInference(ProofreadingRequest.builder(core).build()).get(20, TimeUnit.SECONDS)
                .results.firstOrNull()?.text?.trim()
        } catch (e: Exception) {
            val cause = e.cause ?: e
            if (cause is GenAiException) throw IOException("폰 안 AI 오류 (${cause.errorCode})", cause)
            throw IOException("폰 안 AI 가 응답하지 않아요", e)
        }
        if (out.isNullOrEmpty()) return part
        // 앞뒤 공백은 원문 그대로
        val lead = part.takeWhile { it.isWhitespace() }
        val trail = part.takeLastWhile { it.isWhitespace() }
        return lead + out + trail
    }

    /** 약 150자 안쪽으로, 가능하면 문장 끝(. ? ! ~)이나 띄어쓰기에서 자른다. */
    internal fun chunks(line: String, max: Int = 150): List<String> {
        if (line.length <= max) return listOf(line)
        val out = mutableListOf<String>()
        var start = 0
        while (start < line.length) {
            var end = minOf(start + max, line.length)
            if (end < line.length) {
                val cut = (end downTo start + max / 2).firstOrNull { line[it - 1] in ".?!~" && line[it].isWhitespace() }
                    ?: (end downTo start + max / 2).firstOrNull { line[it].isWhitespace() }
                if (cut != null) end = cut + 1
            }
            out += line.substring(start, end)
            start = end
        }
        return out
    }
}
