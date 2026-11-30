package com.kim.podlink

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * 백그라운드에서도 에어팟 신호를 받고, 알림창에 배터리를 띄워주는 포그라운드 서비스.
 */
class PodService : Service() {

    companion object {
        private const val CHANNEL_ID = "battery"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "com.kim.podlink.STOP"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, PodService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PodService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var scanner: BleScanner
    private var fast = true
    private var lastText: String? = null

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON -> restartScan()
                BluetoothAdapter.STATE_OFF -> {
                    scanner.stop()
                    PodRepository.setScanning(false, "블루투스가 꺼져 있어요")
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        scanner = BleScanner(
            this,
            onStatus = { address, status -> PodRepository.onAdvert(address, status) },
            onFailed = { msg -> PodRepository.setScanning(false, msg) },
        )
        ContextCompat.registerReceiver(
            this, btReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // 화면이 보일 때는 빠르게, 아니면 배터리 아끼게 스캔
        scope.launch {
            PodRepository.uiVisible.distinctUntilChanged().collect { visible ->
                fast = visible
                restartScan()
            }
        }
        // 1초마다 오래된 신호 정리 + 알림 갱신
        scope.launch {
            while (true) {
                PodRepository.prune(SystemClock.elapsedRealtime())
                updateNotification()
                delay(1_000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, buildNotification(currentText()),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
            )
        } catch (e: Exception) {
            // 권한이 없으면 포그라운드 서비스를 시작할 수 없다
            PodRepository.setScanning(false, "권한이 필요해요")
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun restartScan() {
        val ok = scanner.start(fast)
        PodRepository.setScanning(ok, if (ok) null else if (!scanner.bluetoothOn) "블루투스가 꺼져 있어요" else PodRepository.state.value.error)
    }

    override fun onDestroy() {
        scope.cancel()
        scanner.stop()
        try {
            unregisterReceiver(btReceiver)
        } catch (_: Exception) {
        }
        PodRepository.setScanning(false)
        super.onDestroy()
    }

    private fun currentText(): String {
        val s = PodRepository.state.value.status
            ?: return "에어팟 신호를 찾는 중… 케이스를 열어 보세요"
        val age = SystemClock.elapsedRealtime() - s.timestampMs
        if (age > 60_000) return "에어팟 신호가 없어요"
        fun fmt(v: Int?, charging: Boolean) = (v?.let { "$it%" } ?: "--") + if (charging) "⚡" else ""
        val case = s.case ?: PodRepository.state.value.lastCase
        return "왼쪽 ${fmt(s.left, s.leftCharging)} · 오른쪽 ${fmt(s.right, s.rightCharging)} · 케이스 ${fmt(case, s.caseCharging)}"
    }

    private fun updateNotification() {
        val text = currentText()
        if (text == lastText) return
        lastText = text
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, PodService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = PodRepository.state.value.status?.model ?: "AirPods"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pods)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, "끄기", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "에어팟 배터리", NotificationManager.IMPORTANCE_LOW).apply {
                description = "알림창에 에어팟 배터리를 표시합니다"
                setShowBadge(false)
            },
        )
    }
}
