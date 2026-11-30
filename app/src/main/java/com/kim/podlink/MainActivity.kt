package com.kim.podlink

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {

    private lateinit var audio: AudioConnection
    private lateinit var player: FindSoundPlayer

    private var permsGranted by mutableStateOf(false)
    private var locationOn by mutableStateOf(true)
    private var batteryOptIgnored by mutableStateOf(true)
    private var keepRunning by mutableStateOf(true)
    private var leftBehindAlert by mutableStateOf(false)
    private var swapSides by mutableStateOf(false)

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshChecks()
            if (permsGranted) PodService.start(this)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        audio = AudioConnection(this)
        player = FindSoundPlayer(applicationContext)
        keepRunning = prefs().getBoolean(KEY_KEEP_RUNNING, true)
        leftBehindAlert = prefs().getBoolean(KEY_LEFT_BEHIND, false)
        swapSides = prefs().getBoolean(KEY_SWAP_SIDES, false)
        LocationStore.init(this)

        setContent {
            val state by PodRepository.state.collectAsStateWithLifecycle()
            val device by audio.device.collectAsStateWithLifecycle()
            val otherName by audio.otherName.collectAsStateWithLifecycle()
            val playing by player.playing.collectAsStateWithLifecycle()
            val systemBattery by audio.systemBattery.collectAsStateWithLifecycle()
            val diag by PodRepository.diag.collectAsStateWithLifecycle()
            val batteryDiag by audio.batteryDiag.collectAsStateWithLifecycle()
            val lastLocation by LocationStore.last.collectAsStateWithLifecycle()

            PodLinkTheme {
                PodLinkScreen(
                    state = state,
                    connectedName = device?.productName?.toString(),
                    connected = device != null,
                    otherDeviceName = otherName,
                    systemBattery = systemBattery,
                    diag = diag,
                    batteryDiag = batteryDiag,
                    lastLocation = lastLocation,
                    leftBehindAlert = leftBehindAlert,
                    onLeftBehindAlertChange = { on ->
                        leftBehindAlert = on
                        prefs().edit().putBoolean(KEY_LEFT_BEHIND, on).apply()
                    },
                    swapSides = swapSides,
                    onSwapSidesChange = { on ->
                        swapSides = on
                        prefs().edit().putBoolean(KEY_SWAP_SIDES, on).apply()
                        PodRepository.swapCurrent()
                    },
                    onOpenMap = { loc, route -> openMap(loc, route) },
                    playing = playing,
                    permsGranted = permsGranted,
                    locationOn = locationOn,
                    batteryOptIgnored = batteryOptIgnored,
                    keepRunning = keepRunning,
                    onRequestPermissions = { permissionLauncher.launch(requiredPermissions()) },
                    onOpenAppSettings = {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    },
                    onOpenBluetoothSettings = { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                    onOpenLocationSettings = { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
                    onRequestBatteryOpt = ::requestIgnoreBatteryOptimizations,
                    onKeepRunningChange = { on ->
                        keepRunning = on
                        prefs().edit().putBoolean(KEY_KEEP_RUNNING, on).apply()
                    },
                    onPlay = { side -> player.play(side, audio.device.value) },
                    onStopSound = { player.stop() },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        PodRepository.uiVisible.value = true
        audio.start()
        refreshChecks()
        if (permsGranted) PodService.start(this)
    }

    override fun onResume() {
        super.onResume()
        refreshChecks()
    }

    override fun onStop() {
        PodRepository.uiVisible.value = false
        audio.stop()
        if (!keepRunning) PodService.stop(this)
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) player.stop()
        super.onDestroy()
    }

    private fun refreshChecks() {
        permsGranted = requiredPermissions().filter { it != Manifest.permission.POST_NOTIFICATIONS }.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        locationOn = getSystemService(LocationManager::class.java)?.let { LocationManagerCompat.isLocationEnabled(it) } ?: true
        batteryOptIgnored = getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) ?: true
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    /** 네이버 지도로 열기. route = true 면 도보 길찾기 */
    private fun openMap(loc: SavedLocation, route: Boolean) {
        val name = Uri.encode("에어팟 (${loc.reason})")
        val app = Uri.encode(packageName)
        val scheme = if (route) {
            "nmap://route/walk?dlat=${loc.lat}&dlng=${loc.lon}&dname=$name&appname=$app"
        } else {
            "nmap://place?lat=${loc.lat}&lng=${loc.lon}&name=$name&appname=$app"
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(scheme)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: Exception) {
            // 네이버 지도 앱이 없으면 플레이스토어 설치 화면으로
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.nhn.android.nmap")))
            } catch (_: Exception) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://map.naver.com/p?c=${loc.lon},${loc.lat},17,0,0,0,dh")))
            }
        }
    }

    private fun prefs() = getSharedPreferences("settings", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_KEEP_RUNNING = "keep_running"
        private const val KEY_LEFT_BEHIND = "left_behind_alert"
        private const val KEY_SWAP_SIDES = "swap_sides"

        fun requiredPermissions(): Array<String> = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    }
}
