package com.kim.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

/**
 * 키보드 화면: [결과 창] + [도구 막대(맞춤법·번역)] + [자판].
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

    // ---- 색 ----
    private val bg = Color.parseColor("#2B2C30")
    private val keyColor = Color.parseColor("#4A4B50")
    private val keyPressed = Color.parseColor("#6A6B70")
    private val funcColor = Color.parseColor("#37383C")
    private val accent = Color.parseColor("#2F6FED")
    private val textColor = Color.WHITE
    private val subText = Color.parseColor("#A8AAB0")
    private val composeColor = Color.parseColor("#FF6B6B")
    private val green = Color.parseColor("#3DDC84")

    // ---- 결과 창 ----
    private val resultPanel = LinearLayout(context)
    private val resultTitle = TextView(context)
    private val resultBody = TextView(context)
    private val resultProgress = ProgressBar(context)
    private val langRow = LinearLayout(context)
    private val langScroll = HorizontalScrollView(context)
    private val copyBtn: TextView
    private val applyBtn: TextView

    // ---- 도구 막대 ----
    private val preview = TextView(context)
    private val keysBox = LinearLayout(context)

    private val repeatHandler = Handler(Looper.getMainLooper())

    init {
        orientation = VERTICAL
        setBackgroundColor(bg)
        setPadding(dp(4), dp(4), dp(4), dp(6))

        // 결과 창
        resultPanel.orientation = VERTICAL
        resultPanel.background = round(Color.parseColor("#3A3B40"), dp(12).toFloat())
        resultPanel.setPadding(dp(12), dp(8), dp(8), dp(8))
        resultPanel.visibility = GONE

        val titleRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        resultTitle.setTextColor(subText)
        resultTitle.textSize = 12f
        resultProgress.isIndeterminate = true
        resultProgress.visibility = GONE
        titleRow.addView(resultTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(resultProgress, LayoutParams(dp(18), dp(18)))
        titleRow.addView(chip("✕", funcColor) { ime.closeResult() }, LayoutParams(dp(34), dp(28)).apply { leftMargin = dp(6) })
        resultPanel.addView(titleRow)

        resultBody.setTextColor(textColor)
        resultBody.textSize = 16f
        resultBody.setTextIsSelectable(false)
        resultBody.setPadding(0, dp(4), 0, dp(6))
        val bodyScroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                // 결과가 길어도 키보드를 너무 키우지 않도록 높이 제한
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(dp(120), View.MeasureSpec.AT_MOST))
            }
        }
        bodyScroll.addView(resultBody)
        resultPanel.addView(bodyScroll)

        val actionRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        langScroll.isHorizontalScrollBarEnabled = false
        langScroll.addView(langRow)
        actionRow.addView(langScroll, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        copyBtn = chip("복사", funcColor) { ime.copyResult() }
        applyBtn = chip("바꾸기", accent) { ime.applyResult() }
        actionRow.addView(copyBtn, LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)).apply { leftMargin = dp(6) })
        actionRow.addView(applyBtn, LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)).apply { leftMargin = dp(6) })
        resultPanel.addView(actionRow)

        addView(resultPanel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(2), 0, dp(2), dp(4))
        })

        // 도구 막대
        val toolbar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        preview.setTextColor(composeColor)
        preview.textSize = 16f
        preview.isSingleLine = true
        preview.ellipsize = TextUtils.TruncateAt.START
        preview.setPadding(dp(10), 0, dp(6), 0)
        toolbar.addView(preview, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        toolbar.addView(chip("✓ 맞춤법", funcColor) { ime.runSpellCheck() }.apply { setTextColor(green) },
            LayoutParams(LayoutParams.WRAP_CONTENT, dp(36)).apply { leftMargin = dp(6) })
        toolbar.addView(chip("文A 번역", funcColor) { ime.runTranslate(null) },
            LayoutParams(LayoutParams.WRAP_CONTENT, dp(36)).apply { leftMargin = dp(6) })
        toolbar.addView(chip("⌄", funcColor) { ime.requestHideSelf(0) }.apply { textSize = 18f },
            LayoutParams(dp(42), dp(36)).apply { leftMargin = dp(6) })
        addView(toolbar, LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply { bottomMargin = dp(4) })

        keysBox.orientation = VERTICAL
        addView(keysBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        buildKeys()
    }

    // ================= 외부에서 부르는 함수 =================

    fun setPreview(s: String) { preview.text = s }

    fun switchMode(m: Mode) {
        mode = m
        if (m != Mode.SYMBOLS) lastLetterMode = m
        shift = Shift.OFF
        symbolsPage2 = false
        buildKeys()
    }

    fun showLoading(title: String) {
        resultPanel.visibility = VISIBLE
        resultTitle.text = title
        resultBody.text = ""
        resultBody.visibility = GONE
        resultProgress.visibility = VISIBLE
        langScroll.visibility = INVISIBLE
        copyBtn.visibility = GONE
        applyBtn.visibility = GONE
    }

    fun showMessage(title: String, body: String = "") {
        resultPanel.visibility = VISIBLE
        resultTitle.text = title
        resultBody.text = body
        resultBody.visibility = if (body.isEmpty()) GONE else VISIBLE
        resultProgress.visibility = GONE
        langScroll.visibility = INVISIBLE
        copyBtn.visibility = GONE
        applyBtn.visibility = GONE
    }

    /** [langs] 가 있으면 번역 언어 고르기 버튼을 보여 준다 (코드 to 이름). */
    fun showResult(title: String, body: String, canApply: Boolean, langs: List<Pair<String, String>>?, selectedLang: String?) {
        resultPanel.visibility = VISIBLE
        resultTitle.text = title
        resultBody.text = body
        resultBody.visibility = VISIBLE
        resultProgress.visibility = GONE
        copyBtn.visibility = VISIBLE
        applyBtn.visibility = if (canApply) VISIBLE else GONE
        langRow.removeAllViews()
        if (langs != null) {
            langScroll.visibility = VISIBLE
            for ((code, name) in langs) {
                val c = chip(name, if (code == selectedLang) accent else funcColor) { ime.runTranslate(code, again = true) }
                c.textSize = 13f
                langRow.addView(c, LayoutParams(LayoutParams.WRAP_CONTENT, dp(30)).apply { rightMargin = dp(4) })
            }
        } else {
            langScroll.visibility = INVISIBLE
        }
    }

    fun hideResult() { resultPanel.visibility = GONE }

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
            background = pressable(color, dp(7).toFloat())
            isSoundEffectsEnabled = false
            if (click != null) setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                click()
            }
        }

    private fun chip(label: String, color: Int, click: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(textColor)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), 0, dp(12), 0)
            background = pressable(color, dp(16).toFloat())
            setOnClickListener { click() }
        }

    private fun keyLp(weight: Float) = LayoutParams(0, LayoutParams.MATCH_PARENT, weight).apply {
        setMargins(dp(3), dp(4), dp(3), dp(4))
    }

    private fun round(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius
    }

    private fun pressable(color: Int, radius: Float) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), round(if (color == keyColor) keyPressed else lighten(color), radius))
        addState(intArrayOf(), round(color, radius))
    }

    private fun lighten(c: Int): Int {
        fun ch(v: Int) = (v + (255 - v) * 0.25f).toInt()
        return Color.rgb(ch(Color.red(c)), ch(Color.green(c)), ch(Color.blue(c)))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val SHIFT = "shift"
        private const val DEL = "del"
        private const val SYM_PAGE = "sym"
    }
}
