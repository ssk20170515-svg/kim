package com.kim.podlink

/**
 * 에어팟이 주변에 뿌리는 애플 "Proximity Pairing" BLE 광고(제조사 ID 0x004C, 타입 0x07)를 해석한다.
 * 아이폰이 케이스를 열 때 배터리 팝업을 띄우는 데 쓰는 바로 그 신호라서, 페어링/루팅 없이 읽을 수 있다.
 *
 * 바이트 구성 (제조사 데이터, 회사 ID 제외):
 *  [0] 0x07 타입  [1] 0x19 길이  [2] 접두  [3..4] 모델 ID
 *  [5] 상태 (0x20 비트: 왼쪽/오른쪽 순서, 하위 니블: 착용 여부)
 *  [6] 상위/하위 니블 = 두 유닛의 배터리 (0~10 → ×10%, 15 = 알 수 없음)
 *  [7] 상위 니블 = 충전 플래그, 하위 니블 = 케이스 배터리
 *  [8] 케이스 뚜껑 상태
 */
object ProximityParser {
    const val APPLE_COMPANY_ID = 0x004C
    private const val TYPE_PROXIMITY_PAIRING = 0x07
    private const val PROXIMITY_LENGTH = 0x19

    fun parse(data: ByteArray, rssi: Int, timestampMs: Long): PodStatus? {
        if (data.size < 9) return null
        if (data.u(0) != TYPE_PROXIMITY_PAIRING) return null
        // 배터리 형식은 길이 0x19(25바이트) 메시지에만 해당한다.
        // 에어팟은 다른 길이의 0x07 메시지도 보내는데, 형식이 달라서 읽으면 엉뚱한 값(0%, 착용 중 등)이 나온다.
        if (data.u(1) != PROXIMITY_LENGTH) return null

        val modelId = (data.u(3) shl 8) or data.u(4)
        val status = data.u(5)
        // 0x20 비트가 꺼져 있으면 니블 순서가 뒤집혀 있다.
        val flip = (status and 0x20) == 0

        val pods = data.u(6)
        val hi = pods ushr 4
        val lo = pods and 0x0F
        val leftRaw = if (flip) hi else lo
        val rightRaw = if (flip) lo else hi

        val chargeByte = data.u(7)
        val chargeFlags = chargeByte ushr 4
        val caseRaw = chargeByte and 0x0F

        val inEar = status and 0x0F

        val leftCharging = chargeFlags and (if (flip) 0x02 else 0x01) != 0
        val rightCharging = chargeFlags and (if (flip) 0x01 else 0x02) != 0

        return PodStatus(
            modelId = modelId,
            model = modelName(modelId),
            left = battery(leftRaw),
            right = battery(rightRaw),
            case = battery(caseRaw),
            leftCharging = leftCharging,
            rightCharging = rightCharging,
            caseCharging = chargeFlags and 0x04 != 0,
            // 케이스에서 충전 중인 유닛은 귀에 있을 수 없다
            leftInEar = !leftCharging && inEar and (if (flip) 0x08 else 0x02) != 0,
            rightInEar = !rightCharging && inEar and (if (flip) 0x02 else 0x08) != 0,
            rssi = rssi,
            timestampMs = timestampMs,
        )
    }

    /** 0~10 → 0~100%, 그 외(15 = 케이스 밖/연결 안 됨) → null */
    private fun battery(raw: Int): Int? = if (raw in 0..10) raw * 10 else null

    fun modelName(id: Int): String = when (id) {
        0x0220 -> "AirPods"
        0x0F20 -> "AirPods 2"
        0x1320 -> "AirPods 3"
        0x1920 -> "AirPods 4"
        0x1B20 -> "AirPods 4 (ANC)"
        0x0E20 -> "AirPods Pro"
        0x1420 -> "AirPods Pro 2"
        0x2420 -> "AirPods Pro 2 (USB-C)"
        0x2720 -> "AirPods Pro 3"
        0x0A20 -> "AirPods Max"
        0x1F20 -> "AirPods Max (USB-C)"
        0x0B20 -> "Powerbeats Pro"
        0x1120 -> "Beats Studio Buds"
        0x1220 -> "Beats Fit Pro"
        else -> "AirPods"
    }

    private fun ByteArray.u(i: Int) = this[i].toInt() and 0xFF
}

data class PodStatus(
    val modelId: Int,
    val model: String,
    val left: Int?,
    val right: Int?,
    val case: Int?,
    val leftCharging: Boolean,
    val rightCharging: Boolean,
    val caseCharging: Boolean,
    val leftInEar: Boolean,
    val rightInEar: Boolean,
    val rssi: Int,
    val timestampMs: Long,
) {
    /** 왼쪽 ↔ 오른쪽 바꾼 값 */
    fun swapped() = copy(
        left = right, right = left,
        leftCharging = rightCharging, rightCharging = leftCharging,
        leftInEar = rightInEar, rightInEar = leftInEar,
    )
}
