package com.kim.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

/** 맞춤법·번역 결과 창: 제목 / 결과 글 / [언어 버튼들] [복사] [바꾸기]. */
@SuppressLint("ViewConstructor")
class ResultPanel(context: Context, private val listener: Listener) : LinearLayout(context) {

    interface Listener {
        fun onClose()
        fun onCopy()
        fun onApply()
        /** 결과 아래 버튼 (번역 언어 또는 말투) */
        fun onChip(code: String)
    }

    private val title = TextView(context)
    private val body = TextView(context)
    private val progress = ProgressBar(context)
    private val langRow = LinearLayout(context)
    private val langScroll = HorizontalScrollView(context)
    private val copyBtn: TextView
    private val applyBtn: TextView

    init {
        orientation = VERTICAL
        background = Ui.round(Ui.panel, dp(12).toFloat())
        setPadding(dp(12), dp(8), dp(8), dp(8))
        visibility = GONE

        val titleRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        title.setTextColor(Ui.sub)
        title.textSize = 12f
        progress.isIndeterminate = true
        progress.visibility = GONE
        titleRow.addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(progress, LayoutParams(dp(18), dp(18)))
        titleRow.addView(Ui.chip(context, "✕", Ui.func) { listener.onClose() },
            LayoutParams(dp(34), dp(28)).apply { leftMargin = dp(6) })
        addView(titleRow)

        body.setTextColor(Color.WHITE)
        body.textSize = 16f
        body.setPadding(0, dp(4), 0, dp(6))
        val bodyScroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                // 결과가 길어도 창이 너무 커지지 않게
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(dp(130), View.MeasureSpec.AT_MOST))
            }
        }
        bodyScroll.addView(body)
        addView(bodyScroll)

        val actionRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        langScroll.isHorizontalScrollBarEnabled = false
        langScroll.addView(langRow)
        actionRow.addView(langScroll, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        copyBtn = Ui.chip(context, "복사", Ui.func) { listener.onCopy() }
        applyBtn = Ui.chip(context, "바꾸기", Ui.accent) { listener.onApply() }
        actionRow.addView(copyBtn, LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)).apply { leftMargin = dp(6) })
        actionRow.addView(applyBtn, LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)).apply { leftMargin = dp(6) })
        addView(actionRow)
    }

    val isShowing: Boolean get() = visibility == VISIBLE

    fun showLoading(t: String) {
        visibility = VISIBLE
        title.text = t
        body.text = ""
        body.visibility = GONE
        progress.visibility = VISIBLE
        langScroll.visibility = INVISIBLE
        copyBtn.visibility = GONE
        applyBtn.visibility = GONE
    }

    fun showMessage(t: String, b: String = "") {
        visibility = VISIBLE
        title.text = t
        body.text = b
        body.visibility = if (b.isEmpty()) GONE else VISIBLE
        progress.visibility = GONE
        langScroll.visibility = INVISIBLE
        copyBtn.visibility = GONE
        applyBtn.visibility = GONE
    }

    /** [original] 이 있으면 원문과 달라진 글자를 초록색으로 표시 */
    fun showResult(
        t: String, b: String, canApply: Boolean, langs: List<Pair<String, String>>?, selected: String?,
        original: String? = null,
    ) {
        visibility = VISIBLE
        title.text = t
        body.text = if (original == null) b else highlight(original, b)
        body.visibility = VISIBLE
        progress.visibility = GONE
        copyBtn.visibility = VISIBLE
        applyBtn.visibility = if (canApply) VISIBLE else GONE
        langRow.removeAllViews()
        if (langs != null) {
            langScroll.visibility = VISIBLE
            for ((code, name) in langs) {
                val c = Ui.chip(context, name, if (code == selected) Ui.accent else Ui.func) { listener.onChip(code) }
                c.textSize = 13f
                langRow.addView(c, LayoutParams(LayoutParams.WRAP_CONTENT, dp(30)).apply { rightMargin = dp(4) })
            }
        } else {
            langScroll.visibility = INVISIBLE
        }
    }

    fun hide() { visibility = GONE }

    private fun highlight(old: String, new: String): CharSequence {
        val ss = SpannableString(new)
        for (r in Diff.changed(old, new)) {
            // 띄어쓰기를 고친 곳도 보이도록 배경색까지 칠함
            ss.setSpan(BackgroundColorSpan(Color.parseColor("#553DDC84")), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ss.setSpan(ForegroundColorSpan(Ui.green), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return ss
    }

    private fun dp(v: Int) = Ui.dp(context, v)
}
