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
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import kotlinx.coroutines.flow.combine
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
        const val ACTION_PULL_NEAREST = "com.kim.podlink.PULL_NEAREST"
        private const val ALERT_CHANNEL_ID = "left_behind"
        private const val ALERT_ID = 2
        private const val SEEN_INTERVAL_MS = 3 * 60_000L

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
    private var lastSeenRecord = 0L
    private val connectedPods = HashSet<Int>()

    // 에어팟 연결/끊김 감지 → 위치 저장
    private val audioCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            val pods = addedDevices.filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && AudioConnection.isPodsName(it.productName) }
            if (pods.isEmpty()) return
            pods.forEach { connectedPods.add(it.id) }
            // 귀 감지로 줄여 둔 볼륨이 남아 있으면 되돌리기
            EarDetection.unmute(this@PodService)
            // 에어팟에 직접 접속해서 정확한 배터리 받기 (실험)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pods.first().address.takeIf { it.isNotBlank() }?.let {
                    AapClient.preferredAddress = it
                    PodSwitcher.markUsed(this@PodService, it)
                }
                AapClient.kick()
            }
            getSystemService(NotificationManager::class.java)?.cancel(ALERT_ID)
            recordSeen(force = true)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val gone = removedDevices.filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && connectedPods.remove(it.id) }
            if (gone.isEmpty()) return
            OneEarRouter.onDisconnected(this@PodService)
            EarDetection.fullReset(this@PodService)
            LocationStore.record(this@PodService, LocationStore.REASON_DISCONNECTED)
            if (getSharedPreferences("settings", MODE_PRIVATE).getBoolean("left_behind_alert", false)) {
                showLeftBehindAlert(gone.first().productName?.toString() ?: "AirPods")
            }
        }
    }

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
        LocationStore.init(this)
        // 앱이 갑자기 꺼졌다 켜졌으면 한쪽 귀 모드로 바꿔둔 소리 설정을 원래대로
        OneEarRouter.restore(this)
        EarDetection.unmute(this)
        AapClient.startAuto(this)
        getSystemService(AudioManager::class.java)?.let { am ->
            // 이미 연결된 기기는 "추가" 이벤트가 먼저 한 번 온다
            am.registerAudioDeviceCallback(audioCallback, Handler(Looper.getMainLooper()))
        }
        scanner = BleScanner(
            this,
            // 주변 신호는 배터리에는 쓰지 않고(다른 사람 에어팟일 수 있음) '가까이 찾기' 신호 세기에만 쓴다
            onStatus = { address, status ->
                PodRepository.onNear(status.rssi, status.timestampMs)
                // 위젯의 '가까운 에어팟 가져오기'가 어느 에어팟이 가까운지 고를 때 쓴다
                PodSwitcher.onAdvert(address, status.rssi, status.modelId, status.timestampMs)
            },
            onFailed = { msg -> PodRepository.setScanning(false, msg) },
        )
        ContextCompat.registerReceiver(
            this, btReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // 화면이 보일 때는 빠르게, 아니면 배터리 아끼게 스캔
        scope.launch {
            // 에어팟을 가져오는 중에도 빠르게 (가까운 에어팟을 고르려고)
            combine(PodRepository.uiVisible, PodSwitcher.busy) { visible, busy -> visible || busy != null }
                .distinctUntilChanged()
                .collect { f ->
                    // 앱 화면을 열면 직접 연결도 바로 다시 시도
                    if (f) AapClient.kick()
                    fast = f
                    restartScan()
                }
        }
        // 1초마다 오래된 신호 정리 + 알림 갱신
        scope.launch {
            while (true) {
                PodRepository.prune(SystemClock.elapsedRealtime())
                updateNotification()
                recordSeen(force = false)
                if (getSystemService(AudioManager::class.java)?.let { EarDetection.isPlaying(it) } == true) {
                    EarDetection.lastMusicActiveAt = SystemClock.elapsedRealtime()
                }
                updateWidget()
                delay(1_000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val base = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
            try {
                // 위치 타입까지 있어야 백그라운드에서도 위치를 저장할 수 있다
                val withLocation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) base or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
                ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(currentText()), withLocation)
            } catch (e: Exception) {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(currentText()), base)
            }
        } catch (e: Exception) {
            // 권한이 없으면 포그라운드 서비스를 시작할 수 없다
            PodRepository.setScanning(false, "권한이 필요해요")
            if (intent?.action == ACTION_PULL_NEAREST) PullWidgetUpdater.render(this, "앱을 열어 권한을 허용해 주세요", false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == OneEarRouter.ACTION_TEACH) {
            OneEarRouter.teach(this, intent.getBooleanExtra(OneEarRouter.EXTRA_LEFT, true))
        }
        if (intent?.action == ACTION_PULL_NEAREST) {
            PodSwitcher.pullNearest(this) {
                // '백그라운드 실행'을 꺼 두었으면 다 끝난 뒤 서비스도 끈다
                val keep = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("keep_running", true)
                if (!keep && !PodRepository.uiVisible.value) Handler(Looper.getMainLooper()).post { stopSelf() }
            }
        }
        return START_STICKY
    }

    // 안드로이드는 30초 안에 스캔을 5번 넘게 시작하면 몰래 결과를 안 준다 → 시작 횟수를 제한
    private val scanStarts = ArrayDeque<Long>()
    private val restartHandler = Handler(Looper.getMainLooper())
    private val delayedRestart = Runnable { restartScan() }

    private fun restartScan() {
        val now = SystemClock.elapsedRealtime()
        while (scanStarts.isNotEmpty() && now - scanStarts.first() > 30_000) scanStarts.removeFirst()
        if (scanStarts.size >= 4) {
            restartHandler.removeCallbacks(delayedRestart)
            restartHandler.postDelayed(delayedRestart, 30_000 - (now - scanStarts.first()) + 500)
            return
        }
        scanStarts.addLast(now)
        val ok = scanner.start(fast)
        PodRepository.setScanning(ok, if (ok) null else if (!scanner.bluetoothOn) "블루투스가 꺼져 있어요" else PodRepository.state.value.error)
    }

    private fun updateWidget() {
        val st = PodRepository.state.value
        val s = st.status ?: return
        if (SystemClock.elapsedRealtime() - s.timestampMs > 5_000) return
        WidgetUpdater.save(this, s, s.case ?: st.lastCase)
    }

    /** 에어팟이 곁에 있을 때(신호가 잡히거나 연결돼 있을 때) 몇 분마다 위치 저장 */
    private fun recordSeen(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastSeenRecord < SEEN_INTERVAL_MS) return
        val fresh = PodRepository.state.value.status?.let { now - it.timestampMs < 15_000 } == true
        if (!fresh && connectedPods.isEmpty()) return
        lastSeenRecord = now
        LocationStore.record(this, LocationStore.REASON_SEEN)
    }

    private fun showLeftBehindAlert(name: String) {
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pods)
            .setContentTitle("$name 연결이 끊겼어요")
            .setContentText("두고 오지 않았나요? 끊긴 위치를 저장해 뒀어요.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            getSystemService(NotificationManager::class.java)?.notify(ALERT_ID, n)
        } catch (_: SecurityException) {
        }
    }

    override fun onDestroy() {
        restartHandler.removeCallbacks(delayedRestart)
        AapClient.stop()
        OneEarRouter.restore(this)
        EarDetection.unmute(this)
        getSystemService(AudioManager::class.java)?.unregisterAudioDeviceCallback(audioCallback)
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
            ?: return "에어팟 연결을 기다리는 중… 귀에 끼면 연결돼요"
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
        nm.createNotificationChannel(
            NotificationChannel(OneEarRouter.ASK_CHANNEL, "귀 감지 왼쪽/오른쪽 확인", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "한쪽만 꼈을 때 어느 쪽인지 처음 한 번 물어봅니다"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(ALERT_CHANNEL_ID, "에어팟 두고 가기 알림", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "에어팟 연결이 끊기면 알려줍니다"
            },
        )
    }
}
