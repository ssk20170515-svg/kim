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

    /** 특정 에어팟 가져오기 (앱 화면의 버튼) */
    fun pull(context: Context, address: String, onDone: (() -> Unit)? = null) =
        startWork(context, address, onDone) { app, adapter -> pullOne(app, adapter, address) }

    /** 위젯: 등록된 에어팟 중 가까운 것을 골라 가져오기 */
    fun pullNearest(context: Context, onDone: (() -> Unit)? = null) =
        startWork(context, "nearest", onDone) { app, adapter -> doPullNearest(app, adapter) }

    private fun startWork(context: Context, tag: String, onDone: (() -> Unit)?, work: (Context, BluetoothAdapter) -> String) {
        if (_busy.value != null) return
        val app = context.applicationContext
        _busy.value = tag
        setResult(app, "찾는 중… 케이스를 열고 휴대폰 가까이 두세요")
        Thread({
            val msg = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    try {
                        HiddenApiBypass.addHiddenApiExemptions("Landroid/bluetooth/")
                    } catch (_: Throwable) {
                    }
                }
                val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
                when {
                    adapter == null -> "이 휴대폰은 블루투스를 쓸 수 없어요."
                    !adapter.isEnabled -> "블루투스가 꺼져 있어요."
                    else -> work(app, adapter)
                }
            } catch (t: Throwable) {
                "실패했어요 (${t.javaClass.simpleName}). 블루투스 설정에서 에어팟을 눌러 주세요."
            }
            _busy.value = null
            setResult(app, msg)
            onDone?.invoke()
        }, "pod-switch").start()
    }

    private fun setResult(context: Context, msg: String) {
        _result.value = msg
        PullWidgetUpdater.render(context, msg, _busy.value != null)
    }

    @SuppressLint("MissingPermission")
    private fun pullOne(context: Context, adapter: BluetoothAdapter, address: String): String {
        val device = adapter.getRemoteDevice(address)
        val name = device.name ?: "에어팟"
        if (audioConnected(context, device)) return "'$name'은(는) 이미 갤럭시에 연결돼 있어요."
        val proxies = proxies(context, adapter)
        try {
            val (how, tried) = tryPull(context, proxies, device)
            if (how != null) return done(context, device, how)
            return "갤럭시가 앱의 연결을 막았어요. 아래 '블루투스 설정'에서 '$name'을(를) 눌러 주세요.\n(시도: ${tried.joinToString(" ")})"
        } finally {
            closeProxies(adapter, proxies)
        }
    }

    @SuppressLint("MissingPermission")
    private fun doPullNearest(context: Context, adapter: BluetoothAdapter): String {
        val all = list(context)
        if (all.isEmpty()) return "갤럭시에 등록된 에어팟이 없어요."
        val candidates = all.filter { !it.connected }
        if (candidates.isEmpty()) return "'${all.first().name}'이(가) 이미 연결돼 있어요."

        // 주변 에어팟 신호를 잠깐 모은다 (이 동안은 빠른 스캔)
        val start = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - start < 3_000 && recentAdverts().isEmpty()) SystemClock.sleep(200)
        if (recentAdverts().isNotEmpty()) SystemClock.sleep(1_000)

        val ordered = rank(context, candidates)
        val proxies = proxies(context, adapter)
        val tried = mutableListOf<String>()
        try {
            for (p in ordered) {
                setResult(context, "'${p.name}' 연결 시도 중…")
                val device = adapter.getRemoteDevice(p.address)
                val (how, t) = tryPull(context, proxies, device)
                if (how != null) return done(context, device, how)
                tried += "${p.name.takeLast(10)}[${t.joinToString(" ")}]"
            }
        } finally {
            closeProxies(adapter, proxies)
        }
        return "가까운 에어팟을 못 가져왔어요. 케이스를 열고 다시 눌러 보거나 블루투스 설정에서 눌러 주세요.\n(시도: ${tried.joinToString(" ")})"
    }

    @SuppressLint("MissingPermission")
    private fun done(context: Context, device: BluetoothDevice, how: String): String {
        AapClient.preferredAddress = device.address
        AapClient.kick()
        markUsed(context, device.address)
        return "✅ '${device.name ?: "에어팟"}'을(를) 갤럭시로 가져왔어요 ($how)"
    }

    /**
     * 한 에어팟을 여러 방법으로 연결 시도. 성공하면 (방법, 기록), 실패하면 (null, 기록).
     * 막힌 방법은 기다리지 않고 바로 다음으로 넘어간다.
     */
    private fun tryPull(context: Context, proxies: List<Pair<String, BluetoothProfile>>, device: BluetoothDevice): Pair<String?, List<String>> {
        val tried = mutableListOf<String>()
        val a2dp = proxies.firstOrNull { it.first == "A2DP" }?.second
        // 1) 숨은 연결 함수
        var anyOk = false
        for ((label, p) in proxies) {
            val r = call(p, "connect", device)
            tried += "$label:$r"
            if (r == "ok") anyOk = true
        }
        if (anyOk && waitAudio(context, device, 6_000)) {
            // 다른 에어팟이 아직 붙어 있어도 이 에어팟으로 소리가 나오게
            a2dp?.let { call(it, "setActiveDevice", device) }
            return "연결 함수" to tried
        }
        // 2) BluetoothDevice.connect()
        val r = call(device, "connect", null)
        tried += "dev:$r"
        if (r == "ok" && waitAudio(context, device, 6_000)) return "기기 연결" to tried
        // 3) 직접 접속으로 에어팟 깨우기 (멀리 있거나 케이스가 닫혀 있으면 몇 초 안에 실패)
        tried += "aap:" + poke(context, device)
        if (audioConnected(context, device)) {
            a2dp?.let { call(it, "setActiveDevice", device) }
            return "직접 접속" to tried
        }
        return null to tried
    }

    private fun closeProxies(adapter: BluetoothAdapter, proxies: List<Pair<String, BluetoothProfile>>) {
        for ((label, p) in proxies) {
            try {
                adapter.closeProfileProxy(if (label == "A2DP") BluetoothProfile.A2DP else BluetoothProfile.HEADSET, p)
            } catch (_: Throwable) {
            }
        }
    }

    // ---- 가까운 에어팟 고르기 ----

    private data class Advert(val address: String, val rssi: Int, val model: Int, val at: Long)
    private val adverts = HashMap<String, Advert>()

    /** 서비스가 받은 주변 에어팟 신호 (주소는 계속 바뀌는 임시 주소) */
    fun onAdvert(address: String, rssi: Int, model: Int, now: Long) {
        synchronized(adverts) {
            val prev = adverts[address]
            if (prev == null || now - prev.at > 2_000 || rssi > prev.rssi) adverts[address] = Advert(address, rssi, model, now)
            adverts.values.removeAll { now - it.at > 30_000 }
        }
    }

    private fun recentAdverts(): List<Advert> {
        val now = SystemClock.elapsedRealtime()
        return synchronized(adverts) { adverts.values.filter { now - it.at < 20_000 } }
    }

    private fun category(name: String): String {
        val n = name.lowercase()
        return when {
            "max" in n -> "max"
            "pro" in n -> "pro"
            "beats" in n -> "beats"
            else -> "basic"
        }
    }

    /**
     * 가까운 순서로 정렬.
     *  1) 에어팟에게 받아둔 키로 신호 주인을 확실히 알면 → 그 신호 세기
     *  2) 두 에어팟 종류가 다르면(예: 에어팟 4 / 에어팟 프로) → 종류가 같은 신호의 세기
     *  3) 그래도 모르면 → 최근에 쓴 순서
     */
    private fun rank(context: Context, candidates: List<Pods>): List<Pods> {
        val ads = recentAdverts()
        val distinctCategories = candidates.map { category(it.name) }.toSet().size == candidates.size
        fun score(p: Pods): Int? {
            val keys = keys(context, p.address)
            if (keys.isNotEmpty()) {
                ads.filter { a -> keys.any { Rpa.matches(a.address, it) } }.maxOfOrNull { it.rssi }?.let { return it + 1000 }
            }
            if (distinctCategories) {
                val cat = category(p.name)
                return ads.filter { category(ProximityParser.modelName(it.model)) == cat }.maxOfOrNull { it.rssi }
            }
            return null
        }
        val used = context.getSharedPreferences(PREFS_USED, Context.MODE_PRIVATE)
        return candidates.sortedWith(
            compareByDescending<Pods> { score(it) ?: Int.MIN_VALUE }
                .thenByDescending { used.getLong(it.address, 0) },
        )
    }

    private const val PREFS_KEYS = "pod_keys"
    private const val PREFS_USED = "pods_used"

    fun hasKeys(context: Context, address: String) = keys(context, address).isNotEmpty()

    fun saveKeys(context: Context, address: String, keys: List<ByteArray>) {
        val text = keys.joinToString(",") { k -> k.joinToString("") { "%02X".format(it) } }
        context.getSharedPreferences(PREFS_KEYS, Context.MODE_PRIVATE).edit().putString(address.uppercase(), text).apply()
    }

    private fun keys(context: Context, address: String): List<ByteArray> =
        context.getSharedPreferences(PREFS_KEYS, Context.MODE_PRIVATE).getString(address.uppercase(), null)
            ?.split(",")?.filter { it.length == 32 }
            ?.map { h -> h.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }
            .orEmpty()

    /** 갤럭시에 연결된 시각 기록 (둘 다 가까울 때 최근에 쓴 것을 먼저) */
    fun markUsed(context: Context, address: String) {
        context.getSharedPreferences(PREFS_USED, Context.MODE_PRIVATE).edit().putLong(address, System.currentTimeMillis()).apply()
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
