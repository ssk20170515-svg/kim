package com.kim.podlink

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 홈 화면 위젯: 왼쪽 / 오른쪽 / 케이스 배터리 */
class PodWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.render(context)
    }
}

object WidgetUpdater {
    private const val PREFS = "widget"

    /** 서비스가 새 배터리 값을 받으면 호출. 값이 바뀌었을 때만 위젯을 다시 그린다. */
    fun save(context: Context, s: PodStatus, case: Int?) {
        val sig = listOf(s.model, s.left, s.right, case, s.leftCharging, s.rightCharging, s.caseCharging).joinToString(",")
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        // 값이 같아도 10분에 한 번은 "몇 시 기준" 시각을 갱신
        if (p.getString("sig", null) == sig && now - p.getLong("time", 0) < 10 * 60_000) return
        p.edit()
            .putString("sig", sig)
            .putString("model", s.model)
            .putInt("left", s.left ?: -1)
            .putInt("right", s.right ?: -1)
            .putInt("case", case ?: -1)
            .putBoolean("lc", s.leftCharging)
            .putBoolean("rc", s.rightCharging)
            .putBoolean("cc", s.caseCharging)
            .putLong("time", now)
            .apply()
        render(context)
    }

    fun render(context: Context) {
        val mgr = AppWidgetManager.getInstance(context)
        val ids = mgr.getAppWidgetIds(ComponentName(context, PodWidget::class.java))
        if (ids.isEmpty()) return
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val v = RemoteViews(context.packageName, R.layout.widget_pods)

        val time = p.getLong("time", 0)
        v.setTextViewText(R.id.widget_title, p.getString("model", null) ?: "AirPods")
        v.setTextViewText(
            R.id.widget_time,
            if (time == 0L) "" else SimpleDateFormat("a h:mm 기준", Locale.KOREA).format(Date(time)),
        )
        fun fill(valueId: Int, barId: Int, key: String, chargingKey: String) {
            val value = p.getInt(key, -1).takeIf { it >= 0 }
            val charging = p.getBoolean(chargingKey, false)
            v.setTextViewText(valueId, (value?.let { "$it%" } ?: "--") + if (charging) "⚡" else "")
            v.setProgressBar(barId, 100, value ?: 0, false)
        }
        fill(R.id.left_value, R.id.left_bar, "left", "lc")
        fill(R.id.right_value, R.id.right_bar, "right", "rc")
        fill(R.id.case_value, R.id.case_bar, "case", "cc")
        v.setViewVisibility(R.id.widget_hint, if (time == 0L) View.VISIBLE else View.GONE)

        val open = PendingIntent.getActivity(
            context, 3, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        v.setOnClickPendingIntent(R.id.widget_root, open)
        mgr.updateAppWidget(ids, v)
    }
}
