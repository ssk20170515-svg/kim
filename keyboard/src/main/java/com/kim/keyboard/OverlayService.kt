package com.kim.keyboard

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * 삼성 키보드(또는 다른 아무 키보드) 위에 떠 있는 버튼.
 * 기본: 키보드 맨 윗줄 오른쪽에 [✓ 맞춤법][文A 번역][✨ 다듬기] 줄이 늘 보임 (채팅 입력칸을 가리지 않게).
 * 설정에서 바꾸면 예전처럼 작은 ✓ 동그라미 하나만.
 * 누르면 맞춤법·번역·다듬기 창을 키보드 바로 위에 띄운다.
 * 입력창의 글은 접근성 기능으로 읽고 바꾼다.
 */
class OverlayService : AccessibilityService(), AssistController.Target, LiveFixer.Target {

    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private lateinit var assist: AssistController
    private lateinit var live: LiveFixer
    private var strip: LinearLayout? = null
    private var stripText: TextView? = null
    private var stripAction: TextView? = null
    private var stripLp: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    private var retries = 0
    /** 마지막으로 글을 쓴(포커스를 받은) 입력칸 */
    private var lastEditable: AccessibilityNodeInfo? = null

    private var bubble: TextView? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var box: LinearLayout? = null
    private var boxLp: WindowManager.LayoutParams? = null
    private var panel: ResultPanel? = null
    private var polishChip: TextView? = null
    private var bar: LinearLayout? = null
    private var barLp: WindowManager.LayoutParams? = null
    private var barPolish: TextView? = null

