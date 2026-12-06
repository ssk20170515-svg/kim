package com.kim.keyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/**
 * 맞춤법·번역·다듬기 버튼의 공통 동작.
 * 글을 읽고 바꾸는 방법만 [Target] 으로 다르게: 내 키보드는 InputConnection, 삼성 키보드 위 버튼은 접근성.
 */
class AssistController(private val context: Context, private val target: Target) : ResultPanel.Listener {

    /** 요청할 때의 글. [selection] 이면 선택한 부분만. [whole] 은 바꾸기 전 확인용 전체 글. */
    data class Snapshot(val selection: Boolean, val text: String, val whole: String = text, val start: Int = 0, val end: Int = 0)

    interface Target {
        fun read(): Snapshot?
        /** 바꾸기 성공이면 null, 실패면 이유 */
        fun replace(snap: Snapshot, result: String): String?
        fun isSensitive(): Boolean
        fun onPanelChanged() {}
    }

    var panel: ResultPanel? = null
    val engine = TextEngine(context)

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var requestId = 0
    private var pendingSnap: Snapshot? = null
    private var pendingResult: String? = null
    private var lastSnap: Snapshot? = null

    private val prefs = Prefs(context)
    /** 결과 아래 버튼이 번역 언어인지 말투인지 */
    private var chipsAreStyles = false

    /** AI 엔진이 있으면 맞춤법 결과 아래에 말투 버튼도 보여 줌 */
    private fun styleChips() = if (engine.aiOn) STYLES else null

    fun spell() = run("맞춤법 검사 중…", null) { snap ->
        val r = engine.spell(snap.text)
        if (r.text == snap.text) {
            if (engine.aiOn) Out.Show("✓ 맞춤법 오류가 없어요 · 아래에서 말투 바꾸기", snap.text, STYLES, null, styles = true)
            else Out.Message("✓ 맞춤법 오류가 없어요", snap.text)
        } else Out.Show(r.title, r.text, styleChips(), null, original = snap.text, styles = true)
    }

    fun translate(targetLang: String?, again: Boolean = false) {
        val snapForTarget = if (again) lastSnap else null
        run(null, if (again) snapForTarget else null) { snap ->
            val tl = targetLang ?: TextTools.autoTarget(snap.text)
            val name = Langs.name(tl) ?: tl
            val r = engine.translate(snap.text, tl, name)
            Out.Show(r.title, r.text, Langs.list, tl)
        }
    }

    /** 말투 바꾸기. [style] 이 없으면 지난번에 고른 것 (처음엔 공손하게) */
    fun restyle(style: String? = null, again: Boolean = false) {
        if (!engine.aiOn) {
            panel?.showMessage("말투 바꾸기는 AI 엔진이 필요해요", "맞춤키보드 앱 → AI 엔진에서 Groq 나 Gemini 키를 넣어 주세요 (무료).")
            target.onPanelChanged()
            return
        }
        val s = style ?: prefs.lastStyle
        prefs.lastStyle = s
        val label = STYLES.firstOrNull { it.first == s }?.second ?: "말투"
        run("$label 바꾸는 중…", if (again) lastSnap else null) { snap ->
            val r = engine.restyle(snap.text, s)
            Out.Show(r.title, r.text, STYLES, s, styles = true)
        }
    }

    /** 입력창의 "보낼 글 //명령" 을 AI 가 명령대로 */
    fun command() {
        if (!engine.aiOn) {
            panel?.showMessage("명령은 AI 엔진이 필요해요", "맞춤키보드 앱 → AI 엔진에서 Groq 나 Gemini 키를 넣어 주세요 (무료).")
            target.onPanelChanged()
            return
        }
        run("AI 가 명령대로 하는 중…", null) { snap ->
            val c = Cmd.parse(snap.text)
            if (c == null || c.second.isBlank()) {
                Out.Message("명령이 없어요", "글 뒤에 // 를 쓰고 명령을 적어 보세요.\n예) 내일 늦을 것 같아 //공손하게 사과하는 말로")
            } else {
                val r = engine.command(c.first, c.second)
                Out.Show(r.title, r.text, null, null)
            }
        }
    }

    private sealed class Out {
        class Message(val title: String, val body: String) : Out()
        class Show(
            val title: String, val body: String, val langs: List<Pair<String, String>>?, val selected: String?,
            val original: String? = null, val styles: Boolean = false,
        ) : Out()
    }

    private fun run(loading: String?, reuse: Snapshot?, work: (Snapshot) -> Out) {
        val p = panel ?: return
        val snap = reuse ?: target.read()
        val limit = engine.maxLength
        when {
            target.isSensitive() -> { p.showMessage("비밀번호 칸에서는 쓸 수 없어요"); target.onPanelChanged(); return }
            snap == null || snap.text.isBlank() -> {
                p.showMessage("먼저 글을 입력하세요", "글 일부만 하려면 그 부분을 선택한 뒤 누르세요.")
                target.onPanelChanged(); return
            }
            snap.text.length > limit -> {
                p.showMessage("글이 너무 길어요 (${limit}자까지)", "고칠 부분만 선택한 뒤 다시 눌러 보세요.")
                target.onPanelChanged(); return
            }
        }
        snap!!
        lastSnap = snap
        val id = ++requestId
        pendingSnap = null
        pendingResult = null
        p.showLoading(loading ?: (if (engine.aiOn) "AI 가 번역 중…" else "번역 중…"))
        target.onPanelChanged()
        worker.execute {
            val r = runCatching { work(snap) }
            main.post {
                if (id != requestId) return@post
                val panel = panel ?: return@post
                r.onSuccess { out ->
                    when (out) {
                        is Out.Message -> panel.showMessage(out.title, out.body)
                        is Out.Show -> {
                            chipsAreStyles = out.styles
                            pendingSnap = snap
                            pendingResult = out.body
                            panel.showResult(out.title, out.body, out.body != snap.text, out.langs, out.selected, out.original)
                        }
                    }
                }.onFailure { e ->
                    panel.showMessage("실패했어요", e.message ?: "인터넷 연결을 확인하세요")
                }
                target.onPanelChanged()
            }
        }
    }

    override fun onApply() {
        val snap = pendingSnap ?: return
        val result = pendingResult ?: return
        val err = target.replace(snap, result)
        if (err == null) onClose()
        else { panel?.showMessage("바꾸지 못했어요", err); target.onPanelChanged() }
    }

    override fun onCopy() {
        val result = pendingResult ?: return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("result", result))
    }

    override fun onClose() {
        requestId++
        pendingSnap = null
        pendingResult = null
        panel?.hide()
        target.onPanelChanged()
    }

    override fun onChip(code: String) {
        if (chipsAreStyles) restyle(code, again = true) else translate(code, again = true)
    }

    companion object {
        val STYLES = listOf(
            TextEngine.STYLE_POLITE to "공손하게",
            TextEngine.STYLE_FORMAL to "딱딱하게",
            TextEngine.STYLE_POLISH to "✨ 다듬기",
        )
    }

    fun shutdown() = worker.shutdownNow()
}
