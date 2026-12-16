package com.kim.podlink

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 아이폰 같은 자동 귀 감지:
 *  - 귀에서 빼면 음악 일시정지
 *  - 다시 끼면 이어서 재생
 * 에어팟에 직접 연결(AapClient)됐을 때 에어팟이 보내는 착용 상태로 동작한다.
 *
 * 멈추는 방법은 두 가지를 같이 쓴다.
 *  1) 미디어 '일시정지' 버튼 신호
 *  2) 오디오 포커스 잠깐 가져오기 (전화가 올 때처럼 → 대부분의 음악·영상 앱이 스스로 멈춘다)
 */
object EarDetection {
    const val KEY_ENABLED = "auto_ear_detection"

    // 에어팟 착용 상태 값: 0 = 귀에 있음, 1 = 귀 밖, 2 = 케이스 안
    private const val IN_EAR = 0

    private var lastInEar = -1
    private var pausedByUs = false
    private var countAtPause = 0
    private var focus: AudioFocusRequest? = null
    private var countAtMute = 0
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    /** 서비스가 1초마다 기록: 최근에 음악이 재생 중이었는지 (에어팟이 스스로 먼저 멈추는 경우 대비) */
    @Volatile var lastMusicActiveAt = 0L

    /** 화면 표시용: 마지막으로 한 동작 */
    private val _lastAction = MutableStateFlow<String?>(null)
    val lastAction: StateFlow<String?> = _lastAction

    fun enabled(context: Context) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    /** 진단용: 최근 기록 몇 줄 (착용 변화 + 앱이 한 동작) */
    private val _history = MutableStateFlow<List<String>>(emptyList())
    val history: StateFlow<List<String>> = _history

    private fun note(line: String) {
        _history.value = (_history.value + line).takeLast(5)
    }

    private var lastRaw: Pair<Int, Int>? = null

    @Synchronized
    fun onEarState(context: Context, primary: Int, secondary: Int) {
        val inEar = (if (primary == IN_EAR) 1 else 0) + (if (secondary == IN_EAR) 1 else 0)
        val prev = lastInEar
        if (lastRaw != (primary to secondary)) {
            fun t(v: Int) = when (v) { 0 -> "귀"; 1 -> "밖"; 2 -> "케이스"; else -> "?$v" }
            val am0 = context.getSystemService(AudioManager::class.java)
            val playing = am0?.let { isPlaying(it) } == true
            note(
                SimpleDateFormat("a h:mm:ss", Locale.KOREA).format(Date()) +
                    " 착용 ${t(primary)}/${t(secondary)} (귀 ${prev}→${inEar}, 재생 ${if (playing) "중" else "아님"}" +
                    (if (!enabled(context)) ", 귀감지 꺼짐" else "") + ")",
            )
            lastRaw = primary to secondary
        }
        lastInEar = inEar
        // 귀에 끼면 '띠링' (귀 감지 스위치와 상관없이)
        if (prev >= 0 && inEar > prev && Chime.enabled(context)) Chime.play()
        if (prev < 0 || !enabled(context)) return
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val now = SystemClock.elapsedRealtime()

        when {
            // 한쪽이라도 뺐음
            inEar < prev -> {
                // 에어팟이 스스로 먼저 멈추는 경우도 있어서 최근 10초 안에 재생 중이었으면 재생 중으로 본다
                val wasPlaying = isPlaying(am) || now - lastMusicActiveAt < 10_000
                // 재생 중인지 확실하지 않아도 일시정지는 일단 보낸다 (멈춰 있으면 아무 일 없음)
                sendKey(am, KeyEvent.KEYCODE_MEDIA_PAUSE)
                // 인스타그램처럼 멈춤 신호를 무시하는 앱: 잠시 뒤에도 재생 중이면 소리를 줄인다
                val app = context.applicationContext
                muteWanted = true
                handler.postDelayed({ muteIfStillPlaying(app, prev) }, 900)
                handler.postDelayed({ muteIfStillPlaying(app, prev) }, 2_500)
                if (wasPlaying) {
                    holdFocus(am)
                    if (!pausedByUs) countAtPause = prev
                    pausedByUs = true
                    log(if (inEar == 0) "양쪽 다 빼서 멈춤" else "한쪽 빼서 멈춤")
                } else {
                    log("뺐음 · 일시정지 보냄")
                }
            }
            // 다시 꼈음 → 뺐던 만큼 다시 끼면 재생
            inEar > prev && pausedByUs && inEar >= countAtPause -> {
                unmute(context)
                releaseFocus(am)
                sendKey(am, KeyEvent.KEYCODE_MEDIA_PLAY)
                pausedByUs = false
                log("다시 껴서 재생")
            }
        }
        // 멈추지 않는 앱 때문에 소리를 꺼 뒀으면, 뺐던 만큼 다시 끼면 켠다
        if (inEar > prev && inEar >= countAtMute) {
            muteWanted = false
            unmute(context)
        }
        // 둘 다 케이스에 넣었으면 다시 재생하지 않음
        if (primary == 2 && secondary == 2 && pausedByUs) {
            pausedByUs = false
            releaseFocus(am)
            log("케이스에 넣어서 멈춘 채로 둠")
        }
    }

