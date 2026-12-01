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
 * 삼성 키보드(또는 다른 아무 키보드) 위에 떠 있는 ✓ 버튼.
 * 키보드가 올라오면 버튼을 보여 주고, 누르면 맞춤법·번역·다듬기 창을 키보드 바로 위에 띄운다.
 * 입력창의 글은 접근성 기능으로 읽고 바꾼다.
 */
class OverlayService : AccessibilityService(), AssistController.Target {

    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private lateinit var assist: AssistController
    private val handler = Handler(Looper.getMainLooper())

    private var bubble: TextView? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var box: LinearLayout? = null
    private var boxLp: WindowManager.LayoutParams? = null
    private var panel: ResultPanel? = null
    private var polishChip: TextView? = null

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
        handler.post(check)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 창이 바뀔 때마다 조금 뒤에 키보드 상태를 다시 본다 (짧은 시간에 여러 번 와도 한 번만)
        handler.removeCallbacks(check)
        handler.postDelayed(check, 120)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        removeAll()
        if (::assist.isInitialized) assist.shutdown()
        super.onDestroy()
    }

    private val check = object : Runnable {
        override fun run() {
            refresh()
            // 키보드가 보이는 동안은 위치 변화를 놓치지 않게 가끔 다시 확인
            if (imeTop >= 0) {
                handler.removeCallbacks(this)
                handler.postDelayed(this, 800)
            }
        }
    }

    private fun refresh() {
        val ime = runCatching { windows }.getOrNull()
            ?.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        if (ime == null || ourKeyboardActive() || focusedEditable() == null) {
            imeTop = -1
            removeAll()
            return
        }
        val r = Rect()
        ime.getBoundsInScreen(r)
        if (r.height() < dp(80)) { imeTop = -1; removeAll(); return }
        val changed = r.top != imeTop
        imeTop = r.top
        showBubble(changed)
        if (box != null) placeBox()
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
            b.post { calibrate(b, lp) }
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
    private fun calibrate(v: View, lp: WindowManager.LayoutParams) {
        if (calibrated) return
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val off = loc[1] - lp.y
        calibrated = true
        if (off != 0 && abs(off) < dp(200)) {
            yOffset = off
            lp.y = bubbleY(dp(46))
            runCatching { wm.updateViewLayout(v, lp) }
        }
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
                        toggleBox()
                    }
                }
            }
            true
        }
    }

    // ================= 버튼을 누르면 나오는 창 =================

    private fun toggleBox() {
        if (box != null) { removeBox(); return }
        val c = this
        val root = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F21E1F22"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val p = ResultPanel(c, assist)
        root.addView(p, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(6) })
        val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        fun add(v: TextView, w: Float = 1f) = row.addView(v, LinearLayout.LayoutParams(0, dp(40), w).apply { rightMargin = dp(6) })
        add(Ui.chip(c, "✓ 맞춤법", Ui.func, Ui.green) { assist.spell() })
        add(Ui.chip(c, "文A 번역", Ui.func) { assist.translate(null) })
        val pc = Ui.chip(c, "✨ 다듬기", Ui.func, Ui.purple) { assist.polish() }
        pc.visibility = if (assist.engine.geminiOn) View.VISIBLE else View.GONE
        add(pc)
        row.addView(Ui.chip(c, "✕", Ui.func) { removeBox() }, LinearLayout.LayoutParams(dp(44), dp(40)))
        root.addView(row)

        panel = p
        polishChip = pc
        assist.panel = p
        val lp = overlayParams(WindowManager.LayoutParams.MATCH_PARENT)
        box = root
        boxLp = lp
        lp.y = -10000 // 크기를 잰 뒤 자리 잡기 전까지 화면 밖에
        wm.addView(root, lp)
        root.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) placeBox()
        }
        bubble?.visibility = View.GONE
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
        bubble?.let { runCatching { wm.removeViewImmediate(it) } }
        bubble = null; bubbleLp = null
    }

    override fun onPanelChanged() {
        handler.post { placeBox() }
    }

    // ================= 입력창 글 읽기·바꾸기 =================

    private fun focusedEditable(): AccessibilityNodeInfo? =
        runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()?.takeIf { it.isEditable }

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
