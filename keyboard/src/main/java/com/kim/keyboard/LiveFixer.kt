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
        /** 고칠 곳 제안. [hunks] 를 하나씩 눌러서 바꿀 수 있고, [applied] 는 이미 바꾼 것 */
        class Suggest(
            val original: String, val fixed: String,
            val hunks: List<Diff.Hunk> = Diff.hunks(original, fixed), val applied: Set<Int> = emptySet(),
        ) : State() {
            /** 지금 입력창에 있어야 할 글 */
            val current: String = Diff.build(original, fixed, hunks, applied)
        }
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

    private val runCheck = Runnable { check() }
    private val clearApplied = Runnable { if (state is State.Applied) set(State.Idle) }

    val enabled: Boolean get() = prefs.liveFix

    /** 글자가 바뀔 때마다 부르기 → 멈추면 검사 */
    fun onTextChanged() {
        if (!prefs.liveFix) { if (state !is State.Idle) set(State.Idle); return }
        gen++
        handler.removeCallbacks(runCheck)
        when (val s = state) {
            // 하나씩 바꾸는 중이면(입력창 글이 그대로면) 제안 유지
            is State.Suggest -> if (target.peek() != s.current) set(State.Idle)
            is State.Checking -> set(State.Idle)
            // 방금 고친 글 그대로면 되돌리기 버튼 유지, 이어서 썼으면 정리
            is State.Applied -> if (target.peek() != s.fixed) set(State.Idle)
            else -> {}
        }
        // 멈추고 0.7초 뒤 검사 (너무 짧으면 쓰는 중에 자꾸 검사함)
        handler.postDelayed(runCheck, if (engine.aiOn) 700L else 600L)
    }

    private fun check() {
        if (target.isSensitive()) return
        val text = target.peek() ?: return
        val trimmed = text.trim()
        if (trimmed.length < 2 || text.length > engine.maxLength) return
        if (!trimmed.any { it.isLetter() }) return
        if (Cmd.parse(text) != null) return // "//명령" 을 쓰는 중이면 맞춤법 검사 안 함
        if (text == lastChecked || text in ignored) return
        lastChecked = text
        val myGen = gen
        set(State.Checking(text))
        worker.execute {
            val r = runCatching { engine.spell(text, live = true).text }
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
                    set(State.Idle)
                    // 모든 모델이 잠깐 한도에 닿음 → 알림 없이, 자리가 나면 조용히 다시 검사
                    if (e is AiBusy) {
                        handler.removeCallbacks(runCheck)
                        handler.postDelayed(runCheck, e.waitMs)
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

    /** 제안 전체를 바꾸기 */
    fun applySuggestion() {
        val s = state as? State.Suggest ?: return
        apply(s.original, s.fixed, from = s.current)
    }

    /** 고칠 곳 하나를 눌렀을 때: 바꾸거나, 이미 바꾼 거면 되돌리기 (되돌린 건 다음부터 안 고침) */
    fun toggle(i: Int) {
        val s = state as? State.Suggest ?: return
        if (i !in s.hunks.indices) return
        val undoing = i in s.applied
        if (undoing) prefs.rejectFix(s.hunks[i].old(s.original), s.hunks[i].new(s.fixed))
        val next = State.Suggest(s.original, s.fixed, s.hunks, if (undoing) s.applied - i else s.applied + i)
        if (target.peek() != s.current) { set(State.Idle); return }
        if (!target.replaceWhole(s.current, next.current)) return
        lastChecked = next.current
        if (next.applied.size == s.hunks.size) {
            set(State.Applied(s.original, s.fixed))
            handler.removeCallbacks(clearApplied)
            handler.postDelayed(clearApplied, 6000)
        } else set(next)
    }

    /** 남은 제안은 무시 (그 고침들은 다음부터 안 함) */
    fun dismissRest() {
        val s = state as? State.Suggest ?: return
        for ((k, h) in s.hunks.withIndex()) if (k !in s.applied) prefs.rejectFix(h.old(s.original), h.new(s.fixed))
        lastChecked = s.current
        set(State.Idle)
    }

    private fun apply(original: String, fixed: String, from: String = original) {
        if (target.peek() != from) { set(State.Idle); return }
        if (target.replaceWhole(from, fixed)) {
            lastChecked = fixed
            set(State.Applied(original, fixed))
            handler.removeCallbacks(clearApplied)
            handler.postDelayed(clearApplied, 6000)
        } else if (from == original) {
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
