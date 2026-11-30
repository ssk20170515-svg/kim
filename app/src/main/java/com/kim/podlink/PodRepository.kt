package com.kim.podlink

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PodsState(
    /** 지금 가장 가까운(신호가 센) 에어팟 */
    val status: PodStatus? = null,
    /** 케이스 값이 잠깐 안 들어올 때(유닛을 둘 다 뺐을 때) 보여줄 마지막 케이스 배터리 */
    val lastCase: Int? = null,
    val scanning: Boolean = false,
    val error: String? = null,
    /** 에어팟에 직접 접속(AAP)해서 받은 정확한 배터리를 쓰는 중 */
    val aapActive: Boolean = false,
    /** 배터리 숫자 없는 신호(케이스 닫힘/충전 중)를 마지막으로 받은 시각 */
    val noBatterySignalAt: Long = 0,
)

/**
 * 스캔 결과를 모아 "내 에어팟" 하나를 고른다.
 * 에어팟은 MAC 주소를 주기적으로 바꾸므로 주소로 구분할 수 없다 → 최근 몇 초 안의 신호 중 가장 센 것을 쓴다.
 */
data class Diag(
    val appleCount: Int = 0,
    val podCount: Int = 0,
    val lastAppleHex: String? = null,
    val lastPodHex: String? = null,
    val lastPodRssi: Int? = null,
    val lastAppleAt: Long = 0,
    val lastPodAt: Long = 0,
    /** 애플 신호 종류별 개수와 가장 센 신호 세기. 키 예: "12", "07/19" */
    val types: Map<String, Pair<Int, Int>> = emptyMap(),
    /** 가장 가까운 '나의 찾기'(0x12) 신호 세기와 시각 — 케이스가 닫혀 있어도 에어팟이 보내는 신호 */
    val findMyRssi: Int? = null,
    val findMyAt: Long = 0,
) {
    /** 화면 표시용: "12×40(-45) 10×6(-80)" */
    fun typesText(): String = types.entries
        .sortedByDescending { it.value.first }
        .take(5)
        .joinToString(" ") { (k, v) -> "$k×${v.first}(${v.second})" }
}

object PodRepository {
    private val _diag = MutableStateFlow(Diag())
    val diag: StateFlow<Diag> = _diag.asStateFlow()

    @Synchronized
    fun onDiag(all: ByteArray, pod: ByteArray?, rssi: Int, now: Long) {
        // 애플 신호 안의 [타입, 길이] 덩어리 종류 세기
        val types = _diag.value.types.toMutableMap()
        var i = 0
        while (i + 1 < all.size) {
            val type = all[i].toInt() and 0xFF
            val len = all[i + 1].toInt() and 0xFF
            val key = if (type == 0x07) "07/%02X".format(len) else "%02X".format(type)
            val (cnt, best) = types[key] ?: (0 to -127)
            // 127 은 '세기 모름' 값이라 제외
            types[key] = (cnt + 1) to (if (rssi in -126..20) maxOf(best, rssi) else best)
            i += 2 + len
        }
        var d0 = _diag.value.copy(types = types)
        if (all.isNotEmpty() && (all[0].toInt() and 0xFF) == 0x12 && rssi in -126..20) {
            // 2초 안에서는 가장 센 값을 유지 (주변 다른 사람 신호에 덜 흔들리게)
            if (now - d0.findMyAt > 2_000 || rssi >= (d0.findMyRssi ?: -127)) d0 = d0.copy(findMyRssi = rssi, findMyAt = now)
        }
        _diag.value = d0
        run {
            val hex = "${all.hex()}  ($rssi)"
            // 같은 내용이 연달아 오면 한 번만 기록
            // 같은 내용이 이미 있으면 기록하지 않음 (애플 신호 전부, 최대 40개)
            if (log.none { it.second.substringBefore("  (") == all.hex() }) {
                log.addLast(now to hex)
                while (log.size > 40) log.removeFirst()
            }
        }
        val d = _diag.value
        _diag.value = if (pod != null) d.copy(
            appleCount = d.appleCount + 1, podCount = d.podCount + 1,
            lastAppleHex = all.hex(), lastPodHex = pod.hex(), lastPodRssi = rssi,
            lastAppleAt = now, lastPodAt = now,
        ) else d.copy(appleCount = d.appleCount + 1, lastAppleHex = all.hex(), lastAppleAt = now)
    }

    private val log = ArrayDeque<Pair<Long, String>>()

    /** 진단용: 최근 받은 에어팟 신호 원본 (복사해서 보내기용) */
    @Synchronized
    fun rawLog(now: Long): String = log.joinToString("\n") { (t, hex) -> "-${(now - t) / 1000}s  $hex" }

