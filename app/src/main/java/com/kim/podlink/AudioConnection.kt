package com.kim.podlink

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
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
    val device: StateFlow<AudioDeviceInfo?> = _device

    /** 휴대폰이 알고 있는 연결된 에어팟 배터리 (보통 두 유닛 중 낮은 값). 모르면 null */
    private val _systemBattery = MutableStateFlow<Int?>(null)
    val systemBattery: StateFlow<Int?> = _systemBattery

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
        refresh()
        handler.post(poll)
    }

    fun stop() {
        audioManager.unregisterAudioDeviceCallback(callback)
        handler.removeCallbacks(poll)
    }

    private fun refresh() {
        val candidates = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        // 여러 개면 이름에 Pods 가 들어간 것을 우선
        _device.value = candidates.firstOrNull { it.productName?.contains("pods", ignoreCase = true) == true }
            ?: candidates.firstOrNull()
        readSystemBattery()
    }

    @SuppressLint("MissingPermission", "DiscouragedPrivateApi")
    private fun readSystemBattery() {
        val dev = _device.value
        if (dev == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            _systemBattery.value = null
            return
        }
        _systemBattery.value = try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            val bt = adapter?.getRemoteDevice(dev.address)
            val level = bt?.javaClass?.getMethod("getBatteryLevel")?.invoke(bt) as? Int
            level?.takeIf { it in 0..100 }
        } catch (_: Throwable) {
            null
        }
    }
}
