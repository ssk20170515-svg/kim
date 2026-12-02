package com.kim.keyboard

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.NotFoundException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.MessageCreateParams
import java.io.IOException
import java.time.Duration

/** Anthropic Claude (공식 Java SDK). 백그라운드 스레드에서만. */
object Claude {

    const val OPUS = "claude-opus-5-5"
    const val HAIKU = "claude-haiku-5-5"

    private var client: AnthropicClient? = null
    private var clientKey: String? = null

    @Synchronized private fun client(key: String): AnthropicClient {
        val c = client
        if (c != null && clientKey == key) return c
        c?.close()
        return AnthropicOkHttpClient.builder()
            .apiKey(key)
            .timeout(Duration.ofSeconds(40))
            .maxRetries(1)
            .build()
            .also { client = it; clientKey = key }
    }

    fun generate(apiKey: String, model: String, system: String, text: String): String {
        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(4096L)
            .system(system)
            .addUserMessage(text)
            // 맞춤법·번역처럼 짧은 일은 낮은 effort 로 빠르게
            .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build())
            // 안전 필터가 거절하면 서버가 알아서 다른 모델로 다시 시도
            .addBeta("server-side-fallback-2026-07-01")
            .fallbacksDefault()
            .build()
        val msg = try {
            client(apiKey).beta().messages().create(params)
        } catch (e: UnauthorizedException) {
            throw IOException("Claude API 키가 올바르지 않아요. 설정에서 키를 확인하세요.")
        } catch (e: PermissionDeniedException) {
            throw IOException("Claude API 키 권한이 없어요 (403).")
        } catch (e: NotFoundException) {
            throw IOException("Claude 모델을 찾을 수 없어요 (404): $model")
        } catch (e: RateLimitException) {
            throw IOException("Claude 사용량 한도에 닿았어요 (429). 잠시 뒤 다시 해 보세요.")
        } catch (e: AnthropicServiceException) {
            throw IOException("Claude 오류 (${e.statusCode()}). 잠시 뒤 다시 해 보세요.")
        } catch (e: AnthropicIoException) {
            throw IOException("Claude 에 연결하지 못했어요. 인터넷을 확인하세요.")
        }
        if (msg.stopReason().orElse(null) == BetaStopReason.REFUSAL) {
            throw IOException("Claude 가 이 글은 처리하지 않았어요.")
        }
        val out = msg.content().joinToString("") { b -> b.text().map { it.text() }.orElse("") }.trim()
        if (out.isEmpty()) throw IOException("Claude 결과가 비어 있어요")
        return out
    }
}
