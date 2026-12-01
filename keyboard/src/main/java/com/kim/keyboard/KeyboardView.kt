package com.kim.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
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
    private val preview = TextView(context)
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

        // 도구 막대: [조합 중인 글자] [✓맞춤법] [文A번역] [✨다듬기] [⌄]
        val toolbar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        preview.setTextColor(Color.parseColor("#FF6B6B"))
        preview.textSize = 16f
        preview.isSingleLine = true
        preview.ellipsize = TextUtils.TruncateAt.START
        preview.setPadding(dp(8), 0, dp(4), 0)
        toolbar.addView(preview, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        fun tool(v: TextView) = toolbar.addView(v, LayoutParams(LayoutParams.WRAP_CONTENT, dp(36)).apply { leftMargin = dp(5) })
        tool(Ui.chip(context, "✓맞춤법", funcColor, Ui.green) { ime.assist.spell() })
        tool(Ui.chip(context, "文A번역", funcColor) { ime.assist.translate(null) })
        polishChip = Ui.chip(context, "✨다듬기", funcColor, Ui.purple) { ime.assist.polish() }
        tool(polishChip)
        toolbar.addView(Ui.chip(context, "⌄", funcColor) { ime.requestHideSelf(0) }.apply { textSize = 18f },
            LayoutParams(dp(40), dp(36)).apply { leftMargin = dp(5) })
        addView(toolbar, LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply { bottomMargin = dp(4) })

        keysBox.orientation = VERTICAL
        addView(keysBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        buildKeys()
    }

    // ================= 외부에서 부르는 함수 =================

    fun setPreview(s: String) { preview.text = s }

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
        if (sidePad > 0) r.addView(View(context), LayoutParams(0, 1, sidePad))
        if (left != null) addFuncKey(r, left, 1.5f)
        for (ch in chars) {
            val s = ch.toString()
            r.addView(key(s, keyColor) { onCharKey(s) }, keyLp(1f))
        }
        if (right != null) addFuncKey(r, right, 1.5f)
        if (sidePad > 0) r.addView(View(context), LayoutParams(0, 1, sidePad))
        keysBox.addView(r, LayoutParams(LayoutParams.MATCH_PARENT, dp(50)))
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
        r.addView(key("", keyColor) { ime.onSpace() }, keyLp(4.3f))
        r.addView(key(".", keyColor) { ime.onText(".") }, keyLp(1f))
        r.addView(key(enterLabel, accent, textSize = if (enterLabel.length > 1) 15f else 20f) { ime.onEnter() }, keyLp(1.8f))
        keysBox.addView(r, LayoutParams(LayoutParams.MATCH_PARENT, dp(50)))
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

    private fun key(label: String, color: Int, textSize: Float = 21f, click: (() -> Unit)?): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize)
            background = Ui.pressable(color, dp(7).toFloat())
            isSoundEffectsEnabled = false
            if (click != null) setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                click()
            }
        }

    private fun keyLp(weight: Float) = LayoutParams(0, LayoutParams.MATCH_PARENT, weight).apply {
        setMargins(dp(3), dp(4), dp(3), dp(4))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val SHIFT = "shift"
        private const val DEL = "del"
        private const val SYM_PAGE = "sym"
    }
}
