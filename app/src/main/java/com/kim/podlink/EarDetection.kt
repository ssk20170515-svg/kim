package com.kim.podlink

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent

/**
 * 아이폰 같은 자동 귀 감지:
 *  - 귀에서 빼면 음악 일시정지
 *  - 다시 끼면 이어서 재생
 * 에어팟에 직접 연결(AapClient)됐을 때 에어팟이 보내는 착용 상태로 동작한다.
 */
object EarDetection {
    const val KEY_ENABLED = "auto_ear_detection"

    // 에어팟 착용 상태 값: 0 = 귀에 있음, 1 = 귀 밖, 2 = 케이스 안
    private const val IN_EAR = 0

    private var lastInEar = -1
    private var pausedByUs = false
    private var countAtPause = 0

    /** 서비스가 1초마다 기록: 최근에 음악이 재생 중이었는지 (에어팟이 스스로 먼저 멈추는 경우 대비) */
    @Volatile var lastMusicActiveAt = 0L

    fun enabled(context: Context) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    @Synchronized
    fun onEarState(context: Context, primary: Int, secondary: Int) {
        val inEar = (if (primary == IN_EAR) 1 else 0) + (if (secondary == IN_EAR) 1 else 0)
        val prev = lastInEar
        lastInEar = inEar
        if (prev < 0 || !enabled(context)) return
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val now = SystemClock.elapsedRealtime()

        when {
            // 한쪽이라도 뺐음
            inEar < prev -> {
                val wasPlaying = am.isMusicActive || now - lastMusicActiveAt < 3_000
                if (wasPlaying) {
                    if (am.isMusicActive) sendKey(am, KeyEvent.KEYCODE_MEDIA_PAUSE)
                    if (!pausedByUs) countAtPause = prev
                    pausedByUs = true
                }
            }
            // 다시 꼈음 → 뺐던 만큼 다시 끼면 재생
            inEar > prev && pausedByUs && inEar >= countAtPause -> {
                sendKey(am, KeyEvent.KEYCODE_MEDIA_PLAY)
                pausedByUs = false
            }
        }
        // 둘 다 케이스에 넣었으면 다시 재생하지 않음
        if (primary == 2 && secondary == 2) pausedByUs = false
    }

    fun reset() {
        lastInEar = -1
        pausedByUs = false
    }

    private fun sendKey(am: AudioManager, code: Int) {
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
}
