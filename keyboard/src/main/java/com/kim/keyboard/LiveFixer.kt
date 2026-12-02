package com.kim.keyboard

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/**
 * 실시간 맞춤법: 글을 쓰다 잠깐 멈추면 자동으로 검사해서
 * (설정에 따라) 바로 고치거나, 고친 글을 보여 주고 누르면 고친다. 고친 뒤엔 되돌리기 가능.
 */
class LiveFixer(context: Context, private val target: Target, private val listener: (State) -> Unit) {

    interface Target {
        /** 입력창의 지금 글 전체 (조합 중인 글자 포함, 아무것도 바꾸지 않고 읽기만) */
        fun peek(): String?
        /** 입력창 글이 아직 [old] 이면 [new] 로 바꾸고 true */
        fun replaceWhole(old: String, new: String): Boolean
        fun isSensitive(): Boolean
    }

    sealed class State {
        object Idle : State()
        class Checking(val text: String) : State()
        class Suggest(val original: String, val fixed: String) : State()
        class Applied(val original: String, val fixed: String) : State()
        class Paused(val message: String) : State()
    }

    private val prefs = Prefs(context)
    private val engine = TextEngine(context)
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    var state: State = State.Idle
        private set
    private var gen = 0
    private var lastChecked: String? = null
    private val ignored = LinkedHashSet<String>()
    private var pausedUntil = 0L

    private val runCheck = Runnable { check() }
    private val clearApplied = Runnable { if (state is State.Applied) set(State.Idle) }

    val enabled: Boolean get() = prefs.liveFix

    /** 글자가 바뀔 때마다 부르기 → 멈추면 검사 */
    fun onTextChanged() {
        if (!prefs.liveFix) { if (state !is State.Idle) set(State.Idle); return }
        gen++
        handler.removeCallbacks(runCheck)
        when (val s = state) {
            is State.Suggest, is State.Checking -> set(State.Idle)
            // 방금 고친 글 그대로면 되돌리기 버튼 유지, 이어서 썼으면 정리
            is State.Applied -> if (target.peek() != s.fixed) set(State.Idle)
            else -> {}
        }
        handler.postDelayed(runCheck, if (engine.geminiOn) 1200L else 800L)
    }

    private fun check() {
        if (System.currentTimeMillis() < pausedUntil) return
        if (target.isSensitive()) return
        val text = target.peek() ?: return
        val trimmed = text.trim()
        if (trimmed.length < 2 || text.length > engine.maxLength) return
        if (!trimmed.any { it.isLetter() }) return
        if (text == lastChecked || text in ignored) return
        lastChecked = text
        val myGen = gen
        set(State.Checking(text))
        worker.execute {
            val r = runCatching { engine.spell(text).text }
            handler.post {
                if (myGen != gen) return@post // 그 사이 또 썼으면 버림 (새 검사가 예약돼 있음)
                r.onSuccess { fixed ->
                    if (fixed == text || fixed.isBlank() || !looksLikeCorrection(text, fixed)) {
                        set(State.Idle)
                    } else if (prefs.autoApply) {
                        apply(text, fixed)
                    } else {
                        set(State.Suggest(text, fixed))
                    }
                }.onFailure { e ->
                    lastChecked = null
                    val m = e.message.orEmpty()
                    if (m.contains("429") || m.contains("503") || m.contains("붐벼")) {
                        pausedUntil = System.currentTimeMillis() + 60_000
                        set(State.Paused("서버가 붐벼서 1분 쉬었다 다시 검사해요"))
                    } else {
                        set(State.Idle)
                    }
                }
            }
        }
    }

    /** 결과가 원문과 너무 다르면(모델이 고치지 않고 딴소리) 쓰지 않음 */
    private fun looksLikeCorrection(old: String, new: String): Boolean {
        if (new.length < old.length * 0.6 || new.length > old.length * 1.5 + 4) return false
        val changed = Diff.changed(old, new).sumOf { it.last - it.first + 1 }
        return changed <= maxOf(6, old.length / 2)
    }

    /** 제안을 눌렀을 때 */
    fun applySuggestion() {
        val s = state as? State.Suggest ?: return
        apply(s.original, s.fixed)
    }

    private fun apply(original: String, fixed: String) {
        if (target.peek() != original) { set(State.Idle); return }
        if (target.replaceWhole(original, fixed)) {
            lastChecked = fixed
            set(State.Applied(original, fixed))
            handler.removeCallbacks(clearApplied)
            handler.postDelayed(clearApplied, 6000)
        } else {
            set(State.Suggest(original, fixed))
        }
    }

    fun undo() {
        val s = state as? State.Applied ?: return
        if (target.peek() == s.fixed && target.replaceWhole(s.fixed, s.original)) {
            remember(s.original) // 되돌린 글은 다시 고치지 않기
            lastChecked = s.original
        }
        set(State.Idle)
    }

    fun dismiss() {
        (state as? State.Suggest)?.let { remember(it.original) }
        set(State.Idle)
    }

    fun reset() {
        gen++
        handler.removeCallbacks(runCheck)
        handler.removeCallbacks(clearApplied)
        lastChecked = null
        set(State.Idle)
    }

    fun shutdown() {
        reset()
        worker.shutdownNow()
    }

    private fun remember(s: String) {
        ignored += s
        if (ignored.size > 50) ignored.remove(ignored.first())
    }

    private fun set(s: State) {
        state = s
        listener(s)
    }
}