    /**
     * 직접 연결이 잠깐 끊겼을 때: 마지막 착용 상태는 기억해 둔다.
     * (에어팟을 빼는 순간 연결이 다시 붙으면, 그 전 상태를 잊어버려서 '뺐다'를 못 알아채던 문제)
     */
    fun reset() {}

    /** 에어팟 블루투스 연결 자체가 끊겼을 때 */
    @Synchronized
    fun fullReset(context: Context) {
        lastInEar = -1
        pausedByUs = false
        // 휴대폰 스피커가 꺼진 채로 남지 않게
        unmute(context)
    }

    @Synchronized
    private fun muteIfStillPlaying(context: Context, countBefore: Int) {
        // 인스타처럼 멈춘 척 다시 소리 권한을 가져가는 앱이 있어서, '우리가 멈췄는지'와 상관없이 실제 재생 여부만 본다
        if (!muteWanted) return
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_MUTED, false)) return
        val am = context.getSystemService(AudioManager::class.java) ?: return
        if (!isPlaying(am)) return
        try {
            val vol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (vol == 0) return
            prefs.edit().putBoolean(KEY_MUTED, true).putInt(KEY_SAVED_VOL, vol).apply()
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            countAtMute = countBefore
            log("안 멈추는 앱이라 소리를 줄였어요 (다시 끼거나 볼륨을 올리면 들려요)")
        } catch (e: Exception) {
            prefs.edit().putBoolean(KEY_MUTED, false).apply()
            log("소리 줄이기 실패: ${e.javaClass.simpleName}")
        }
    }

    /**
     * 우리가 줄여 둔 소리 되돌리기. 에어팟으로 소리가 나가는 중일 때만 되돌린다
     * (끊긴 뒤 휴대폰 스피커에 에어팟 볼륨을 넣으면 갑자기 커질 수 있어서 → 다음에 에어팟이 연결될 때 되돌림)
     */
    @Synchronized
    fun unmute(context: Context) {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_MUTED, false)) return
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val onA2dp = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        if (!onA2dp) return
        prefs.edit().putBoolean(KEY_MUTED, false).apply()
        try {
            // 사용자가 그새 볼륨을 올렸으면 그대로 둔다
            if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, prefs.getInt(KEY_SAVED_VOL, 5), 0)
            }
        } catch (_: Exception) {
        }
    }

    @Volatile private var muteWanted = false
    private const val KEY_SAVED_VOL = "ear_saved_vol"
    private const val KEY_MUTED = "ear_muted"

    private fun log(text: String) {
        val line = SimpleDateFormat("a h:mm:ss", Locale.KOREA).format(Date()) + " " + text
        _lastAction.value = line
        note(line)
    }

    /** 오디오 포커스를 잠깐 가져와서 음악 앱이 스스로 멈추게 한다 */
    private fun holdFocus(am: AudioManager) {
        if (focus != null) return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                // 사용자가 직접 다른 걸 틀면 포커스를 뺏긴다 → 우리가 멈춘 게 아니게 됨
                if (change == AudioManager.AUDIOFOCUS_LOSS) synchronized(this) {
                    focus = null
                    pausedByUs = false
                }
            }
            .build()
        try {
            if (am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focus = req
        } catch (_: Exception) {
        }
    }

    private fun releaseFocus(am: AudioManager) {
        val req = focus ?: return
        focus = null
        try {
            am.abandonAudioFocusRequest(req)
        } catch (_: Exception) {
        }
    }

    /** 지금 무언가 재생 중인지 (음악 스트림 + 실제로 재생 중인 앱 목록) */
    fun isPlaying(am: AudioManager): Boolean = SystemClock.elapsedRealtime() >= Chime.busyUntil && (am.isMusicActive || try {
        am.activePlaybackConfigurations.any {
            val u = it.audioAttributes.usage
            u == AudioAttributes.USAGE_MEDIA || u == AudioAttributes.USAGE_GAME || u == AudioAttributes.USAGE_UNKNOWN
        }
    } catch (_: Exception) {
        false
    })

    private fun sendKey(am: AudioManager, code: Int) {
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
}
