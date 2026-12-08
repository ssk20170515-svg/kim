package com.kim.podlink

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * "갤럭시로 가져오기" (실험):
 * 아이패드 등 다른 기기에 붙어 있거나 연결이 안 된 에어팟을 갤럭시 쪽으로 연결해 본다.
 * 안드로이드는 일반 앱이 블루투스 연결을 마음대로 못 하게 막아두어서, 여러 방법을 차례로 시도한다.
 *  1) 숨은 연결 함수 (A2DP / 통화 프로필의 connect)
 *  2) 숨은 BluetoothDevice.connect()
 *  3) 에어팟에 직접 접속(AAP)을 걸어 깨운 뒤, 에어팟이 스스로 소리 연결을 붙이길 기다리기
 */
object PodSwitcher {
    data class Pods(val name: String, val address: String, val connected: Boolean)

    /** 지금 가져오는 중인 에어팟 주소 (없으면 null) */
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy

    /** 마지막 시도 결과 문구 */
    private val _result = MutableStateFlow<String?>(null)
    val result: StateFlow<String?> = _result

    /** 갤럭시에 등록(페어링)된 에어팟 목록과 지금 소리 연결 여부 */
    @SuppressLint("MissingPermission")
    fun list(context: Context): List<Pods> = try {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) emptyList()
        else adapter.bondedDevices.orEmpty()
            .filter { AudioConnection.isPodsName(it.name) }
            .map { Pods(it.name ?: it.address, it.address, audioConnected(context, it)) }
            .sortedBy { it.name }
    } catch (_: SecurityException) {
        emptyList()
    }

    fun pull(context: Context, address: String) {
        if (_busy.value != null) return
        _busy.value = address
        _result.value = "가져오는 중… 케이스를 열고 휴대폰 가까이 두세요"
        val app = context.applicationContext
        Thread({
            _result.value = try {
                doPull(app, address)
            } catch (t: Throwable) {
                "실패했어요 (${t.javaClass.simpleName}). 블루투스 설정에서 에어팟을 눌러 주세요."
            } finally {
                _busy.value = null
            }
        }, "pod-switch").start()
    }

    @SuppressLint("MissingPermission")
    private fun doPull(context: Context, address: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                HiddenApiBypass.addHiddenApiExemptions("Landroid/bluetooth/")
            } catch (_: Throwable) {
            }
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: return "이 휴대폰은 블루투스를 쓸 수 없어요."
        if (!adapter.isEnabled) return "블루투스가 꺼져 있어요."
        val device = adapter.getRemoteDevice(address)
        val name = device.name ?: "에어팟"
        if (audioConnected(context, device)) return "'$name'은(는) 이미 갤럭시에 연결돼 있어요."

        val tried = mutableListOf<String>()
        fun done(how: String): String {
            AapClient.preferredAddress = address
            AapClient.kick()
            return "✅ '$name'을(를) 갤럭시로 가져왔어요 ($how)"
        }

        // 1) 숨은 연결 함수
        val proxies = proxies(context, adapter)
        try {
            for ((label, p) in proxies) tried += "$label:" + call(p, "connect", device)
            if (waitAudio(context, device, 5_000)) {
                // 다른 에어팟이 아직 붙어 있어도 이 에어팟으로 소리가 나오게
                proxies.firstOrNull { it.first == "A2DP" }?.let { call(it.second, "setActiveDevice", device) }
                return done("연결 함수")
            }

            // 2) BluetoothDevice.connect()
            tried += "dev:" + call(device, "connect", null)
            if (waitAudio(context, device, 5_000)) return done("기기 연결")

            // 3) 직접 접속으로 에어팟 깨우기
            tried += "aap:" + poke(context, device)
            if (audioConnected(context, device)) {
                proxies.firstOrNull { it.first == "A2DP" }?.let { call(it.second, "setActiveDevice", device) }
                return done("직접 접속")
            }
        } finally {
            for ((label, p) in proxies) {
                try {
                    adapter.closeProfileProxy(if (label == "A2DP") BluetoothProfile.A2DP else BluetoothProfile.HEADSET, p)
                } catch (_: Throwable) {
                }
            }
        }
        return "갤럭시가 앱의 연결을 막았어요. 아래 '블루투스 설정'에서 '$name'을(를) 눌러 주세요.\n(시도: ${tried.joinToString(" ")})"
    }

    /** A2DP·통화 프로필 연결 객체 가져오기 (최대 3초 기다림) */
    @SuppressLint("MissingPermission")
    private fun proxies(context: Context, adapter: BluetoothAdapter): List<Pair<String, BluetoothProfile>> {
        val out = mutableListOf<Pair<String, BluetoothProfile>>()
        val wanted = listOf("A2DP" to BluetoothProfile.A2DP, "통화" to BluetoothProfile.HEADSET)
        val latch = CountDownLatch(wanted.size)
        for ((label, profile) in wanted) {
            val ok = try {
                adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                        synchronized(out) { out += label to proxy }
                        latch.countDown()
                    }

                    override fun onServiceDisconnected(p: Int) {}
                }, profile)
            } catch (_: Throwable) {
                false
            }
            if (!ok) latch.countDown()
        }
        latch.await(3, TimeUnit.SECONDS)
        return synchronized(out) { out.toList() }
    }

    /** 숨은 함수 호출. 결과를 짧은 글자로 돌려준다 (진단용) */
    private fun call(target: Any, method: String, device: BluetoothDevice?): String = try {
        val m = if (device != null) target.javaClass.getMethod(method, BluetoothDevice::class.java)
        else target.javaClass.getMethod(method)
        val r = if (device != null) m.invoke(target, device) else m.invoke(target)
        when (r) {
            true, 0 -> "ok"
            false -> "거부"
            else -> r?.toString() ?: "ok"
        }
    } catch (t: Throwable) {
        when (t.cause ?: t) {
            is SecurityException -> "막힘"
            is NoSuchMethodException -> "없음"
            else -> (t.cause ?: t).javaClass.simpleName.take(12)
        }
    }

    /** 에어팟에 직접 접속해서 깨운 뒤, 소리 연결이 붙을 때까지 최대 10초 기다린다 */
    private fun poke(context: Context, device: BluetoothDevice): String {
        val s = try {
            AapClient.createSocket(device)
        } catch (_: Throwable) {
            return "소켓X"
        }
        return try {
            s.connect()
            try {
                s.outputStream.write(AapClient.HANDSHAKE)
                s.outputStream.flush()
            } catch (_: Exception) {
            }
            if (waitAudio(context, device, 10_000)) "ok" else "접속O·소리X"
        } catch (t: Throwable) {
            (t.cause ?: t).javaClass.simpleName.take(12)
        } finally {
            try {
                s.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun waitAudio(context: Context, device: BluetoothDevice, ms: Long): Boolean {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            if (audioConnected(context, device)) return true
            SystemClock.sleep(300)
        }
        return false
    }

    /** 이 에어팟이 갤럭시에 소리(A2DP)로 연결돼 있는지 */
    private fun audioConnected(context: Context, device: BluetoothDevice): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val am = context.getSystemService(AudioManager::class.java) ?: return false
            return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && it.address.equals(device.address, ignoreCase = true)
            }
        }
        return try {
            BluetoothDevice::class.java.getMethod("isConnected").invoke(device) as? Boolean == true
        } catch (_: Throwable) {
            false
        }
    }
}
