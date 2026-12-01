package com.kim.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.widget.TextView

/** 키보드·떠 있는 버튼이 함께 쓰는 색과 작은 화면 부품. */
object Ui {
    val bg = Color.parseColor("#2B2C30")
    val key = Color.parseColor("#4A4B50")
    val keyPressed = Color.parseColor("#6A6B70")
    val func = Color.parseColor("#37383C")
    val panel = Color.parseColor("#3A3B40")
    val accent = Color.parseColor("#2F6FED")
    val sub = Color.parseColor("#A8AAB0")
    val green = Color.parseColor("#3DDC84")
    val purple = Color.parseColor("#B38CFF")

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density + 0.5f).toInt()

    fun round(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = radius }

    fun pressable(color: Int, radius: Float) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), round(if (color == key) keyPressed else lighten(color), radius))
        addState(intArrayOf(), round(color, radius))
    }

    fun lighten(c: Int): Int {
        fun ch(v: Int) = (v + (255 - v) * 0.25f).toInt()
        return Color.rgb(ch(Color.red(c)), ch(Color.green(c)), ch(Color.blue(c)))
    }

    fun chip(c: Context, label: String, color: Int, textColor: Int = Color.WHITE, click: () -> Unit) =
        TextView(c).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(textColor)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            setPadding(dp(c, 11), 0, dp(c, 11), 0)
            background = pressable(color, dp(c, 16).toFloat())
            setOnClickListener { click() }
        }
}
