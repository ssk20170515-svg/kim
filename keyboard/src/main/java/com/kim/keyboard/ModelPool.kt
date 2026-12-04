package com.kim.keyboard

import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** AI 가 잠깐 한도에 닿음. [waitMs] 뒤에 다시 하면 됨 */
open class AiBusy(val waitMs: Long) : IOException("잠시 후 다시 검사해요")

/**
 * 여러 모델에 나눠 보내기 (무료 한도는 모델마다 따로 셈).
 * 한도에 닿은 모델은 쉬게 하고, 답이 늦으면 다음 모델에도 같이 보내서 먼저 온 답을 씀.
 */
class ModelPool(private val perMin: Int) {

    /** 실패를 어떻게 다룰지 */
    sealed class Verdict {
        /** 키 오류 등: 다른 모델도 똑같음 → 바로 알림 */
        object Fatal : Verdict()
        /** 없는 모델: 다시 안 씀 */
        object Dead : Verdict()
        /** 한도·서버 붐빔: [ms] 동안 쉬기 */
        class Cool(val ms: Long) : Verdict()
        /** 이번만 다음 모델로 (네트워크 등) */
        object Skip : Verdict()
    }

    private val sent = HashMap<String, ArrayDeque<Long>>()
    private val coolUntil = HashMap<String, Long>()
    private val dead = HashSet<String>()

    @Synchronized fun pick(models: List<String>, now: Long): String? {
        for (m in models) {
            if (m in dead || (coolUntil[m] ?: 0L) > now) continue
            val q = sent.getOrPut(m) { ArrayDeque() }
            while (q.isNotEmpty() && now - q.first() > 60_000) q.removeFirst()
            if (q.size >= perMin) continue
            q.addLast(now)
            return m
        }
        return null
    }

    @Synchronized fun cool(model: String, ms: Long) {
        coolUntil[model] = System.currentTimeMillis() + ms.coerceIn(2_000L, 6 * 3_600_000L)
    }

    @Synchronized fun kill(model: String) { dead += model }

    @Synchronized fun soonest(models: List<String>, now: Long): Long {
        var best = 60_000L
        for (m in models) {
            if (m in dead) continue
            val cool = (coolUntil[m] ?: 0L) - now
            val q = sent[m]
            val slot = if (q != null && q.size >= perMin) 60_000 - (now - q.first()) else 0L
            best = minOf(best, maxOf(cool, slot, 0L))
        }
        return best.coerceAtLeast(1000L)
    }

    private class Attempt(val model: String, val out: String?, val error: Throwable?)

    /**
     * [models] 순서대로 보내 보고 먼저 온 답을 (모델, 답) 으로 돌려준다.
     * [hedgeMs] 안에 답이 없으면 다음 모델에도 같이 보냄. 다 막히면 [AiBusy].
     */
    fun race(
        models: List<String>, hedgeMs: Long, maxTries: Int,
        call: (String) -> String, judge: (Throwable) -> Verdict,
    ): Pair<String, String> {
        val results = LinkedBlockingQueue<Attempt>()
        var launched = 0
        var inFlight = 0
        fun launch(): Boolean {
            val m = pick(models, System.currentTimeMillis()) ?: return false
            launched++
            inFlight++
            exec.execute {
                val a = try { Attempt(m, call(m), null) } catch (t: Throwable) { Attempt(m, null, t) }
                results.put(a)
            }
            return true
        }
        if (!launch()) throw AiBusy(soonest(models, System.currentTimeMillis()))
        var lastError: Throwable? = null
        var busy = false
        while (inFlight > 0) {
            val a = results.poll(if (launched < 2) hedgeMs else 25_000L, TimeUnit.MILLISECONDS)
            if (a == null) {
                // 늦음 → 다른 모델에도 보내 둠 (먼저 오는 답을 씀)
                if (launched < 2) launch() else break
                continue
            }
            inFlight--
            if (a.out != null) return a.model to a.out
            val e = a.error ?: IOException("응답이 없어요")
            when (val v = judge(e)) {
                Verdict.Fatal -> throw (e as? IOException ?: IOException(e.message))
                Verdict.Dead -> kill(a.model)
                is Verdict.Cool -> { cool(a.model, v.ms); busy = true }
                Verdict.Skip -> {}
            }
            lastError = e
            if (inFlight == 0 && launched < maxTries) launch()
        }
        val le = lastError
        if (!busy && le is IOException) throw le
        throw AiBusy(soonest(models, System.currentTimeMillis()))
    }

    companion object {
        private val exec = Executors.newCachedThreadPool()
    }
}
