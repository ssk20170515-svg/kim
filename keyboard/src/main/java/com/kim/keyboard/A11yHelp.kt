package com.kim.keyboard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/** 접근성(맞춤키보드 버튼)이 꺼지는 걸 막고, 꺼졌을 때 바로 다시 켜게 돕는 것들 */
object A11yHelp {
    private const val CHANNEL = "a11y_off"
    private const val NOTICE_ID = 7

    /** 이 앱의 접근성 설정 화면 (바로 '사용 중' 스위치가 있는 곳). 안 되는 폰이면 접근성 첫 화면 */
    fun settingsIntent(c: Context): Intent {
        if (Build.VERSION.SDK_INT >= 30) {
            val detail = Intent(Settings.ACTION_ACCESSIBILITY_DETAILS_SETTINGS)
                .putExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName(c, OverlayService::class.java).flattenToString())
            if (detail.resolveActivity(c.packageManager) != null) return detail // 매니페스트 <queries> 로 보임
        }
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    }

    /**
     * 접근성 '바로가기'(제스처·버튼·음량 키)에 이 앱이 들어 있는지.
     * 들어 있으면 두 손가락으로 아래에서 위로 쓸어 올리기 같은 동작 한 번에 꺼져 버림 (키보드 칠 때 실수로 자주 됨).
     * true = 들어 있음, false = 없음, null = 폰이 알려 주지 않음
     */
    fun shortcutOn(c: Context): Boolean? {
        val keys = listOf(
            "accessibility_button_targets",          // 화면 버튼·제스처 (안드로이드 12~13은 제스처도 여기)
            "accessibility_gesture_targets",         // 제스처 (안드로이드 14~)
            "accessibility_shortcut_target_service", // 측면 버튼 + 음량 올리기
        )
        var readAny = false
        for (k in keys) {
            val v = runCatching { Settings.Secure.getString(c.contentResolver, k) }
            if (v.isFailure) continue
            readAny = true
            if (v.getOrNull().orEmpty().contains(c.packageName)) return true
        }
        return if (readAny) false else null
    }

    /** 설정에서 꺼졌을 때 알림: 누르면 바로 켜는 화면으로 */
    fun notifyOff(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "맞춤키보드 꺼짐 알림", NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
            }
        )
        val pi = PendingIntent.getActivity(
            c, 0, settingsIntent(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("맞춤키보드 버튼이 꺼졌어요")
            .setContentText("눌러서 다시 켜기 · 자꾸 꺼지면 그 화면의 ‘바로가기’를 꺼 주세요")
            .setStyle(Notification.BigTextStyle().bigText("눌러서 다시 켜기\n자꾸 꺼지면 그 화면의 ‘바로가기’ 스위치를 꺼 주세요. 키보드를 치다가 두 손가락이 아래에서 위로 쓸리면 바로가기 때문에 꺼져요."))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTICE_ID, n) }
    }

    fun cancelNotice(c: Context) {
        runCatching { c.getSystemService(NotificationManager::class.java)?.cancel(NOTICE_ID) }
    }

    fun enabledInSettings(c: Context): Boolean =
        Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .contains("${c.packageName}/")
}
