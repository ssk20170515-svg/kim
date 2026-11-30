package com.kim.podlink

import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

data class SavedLocation(
    val lat: Double,
    val lon: Double,
    val accuracy: Float,
    /** System.currentTimeMillis() */
    val time: Long,
    val reason: String,
    val address: String?,
)

/**
 * "나의 찾기" 비슷한 기능: 에어팟과 마지막으로 함께 있던 곳 / 연결이 끊긴 곳의 휴대폰 위치를 저장한다.
 * (애플 '나의 찾기' 네트워크는 안드로이드에서 쓸 수 없어서, 휴대폰 위치로 대신한다)
 */
object LocationStore {
    const val REASON_DISCONNECTED = "연결이 끊긴 곳"
    const val REASON_SEEN = "마지막으로 함께 있던 곳"

    private const val PREFS = "location"
    private val _last = MutableStateFlow<SavedLocation?>(null)
    val last: StateFlow<SavedLocation?> = _last
    private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lat = p.getString("lat", null)?.toDoubleOrNull() ?: return
        val lon = p.getString("lon", null)?.toDoubleOrNull() ?: return
        _last.value = SavedLocation(
            lat, lon, p.getFloat("acc", 0f), p.getLong("time", 0),
            p.getString("reason", REASON_SEEN) ?: REASON_SEEN, p.getString("address", null),
        )
    }

    /** 지금 휴대폰 위치를 구해서 저장. 연결 끊김 기록은 "함께 있던 곳" 기록으로 덮어쓰지 않도록 우선한다. */
    fun record(context: Context, reason: String) {
        val app = context.applicationContext
        currentLocation(app) { loc ->
            if (loc == null) return@currentLocation
            val saved = SavedLocation(loc.latitude, loc.longitude, loc.accuracy, System.currentTimeMillis(), reason, null)
            save(app, saved)
            // 주소는 네트워크가 필요해서 백그라운드에서 따로 채운다
            Thread {
                val addr = try {
                    @Suppress("DEPRECATION")
                    Geocoder(app, Locale.KOREA).getFromLocation(loc.latitude, loc.longitude, 1)
                        ?.firstOrNull()?.getAddressLine(0)?.removePrefix("대한민국 ")
                } catch (_: Exception) {
                    null
                }
                if (addr != null && _last.value?.time == saved.time) save(app, saved.copy(address = addr))
            }.start()
        }
    }

    private fun save(context: Context, s: SavedLocation) {
        _last.value = s
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("lat", s.lat.toString())
            .putString("lon", s.lon.toString())
            .putFloat("acc", s.accuracy)
            .putLong("time", s.time)
            .putString("reason", s.reason)
            .putString("address", s.address)
            .apply()
    }

    @SuppressLint("MissingPermission")
    private fun currentLocation(context: Context, cb: (Location?) -> Unit) {
        val lm = context.getSystemService(LocationManager::class.java) ?: return cb(null)
        try {
            val candidates = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
                add(LocationManager.NETWORK_PROVIDER)
                add(LocationManager.GPS_PROVIDER)
            }
            val provider = candidates.firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
            val lastKnown = candidates.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
            if (provider == null) return cb(lastKnown)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                lm.getCurrentLocation(provider, null, context.mainExecutor) { cb(it ?: lastKnown) }
            } else {
                val handler = Handler(Looper.getMainLooper())
                var done = false
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (done) return
                        done = true
                        lm.removeUpdates(this)
                        cb(location)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }
                @Suppress("DEPRECATION")
                lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                handler.postDelayed({
                    if (!done) {
                        done = true
                        lm.removeUpdates(listener)
                        cb(lastKnown)
                    }
                }, 30_000)
            }
        } catch (_: SecurityException) {
            cb(null)
        }
    }
}
