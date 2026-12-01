package com.kim.keyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import java.util.concurrent.Executors

class KeyboardService : InputMethodService() {

    private val composer = HangulComposer()
    private var kv: KeyboardView? = null
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    /** 검사·번역을 요청할 때의 입력창 글 (바꾸기 전에 그대로인지 확인용) */
    private data class Snapshot(val selection: Boolean, val text: String)
    private data class Pending(val snap: Snapshot, val result: String)

    private var pending: Pending? = null
    private var lastSnap: Snapshot? = null
    private var requestId = 0
    private var sensitive = false

    private val langs = listOf(
        "ko" to "한국어", "en" to "영어", "ja" to "일본어", "zh-CN" to "중국어",
        "es" to "스페인어", "fr" to "프랑스어", "de" to "독일어", "vi" to "베트남어",
    )
    private fun langName(code: String) = langs.firstOrNull { it.first.equals(code, true) }?.second ?: code

    override fun onCreateInputView(): View = KeyboardView(this, this).also { kv = it }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        composer.reset()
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
        if (!restarting) closeResult()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        currentInputConnection?.finishComposingText()
        composer.reset()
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
        worker.shutdownNow()
        super.onDestroy()
    }

    // ================= 글자 입력 =================

    fun onText(s: String) {
        val ic = currentInputConnection ?: return
        val ch = s.singleOrNull()
        ic.beginBatchEdit()
        if (ch != null && HangulComposer.isJamo(ch)) {
            val done = composer.input(ch)
            if (done.isNotEmpty()) ic.commitText(done, 1)
            ic.setComposingText(composer.composing, 1)
        } else {
            finishComposing(ic)
            ic.commitText(s, 1)
        }
        ic.endBatchEdit()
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
        }
        updatePreview()
    }

    fun onEnter() {
        currentInputConnection?.let { finishComposing(it) }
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

    private fun updatePreview() {
        kv?.setPreview(composer.composing)
    }

    // ================= 맞춤법 · 번역 =================

    /** 선택한 글이 있으면 그것을, 없으면 입력창 전체 글을 가져온다. */
    private fun grabText(): Snapshot? {
        val ic = currentInputConnection ?: return null
        finishComposing(ic)
        updatePreview()
        val sel = ic.getSelectedText(0)?.toString()
        if (!sel.isNullOrEmpty()) return Snapshot(true, sel)
        val before = ic.getTextBeforeCursor(MAX_GRAB, 0)?.toString().orEmpty()
        val after = ic.getTextAfterCursor(MAX_GRAB, 0)?.toString().orEmpty()
        return Snapshot(false, before + after)
    }

    private fun checkUsable(snap: Snapshot?, limit: Int): Boolean {
        val v = kv ?: return false
        when {
            sensitive -> v.showMessage("비밀번호 칸에서는 쓸 수 없어요")
            snap == null || snap.text.isBlank() -> v.showMessage("먼저 글을 입력하세요", "글 일부만 하려면 그 부분을 선택한 뒤 누르세요.")
            snap.text.length > limit -> v.showMessage("글이 너무 길어요 (${limit}자까지)", "고칠 부분만 선택한 뒤 다시 눌러 보세요.")
            else -> return true
        }
        return false
    }

    fun runSpellCheck() {
        val snap = grabText()
        if (!checkUsable(snap, TextTools.MAX_SPELL)) return
        snap!!
        val id = ++requestId
        pending = null
        kv?.showLoading("맞춤법 검사 중…")
        worker.execute {
            val r = runCatching { TextTools.checkSpelling(snap.text) }
            main.post {
                if (id != requestId) return@post
                val v = kv ?: return@post
                r.onSuccess { res ->
                    if (res.text == snap.text) {
                        v.showMessage("✓ 맞춤법 오류가 없어요", snap.text)
                    } else {
                        pending = Pending(snap, res.text)
                        val n = if (res.fixes > 0) "${res.fixes}곳" else "몇 곳"
                        v.showResult("맞춤법 · $n 고쳤어요", res.text, canApply = true, langs = null, selectedLang = null)
                    }
                }.onFailure { e ->
                    v.showMessage("맞춤법 검사 실패", e.message ?: "인터넷 연결을 확인하세요")
                }
            }
        }
    }

    /** [target] 이 null 이면 자동(한글→영어, 그 밖→한국어). [again] 이면 방금 글을 다른 언어로 다시 번역. */
    fun runTranslate(target: String?, again: Boolean = false) {
        val snap = if (again) lastSnap else grabText()
        if (!checkUsable(snap, TextTools.MAX_TRANSLATE)) return
        snap!!
        lastSnap = snap
        val tl = target ?: TextTools.autoTarget(snap.text)
        val id = ++requestId
        pending = null
        kv?.showLoading("${langName(tl)}로 번역 중…")
        worker.execute {
            val r = runCatching { TextTools.translate(snap.text, tl) }
            main.post {
                if (id != requestId) return@post
                val v = kv ?: return@post
                r.onSuccess { res ->
                    pending = Pending(snap, res.text)
                    val from = if (res.sourceLang.isNotEmpty()) langName(res.sourceLang) + " → " else ""
                    v.showResult("번역 · $from${langName(tl)}", res.text, canApply = res.text != snap.text, langs = langs, selectedLang = tl)
                }.onFailure { e ->
                    v.showMessage("번역 실패", e.message ?: "인터넷 연결을 확인하세요")
                }
            }
        }
    }

    /** 결과로 입력창 글(또는 선택한 부분)을 바꾼다. */
    fun applyResult() {
        val p = pending ?: return
        val ic = currentInputConnection ?: return
        finishComposing(ic)
        ic.beginBatchEdit()
        val ok: Boolean
        if (p.snap.selection) {
            ok = ic.getSelectedText(0)?.toString() == p.snap.text
            if (ok) ic.commitText(p.result, 1)
        } else {
            val before = ic.getTextBeforeCursor(MAX_GRAB, 0)?.toString().orEmpty()
            val after = ic.getTextAfterCursor(MAX_GRAB, 0)?.toString().orEmpty()
            ok = before + after == p.snap.text
            if (ok) {
                ic.deleteSurroundingText(before.length, after.length)
                ic.commitText(p.result, 1)
            }
        }
        ic.endBatchEdit()
        updatePreview()
        if (ok) closeResult()
        else kv?.showMessage("그 사이 글이 바뀌었어요", "맞춤법·번역 버튼을 다시 눌러 주세요.")
    }

    fun copyResult() {
        val p = pending ?: return
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("result", p.result))
    }

    fun closeResult() {
        requestId++
        pending = null
        kv?.hideResult()
    }

    companion object {
        private const val MAX_GRAB = 5000
    }
}
