package com.kim.keyboard

import android.os.Handler
import android.os.Looper

/**
 * 앱 안에서 오류가 나도 앱(접근성 서비스)이 죽지 않게 한다.
 * 접근성 서비스는 한 번 죽으면 안드로이드가 '작동 안 함'으로 두고 다시 켜 주지 않아서,
 * 사용자가 설정에서 껐다 켜야 한다. 그걸 막으려고 오류는 기록만 하고 넘어간다.
 */
object CrashGuard {
    @Volatile private var installed = false

    fun install(onError: (Throwable) -> Unit) {
        if (installed) return
        installed = true
        val main = Looper.getMainLooper()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        // 뒤에서 도는 일(맞춤법 검사·화면 읽기 등)의 오류: 그 일만 그만두고 앱은 계속
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            if (th === main.thread) prev?.uncaughtException(th, e) else runCatching { onError(e) }
        }
        // 화면 쪽(메인) 오류: 메시지 하나만 버리고 계속 돌게
        Handler(main).post {
            while (true) {
                try {
                    Looper.loop()
                    return@post // 정상 종료(앱 끝)
                } catch (e: Throwable) {
                    runCatching { onError(e) }
                }
            }
        }
    }
}
