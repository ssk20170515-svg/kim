package com.kim.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 키보드 화면: [결과 창] + [도구 막대(맞춤법·번역·다듬기)] + [자판].
 * 화면은 모두 코드로 그린다 (레이아웃 XML 없음).
 */
@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, private val ime: KeyboardService) : LinearLayout(context) {

    enum class Mode { KOREAN, ENGLISH, SYMBOLS }
    private enum class Shift { OFF, ONCE, LOCK }

    var mode = Mode.KOREAN
        private set
    private var lastLetterMode = Mode.KOREAN
    private var shift = Shift.OFF
    private var symbolsPage2 = false
    private var lastShiftTap = 0L
    var enterLabel = "⏎"
        set(value) { field = value; buildKeys() }

    private val keyColor = Ui.key
    private val funcColor = Ui.func
    private val accent = Ui.accent
    private val textColor = Color.WHITE

    val panel: ResultPanel = ResultPanel(context, ime.assist)
    private val live = TextView(context)
    private var liveState: LiveFixer.State = LiveFixer.State.Idle
    private val polishChip: TextView
    private val keysBox = LinearLayout(context)

    private val repeatHandler = Handler(Looper.getMainLooper())

    init {
        orientation = VERTICAL
        setBackgroundColor(Ui.bg)
        setPadding(dp(4), dp(4), dp(4), dp(6))

        addView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(2), 0, dp(2), dp(4))
        })

        // 도구 막대: [실시간 줄: 내가 쓴 글 / 고친 글] [✓] [文A] [✨] [⌄]
        val toolbar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        live.textSize = 16f
        live.isSingleLine = true
        live.ellipsize = TextUtils.TruncateAt.START // 끝(지금 쓰는 곳)이 보이게
        live.gravity = Gravity.CENTER_VERTICAL
        live.setPadding(dp(10), 0, dp(10), 0)
        live.setOnClickListener { onLiveTap() }
        live.setOnLongClickListener { ime.live.dismiss(); true }
        toolbar.addView(live, LayoutParams(0, dp(36), 1f))
        fun tool(v: TextView) = toolbar.addView(v, LayoutParams(dp(44), dp(36)).apply { leftMargin = dp(4) })
        tool(Ui.chip(context, "✓", funcColor, Ui.green) { ime.assist.spell() }.apply { textSize = 17f })
        tool(Ui.chip(context, "文A", funcColor) { ime.assist.translate(null) })
        polishChip = Ui.chip(context, "✨", funcColor, Ui.purple) { ime.assist.polish() }
        tool(polishChip)
        tool(Ui.chip(context, "⌄", funcColor) { ime.requestHideSelf(0) }.apply { textSize = 18f })
        addView(toolbar, LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply { bottomMargin = dp(4) })
        showLive(LiveFixer.State.Idle, "")

        keysBox.orientation = VERTICAL
        addView(keysBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        buildKeys()
    }

    // ================= 외부에서 부르는 함수 =================

    /** 실시간 줄 그리기. [typed] = 입력창의 지금 글 */
    fun showLive(state: LiveFixer.State, typed: String) {
        liveState = state
        live.background = null
        when (state) {
            is LiveFixer.State.Suggest -> {
                live.text = SpannableStringBuilder("✓ ").append(highlight(state.original, state.fixed))
                live.setTextColor(Color.WHITE)
                live.background = Ui.round(Color.parseColor("#1F5136"), dp(10).toFloat())
            }
            is LiveFixer.State.Applied -> {
                live.text = SpannableStringBuilder("↩ 되돌리기  ").append(highlight(state.original, state.fixed))
                live.setTextColor(Color.WHITE)
                live.background = Ui.round(Color.parseColor("#33363C"), dp(10).toFloat())
            }
            is LiveFixer.State.Paused -> { live.text = state.message; live.setTextColor(Ui.sub) }
            is LiveFixer.State.Checking -> { live.text = tail(typed) + "  …"; live.setTextColor(Ui.sub) }
            else -> {
                live.text = if (typed.isBlank()) (if (ime.live.enabled) "쓰다가 멈추면 맞춤법을 바로 고쳐요" else "") else tail(typed)
                live.setTextColor(if (typed.isBlank()) Color.parseColor("#6E7076") else Color.parseColor("#E6E7EA"))
            }
        }
    }

    private fun onLiveTap() {
        when (liveState) {
            is LiveFixer.State.Suggest -> ime.live.applySuggestion()
            is LiveFixer.State.Applied -> ime.live.undo()
            else -> {}
        }
    }

    private fun tail(s: String): String {
        val oneLine = s.replace('\n', ' ')
        return if (oneLine.length > 60) oneLine.takeLast(60) else oneLine
    }

    private fun highlight(old: String, new: String): CharSequence {
        val ss = SpannableString(new.replace('\n', ' '))
        for (r in Diff.changed(old, new)) {
            ss.setSpan(ForegroundColorSpan(Ui.green), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ss.setSpan(BackgroundColorSpan(Color.parseColor("#553DDC84")), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return ss
    }

    /** Gemini 를 켰을 때만 다듬기 버튼 보이기 */
    fun setGeminiOn(on: Boolean) { polishChip.visibility = if (on) VISIBLE else GONE }

    fun switchMode(m: Mode) {
        mode = m
        if (m != Mode.SYMBOLS) lastLetterMode = m
        shift = Shift.OFF
        symbolsPage2 = false
        buildKeys()
    }

    // ================= 자판 =================

    private fun buildKeys() {
        keysBox.removeAllViews()
        val shifted = shift != Shift.OFF
        when (mode) {
            Mode.KOREAN -> {
                row(if (shifted) "ㅃㅉㄸㄲㅆㅛㅕㅑㅒㅖ" else "ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔ")
                row("ㅁㄴㅇㄹㅎㅗㅓㅏㅣ", sidePad = 0.5f)
                row("ㅋㅌㅊㅍㅠㅜㅡ", left = SHIFT, right = DEL)
            }
            Mode.ENGLISH -> {
                fun c(s: String) = if (shifted) s.uppercase() else s
                row(c("qwertyuiop"))
                row(c("asdfghjkl"), sidePad = 0.5f)
                row(c("zxcvbnm"), left = SHIFT, right = DEL)
            }
            Mode.SYMBOLS -> {
                if (!symbolsPage2) {
                    row("1234567890")
                    row("-/:;()₩&@\"")
                    row(".,?!'~%", left = SYM_PAGE, right = DEL)
                } else {
                    row("[]{}#%^*+=")
                    row("_\\|<>$€£¥•")
                    row(".,?!'`…", left = SYM_PAGE, right = DEL)
                }
            }
        }
        bottomRow()
    }

    private fun row(chars: String, sidePad: Float = 0f, left: String? = null, right: String? = null) {
        val r = LinearLayout(context)
        val keys = chars.map { ch ->
            val s = ch.toString()
            key(s, keyColor, onDown = true) { onCharKey(s) }
        }
        // 양 끝 빈칸을 눌러도 옆 글자가 쳐지게 (빈틈 때문에 글자가 씹히지 않게)
        if (sidePad > 0) r.addView(padFor(keys.first()), LayoutParams(0, LayoutParams.MATCH_PARENT, sidePad))
        if (left != null) addFuncKey(r, left, 1.5f)
        keys.forEach { r.addView(it, keyLp(1f)) }
        if (right != null) addFuncKey(r, right, 1.5f)
        if (sidePad > 0) r.addView(padFor(keys.last()), LayoutParams(0, LayoutParams.MATCH_PARENT, sidePad))
        keysBox.addView(r, LayoutParams(LayoutParams.MATCH_PARENT, dp(52)))
    }

    /** 빈칸: 누르면 [neighbor] 키를 누른 것처럼 */
    @SuppressLint("ClickableViewAccessibility")
    private fun padFor(neighbor: View) = View(context).apply {
        setOnTouchListener { _, ev -> neighbor.dispatchTouchEvent(ev); true }
    }

    private fun bottomRow() {
        val r = LinearLayout(context)
        val modeLabel = if (mode == Mode.SYMBOLS) (if (lastLetterMode == Mode.KOREAN) "가" else "ABC") else "123"
        r.addView(key(modeLabel, funcColor, textSize = 16f) {
            switchMode(if (mode == Mode.SYMBOLS) lastLetterMode else Mode.SYMBOLS)
        }, keyLp(1.4f))
        val lang = key(if (lastLetterMode == Mode.KOREAN) "한/A" else "A/한", funcColor, textSize = 15f) {
            switchMode(if (lastLetterMode == Mode.KOREAN) Mode.ENGLISH else Mode.KOREAN)
        }
        // 길게 누르면 다른 키보드로 바꾸기
        lang.setOnLongClickListener { ime.showImePicker(); true }
        r.addView(lang, keyLp(1.3f))
        r.addView(key("", keyColor, onDown = true) { ime.onSpace() }, keyLp(4.3f))
        r.addView(key(".", keyColor, onDown = true) { ime.onText(".") }, keyLp(1f))
        r.addView(key(enterLabel, accent, textSize = if (enterLabel.length > 1) 15f else 20f) { ime.onEnter() }, keyLp(1.8f))
        keysBox.addView(r, LayoutParams(LayoutParams.MATCH_PARENT, dp(52)))
    }

    private fun addFuncKey(r: LinearLayout, which: String, weight: Float) {
        when (which) {
            SHIFT -> {
                val label = when (shift) { Shift.OFF -> "⇧"; Shift.ONCE -> "⬆"; Shift.LOCK -> "⇪" }
                val k = key(label, if (shift == Shift.OFF) funcColor else Color.parseColor("#D8D9DD"), textSize = 20f) { onShift() }
                if (shift != Shift.OFF) k.setTextColor(Color.BLACK)
                r.addView(k, keyLp(weight))
            }
            DEL -> {
                val k = key("⌫", funcColor, textSize = 20f, click = null)
                attachRepeat(k) { ime.onBackspace() }
                r.addView(k, keyLp(weight))
            }
            SYM_PAGE -> r.addView(key(if (symbolsPage2) "123" else "#+=", funcColor, textSize = 15f) {
                symbolsPage2 = !symbolsPage2; buildKeys()
            }, keyLp(weight))
        }
    }

    private fun onShift() {
        val now = System.currentTimeMillis()
        shift = when {
            shift == Shift.LOCK -> Shift.OFF
            shift == Shift.ONCE && now - lastShiftTap < 350 && mode == Mode.ENGLISH -> Shift.LOCK
            shift == Shift.ONCE -> Shift.OFF
            else -> Shift.ONCE
        }
        lastShiftTap = now
        buildKeys()
    }

    private fun onCharKey(s: String) {
        ime.onText(s)
        if (shift == Shift.ONCE) { shift = Shift.OFF; buildKeys() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachRepeat(v: View, action: () -> Unit) {
        val repeater = object : Runnable {
            override fun run() { action(); repeatHandler.postDelayed(this, 55) }
        }
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    action()
                    repeatHandler.postDelayed(repeater, 420)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    repeatHandler.removeCallbacks(repeater)
                }
            }
            true
        }
    }

    // ================= 작은 도우미 =================

    /**
     * 키 하나. 키 사이 틈은 그림(배경)에만 두고 누르는 자리는 꽉 채워서, 틈을 눌러도 가까운 키가 쳐진다.
     * [onDown] = 손가락이 닿는 순간 바로 입력 (빠르게 칠 때 씹히거나, 손가락이 살짝 밀려서 취소되지 않게)
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun key(label: String, color: Int, textSize: Float = 21f, onDown: Boolean = false, click: (() -> Unit)?): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize)
            background = android.graphics.drawable.InsetDrawable(
                Ui.pressable(color, dp(7).toFloat()), dp(3), dp(4), dp(3), dp(4)
            )
            isSoundEffectsEnabled = false
            if (click == null) return@apply
            if (onDown) {
                setOnTouchListener { v, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            v.isPressed = true
                            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            click()
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.isPressed = false
                    }
                    true
                }
            } else {
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    click()
                }
            }
        }

    private fun keyLp(weight: Float) = LayoutParams(0, LayoutParams.MATCH_PARENT, weight)

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val SHIFT = "shift"
        private const val DEL = "del"
        private const val SYM_PAGE = "sym"
    }
}