    private fun ByteArray.hex() = joinToString(" ") { "%02X".format(it) }

    /** 이보다 약한 신호는 무시. 귀에 끼고 폰이 주머니에 있으면 -80 ~ -88 정도라 너무 높게 잡으면 안 된다 */
    const val MIN_RSSI = -92
    private const val STALE_MS = 8_000L

    private val recent = HashMap<String, PodStatus>()
    private val _state = MutableStateFlow(PodsState())
    val state: StateFlow<PodsState> = _state.asStateFlow()

    /** 화면이 보이는 중이면 빠른 스캔, 아니면 저전력 스캔 */
    val uiVisible = MutableStateFlow(false)

    @Synchronized
    fun onAdvert(address: String, status: PodStatus) {
        if (status.rssi < MIN_RSSI) return
        // 케이스가 닫혀 있으면 에어팟은 배터리 숫자 없이 짧은 신호만 보낸다 → 배터리 값으로 쓰지 않는다
        if (status.left == null && status.right == null && status.case == null) {
            _state.value = _state.value.copy(noBatterySignalAt = status.timestampMs)
            return
        }
        recent[address] = status
        recompute(status.timestampMs)
    }

    /** 주변 에어팟 신호 세기 (가까이 찾기용). 2초 안에서는 가장 센 값 유지 */
    @Synchronized
    fun onNear(rssi: Int, now: Long) {
        val d = _diag.value
        if (now - d.findMyAt > 2_000 || rssi >= (d.findMyRssi ?: -127)) _diag.value = d.copy(findMyRssi = rssi, findMyAt = now)
    }

    /** 직접 접속(AAP)으로 받은 배터리. 이 값이 있으면 광고 신호보다 우선한다 */
    @Synchronized
    fun onAapBattery(left: Int?, right: Int?, case: Int?, lc: Boolean, rc: Boolean, cc: Boolean) {
        val prev = _state.value
        val base = prev.status
        val now = android.os.SystemClock.elapsedRealtime()
        val st = PodStatus(
            modelId = base?.modelId ?: myModel,
            model = base?.model ?: if (myModel != -1) ProximityParser.modelName(myModel) else "AirPods",
            left = left, right = right, case = case,
            leftCharging = lc, rightCharging = rc, caseCharging = cc,
            leftInEar = false, rightInEar = false,
            rssi = 0, timestampMs = now,
        )
        _state.value = prev.copy(status = st, lastCase = case ?: prev.lastCase, aapActive = true)
    }

    @Synchronized
    fun onAapDisconnected() {
        if (_state.value.aapActive) _state.value = _state.value.copy(aapActive = false)
    }

    /** 기억해 둔 내 에어팟 모델 ID (-1 = 모름) */
    @Volatile
    var myModel: Int = -1

    /** 내 에어팟 모델을 다시 찾을 때: 지금 값 지우기 */
    @Synchronized
    fun clear() {
        recent.clear()
        myModel = -1
        _state.value = _state.value.copy(status = null, lastCase = null)
    }

    /** 설정을 바꿨을 때 화면에 있는 값도 바로 뒤집기 */
    @Synchronized
    fun swapCurrent() {
        recent.replaceAll { _, v -> v.swapped() }
        _state.value = _state.value.copy(status = _state.value.status?.swapped())
    }

    @Synchronized
    fun prune(now: Long) {
        recompute(now)
    }

    @Synchronized
    fun setScanning(scanning: Boolean, error: String? = null) {
        _state.value = _state.value.copy(scanning = scanning, error = error)
    }

    private fun recompute(now: Long) {
        recent.entries.removeAll { now - it.value.timestampMs > STALE_MS }
        // 직접 접속 중이면 그 값이 정확하므로 유지하고 '방금 받은 값'으로 취급 (변할 때만 새로 온다)
        if (_state.value.aapActive) {
            _state.value.status?.let { _state.value = _state.value.copy(status = it.copy(timestampMs = now)) }
            return
        }
        // 내 에어팟 모델이 잡히면 그중에서, 없으면 전체에서 가장 가까운 것
        val mine = recent.values.filter { it.modelId == myModel }
        val best = mine.ifEmpty { recent.values.toList() }.maxByOrNull { it.rssi }
        val prev = _state.value
        // 신호가 끊겨도 마지막 값은 화면에 남겨둔다 (UI가 "마지막 수신 n초 전"으로 표시)
        val status = best ?: prev.status
        _state.value = prev.copy(
            status = status,
            lastCase = best?.case ?: prev.lastCase,
        )
    }
}
