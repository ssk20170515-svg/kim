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
import android.text.style.StrikethroughSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * 삼성 키보드(또는 다른 아무 키보드) 위에 떠 있는 버튼.
 * 기본: 글을 쓰면 키보드 맨 윗줄에 쓰는 글과 [✓ 맞춤법][文A 번역][말투] 버튼이 보임.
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
    /** 창이 바뀐 뒤 잠깐 동안 자주 확인할 횟수 (키보드가 내려가면 바로 지우려고) */
    private var burst = 0
    private var checkPending = false
    /** 지금 글을 쓰는 앱, 지금 키보드 앱 (다른 앱으로 넘어가면 바로 숨기려고) */
    private var appPkg: String? = null
    private var imePkg = ""
    /** 마지막으로 글을 쓴(포커스를 받은) 입력칸 */
    @Volatile private var lastEditable: AccessibilityNodeInfo? = null

    private var bubble: TextView? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var box: LinearLayout? = null
    private var boxLp: WindowManager.LayoutParams? = null
    private var panel: ResultPanel? = null
    private var polishChip: TextView? = null
    private var bar: LinearLayout? = null
    private var barLp: WindowManager.LayoutParams? = null
    private var barPolish: TextView? = null
    private var icon: TextView? = null
    private var line: LinearLayout? = null
    private var lineText: TextView? = null
    /** 고칠 곳을 하나씩 누르는 버튼들 (제안이 있을 때 글 대신 보임) */
    private var lineChipScroll: HorizontalScrollView? = null
    private var lineChips: LinearLayout? = null
    private var lineAction: TextView? = null
    private var linePolish: TextView? = null
    private var lineLp: WindowManager.LayoutParams? = null
    /** 줄을 어느 키보드 자리에 맞춰 놓았는지 */
    private var linePlacedFor: Rect? = null
    /** 사용자가 ⌄ 로 줄을 잠깐 접었는지 (키보드를 다시 열면 풀림) */
    private var lineHidden = false
    /** 입력창의 지금 글 (줄에 보여 줄 것) */
    private var typed = ""
    private var imeRect = Rect()
    private var imeWin: AccessibilityWindowInfo? = null
    private val typedTask = Runnable {
        val t = pendingTyped
        pendingTyped = null
        if (t != null) applyTyped(t) else updateTyped()
    }
    private var pendingTyped: String? = null
    /** 다른 앱 화면을 훑는 일(느릴 수 있음)은 여기서 → 버튼이 늦게 뜨거나 멈추지 않게 */
    private val scanner = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var scanningToolbar = false
    private var readingTyped = false
    private var iconLp: WindowManager.LayoutParams? = null
    private var iconSize = 0
    /** 삼성 키보드 도구 줄의 위치 (마지막으로 찾은 것) */
    private var toolbar: Toolbar? = null
    private var scannedIme: Rect? = null
    private var scannedAt = 0L
    /** 결과 창에 버튼 줄이 같이 있는지 (아이콘·동그라미에서 연 창) */
    private var boxButtons = false

    /** 키보드 창의 위쪽 끝 (화면 좌표). -1 이면 키보드 없음 */
    private var imeTop = -1
    /** 창의 y 값과 실제 화면 위치의 차이 (상태 표시줄 등) — 한 번 재서 보정 */
    private var yOffset = 0
    /** 키보드 창이 움직이는 중인지 보려고: 마지막으로 본 자리와 그때 시각 */
    private val seenRect = Rect()
    private var seenAt = 0L
    /** 키보드가 멈출 때까지 기다렸다가 다시 볼 시간 (0 이면 평소대로) */
    private var settleWait = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = Prefs(this)
        // 오류가 나도 앱이 죽지 않게 (죽으면 안드로이드가 접근성을 '작동 안 함'으로 꺼 버림)
        CrashGuard.install { t ->
            android.util.Log.e(TAG, "guarded", t)
            runCatching { note("오류(넘어감): ${t.javaClass.simpleName} ${t.message.orEmpty().take(60)}") }
        }
        note("서비스 시작")
        A11yHelp.cancelNotice(this)
        assist = AssistController(this, this)
        live = LiveFixer(this, this) { renderStrip(it) }
        readImePkg()
        handler.post(check)
    }

    private fun readImePkg() {
        imePkg = runCatching {
            Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        }.getOrNull()?.substringBefore('/').orEmpty()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val type = event.eventType
        // 글을 쓰는 칸을 기억해 둔다 (입력칸을 바로 못 찾는 앱 대비). 포커스가 바뀔 때만 → 타자 칠 때는 안 물어봄
        if (type == AccessibilityEvent.TYPE_VIEW_FOCUSED) {
            runCatching { event.source }.getOrNull()?.takeIf { it.isEditable }?.let {
                lastEditable = it
                appPkg = event.packageName?.toString()
            }
        }
        // 다른 앱(홈 화면, 최근 앱, 다른 채팅방 앱 등)으로 넘어가면 기다리지 않고 바로 숨김
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && imeTop >= 0) {
            val p = event.packageName?.toString()
            if (p != null && appPkg != null && p != appPkg && p != packageName && p != imePkg &&
                p != "com.android.systemui" && isAppSwitch(event)
            ) {
                hideNow()
            }
        }
        // 키보드 창이 사라지거나 생기면 바로 확인 (기다리면 줄이 늦게 없어짐)
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED && android.os.Build.VERSION.SDK_INT >= 28 &&
            event.windowChanges and (AccessibilityEvent.WINDOWS_CHANGE_REMOVED or AccessibilityEvent.WINDOWS_CHANGE_ADDED) != 0
        ) {
            burst = 6
            handler.removeCallbacks(check)
            checkPending = false
            check.run()
            return
        }
        // 글자가 바뀌면 실시간 맞춤법 (키보드가 떠 있을 때만)
        if (type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED && imeTop >= 0) {
            event.packageName?.toString()?.let { if (it != packageName) appPkg = it }
            if (::live.isInitialized) live.onTextChanged()
            // 줄에 보일 글은 알림에 같이 온 글을 그대로 씀 (앱에 다시 물어보지 않아서 버벅이지 않음)
            pendingTyped = textFromEvent(event)
            handler.removeCallbacks(typedTask)
            handler.postDelayed(typedTask, 50)
            return
        }
        // 창이 바뀔 때마다 조금 뒤에 키보드 상태를 다시 본다 (짧은 시간에 여러 번 와도 한 번만)
        scheduleCheck()
    }

    /** 창이 바뀌면 곧 키보드 상태를 다시 본다. 알림이 계속 와도 미루지 않고 60ms 안에 한 번은 확인 */
    private fun scheduleCheck() {
        retries = 4
        burst = 6
        if (checkPending) return
        checkPending = true
        handler.postDelayed(check, 60)
    }

    /** 정말 다른 앱 화면으로 넘어갔는지 (알림·토스트·작은 팝업·자동완성 창 같은 건 아님) */
    private fun isAppSwitch(e: AccessibilityEvent): Boolean {
        val cls = e.className?.toString().orEmpty()
        if (listOf("Toast", "Dialog", "Popup", "Menu", "Tooltip", "Snackbar", "Autofill").any { cls.contains(it, ignoreCase = true) }) return false
        val win = runCatching { windows }.getOrNull()?.firstOrNull { it.id == e.windowId } ?: return true
        if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) return false
        val r = Rect()
        win.getBoundsInScreen(r)
        return r.height() >= resources.displayMetrics.heightPixels * 2 / 3
    }

    /** 다른 앱으로 넘어갈 때 줄·버튼을 바로 지움 (키보드가 아직 있으면 확인할 때 다시 나옴) */
    private fun hideNow() {
        removeLine(); removeIcon(); removeBar(); removeBubble()
        typed = ""
        lineHidden = false
        imeTop = -1 // 다음 확인 때 새 앱의 입력칸 글을 다시 읽게
        scheduleCheck()
    }

    override fun onInterrupt() {}

    /** 접근성이 꺼질 때 (바로가기 제스처를 실수로 했을 때 등): 다시 켜는 알림 */
    override fun onUnbind(intent: android.content.Intent?): Boolean {
        runCatching {
            if (!A11yHelp.enabledInSettings(this)) {
                prefs.offCount = prefs.offCount + 1
                A11yHelp.notifyOff(this)
            }
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        scanner.shutdownNow()
        removeAll()
        if (::assist.isInitialized) assist.shutdown()
        if (::live.isInitialized) live.shutdown()
        super.onDestroy()
    }

    private val check = object : Runnable {
        override fun run() {
            checkPending = false
            try {
                refresh()
            } catch (t: Throwable) {
                android.util.Log.e(TAG, "refresh failed", t)
                note("오류: ${t.javaClass.simpleName} ${t.message.orEmpty().take(80)}")
            }
            // 창이 바뀐 직후 1초쯤은 자주 확인 (키보드가 내려가는 걸 바로 잡아 줄을 지움),
            // 그 뒤엔 가끔만 (배터리·렉 줄임)
            handler.removeCallbacks(this)
            val settle = settleWait
            settleWait = 0
            if (imeTop >= 0) {
                handler.postDelayed(this, if (settle > 0) settle else if (burst-- > 0) 150L else 3000L)
            } else if (retries-- > 0) {
                // 키보드가 올라오는 중(애니메이션)이라 아직 못 봤을 수 있음 → 조금 뒤 다시
                handler.postDelayed(this, 350)
            }
        }
    }

    private fun refresh() {
        // 키보드 창이 여러 개일 수 있음 (글자 미리보기 팝업 등) → 가장 큰 것이 진짜 키보드
        val ime = runCatching { windows }.getOrNull()
            ?.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?.maxByOrNull { w -> Rect().also { w.getBoundsInScreen(it) }.let { it.width().toLong() * it.height() } }
        // 입력칸을 찾았는지와 상관없이, 키보드가 보이면 버튼을 띄운다 (앱마다 입력칸 구조가 달라서)
        if (ime == null) {
            imeTop = -1
            removeAll()
            return
        }
        val r = Rect()
        ime.getBoundsInScreen(r)
        if (r.height() < dp(80)) { note("키보드 창이 너무 작음 ${r.height()}px"); imeTop = -1; removeAll(); return }
        val changed = r.top != imeTop
        if (r.top != seenRect.top || r.left != seenRect.left || r.width() != seenRect.width()) seenAt = android.os.SystemClock.uptimeMillis()
        seenRect.set(r)
        if (imeTop < 0) {
            readImePkg() // 키보드가 새로 올라옴 → 키보드 앱이 바뀌었을 수도
            // 실시간 맞춤법을 쓰면 미리 구글에 연결해 둠 → 첫 검사가 빨라짐
            if (prefs.useGroq) Groq.warmUp(prefs.groqKey)
            else if (prefs.liveFix && prefs.useGemini) Gemini.warmUp(prefs.geminiKey)
        }
        imeTop = r.top
        imeRect = Rect(r)
        imeWin = ime
        note("키보드 감지됨 · ${prefs.overlayStyle} · ${r.width()}x${r.height()} · $toolbarNote")
        when (prefs.overlayStyle) {
            Prefs.STYLE_LINE -> {
                removeBubble(); removeBar(); removeStrip()
                if (changed && typed.isEmpty()) updateTyped()
                // 글을 쓸 때만 줄을 띄움. 안 쓸 때는 아무것도 안 띄워서 삼성 도구 줄을 그대로 둠
                removeIcon()
                if (lineWanted()) showLine(ime, r) else removeLineSoon()
            }
            Prefs.STYLE_ICON -> { removeBubble(); removeBar(); removeLine(); showIcon(ime, r) }
            Prefs.STYLE_BAR -> { removeBubble(); removeIcon(); removeLine(); showBar(changed) }
            else -> { removeBar(); removeIcon(); removeLine(); showBubble(changed) }
        }
        if (box != null) placeBox()
        if (strip != null) placeStrip()
    }

    /** 설정 화면에 보여 줄 최근 상태 (바뀔 때만 저장) */
    private var lastNote = ""
    private fun note(s: String) {
        if (s == lastNote) return
        lastNote = s
        android.util.Log.d(TAG, s)
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.KOREA).format(java.util.Date())
        prefs.diag = "$time  $s"
    }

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
    private fun calibrate(v: View, lp: WindowManager.LayoutParams, tries: Int = 3) {
        if (!v.isAttachedToWindow) return
        // 아직 안 그려졌으면 조금 뒤에 (그리기 전에 재면 엉뚱한 값이 나옴)
        if (!v.isLaidOut) { if (tries > 0) v.postDelayed({ calibrate(v, lp, tries - 1) }, 50); return }
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val off = loc[1] - lp.y
        // 새로 띄울 때마다 다시 잰다 (접었다 펴면 화면이 바뀌어 기준점이 달라질 수 있음)
        if (off != yOffset && abs(off) < dp(200)) {
            lp.y = (lp.y + yOffset - off).coerceAtLeast(0)
            yOffset = off
            runCatching { wm.updateViewLayout(v, lp) }
        }
    }

    private fun removeBubble() {
        bubble?.let { runCatching { wm.removeViewImmediate(it) } }
        bubble = null; bubbleLp = null
    }

    // ================= 삼성 키보드 아이콘처럼 (도구 줄 빈자리에 쏙) =================

    /** 도구 줄: 아이콘들의 가운데 높이, 크기, 각 아이콘 자리 */
    private data class Toolbar(val centerY: Int, val size: Int, val buttons: List<Rect>, val imeWidth: Int, val imeTop: Int) {
        /** 키보드 위쪽 끝에서 도구 줄 가운데까지 (키보드가 위아래로 옮겨도 그대로) */
        val dy get() = centerY - imeTop
    }

    /** 키보드 창 안을 읽어서 맨 윗줄 아이콘(이모티콘·번역·설정…)들의 자리를 찾는다. */
    private fun findToolbar(ime: AccessibilityWindowInfo, imeRect: Rect): Toolbar? {
        val root = runCatching { ime.root }.getOrNull() ?: return null
        val found = mutableListOf<Rect>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        val rowLimit = imeRect.top + dp(110)
        while (queue.isNotEmpty() && seen++ < 600) {
            val n = queue.removeFirst()
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.top > rowLimit || r.isEmpty) continue // 그 아래(자판)는 볼 필요 없음
            val w = r.width(); val h = r.height()
            val looksLikeIcon = (n.isClickable || !n.contentDescription.isNullOrEmpty()) &&
                h in dp(24)..dp(80) && w in dp(20)..dp(140) && w <= h * 2.5f && h <= w * 2.5f
            if (looksLikeIcon) found += r
            for (i in 0 until n.childCount) runCatching { n.getChild(i) }.getOrNull()?.let { queue.add(it) }
        }
        // 같은 높이에 3개 이상 나란히 있는 줄 중 가장 위의 줄
        val rows = mutableListOf<MutableList<Rect>>()
        for (r in found.sortedBy { it.centerY() }) {
            val row = rows.lastOrNull()
            if (row != null && abs(row.first().centerY() - r.centerY()) <= dp(8)) row += r else rows += mutableListOf(r)
        }
        // 맨 윗줄(도구 줄)만: 숫자 줄 같은 자판을 도구 줄로 착각하지 않게
        val row = rows.firstOrNull { line ->
            line.distinctBy { it.centerX() / dp(12) }.size >= 3 && line.first().centerY() <= imeRect.top + dp(58)
        } ?: return null
        val buttons = row.sortedBy { it.width() * it.height() } // 겹치면 작은 것(실제 아이콘)을 남김
            .distinctBy { it.centerX() / dp(12) }.sortedBy { it.left }
        val size = buttons.map { minOf(it.width(), it.height()) }.sorted()[buttons.size / 2]
        val centerY = buttons.map { it.centerY() }.sorted()[buttons.size / 2]
        // 키보드가 움직이는 중에 읽혀서 키보드 밖 자리가 나오면 버림
        if (centerY - imeRect.top !in 0..dp(64)) return null
        return Toolbar(
            centerY = centerY,
            size = size.coerceIn(dp(32), dp(52)),
            buttons = buttons,
            imeWidth = imeRect.width(),
            imeTop = imeRect.top,
        )
    }

    /** 아이콘을 놓을 x: 직접 옮긴 자리가 있으면 거기, 없으면 도구 줄에서 가장 넓은 빈자리 가운데 */
    private fun iconX(tb: Toolbar?, imeRect: Rect, size: Int): Int {
        val ratio = prefs.iconRatio
        if (ratio in 0f..1f) return (imeRect.left + ratio * imeRect.width() - size / 2f).toInt()
        if (tb == null) return imeRect.right - size - dp(64)
        var bestCenter = imeRect.right - size
        var bestGap = -1
        // 아이콘 하나하나를 보이는 크기(동그라미)로 보고 그 사이 빈칸을 잰다
        var prevRight = imeRect.left
        val edges = tb.buttons.map { it.centerX() - tb.size / 2 to it.centerX() + tb.size / 2 } + (imeRect.right to imeRect.right)
        for ((left, right) in edges) {
            val gap = left - prevRight
            if (gap > bestGap) { bestGap = gap; bestCenter = (prevRight + left) / 2 }
            prevRight = right
        }
        return bestCenter - size / 2
    }

    @SuppressLint("ClickableViewAccessibility")
    /** 도구 줄은 키보드가 처음 뜨거나 크기가 바뀔 때만 찾는다 (글 쓰는 중엔 그 줄에 추천 단어가 떠서) */
    private fun scanToolbar(ime: AccessibilityWindowInfo, imeRect: Rect): Toolbar? {
        val now = System.currentTimeMillis()
        if (imeRect != scannedIme) scanTries = 0
        // 못 찾아도 키보드 크기마다 3번까지만 (계속 훑으면 키보드가 버벅임)
        if (!scanningToolbar && scanTries < 3 && (imeRect != scannedIme || (toolbar == null && now - scannedAt > 1500))) {
            scanTries++
            scanningToolbar = true
            scannedAt = now
            val rect = Rect(imeRect)
            scannedIme = rect
            // 키보드 안을 훑는 건 뒤에서. 그동안은 기본 자리에 먼저 띄움
            scanner.execute {
                val found = runCatching { findToolbar(ime, rect) }.getOrNull()
                handler.post {
                    scanningToolbar = false
                    if (found != null) {
                        toolbar = found
                        prefs.setToolbarGeo(found.imeWidth, found.dy, found.size)
                    }
                    toolbarNote = found?.let { "도구줄 아이콘 ${it.buttons.size}개" } ?: "도구줄 못 찾음"
                    if (found != null && imeTop >= 0) runCatching { refresh() }
                }
            }
        }
        return toolbar?.takeIf { it.imeWidth == imeRect.width() }
    }

    private var toolbarNote = ""
    private var scanTries = 0

    private fun showIcon(ime: AccessibilityWindowInfo, imeRect: Rect) {
        val tb = scanToolbar(ime, imeRect)
        val size = tb?.size ?: dp(40)
        val centerY = imeRect.top + (tb?.dy ?: dp(26))
        val x = iconX(tb, imeRect, size).coerceIn(0, (screenWidth() - size).coerceAtLeast(0))
        val y = (centerY - size / 2 - yOffset).coerceAtLeast(0)

        val existing = icon
        val lp = iconLp
        if (existing != null && lp != null && iconSize == size) {
            if (lp.x != x || lp.y != y) {
                lp.x = x; lp.y = y
                runCatching { wm.updateViewLayout(existing, lp) }
            }
            return
        }
        removeIcon()
        val v = TextView(this).apply {
            text = "✓"
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * 0.42f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Ui.green)
            // 삼성 키보드 도구 줄 아이콘과 같은 짙은 회색 동그라미
            background = Ui.round(Color.parseColor("#F2303134"), size / 2f)
            contentDescription = "맞춤법·번역"
        }
        val p = overlayParams(size).apply { height = size; this.x = x; this.y = y }
        attachIconDrag(v, p, imeRect)
        icon = v; iconLp = p; iconSize = size
        wm.addView(v, p)
        v.post { calibrate(v, p) }
        if (strip != null) v.visibility = View.GONE
    }

    /** 누르면 맞춤법·번역 창, 끌면 좌우로 옮기기 (자리는 키보드 너비 비율로 저장 → 접어도 펴도 같은 느낌) */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachIconDrag(v: View, lp: WindowManager.LayoutParams, imeRect: Rect) {
        var downX = 0f; var startX = 0; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; startX = lp.x; moved = false; v.alpha = 0.7f }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    if (abs(dx) > dp(8)) moved = true
                    if (moved) {
                        lp.x = (startX + dx).toInt().coerceIn(0, (screenWidth() - v.width).coerceAtLeast(0))
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.alpha = 1f
                    if (moved) {
                        val w = imeRect.width().coerceAtLeast(1)
                        prefs.iconRatio = ((lp.x + v.width / 2f - imeRect.left) / w).coerceIn(0f, 1f)
                    } else if (e.actionMasked == MotionEvent.ACTION_UP) {
                        onIconTap()
                    }
                }
            }
            true
        }
    }

    private fun onIconTap() {
        // 실시간 줄을 접어 둔 상태면 다시 펼치기
        if (prefs.overlayStyle == Prefs.STYLE_LINE && lineHidden && typed.isNotBlank()) {
            lineHidden = false
            refresh()
            return
        }
        toggleBox(withButtons = true)
    }

    private fun removeIcon() {
        icon?.let { runCatching { wm.removeViewImmediate(it) } }
        icon = null; iconLp = null; iconSize = 0
    }

    // ================= 실시간 줄 (삼성 키보드 맨 윗줄을 덮어서, 쓰는 글과 고친 곳을 바로 보여 줌) =================

    /** 글을 쓰고 있을 때만 줄을 보여 준다. 비어 있으면 아무것도 안 띄워서 삼성 도구 줄(이모티콘 등)을 그대로 씀. */
    private fun lineWanted(): Boolean {
        if (lineHidden) return false
        val st = live.state
        return typed.isNotBlank() || st is LiveFixer.State.Suggest || st is LiveFixer.State.Applied
    }

    /** 입력창 글을 다시 읽고 줄을 갱신 */
    private fun updateTyped() {
        if (imeTop < 0) return
        if (readingTyped) { handler.removeCallbacks(typedTask); handler.postDelayed(typedTask, 80); return }
        readingTyped = true
        // 입력창 글 읽기도 뒤에서 (웹페이지처럼 화면이 큰 앱에서 멈추지 않게)
        scanner.execute {
            val t = runCatching { readTyped() }.getOrDefault("")
            handler.post {
                readingTyped = false
                applyTyped(t)
            }
        }
    }

    private fun applyTyped(t: String) {
        if (imeTop < 0) return
        val before = typed
        typed = t
        if (prefs.overlayStyle != Prefs.STYLE_LINE) return
        val ime = imeWin ?: return
        // 글을 다 지우거나 보내면 접어 둔 줄을 다음 글부터 다시 보여 줌
        if (typed.isBlank()) lineHidden = false
        if (before.isBlank() != typed.isBlank() || (line == null && lineWanted())) {
            if (lineWanted()) { handler.removeCallbacks(blankLineTask); showLine(ime, imeRect) } else removeLineSoon()
        } else renderLine()
    }

    /** 글자 바뀜 알림에 담긴 새 글. 확실하지 않으면 null (그때만 앱에 물어봄) */
    private fun textFromEvent(e: AccessibilityEvent): String? {
        if (e.isPassword) return ""
        val before = e.beforeText
        val newLen = if (before != null) before.length - e.removedCount + e.addedCount else -1
        val t = e.text?.joinToString("") ?: return null
        // 비었다는데 글이 같이 오면: 안내 문구(힌트)일 수도, 잘못 온 알림일 수도 → 앱에 다시 물어봄
        if (newLen == 0) return if (t.isEmpty()) "" else null
        if (newLen > 0 && t.length != newLen) return null
        return t
    }

    private fun readTyped(): String {
        val n = focusedEditable(deep = false)
        return if (n == null || n.isPassword) "" else nodeText(n)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showLine(ime: AccessibilityWindowInfo, imeRect: Rect) {
        // 키보드가 올라오거나 내려가는 중(움직이는 중)이면 따라다니지 않고 잠깐 숨김 → 멈추면 그 자리에 고정
        val still = android.os.SystemClock.uptimeMillis() - seenAt
        val placed = linePlacedFor
        // 이미 놓인 자리 그대로면 (키보드 아래쪽만 바뀐 것 등) 숨기지 않음
        val samePlace = placed != null && abs(placed.top - imeRect.top) <= dp(8) &&
            placed.left == imeRect.left && placed.width() == imeRect.width()
        if (!samePlace && still < SETTLE_MS) {
            line?.visibility = View.INVISIBLE
            settleWait = (SETTLE_MS - still).coerceIn(30L, SETTLE_MS)
            if (!checkPending) { checkPending = true; handler.removeCallbacks(check); handler.postDelayed(check, settleWait) }
            return
        }
        val tb = scanToolbar(ime, imeRect)
        // 삼성 도구 줄 자리에 맞춰서 그 줄을 덮는다 (채팅 입력칸은 안 가림).
        // 키보드 위쪽 끝 기준으로 재고, 지난번에 찾은 자리를 기억해 둬서 열 때마다 같은 자리에 뜸
        val geo = tb?.let { it.dy to it.size } ?: prefs.toolbarGeo(imeRect.width())
        val h = (geo?.let { it.second + dp(10) } ?: dp(46)).coerceIn(dp(40), dp(56))
        val top = (imeRect.top + (geo?.first ?: (h / 2 + dp(2))) - h / 2).coerceAtLeast(imeRect.top)
        val x = imeRect.left
        val w = imeRect.width()
        val y = (top - yOffset).coerceAtLeast(0)

        val existing = line
        val lp = lineLp
        if (existing != null && lp != null && abs(lp.height - h) <= dp(3)) {
            // 몇 px 차이는 무시 (도구 줄을 다시 읽을 때마다 살짝씩 들썩이지 않게)
            if (lp.x != x || lp.width != w || abs(lp.y - y) > dp(3)) {
                lp.x = x; lp.y = y; lp.width = w
                runCatching { wm.updateViewLayout(existing, lp) }
            }
            linePlacedFor = Rect(imeRect)
            existing.visibility = View.VISIBLE
            renderLine()
            return
        }
        // 높이가 바뀌면 버튼 크기도 맞춰야 해서 새로 만듦 (처음 한 번 정도만)
        if (existing != null) removeLine()
        val c = this
        val row = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#FF1E1F22"))
            setPadding(dp(6), dp(3), dp(4), dp(3))
        }
        val t = TextView(c).apply {
            textSize = 16f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.START // 끝(지금 쓰는 곳)이 보이게
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { onLineTap() }
            setOnLongClickListener { live.dismiss(); true }
        }
        row.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        val chips = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        val chipScroll = HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(chips, android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
        }
        row.addView(chipScroll, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        val chipH = h - dp(8)
        fun add(v: TextView, width: Int = dp(44)) =
            row.addView(v, LinearLayout.LayoutParams(width, chipH).apply { leftMargin = dp(4) })
        val action = Ui.chip(c, "바꾸기", Ui.accent) { onLineTap() }.apply { textSize = 13f; visibility = View.GONE }
        add(action, LinearLayout.LayoutParams.WRAP_CONTENT)
        add(Ui.chip(c, "✓", Ui.func, Ui.green) { openPanel(); assist.spell(); onPanelChanged() }.apply { textSize = 17f })
        add(Ui.chip(c, "文A", Ui.func) { openPanel(); assist.translate(null); onPanelChanged() })
        // 말투: 공손하게 / 딱딱하게 / 다듬기 (지난번에 고른 걸로 바로, 결과 아래에서 바꾸기)
        val pc = Ui.chip(c, "말투", Ui.func, Ui.purple) { openPanel(); assist.restyle(); onPanelChanged() }
            .apply { textSize = 13f; setPadding(dp(8), 0, dp(8), 0) }
        add(pc, LinearLayout.LayoutParams.WRAP_CONTENT)
        // 접기: 삼성 도구 줄(이모티콘·설정)을 쓰고 싶을 때. 글을 보내거나 키보드를 다시 열면 다시 나옴
        add(Ui.chip(c, "⌄", Ui.func) {
            lineHidden = true
            removeLine()
        }.apply { textSize = 18f })

        val p = overlayParams(w).apply {
            height = h
            this.x = x
            this.y = y
        }
        line = row; lineText = t; lineAction = action; linePolish = pc; lineLp = p
        lineChipScroll = chipScroll; lineChips = chips; linePlacedFor = Rect(imeRect)
        renderLine()
        wm.addView(row, p)
        row.post { calibrate(row, p) }
    }

    private fun onLineTap() {
        when (live.state) {
            is LiveFixer.State.Suggest -> live.applySuggestion()
            is LiveFixer.State.Applied -> live.undo()
            else -> {}
        }
    }

    /** 줄 내용: 쓰는 글 / 검사 중 … / 고친 글(초록) + 바꾸기·되돌리기 */
    private fun renderLine() {
        if (prefs.overlayStyle != Prefs.STYLE_LINE || imeTop < 0) return
        val st = live.state
        if (line == null) {
            // 고칠 게 생겼는데 줄이 접혀 있지 않으면 바로 펼침
            if (lineWanted()) imeWin?.let { showLine(it, imeRect) }
            return
        }
        val t = lineText ?: return
        val action = lineAction ?: return
        val key = "${System.identityHashCode(st)}|$typed|${assist.engine.aiOn}|${live.enabled}"
        if (key == lastLineKey) return // 같은 내용이면 다시 그리지 않음
        lastLineKey = key
        linePolish?.visibility = if (assist.engine.aiOn) View.VISIBLE else View.GONE
        action.visibility = View.GONE
        val suggesting = st is LiveFixer.State.Suggest
        t.visibility = if (suggesting) View.GONE else View.VISIBLE
        lineChipScroll?.visibility = if (suggesting) View.VISIBLE else View.GONE
        when (st) {
            is LiveFixer.State.Suggest -> {
                renderHunks(st)
                // 두 곳 이상 남았으면 한 번에 다 바꾸는 버튼
                if (st.hunks.size - st.applied.size >= 2) { action.text = "모두"; action.visibility = View.VISIBLE }
            }
            is LiveFixer.State.Applied -> {
                t.text = SpannableStringBuilder("고쳤어요  ").append(highlight(st.original, st.fixed))
                t.setTextColor(Color.WHITE)
                action.text = "되돌리기"; action.visibility = View.VISIBLE
            }
            is LiveFixer.State.Checking -> {
                t.text = oneLine(typed) + if (assist.engine.aiOn) "  · ${assist.engine.aiShort} 검사 중…" else "  …"
                t.setTextColor(Ui.sub)
            }
            is LiveFixer.State.Paused -> { t.text = st.message; t.setTextColor(Ui.sub) }
            else -> {
                t.text = if (typed.isBlank()) (if (live.enabled) "쓰다가 멈추면 맞춤법을 바로 고쳐요" else "") else oneLine(typed)
                t.setTextColor(if (typed.isBlank()) Color.parseColor("#6E7076") else Color.parseColor("#E6E7EA"))
            }
        }
    }

    private fun oneLine(s: String) = s.replace('\n', ' ').let { if (it.length > 200) it.takeLast(200) else it }

    /** 고칠 곳마다 버튼: [피곤햇어 → 피곤했어] 누르면 그것만 바뀜, [✓ 피곤했어] 다시 누르면 되돌림 */
    private fun renderHunks(st: LiveFixer.State.Suggest) {
        val row = lineChips ?: return
        row.removeAllViews()
        val h = ((lineLp?.height ?: dp(46)) - dp(10)).coerceAtLeast(dp(28))
        fun short(s: String) = s.replace('\n', ' ').trim().let { if (it.length > 14) "…" + it.takeLast(12) else it }
        for ((k, hk) in st.hunks.withIndex()) {
            val o = short(hk.old(st.original))
            val n = short(hk.new(st.fixed))
            val applied = k in st.applied
            val label: CharSequence = if (applied) "✓ $n" else SpannableStringBuilder().apply {
                append(o.ifEmpty { "␣" })
                setSpan(StrikethroughSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(Color.parseColor("#9A9CA2")), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(" → ")
                val s0 = length
                append(n.ifEmpty { "(지움)" })
                setSpan(ForegroundColorSpan(Ui.green), s0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val chip = Ui.chip(this, "", if (applied) Color.parseColor("#1F5136") else Ui.func) { live.toggle(k) }.apply {
                text = label
                textSize = 14f
                setPadding(dp(10), 0, dp(10), 0)
            }
            row.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, h).apply { rightMargin = dp(4) })
        }
        // 남은 건 안 고치기 (다음부터도 안 고침)
        row.addView(Ui.chip(this, "✕", Ui.func, Ui.sub) { live.dismissRest() }.apply { textSize = 13f },
            LinearLayout.LayoutParams(dp(34), h))
    }

    private var lastLineKey = ""

    /** 글이 잠깐 비어 보여도(글자 조합 중 등) 바로 지우지 않고 조금 기다렸다가 정말 비었을 때만 */
    private val blankLineTask = Runnable { if (!lineWanted()) removeLine() }
    private fun removeLineSoon() {
        if (line == null) return
        handler.removeCallbacks(blankLineTask)
        handler.postDelayed(blankLineTask, 350)
    }

    private fun removeLine() {
        lastLineKey = ""
        line?.let { runCatching { wm.removeViewImmediate(it) } }
        line = null; lineText = null; lineAction = null; linePolish = null; lineLp = null
        lineChipScroll = null; lineChips = null; linePlacedFor = null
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
        val pc = chip("말투", Ui.purple) { assist.restyle() }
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
        row.post { calibrate(row, lp) }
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
        boxButtons = withButtons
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
        val pc = Ui.chip(c, "말투", Ui.func, Ui.purple) { assist.restyle() }.apply { textSize = 13f }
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
        removeIcon()
        removeLine()
        lineHidden = false
        typed = ""
        handler.removeCallbacks(typedTask)
    }

    override fun onPanelChanged() {
        handler.post {
            // 버튼 줄 모드에서 결과 창을 닫으면 창을 통째로 치움
            if (box != null && !boxButtons && panel?.isShowing != true) removeBox() else placeBox()
        }
    }

    // ================= 실시간 맞춤법 줄 (키보드 맨 위에 겹쳐서) =================

    private fun renderStrip(st: LiveFixer.State) {
        if (prefs.overlayStyle == Prefs.STYLE_LINE) { renderLine(); return }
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
        icon?.visibility = View.GONE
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
        icon?.visibility = View.VISIBLE
    }

    private fun highlight(old: String, new: String): CharSequence {
        val ss = SpannableString(new.replace('\n', ' '))
        for (r in Diff.changed(old, new)) {
            ss.setSpan(ForegroundColorSpan(Color.parseColor("#7CF0A8")), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ss.setSpan(UnderlineSpan(), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return ss
    }

    override fun peek(): String? = focusedEditable(deep = false)?.let { nodeText(it) }

    override fun replaceWhole(old: String, new: String): Boolean {
        val snap = AssistController.Snapshot(false, old, old, 0, old.length)
        return replace(snap, new) == null
    }

    // ================= 입력창 글 읽기·바꾸기 =================

    /**
     * 지금 글을 쓰는 입력칸을 찾는다. 앱마다 달라서 여러 방법을 차례로:
     * 1) 입력 포커스  2) 방금 글을 쓴 칸  3) 화면의 앱 창들을 훑어서 포커스 있는(또는 하나뿐인) 입력칸
     */
    private fun focusedEditable(deep: Boolean = true): AccessibilityNodeInfo? {
        runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            ?.let { if (it.isEditable) return it }
        lastEditable?.let { n ->
            if (runCatching { n.refresh() }.getOrDefault(false) && n.isEditable && n.isVisibleToUser && n.isFocused) return n
        }
        // 화면 전체를 훑는 건 무거워서 버튼을 눌렀을 때만
        if (!deep) return null
        val roots = runCatching { windows }.getOrNull().orEmpty()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.isFocused || it.isActive }
            .mapNotNull { w -> runCatching { w.root }.getOrNull() }
            .ifEmpty { listOfNotNull(runCatching { rootInActiveWindow }.getOrNull()) }
        for (r in roots) searchEditable(r)?.let { lastEditable = it; return it }
        return null
    }

    /** 창 안을 훑어서 포커스 있는 입력칸, 없으면 입력칸이 딱 하나일 때 그것 */
    private fun searchEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        val editables = mutableListOf<AccessibilityNodeInfo>()
        while (queue.isNotEmpty() && seen++ < 800) {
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

    override fun isSensitive(): Boolean = focusedEditable(deep = false)?.isPassword == true

    private fun dp(v: Int) = Ui.dp(this, v)

    companion object {
        private const val TAG = "Matchum"
        /** 키보드 자리가 이만큼 그대로면 멈춘 걸로 봄 */
        private const val SETTLE_MS = 120L
    }
}
