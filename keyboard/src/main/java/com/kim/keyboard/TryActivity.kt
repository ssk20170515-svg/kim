package com.kim.keyboard

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** 입력칸 하나만 있는 써 보기 화면: 키보드 위 버튼·실시간 줄이 잘 뜨는지 바로 확인 */
class TryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bg)
            setPadding(Ui.dp(this@TryActivity, 20), Ui.dp(this@TryActivity, 48), Ui.dp(this@TryActivity, 20), 0)
            gravity = Gravity.TOP
        }
        box.addView(TextView(this).apply {
            text = "여기에 글을 써 보세요.\n키보드 맨 윗줄에 쓰는 글과 고친 곳이 보여요."
            setTextColor(Ui.sub)
            textSize = 15f
        })
        val field = EditText(this).apply {
            hint = "예) 오늘 넘 피곤햇어용 ㅋㅋ 낼 연락할께"
            setTextColor(android.graphics.Color.WHITE)
            setHintTextColor(android.graphics.Color.GRAY)
            textSize = 18f
        }
        box.addView(field)
        setContentView(box)
        field.requestFocus()
    }
}
