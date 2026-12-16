package com.kim.podlink

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * 연결된 에어팟에 직접 접속해서(애플 AAP 프로토콜, L2CAP PSM 0x1001) 정확한 배터리를 받는다.
 * 아이폰이 쓰는 방식이라 왼쪽/오른쪽/케이스 배터리가 1% 단위로 온다.
 * 안드로이드는 이 채널을 공식적으로 열어주지 않아 숨은 API를 쓰며, 기종에 따라 막혀 있을 수 있다(실험 기능).
 */
object AapClient {
    private const val PSM = 0x1001
    private const val TYPE_L2CAP = 3

    internal val HANDSHAKE = hex("00 00 04 00 01 00 02 00 00 00 00 00 00 00 00 00")
    private val SET_FEATURES = hex("04 00 04 00 4d 00 ff 00 00 00 00 00 00 00")
    private val REQUEST_NOTIFICATIONS = hex("04 00 04 00 0f 00 ff ff ff ff")
    /** 에어팟의 주소 확인용 키(IRK) 요청 → 나중에 두 에어팟 중 어느 것이 가까운지 구분할 때 쓴다 */
    private val REQUEST_KEYS = hex("04 00 04 00 30 00 05 00")

    @Volatile private var currentAddress: String? = null

    /** 직접 연결이 살아 있는지 (배터리를 아직 못 받았어도) */
    private val _linked = MutableStateFlow(false)
    val linked: StateFlow<Boolean> = _linked

    /** 귀 착용 상태 (주 유닛, 보조 유닛): 0 귀에 있음, 1 귀 밖, 2 케이스 안. 모르면 null */
    private val _ear = MutableStateFlow<Pair<Int, Int>?>(null)
    val ear: StateFlow<Pair<Int, Int>?> = _ear

    /** 소음 제어 모드: 1 끔, 2 노이즈 캔슬링, 3 주변음 허용, 4 적응형. 모르면 null */
    private val _noiseMode = MutableStateFlow<Int?>(null)
    val noiseMode: StateFlow<Int?> = _noiseMode

