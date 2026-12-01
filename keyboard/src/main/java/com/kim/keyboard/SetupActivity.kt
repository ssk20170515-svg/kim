package com.kim.keyboard

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** 앱을 열면 나오는 설정 안내 화면: 키보드 켜기 → 키보드 고르기 → 써 보기. */
class SetupActivity : Activity() {

    private lateinit var step1: TextView
    private lateinit var step2: TextView
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(48), dp(24), dp(24))
            setBackgroundColor(Color.parseColor("#1E1F22"))
        }
        box.addView(text("맞춤키보드", 28f, bold = true))
        box.addView(text("키보드 위 버튼으로 맞춤법 검사와 번역을 바로 할 수 있어요.", 15f, Color.parseColor("#A8AAB0")).apply {
            setPadding(0, dp(6), 0, dp(24))
        })

        step1 = button("1. 설정에서 맞춤키보드 켜기") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        box.addView(step1)
        step2 = button("2. 맞춤키보드로 바꾸기") {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }
        box.addView(step2)
        status = text("", 14f, Color.parseColor("#3DDC84")).apply { setPadding(0, dp(4), 0, dp(16)) }
        box.addView(status)

        box.addView(text("3. 여기서 써 보기", 16f, bold = true))
        box.addView(EditText(this).apply {
            hint = "예) 갤럭시 폴드 사고십다"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            minLines = 3
            gravity = Gravity.TOP
        })

        box.addView(text(
            """
            사용법
            • ✓ 맞춤법: 입력창의 글을 검사해서 고친 결과를 보여 줘요. [바꾸기]를 누르면 바로 바뀌어요.
            • 文A 번역: 한글은 영어로, 다른 말은 한국어로 번역해요. 결과 아래에서 언어를 바꿀 수 있어요.
            • 글 일부만 하려면 그 부분을 길게 눌러 선택한 뒤 버튼을 누르세요.
            • 한/A 키: 한글↔영어. 길게 누르면 다른 키보드로 바꿔요.
            • ⇧ 키: 쌍자음(ㄲ ㄸ ㅃ ㅆ ㅉ)과 ㅒ ㅖ. 영어에서 두 번 빨리 누르면 대문자 고정.

            개인정보 안내
            맞춤법은 네이버 맞춤법 검사기, 번역은 구글 번역으로 보내서 처리해요.
            버튼을 누를 때만 그 글이 전송되고, 평소 타자는 어디로도 보내지 않아요.
            비밀번호 칸에서는 두 기능이 꺼져 있어요.
            """.trimIndent(), 14f, Color.parseColor("#C8CAD0")
        ).apply { setPadding(0, dp(24), 0, 0); setLineSpacing(0f, 1.3f) })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#1E1F22"))
            addView(box)
        })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refresh() // 키보드 고르기 창을 닫은 뒤 갱신
    }

    private fun refresh() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("$packageName/") == true
        step1.alpha = if (enabled) 0.5f else 1f
        step2.alpha = if (current) 0.5f else 1f
        status.text = when {
            current -> "✓ 준비 완료! 아래 칸을 눌러 써 보세요."
            enabled -> "✓ 켜졌어요. 이제 2번을 눌러 맞춤키보드를 고르세요."
            else -> ""
        }
    }

    private fun text(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun button(s: String, click: () -> Unit) = TextView(this).apply {
        text = s
        textSize = 17f
        setTextColor(Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(18), dp(16), dp(18), dp(16))
        background = GradientDrawable().apply { setColor(Color.parseColor("#2F6FED")); cornerRadius = dp(12).toFloat() }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) }
        setOnClickListener { click() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()
}
