package com.kim.podlink

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.SystemClock

class BleScanner(
    private val context: Context,
    private val onStatus: (address: String, status: PodStatus) -> Unit,
    private val onFailed: (message: String) -> Unit,
) {
    private var callback: ScanCallback? = null

    private val adapter
        get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    val bluetoothOn: Boolean
        get() = adapter?.isEnabled == true

    /** @return 스캔을 시작했으면 true */
    @SuppressLint("MissingPermission")
    fun start(fast: Boolean): Boolean {
        stop()
        val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return false

        // 필터가 있어야 갤럭시에서 화면이 꺼져도 스캔이 계속된다.
        val filter = ScanFilter.Builder()
            .setManufacturerData(
                ProximityParser.APPLE_COMPANY_ID,
                byteArrayOf(0x07, 0x19),
                byteArrayOf(0xFF.toByte(), 0xFF.toByte()),
            )
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(if (fast) ScanSettings.SCAN_MODE_LOW_LATENCY else ScanSettings.SCAN_MODE_LOW_POWER)
            .setReportDelay(0)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)

            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::handle)

            override fun onScanFailed(errorCode: Int) {
                onFailed("블루투스 스캔 실패 (코드 $errorCode)")
            }
        }
        return try {
            // 두 번째 필터: 애플 신호 전부 (진단용 + 다른 형식으로 섞여 오는 경우 대비)
            val anyApple = ScanFilter.Builder()
                .setManufacturerData(ProximityParser.APPLE_COMPANY_ID, ByteArray(0), ByteArray(0))
                .build()
            scanner.startScan(listOf(filter, anyApple), settings, cb)
            callback = cb
            true
        } catch (e: SecurityException) {
            onFailed("블루투스 권한이 없어요")
            false
        } catch (e: IllegalStateException) {
            false
        }
    }

    private fun handle(result: ScanResult) {
        val data = result.scanRecord?.getManufacturerSpecificData(ProximityParser.APPLE_COMPANY_ID) ?: return
        val now = SystemClock.elapsedRealtime()
        // 애플 신호는 [타입, 길이, 내용] 덩어리가 여러 개 붙어 올 수 있어서 0x07 덩어리를 찾는다
        var i = 0
        var found: PodStatus? = null
        var podChunk: ByteArray? = null
        while (i + 1 < data.size) {
            val type = data[i].toInt() and 0xFF
            val len = data[i + 1].toInt() and 0xFF
            if (type == 0x07) {
                val chunk = data.copyOfRange(i, minOf(data.size, i + 2 + len))
                podChunk = chunk
                found = ProximityParser.parse(chunk, result.rssi, now)?.let {
                    // 설정에서 '왼쪽/오른쪽 바꾸기'를 켰으면 반대로
                    if (context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("swap_sides", false)) it.swapped() else it
                }
                break
            }
            i += 2 + len
        }
        PodRepository.onDiag(data, podChunk, result.rssi, now)
        found?.let { onStatus(result.device.address, it) }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        val cb = callback ?: return
        callback = null
        try {
            adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (_: Exception) {
        }
    }
}