    /** 키보드 창의 위쪽 끝 (화면 좌표). -1 이면 키보드 없음 */
    private var imeTop = -1
    /** 창의 y 값과 실제 화면 위치의 차이 (상태 표시줄 등) — 한 번 재서 보정 */
    private var yOffset = 0
    private var calibrated = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = Prefs(this)
        assist = AssistController(this, this)
        live = LiveFixer(this, this) { renderStrip(it) }
        handler.post(check)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val type = event.eventType
        // 글을 쓰는 칸을 기억해 둔다 (입력칸을 바로 못 찾는 앱 대비)
        if (type == AccessibilityEvent.TYPE_VIEW_FOCUSED || type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            runCatching { event.source }.getOrNull()?.takeIf { it.isEditable }?.let { lastEditable = it }
        }
        // 글자가 바뀌면 실시간 맞춤법 (키보드가 떠 있을 때만)
        if (type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED && imeTop >= 0) {
            if (::live.isInitialized) live.onTextChanged()
            return
        }
        // 창이 바뀔 때마다 조금 뒤에 키보드 상태를 다시 본다 (짧은 시간에 여러 번 와도 한 번만)
        scheduleCheck()
    }

    private fun scheduleCheck() {
        retries = 4
        handler.removeCallbacks(check)
        handler.postDelayed(check, 120)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        removeAll()
        if (::assist.isInitialized) assist.shutdown()
        if (::live.isInitialized) live.shutdown()
        super.onDestroy()
    }

    private val check = object : Runnable {
        override fun run() {
            refresh()
            // 키보드가 보이는 동안은 위치 변화를 놓치지 않게 가끔 다시 확인
            handler.removeCallbacks(this)
            if (imeTop >= 0) {
                handler.postDelayed(this, 800)
            } else if (retries-- > 0) {
                // 키보드가 올라오는 중(애니메이션)이라 아직 못 봤을 수 있음 → 조금 뒤 다시
                handler.postDelayed(this, 350)
            }
        }
    }

    private fun refresh() {
        val ime = runCatching { windows }.getOrNull()
            ?.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        // 입력칸을 찾았는지와 상관없이, 키보드가 보이면 버튼을 띄운다 (앱마다 입력칸 구조가 달라서)
        if (ime == null || ourKeyboardActive()) {
            imeTop = -1
            removeAll()
            return
        }
        val r = Rect()
        ime.getBoundsInScreen(r)
        if (r.height() < dp(80)) { imeTop = -1; removeAll(); return }
        val changed = r.top != imeTop
        imeTop = r.top
        if (prefs.alwaysBar) { removeBubble(); showBar(changed) }
        else { removeBar(); showBubble(changed) }
        if (box != null) placeBox()
        if (strip != null) placeStrip()
    }

    private fun ourKeyboardActive(): Boolean =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("$packageName/") == true

    // ================= 떠 있는 버튼 =================

    private fun overlayParams(width: Int) = WindowManager.LayoutParams(
        width, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private fun screenWidth() = resources.displayMetrics.widthPixels

    /** 결과 창·실시간 줄 너비: 좁은 화면은 꽉 차게, 폴드 펼친 화면 같은 넓은 화면은 최대 420dp */
    private fun compactWidth() = minOf(screenWidth() - dp(16), dp(420))

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble(imeMoved: Boolean) {
        val size = dp(46)
        var b = bubble
        val lp = bubbleLp ?: overlayParams(size).also { it.height = size; bubbleLp = it }
        if (b == null) {
            b = TextView(this).apply {
                text = "✓"
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(Ui.green)
                background = Ui.round(Color.parseColor("#E62B2C30"), size / 2f)
                elevation = dp(4).toFloat()
            }
            attachDrag(b, lp)
            bubble = b
            lp.x = prefs.bubbleX.takeIf { it >= 0 } ?: (screenWidth() - size - dp(6))
            lp.y = bubbleY(size)
            wm.addView(b, lp)
            b.post { calibrate(b, lp) { bubbleY(size) } }
        } else if (imeMoved) {
            lp.y = bubbleY(size)
            runCatching { wm.updateViewLayout(b, lp) }
        }
    }

    /** 기본 위치: 키보드 위로 (채팅 입력칸을 가리지 않게) 조금 떨어진 곳 */
    private fun bubbleY(size: Int): Int {
        val dy = prefs.bubbleDy.takeIf { it >= 0 } ?: dp(110)
        return (imeTop - dy - size - yOffset).coerceAtLeast(0)
    }

    /** 실제로 그려진 위치를 재서 y 보정값을 구한다 (기기마다 기준점이 달라서). */
    private fun calibrate(v: View, lp: WindowManager.LayoutParams, y: () -> Int) {
        if (calibrated || !v.isAttachedToWindow) return
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val off = loc[1] - lp.y
        calibrated = true
        if (off != 0 && abs(off) < dp(200)) {
            yOffset = off
            lp.y = y()
            runCatching { wm.updateViewLayout(v, lp) }
        }
    }

    private fun removeBubble() {
        bubble?.let { runCatching { wm.removeViewImmediate(it) } }
        bubble = null; bubbleLp = null
    }

    // ================= 늘 보이는 버튼 줄 (키보드 맨 윗줄 오른쪽에 겹쳐서) =================

    private fun barY() = (imeTop - yOffset + dp(5)).coerceAtLeast(0)

    @SuppressLint("ClickableViewAccessibility")
    private fun showBar(imeMoved: Boolean) {
        val existing = bar
        if (existing != null) {
            barPolish?.visibility = if (assist.engine.aiOn) View.VISIBLE else View.GONE
            val lp = barLp ?: return
            if (imeMoved || lp.y != barY()) { lp.y = barY(); runCatching { wm.updateViewLayout(existing, lp) } }
            return
        }
        val c = this
        val h = dp(34)
        val row = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.round(Color.parseColor("#F22B2C30"), dp(17).toFloat())
            setPadding(dp(2), dp(2), dp(3), dp(2))
            elevation = dp(3).toFloat()
        }
        // 손잡이: 끌어서 좌우로 옮기기
        val handle = TextView(c).apply {
            text = "⋮"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Ui.sub)
        }
        row.addView(handle, LinearLayout.LayoutParams(dp(20), h - dp(4)))
        fun chip(label: String, color: Int, action: () -> Unit) =
            Ui.chip(c, label, Ui.func, color) { openPanel(); action(); onPanelChanged() }.apply {
                textSize = 12.5f
                setPadding(dp(9), 0, dp(9), 0)
            }
        fun add(v: TextView) = row.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, h - dp(4)).apply { leftMargin = dp(3) })
        add(chip("✓ 맞춤법", Ui.green) { assist.spell() })
        add(chip("文A 번역", Color.WHITE) { assist.translate(null) })
        val pc = chip("✨ 다듬기", Ui.purple) { assist.polish() }
        pc.visibility = if (assist.engine.aiOn) View.VISIBLE else View.GONE
        add(pc)

        val lp = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT).apply {
            height = h
            gravity = Gravity.TOP or Gravity.END
            x = prefs.barRight.takeIf { it >= 0 } ?: dp(56)
        }
        lp.y = barY()
        var downX = 0f; var startX = 0
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; startX = lp.x }
                MotionEvent.ACTION_MOVE -> {
                    // 오른쪽 기준이라 손가락을 오른쪽으로 끌면 x 가 줄어듦
                    lp.x = (startX - (e.rawX - downX)).toInt().coerceIn(0, (screenWidth() - row.width).coerceAtLeast(0))
                    runCatching { wm.updateViewLayout(row, lp) }
                }
                MotionEvent.ACTION_UP -> prefs.barRight = lp.x
            }
            true
        }
        bar = row; barLp = lp; barPolish = pc
        wm.addView(row, lp)
        row.post { calibrate(row, lp) { barY() } }
        if (strip != null) row.visibility = View.GONE
    }

    private fun removeBar() {
        bar?.let { runCatching { wm.removeViewImmediate(it) } }
        bar = null; barLp = null; barPolish = null
    }

    /** 버튼 줄에서 누르면: 결과 창만 (버튼 줄은 이미 보이니까) */
    private fun openPanel() {
        if (box == null) toggleBox(withButtons = false)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag(v: View, lp: WindowManager.LayoutParams) {
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) {
                        lp.x = (startX + dx).toInt().coerceIn(0, screenWidth() - v.width)
                        lp.y = (startY + dy).toInt().coerceAtLeast(0)
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        // 키보드 위쪽에서 얼마나 떨어졌는지로 저장 → 키보드 높이가 달라도 같은 자리
                        prefs.bubbleX = lp.x
                        prefs.bubbleDy = (imeTop - (lp.y + yOffset) - v.height).coerceAtLeast(0)
                    } else {
                        toggleBox(withButtons = true)
                    }
                }
            }
            true
        }
    }

    // ================= 버튼을 누르면 나오는 창 =================

    private fun toggleBox(withButtons: Boolean) {
        if (box != null) { removeBox(); return }
        val c = this
        // 오른쪽에 작게 모아서 (폴드처럼 넓은 화면에서도 화면을 다 덮지 않게)
        val root = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(0, 0, 0, dp(6))
        }
        val p = ResultPanel(c, assist)
        p.elevation = dp(4).toFloat()
        root.addView(p, LinearLayout.LayoutParams(compactWidth(), LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(6) })
        val row = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.round(Color.parseColor("#F22B2C30"), dp(22).toFloat())
            setPadding(dp(4), dp(4), dp(4), dp(4))
            elevation = dp(4).toFloat()
        }
        fun add(v: TextView) = row.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply { rightMargin = dp(4) })
        add(Ui.chip(c, "✓ 맞춤법", Ui.func, Ui.green) { assist.spell() }.apply { textSize = 13f })
        add(Ui.chip(c, "文A 번역", Ui.func) { assist.translate(null) }.apply { textSize = 13f })
        val pc = Ui.chip(c, "✨ 다듬기", Ui.func, Ui.purple) { assist.polish() }.apply { textSize = 13f }
        pc.visibility = if (assist.engine.aiOn) View.VISIBLE else View.GONE
        add(pc)
        row.addView(Ui.chip(c, "✕", Ui.func) { removeBox() }, LinearLayout.LayoutParams(dp(36), dp(36)))
        if (withButtons) root.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        panel = p
        polishChip = pc
        assist.panel = p
        val lp = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(8)
        }
        box = root
        boxLp = lp
        lp.y = -10000 // 크기를 잰 뒤 자리 잡기 전까지 화면 밖에
        wm.addView(root, lp)
        root.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) placeBox()
        }
        if (withButtons) bubble?.visibility = View.GONE
    }

    /** 창의 아래쪽이 키보드 위쪽에 딱 붙게 */
    private fun placeBox() {
        val root = box ?: return
        val lp = boxLp ?: return
        val h = root.height.takeIf { it > 0 } ?: return
        val y = (imeTop - h - yOffset).coerceAtLeast(0)
        if (lp.y != y) { lp.y = y; runCatching { wm.updateViewLayout(root, lp) } }
    }

    private fun removeBox() {
        box?.let { runCatching { wm.removeViewImmediate(it) } }
        box = null; boxLp = null; panel = null; polishChip = null
        if (::assist.isInitialized) { assist.panel = null }
        bubble?.visibility = View.VISIBLE
    }

    private fun removeAll() {
        removeBox()
        if (::live.isInitialized && live.state !is LiveFixer.State.Idle) live.reset()
        removeStrip()
        removeBubble()
        removeBar()
    }

    override fun onPanelChanged() {
        handler.post {
            // 버튼 줄 모드에서 결과 창을 닫으면 창을 통째로 치움
            if (bar != null && box != null && panel?.isShowing != true) removeBox() else placeBox()
        }
    }

    // ================= 실시간 맞춤법 줄 (키보드 맨 위에 겹쳐서) =================

    private fun renderStrip(st: LiveFixer.State) {
        if (imeTop < 0 || st is LiveFixer.State.Idle || st is LiveFixer.State.Checking) { removeStrip(); return }
        val v = strip ?: createStrip()
        val t = stripText ?: return
        val action = stripAction ?: return
        when (st) {
            is LiveFixer.State.Suggest -> {
                t.text = SpannableStringBuilder("✓ ").append(highlight(st.original, st.fixed))
                action.text = "바꾸기"; action.visibility = View.VISIBLE
            }
            is LiveFixer.State.Applied -> {
                t.text = SpannableStringBuilder("고쳤어요  ").append(highlight(st.original, st.fixed))
                action.text = "되돌리기"; action.visibility = View.VISIBLE
            }
            is LiveFixer.State.Paused -> { t.text = st.message; action.visibility = View.GONE }
            else -> {}
        }
        v.visibility = View.VISIBLE
        bar?.visibility = View.GONE // 같은 자리라서 잠깐 숨김
        placeStrip()
    }

    private fun createStrip(): LinearLayout {
        val c = this
        val v = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.round(Color.parseColor("#F21F5136"), dp(12).toFloat())
            setPadding(dp(12), 0, dp(6), 0)
            elevation = dp(4).toFloat()
        }
        val t = TextView(c).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.START
        }
        v.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val action = Ui.chip(c, "바꾸기", Ui.accent) {
            when (live.state) {
                is LiveFixer.State.Suggest -> live.applySuggestion()
                is LiveFixer.State.Applied -> live.undo()
                else -> {}
            }
        }
        v.addView(action, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { leftMargin = dp(6) })
        v.addView(Ui.chip(c, "✕", Ui.func) { live.dismiss() }, LinearLayout.LayoutParams(dp(38), dp(34)).apply { leftMargin = dp(4) })
        val lp = overlayParams(compactWidth()).apply {
            height = dp(46)
            gravity = Gravity.TOP or Gravity.END
            x = dp(8)
        }
        strip = v; stripText = t; stripAction = action; stripLp = lp
        lp.y = (imeTop - yOffset).coerceAtLeast(0)
        wm.addView(v, lp)
        return v
    }

    /** 키보드 맨 위(삼성 키보드 도구 막대 자리)에 겹쳐서 → 채팅 입력칸을 가리지 않음 */
    private fun placeStrip() {
        val v = strip ?: return
        val lp = stripLp ?: return
        val y = (imeTop - yOffset + dp(2)).coerceAtLeast(0)
        if (lp.y != y) { lp.y = y; runCatching { wm.updateViewLayout(v, lp) } }
    }

    private fun removeStrip() {
        strip?.let { runCatching { wm.removeViewImmediate(it) } }
        strip = null; stripText = null; stripAction = null; stripLp = null
        bar?.visibility = View.VISIBLE
    }

    private fun highlight(old: String, new: String): CharSequence {
        val ss = SpannableString(new.replace('\n', ' '))
        for (r in Diff.changed(old, new)) {
            ss.setSpan(ForegroundColorSpan(Color.parseColor("#7CF0A8")), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ss.setSpan(UnderlineSpan(), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return ss
    }

    override fun peek(): String? = focusedEditable()?.let { nodeText(it) }

    override fun replaceWhole(old: String, new: String): Boolean {
        val snap = AssistController.Snapshot(false, old, old, 0, old.length)
        return replace(snap, new) == null
    }

    // ================= 입력창 글 읽기·바꾸기 =================

    /**
     * 지금 글을 쓰는 입력칸을 찾는다. 앱마다 달라서 여러 방법을 차례로:
     * 1) 입력 포커스  2) 방금 글을 쓴 칸  3) 화면의 앱 창들을 훑어서 포커스 있는(또는 하나뿐인) 입력칸
     */
    private fun focusedEditable(): AccessibilityNodeInfo? {
        runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            ?.let { if (it.isEditable) return it }
        lastEditable?.let { n ->
            if (runCatching { n.refresh() }.getOrDefault(false) && n.isEditable && n.isVisibleToUser && n.isFocused) return n
        }
        val roots = buildList {
            runCatching { rootInActiveWindow }.getOrNull()?.let { add(it) }
            runCatching { windows }.getOrNull().orEmpty()
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedByDescending { it.isFocused || it.isActive }
                .forEach { w -> runCatching { w.root }.getOrNull()?.let { add(it) } }
        }
        for (r in roots) searchEditable(r)?.let { lastEditable = it; return it }
        return null
    }

    /** 창 안을 훑어서 포커스 있는 입력칸, 없으면 입력칸이 딱 하나일 때 그것 */
    private fun searchEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        val editables = mutableListOf<AccessibilityNodeInfo>()
        while (queue.isNotEmpty() && seen++ < 1500) {
            val n = queue.removeFirst()
            if (n.isEditable && n.isVisibleToUser) {
                if (n.isFocused) return n
                editables += n
            }
            for (i in 0 until n.childCount) runCatching { n.getChild(i) }.getOrNull()?.let { queue.add(it) }
        }
        return editables.singleOrNull()
    }

    private fun nodeText(n: AccessibilityNodeInfo): String =
        if (n.isShowingHintText) "" else n.text?.toString().orEmpty()

    override fun read(): AssistController.Snapshot? {
        val n = focusedEditable() ?: return null
        val full = nodeText(n)
        val s = n.textSelectionStart
        val e = n.textSelectionEnd
        if (s in 0 until e && e <= full.length) {
            return AssistController.Snapshot(true, full.substring(s, e), full, s, e)
        }
        return AssistController.Snapshot(false, full, full, 0, full.length)
    }

    override fun replace(snap: AssistController.Snapshot, result: String): String? {
        val n = focusedEditable() ?: return "입력창을 찾지 못했어요. 입력창을 한 번 누른 뒤 다시 해 보세요."
        n.refresh()
        val full = nodeText(n)
        if (full != snap.whole) return "그 사이 글이 바뀌었어요. 버튼을 다시 눌러 주세요."
        val newText = if (snap.selection) full.substring(0, snap.start) + result + full.substring(snap.end) else result
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
        }
        if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return "이 앱에서는 바로 바꿀 수 없어요. [복사]를 눌러 붙여넣어 주세요."
        }
        val cursor = if (snap.selection) snap.start + result.length else newText.length
        val sel = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        }
        n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
        return null
    }

    override fun isSensitive(): Boolean = focusedEditable()?.isPassword == true

    private fun dp(v: Int) = Ui.dp(this, v)
}
