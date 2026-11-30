package com.kim.podlink

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 휴대폰에 블루투스 오디오(에어팟)가 연결되어 있는지 확인한다.
 * 블루투스 연결 권한 없이 AudioManager 로 확인할 수 있다.
 */
class AudioConnection(context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val _device = MutableStateFlow<AudioDeviceInfo?>(null)
    val device: StateFlow<AudioDeviceInfo?> = _device

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }

    fun start() {
        audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        refresh()
    }

    fun stop() {
        audioManager.unregisterAudioDeviceCallback(callback)
    }

    private fun refresh() {
        val candidates = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        // 여러 개면 이름에 Pods 가 들어간 것을 우선
        _device.value = candidates.firstOrNull { it.productName?.contains("pods", ignoreCase = true) == true }
            ?: candidates.firstOrNull()
    }
}
