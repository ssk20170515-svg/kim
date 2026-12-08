package com.kim.podlink

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews

/** 홈 화면 위젯: 누르면 등록된 에어팟 중 가까운 것을 갤럭시로 가져온다 */
class PullWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        PullWidgetUpdater.render(context, null, false)
    }
}

object PullWidgetUpdater {
    private const val PREFS = "pull_widget"

    /** msg 가 null 이면 마지막 문구 그대로 다시 그리기 */
    fun render(context: Context, msg: String?, busy: Boolean) {
        val mgr = AppWidgetManager.getInstance(context)
        val ids = mgr.getAppWidgetIds(ComponentName(context, PullWidget::class.java))
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (msg != null) p.edit().putString("msg", msg).apply()
        if (ids.isEmpty()) return
        // 위젯에는 첫 줄만 (진단 기록 제외)
        val text = (msg ?: p.getString("msg", null))?.lineSequence()?.firstOrNull() ?: "눌러서 갤럭시로 연결"
        val v = RemoteViews(context.packageName, R.layout.widget_pull)
        v.setTextViewText(R.id.pull_status, text)
        v.setTextColor(
            R.id.pull_status,
            when {
                busy -> Color.parseColor("#0A84FF")
                text.startsWith("✅") -> Color.parseColor("#34C759")
                else -> Color.parseColor("#8B949E")
            },
        )
        val pull = PendingIntent.getForegroundService(
            context, 10,
            Intent(context, PodService::class.java).setAction(PodService.ACTION_PULL_NEAREST),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        v.setOnClickPendingIntent(R.id.pull_root, pull)
        mgr.updateAppWidget(ids, v)
    }
}
