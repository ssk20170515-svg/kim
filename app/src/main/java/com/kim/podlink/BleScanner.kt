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
            scanner.startScan(listOf(filter), settings, cb)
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
        val status = ProximityParser.parse(data, result.rssi, SystemClock.elapsedRealtime()) ?: return
        onStatus(result.device.address, status)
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
