package com.kim.keyboard

import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager

class KeyboardService : InputMethodService(), AssistController.Target, LiveFixer.Target {

    private val composer = HangulComposer()
    private var kv: KeyboardView? = null
    private var sensitive = false
    /** 바로 앞에 한글 자모를 쳤는지 (조합이 뜻하지 않게 끊겼을 때 앞 글자에 이어 붙이기 위해) */
    private var resumeOk = false
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private val previewTask = Runnable { updatePreviewNow() }
    lateinit var assist: AssistController
        private set
    lateinit var live: LiveFixer
        private set

    override fun onCreate() {
        super.onCreate()
        assist = AssistController(this, this)
        live = LiveFixer(this, this) { updatePreviewNow() }
    }

    override fun onCreateInputView(): View = KeyboardView(this, this).also { kv = it; assist.panel = it.panel }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        composer.reset()
        if (!restarting) resumeOk = false
        live.reset()
        updatePreview()
        val v = kv ?: return
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        sensitive = (cls == InputType.TYPE_CLASS_TEXT && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        )) || (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)

        when {
            cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE ||
                cls == InputType.TYPE_CLASS_DATETIME -> v.switchMode(KeyboardView.Mode.SYMBOLS)
            sensitive || variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_URI -> v.switchMode(KeyboardView.Mode.ENGLISH)
            v.mode == KeyboardView.Mode.SYMBOLS -> v.switchMode(KeyboardView.Mode.KOREAN)
        }

        val noAction = info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        v.enterLabel = if (noAction) "⏎" else when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH -> "검색"
            EditorInfo.IME_ACTION_GO -> "이동"
            EditorInfo.IME_ACTION_SEND -> "전송"
            EditorInfo.IME_ACTION_NEXT -> "다음"
            EditorInfo.IME_ACTION_DONE -> "완료"
            else -> "⏎"
        }
        v.setGeminiOn(assist.engine.aiOn)
        if (!restarting) assist.onClose()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        currentInputConnection?.finishComposingText()
        composer.reset()
        live.reset()
        updatePreview()
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        // 사용자가 커서를 다른 곳으로 옮기면 조합을 끝낸다
        if (composer.isComposing && candidatesEnd != -1 &&
            (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)
        ) {
            composer.reset()
            currentInputConnection?.finishComposingText()
            updatePreview()
        }
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        assist.shutdown()
        live.shutdown()
        super.onDestroy()
    }

    // ================= 글자 입력 =================

    fun onText(s: String) {
        val ic = currentInputConnection ?: return
        val ch = s.singleOrNull()
        ic.beginBatchEdit()
        if (ch != null && HangulComposer.isJamo(ch)) {
            if (!composer.isComposing && resumeOk) resumeSyllable(ic)
            resumeOk = true
            val done = composer.input(ch)
            if (done.isNotEmpty()) ic.commitText(done, 1)
            ic.setComposingText(composer.composing, 1)
        } else {
            finishComposing(ic)
            ic.commitText(s, 1)
            resumeOk = false
        }
        ic.endBatchEdit()
        live.onTextChanged()
        updatePreview()
    }

    fun onSpace() = onText(" ")

    fun onBackspace() {
        val ic = currentInputConnection ?: return
        if (composer.backspace()) {
            if (composer.isComposing) ic.setComposingText(composer.composing, 1)
            else ic.commitText("", 1)
        } else {
            sendDownUpKeyEvents(android.view.KeyEvent.KEYCODE_DEL)
            resumeOk = false
        }
        live.onTextChanged()
        updatePreview()
    }

    fun onEnter() {
        currentInputConnection?.let { finishComposing(it) }
        resumeOk = false
        live.reset()
        updatePreview()
        sendKeyChar('\n') // 검색·전송 같은 동작이 있으면 그것을, 없으면 줄바꿈
    }

    fun showImePicker() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
    }

    private fun finishComposing(ic: InputConnection) {
        if (composer.isComposing) {
            ic.finishComposingText()
            composer.reset()
        }
    }

    /**
     * 조합이 (앱이 커서를 다시 알려 주는 타이밍 등으로) 뜻하지 않게 끊긴 뒤 자모를 치면
     * 바로 앞 글자를 다시 조합 상태로 불러온다 → "머ㄱ어" 대신 "먹어".
     */
    private fun resumeSyllable(ic: InputConnection) {
        if (!ic.getSelectedText(0).isNullOrEmpty()) return
        val prev = ic.getTextBeforeCursor(1, 0)?.singleOrNull() ?: return
        if (prev !in '가'..'힣') return
        if (composer.load(prev)) ic.deleteSurroundingText(1, 0)
    }

    /** 실시간 줄 미리보기: 글자마다 입력창 전체를 읽으면 느려져서 잠깐 모았다가 한 번에 */
    private fun updatePreview() {
        ui.removeCallbacks(previewTask)
        ui.postDelayed(previewTask, 150)
    }

    private fun updatePreviewNow() {
        if (!::live.isInitialized) return
        kv?.showLive(live.state, peek().orEmpty())
    }

    // ================= 맞춤법 · 번역: 글 읽고 바꾸기 =================

    /** 선택한 글이 있으면 그것을, 없으면 입력창 전체 글을 가져온다. */
    override fun read(): AssistController.Snapshot? {
        val ic = currentInputConnection ?: return null
        finishComposing(ic)
        updatePreview()
        val sel = ic.getSelectedText(0)?.toString()
        if (!sel.isNullOrEmpty()) return AssistController.Snapshot(true, sel)
        val before = ic.getTextBeforeCursor(MAX_GRAB, 0)?.toString().orEmpty()
        val after = ic.getTextAfterCursor(MAX_GRAB, 0)?.toString().orEmpty()
        return AssistController.Snapshot(false, before + after)
    }

    override fun replace(snap: AssistController.Snapshot, result: String): String? {
        val ic = currentInputConnection ?: return "입력창을 찾지 못했어요"
        finishComposing(ic)
        ic.beginBatchEdit()
        val ok: Boolean
        if (snap.selection) {
            ok = ic.getSelectedText(0)?.toString() == snap.text
            if (ok) ic.commitText(result, 1)
        } else {
            val before = ic.getTextBeforeCursor(MAX_GRAB, 0)?.toString().orEmpty()
            val after = ic.getTextAfterCursor(MAX_GRAB, 0)?.toString().orEmpty()
            ok = before + after == snap.text
            if (ok) {
                ic.deleteSurroundingText(before.length, after.length)
                ic.commitText(result, 1)
            }
        }
        ic.endBatchEdit()
        updatePreview()
        return if (ok) null else "그 사이 글이 바뀌었어요. 버튼을 다시 눌러 주세요."
    }

    override fun isSensitive() = sensitive

    // ================= 실시간 맞춤법 =================

    override fun peek(): String? {
        val ic = currentInputConnection ?: return null
        val before = ic.getTextBeforeCursor(MAX_GRAB, 0)?.toString() ?: return null
        val after = ic.getTextAfterCursor(MAX_GRAB, 0)?.toString().orEmpty()
        return before + after
    }

    override fun replaceWhole(old: String, new: String): Boolean {
        val ic = currentInputConnection ?: return false
        val wasComposing = composer.isComposing
        ic.beginBatchEdit()
        try {
            val before = ic.getTextBeforeCursor(MAX_GRAB, 0)?.toString().orEmpty()
            val after = ic.getTextAfterCursor(MAX_GRAB, 0)?.toString().orEmpty()
            if (before + after != old) return false
            ic.finishComposingText()
            composer.reset()
            ic.deleteSurroundingText(before.length, after.length)
            ic.commitText(new, 1)
            // 쓰던 글자를 이어서 조합할 수 있게 (가 → 고친 뒤에도 ㄴ 을 치면 간)
            if (wasComposing && after.isEmpty() && new.isNotEmpty() && composer.load(new.last())) {
                ic.setComposingRegion(new.length - 1, new.length)
            }
            return true
        } finally {
            ic.endBatchEdit()
            updatePreview()
        }
    }

    companion object {
        private const val MAX_GRAB = 5000
    }
}