    /** 소음 제어 모드 바꾸기 */
    /** 사용자가 화면에서 고른 소음 제어 모드: 기억해 두고, 귀에 다시 끼면 그 모드로 되돌린다 */
    fun chooseNoiseMode(context: Context, mode: Int) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt(KEY_NOISE_MODE, mode).apply()
        setNoiseMode(mode)
    }

    private const val KEY_NOISE_MODE = "noise_mode"
    private var earCount = -1

    /** 귀에 낀 개수가 늘면(새로 끼면) 기억해 둔 모드로 맞춘다. 에어팟이 '끔'으로 돌아가 버리는 문제 대응 */
    private fun restoreNoiseModeOnInsert(context: Context, primary: Int, secondary: Int) {
        val count = (if (primary == 0) 1 else 0) + (if (secondary == 0) 1 else 0)
        val before = earCount
        earCount = count
        if (before < 0 || count <= before) return
        val want = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt(KEY_NOISE_MODE, -1)
        if (want < 1) return
        Thread {
            // 에어팟이 끼자마자 스스로 모드를 바꾸므로 조금 기다렸다가, 한 번 더 확인
            for (delay in listOf(1_200L, 2_500L)) {
                SystemClock.sleep(delay)
                if (_noiseMode.value != want) setNoiseMode(want)
            }
        }.start()
    }

    fun setNoiseMode(mode: Int) {
        val s = socket ?: return
        Thread {
            try {
                s.outputStream.write(byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x09, 0x00, 0x0D, mode.toByte(), 0x00, 0x00, 0x00))
                s.outputStream.flush()
                _noiseMode.value = mode
            } catch (_: Exception) {
            }
        }.start()
    }

    /**
     * 에어팟 자체의 '자동 귀 감지' 켜기/끄기 (실험).
     * 켜면 귀에 낀 쪽으로만 소리가 나오고, 뺀 쪽은 소리가 멈춘다. 아이폰이 연결될 때 보내는 설정과 같은 명령.
     */
    fun setEarDetection(enabled: Boolean) {
        val s = socket ?: return
        Thread {
            try {
                s.outputStream.write(byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x09, 0x00, 0x0A, if (enabled) 0x01 else 0x02, 0x00, 0x00, 0x00))
                s.outputStream.flush()
            } catch (_: Exception) {
            }
        }.start()
    }

    /** 진단용: 이번 연결에서 받은 신호 개수, 마지막으로 받은 시각, 접속 횟수 */
    private val _packets = MutableStateFlow(0)
    val packets: StateFlow<Int> = _packets
    @Volatile var lastPacketAt = 0L
    private val _connects = MutableStateFlow(0)
    val connects: StateFlow<Int> = _connects

    private val _status = MutableStateFlow("아직 시도 안 함")
    /** 진단용 상태 문구 */
    val status: StateFlow<String> = _status

    @Volatile private var running = false
    @Volatile private var appContext: Context? = null
    private var failStreak = 0
    @Volatile private var linkedThisRound = false
    @Volatile private var socket: BluetoothSocket? = null
    private var thread: Thread? = null
    private val wake = Object()

    /** 서비스가 켜져 있는 동안 계속: 페어링된 에어팟에 접속을 시도하고, 끊기면 다시 붙는다 */
    @Synchronized
    fun startAuto(context: Context) {
        if (running) return
        running = true
        val app = context.applicationContext
        appContext = app
        thread = Thread({ autoLoop(app) }, "aap").also { it.start() }
    }

    /** 지금 오디오로 연결된 에어팟 주소. 페어링 목록에 에어팟이 여러 개 있어도 이걸 먼저 쓴다 */
    @Volatile var preferredAddress: String? = null

    /** 에어팟이 다시 연결됐을 때 기다리지 말고 바로 시도 */
    fun kick() {
        synchronized(wake) { wake.notifyAll() }
    }

    @Synchronized
    fun stop() {
        running = false
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
        thread = null
        kick()
        PodRepository.onAapDisconnected()
    }

    private fun autoLoop(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                HiddenApiBypass.addHiddenApiExemptions("Landroid/bluetooth/")
            } catch (_: Throwable) {
            }
        }
        while (running) {
            val device = findPods(context)
            if (device == null) {
                _status.value = "블루투스에 연결된 에어팟 없음"
            } else {
                try {
                    _status.value = "접속 시도: ${device.address.takeLast(5)}"
                    runOnce(context, device.address)
                } catch (t: Throwable) {
                    val c = t.cause ?: t
                    _status.value = "대기 중 (마지막 오류: ${c.javaClass.simpleName} ${c.message ?: ""})".take(140)
                }
                try {
                    socket?.close()
                } catch (_: Exception) {
                }
                socket = null
                _linked.value = false
                _ear.value = null
                PodRepository.onAapDisconnected()
                // 잠깐 끊긴 것일 수 있으니 착용 상태·왼쪽/오른쪽은 기억해 둔다 (블루투스 자체가 끊기면 서비스가 초기화)
                EarDetection.reset()
            }
            if (!running) break
            // 화면을 보고 있으면 자주, 아니면 가끔 다시 시도 (에어팟이 다시 연결되면 kick()으로 바로 깨어남)
            // 실패가 이어지면 점점 덜 자주 시도 (자꾸 접속을 시도하면 이어폰 소리가 끊길 수 있음)
            failStreak = if (linkedThisRound) 0 else failStreak + 1
            linkedThisRound = false
            val wait = when {
                // 에어팟이 연결돼 있으면 빨리 다시 붙는다: 2, 4, 8, 15초 … (6번 넘게 실패하면 1분 간격)
                device != null && failStreak <= 6 -> minOf(5_000L shl (failStreak - 1).coerceIn(0, 3), 30_000L)
                device != null -> 60_000L
                // 연결된 에어팟이 없으면 기다림 (에어팟이 연결되면 kick()으로 바로 깨어남)
                else -> 30_000L
            }
            synchronized(wake) { wake.wait(wait) }
        }
    }

    @SuppressLint("MissingPermission")
    /** 블루투스에 '지금 연결된' 에어팟만. 연결된 게 없으면 null (등록만 된 다른 에어팟은 건드리지 않음) */
    private fun findPods(context: Context): BluetoothDevice? = try {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        val connected = adapter?.bondedDevices.orEmpty()
            .filter { AudioConnection.isPodsName(it.name) && isConnected(it) != false }
        val preferred = preferredAddress
        connected.firstOrNull { it.address.equals(preferred, ignoreCase = true) }
            ?: connected.firstOrNull { isConnected(it) == true }
    } catch (_: SecurityException) {
        null
    }

    /** 숨은 API BluetoothDevice.isConnected(). 못 읽으면 null */
    private fun isConnected(d: BluetoothDevice): Boolean? = try {
        BluetoothDevice::class.java.getMethod("isConnected").invoke(d) as? Boolean
    } catch (_: Throwable) {
        null
    }

    @SuppressLint("MissingPermission")
    private fun runOnce(context: Context, address: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                HiddenApiBypass.addHiddenApiExemptions("Landroid/bluetooth/")
            } catch (_: Throwable) {
            }
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw IllegalStateException("블루투스 없음")
        val device = adapter.getRemoteDevice(address)
        currentAddress = address
        _status.value = "접속 중…"
        val s = connectSocket(device)
        _status.value = "접속됨 · 배터리 기다리는 중"
        _packets.value = 0
        _connects.value = _connects.value + 1
        _linked.value = true
        linkedThisRound = true
        val out = s.outputStream
        out.write(HANDSHAKE)
        SystemClock.sleep(150)
        out.write(SET_FEATURES)
        SystemClock.sleep(150)
        out.write(REQUEST_NOTIFICATIONS)
        out.flush()
        // 연결될 때마다 설정해 둔 귀 감지 상태를 에어팟에 알려준다
        if (EarDetection.enabled(context)) {
            SystemClock.sleep(150)
            out.write(byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x09, 0x00, 0x0A, 0x01, 0x00, 0x00, 0x00))
            out.flush()
        }
        if (!PodSwitcher.hasKeys(context, address)) {
            SystemClock.sleep(150)
            out.write(REQUEST_KEYS)
            out.flush()
        }

        val input = s.inputStream
        val buf = ByteArray(2048)
        while (running) {
            val n = input.read(buf)
            if (n > 0) {
                _packets.value = _packets.value + 1
                lastPacketAt = SystemClock.elapsedRealtime()
            }
            if (n < 0) break
            handle(buf.copyOf(n))
        }
        _status.value = "연결 끊김"
        _linked.value = false
    }

    private fun handle(p: ByteArray) {
        // 착용 상태: 04 00 04 00 06 00 [주 유닛] [보조 유닛]  (0 귀에 있음, 1 귀 밖, 2 케이스 안)
        if (p.size >= 8 && p.u(0) == 0x04 && p.u(1) == 0x00 && p.u(2) == 0x04 && p.u(3) == 0x00 && p.u(4) == 0x06 && p.u(5) == 0x00) {
            _ear.value = p.u(6) to p.u(7)
            appContext?.let {
                // 한쪽 기능에서 문제가 생겨도 멈춤/재생과 직접 연결은 계속 되게
                try {
                    OneEarRouter.onEar(it, p.u(6), p.u(7))
                } catch (_: Throwable) {
                }
                try {
                    EarDetection.onEarState(it, p.u(6), p.u(7))
                    restoreNoiseModeOnInsert(it, p.u(6), p.u(7))
                } catch (_: Throwable) {
                }
            }
            return
        }
        // 주소 확인용 키: 04 00 04 00 31 00 [개수] ([종류] 00 [길이] 00 [키...])...
        if (p.size >= 7 && p.u(0) == 0x04 && p.u(2) == 0x04 && p.u(4) == 0x31 && p.u(5) == 0x00) {
            val keys = mutableListOf<ByteArray>()
            var i = 7
            repeat(p.u(6)) {
                if (i + 4 > p.size) return@repeat
                val len = p.u(i + 2)
                if (i + 4 + len > p.size) return@repeat
                if (len == 16) keys += p.copyOfRange(i + 4, i + 4 + len)
                i += 4 + len
            }
            val addr = currentAddress
            val ctx = appContext
            if (keys.isNotEmpty() && addr != null && ctx != null) PodSwitcher.saveKeys(ctx, addr, keys)
            return
        }
        // 소음 제어 모드 알림: 04 00 04 00 09 00 0D [모드] ...
        if (p.size >= 8 && p.u(0) == 0x04 && p.u(2) == 0x04 && p.u(4) == 0x09 && p.u(5) == 0x00 && p.u(6) == 0x0D) {
            _noiseMode.value = p.u(7)
            return
        }
        // 배터리: 04 00 04 00 04 00 [개수] ([종류] 01 [잔량] [상태] 01)...
        if (p.size >= 7 && p.u(0) == 0x04 && p.u(1) == 0x00 && p.u(2) == 0x04 && p.u(3) == 0x00 && p.u(4) == 0x04 && p.u(5) == 0x00) {
            val count = p.u(6)
            var left: Int? = null
            var right: Int? = null
            var case: Int? = null
            var lc = false
            var rc = false
            var cc = false
            for (k in 0 until count) {
                val i = 7 + k * 5
                if (i + 3 >= p.size) break
                val type = p.u(i)
                val level = p.u(i + 2)
                val st = p.u(i + 3)
                val value = if (st == 0x04 || level > 100) null else level
                val charging = st == 0x01
                when (type) {
                    0x04 -> { left = value; lc = charging }
                    0x02 -> { right = value; rc = charging }
                    0x08 -> { case = value; cc = charging }
                }
            }
            _status.value = "접속됨 · 배터리 받음 (L=$left R=$right C=$case)"
            PodRepository.onAapBattery(left, right, case, lc, rc, cc)
            try {
                appContext?.let { OneEarRouter.onBattery(it, lc, rc) }
            } catch (_: Throwable) {
            }
        }
    }

    /** 숨은 API로 BR/EDR L2CAP 소켓을 만드는 방법들. 안드로이드 버전·기종마다 되는 게 달라 여러 개를 준비 */
    private fun socketMakers(device: BluetoothDevice): List<Pair<String, () -> BluetoothSocket>> {
        val list = mutableListOf<Pair<String, () -> BluetoothSocket>>()
        for (name in listOf("createInsecureL2capSocket", "createL2capSocket")) {
            list += name to {
                val m = BluetoothDevice::class.java.getDeclaredMethod(name, Int::class.javaPrimitiveType)
                m.isAccessible = true
                m.invoke(device, PSM) as BluetoothSocket
            }
        }
        for (c in BluetoothSocket::class.java.declaredConstructors) {
            val types = c.parameterTypes
            if (BluetoothDevice::class.java !in types) continue
            list += "ctor${types.size}" to {
                val intCount = types.count { it == Int::class.javaPrimitiveType }
                var intIndex = 0
                val args = types.map { t ->
                    when (t) {
                        Int::class.javaPrimitiveType -> {
                            intIndex++
                            when {
                                intIndex == 1 -> TYPE_L2CAP           // type
                                intIndex == intCount -> PSM           // port 는 마지막 int
                                else -> -1                             // fd
                            }
                        }
                        Boolean::class.javaPrimitiveType -> false
                        BluetoothDevice::class.java -> device
                        ParcelUuid::class.java -> null
                        else -> null
                    }
                }.toTypedArray()
                c.isAccessible = true
                c.newInstance(*args) as BluetoothSocket
            }
        }
        // 지난번에 접속까지 성공한 방법을 맨 앞으로
        val good = goodMaker
        return list.sortedBy { if (it.first == good) 0 else 1 }
    }

    /** 접속까지 성공했던 소켓 만드는 방법 이름 */
    @Volatile private var goodMaker: String? = null

    /** 소켓만 만들기 (연결은 안 함) */
    internal fun createSocket(device: BluetoothDevice): BluetoothSocket {
        val errors = mutableListOf<String>()
        for ((name, make) in socketMakers(device)) {
            try {
                return make()
            } catch (t: Throwable) {
                errors += "$name:${(t.cause ?: t).javaClass.simpleName}"
            }
        }
        throw IllegalStateException("소켓 생성 실패 ${errors.joinToString(",")}")
    }

    /** 소켓을 만들어 접속까지. 한 방법이 실패하면 다음 방법으로 (한 번에 최대 2번 접속 시도) */
    private fun connectSocket(device: BluetoothDevice): BluetoothSocket {
        val errors = mutableListOf<String>()
        var connectTries = 0
        for ((name, make) in socketMakers(device)) {
            if (connectTries >= 1) break  // v4.1의 두 번째 방법 시도는 되돌림 (v4.0과 같게)
            val s = try {
                make()
            } catch (t: Throwable) {
                errors += "$name:${(t.cause ?: t).javaClass.simpleName}"
                continue
            }
            socket = s
            connectTries++
            try {
                s.connect()
                goodMaker = name
                return s
            } catch (t: Throwable) {
                errors += "$name:${(t.cause ?: t).javaClass.simpleName}"
                try {
                    s.close()
                } catch (_: Exception) {
                }
                socket = null
            }
        }
        throw IllegalStateException("접속 실패 ${errors.joinToString(",")}")
    }

    private fun ByteArray.u(i: Int) = this[i].toInt() and 0xFF

    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()
}
