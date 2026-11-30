package com.kim.podlink

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 휴대폰에 블루투스 오디오(에어팟)가 연결되어 있는지 확인한다.
 * 연결돼 있으면 휴대폰이 에어팟에게서 받은 배터리 값(갤럭시 블루투스 설정에 뜨는 값)도 읽는다.
 */
class AudioConnection(private val context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    private val _device = MutableStateFlow<AudioDeviceInfo?>(null)
    /** 연결된 에어팟. 차·스피커 같은 다른 블루투스 기기는 여기에 넣지 않는다 */
    val device: StateFlow<AudioDeviceInfo?> = _device

    private val _otherName = MutableStateFlow<String?>(null)
    /** 에어팟이 아닌 블루투스 오디오 기기 이름 (예: 차) */
    val otherName: StateFlow<String?> = _otherName

    /** 휴대폰이 알고 있는 연결된 에어팟 배터리 (보통 두 유닛 중 낮은 값). 모르면 null */
    private val _systemBattery = MutableStateFlow<Int?>(null)
    val systemBattery: StateFlow<Int?> = _systemBattery

    /** 진단용: 시스템 배터리를 어떻게 읽었는지 */
    private val _batteryDiag = MutableStateFlow("아직 안 읽음")
    val batteryDiag: StateFlow<String> = _batteryDiag
    private var broadcastLevel: Int? = null

    // 휴대폰이 에어팟 배터리 값을 새로 받으면 이 방송이 온다 (숨은 API지만 수신은 가능)
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val level = intent.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1)
            if (level in 0..100) {
                broadcastLevel = level
                _systemBattery.value = level
                _batteryDiag.value = "방송으로 받음: $level%"
            }
        }
    }

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }

    private val poll = object : Runnable {
        override fun run() {
            readSystemBattery()
            handler.postDelayed(this, 5_000)
        }
    }

    fun start() {
        audioManager.registerAudioDeviceCallback(callback, handler)
        try {
            ContextCompat.registerReceiver(
                context, batteryReceiver,
                IntentFilter("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"),
                ContextCompat.RECEIVER_EXPORTED,
            )
        } catch (_: Exception) {
        }
        refresh()
        handler.post(poll)
    }

    fun stop() {
        audioManager.unregisterAudioDeviceCallback(callback)
        handler.removeCallbacks(poll)
        try {
            context.unregisterReceiver(batteryReceiver)
        } catch (_: Exception) {
        }
    }

    private fun refresh() {
        val candidates = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        _device.value = candidates.firstOrNull { isPodsName(it.productName) }
        _otherName.value = candidates.firstOrNull { !isPodsName(it.productName) }?.productName?.toString()
        readSystemBattery()
    }

    @SuppressLint("MissingPermission", "DiscouragedPrivateApi")
    private fun readSystemBattery() {
        val dev = _device.value
        if (dev == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            _systemBattery.value = null
            return
        }
        val level = try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            val bt: BluetoothDevice? = adapter?.getRemoteDevice(dev.address)
            val v = BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(bt) as? Int
            _batteryDiag.value = "getBatteryLevel = $v"
            v?.takeIf { it in 0..100 }
        } catch (t: Throwable) {
            val cause = (t.cause ?: t)
            _batteryDiag.value = "getBatteryLevel 실패: ${cause.javaClass.simpleName} ${cause.message ?: ""}".take(120)
            null
        }
        _systemBattery.value = level ?: broadcastLevel
    }

    companion object {
        /** 에어팟/비츠로 보이는 이름인지. 차(K5 등)나 스피커로 소리가 나가면 안 되므로 이름으로 구분 */
        fun isPodsName(name: CharSequence?): Boolean {
            val n = name?.toString() ?: return false
            return n.contains("pods", ignoreCase = true) || n.contains("beats", ignoreCase = true) || n.contains("에어팟")
        }
    }
}
