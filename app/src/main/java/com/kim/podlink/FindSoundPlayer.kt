package com.kim.podlink

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * "에어팟 찾기" 소리.
 * 연결된 에어팟(블루투스 오디오)으로 귀에 잘 띄는 삑삑 소리를 재생한다.
 * 스테레오 좌/우 채널을 나눠서 왼쪽만·오른쪽만 울릴 수 있다.
 */
class FindSoundPlayer(context: Context) {

    enum class Side { BOTH, LEFT, RIGHT }

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val lock = Object()
    @Volatile private var running = false
    private var thread: Thread? = null

    private val _playing = MutableStateFlow<Side?>(null)
    val playing: StateFlow<Side?> = _playing

    fun play(side: Side, device: AudioDeviceInfo?) {
        stop()
        synchronized(lock) {
            running = true
            _playing.value = side
            thread = Thread({ loop(side, device) }, "find-sound").also { it.start() }
        }
    }

    fun stop() {
        val t: Thread?
        synchronized(lock) {
            running = false
            t = thread
            thread = null
        }
        t?.join(1_000)
    }

    private fun loop(side: Side, device: AudioDeviceInfo?) {
        val stream = AudioManager.STREAM_MUSIC
        val savedVolume = audioManager.getStreamVolume(stream)
        var track: AudioTrack? = null
        try {
            audioManager.setStreamVolume(stream, audioManager.getStreamMaxVolume(stream), 0)

            val minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build(),
                )
                .setBufferSizeInBytes(max(minBuf, SAMPLE_RATE)) // 약 0.25초
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            device?.let { track.setPreferredDevice(it) }

            val pattern = buildPattern(side)
            val chunk = SAMPLE_RATE / 10 * 2 // 0.1초 (스테레오)
            track.play()
            val start = SystemClock.elapsedRealtime()
            outer@ while (running) {
                var offset = 0
                while (offset < pattern.size) {
                    if (!running) break@outer
                    val elapsed = SystemClock.elapsedRealtime() - start
                    if (elapsed > MAX_DURATION_MS) break@outer
                    // 애플처럼 작게 시작해서 점점 크게
                    track.setVolume(0.3f + 0.7f * min(1f, elapsed / RAMP_MS.toFloat()))
                    val n = min(chunk, pattern.size - offset)
                    track.write(pattern, offset, n)
                    offset += n
                }
            }
        } catch (_: Exception) {
        } finally {
            try {
                track?.stop()
            } catch (_: Exception) {
            }
            track?.release()
            audioManager.setStreamVolume(stream, savedVolume, 0)
            synchronized(lock) {
                if (thread == null || thread === Thread.currentThread()) {
                    running = false
                    _playing.value = null
                }
            }
        }
    }

    /** 높은 음이 올라가는 삑-삑-삑 세 번 + 쉼, 약 1.1초 한 주기 (스테레오 인터리브) */
    private fun buildPattern(side: Side): ShortArray {
        val beepMs = 130
        val gapMs = 60
        val restMs = 450
        val freqs = doubleArrayOf(2_600.0, 3_100.0, 3_600.0)
        val totalMs = freqs.size * (beepMs + gapMs) + restMs
        val frames = SAMPLE_RATE * totalMs / 1000
        val out = ShortArray(frames * 2)
        val lGain = if (side == Side.RIGHT) 0.0 else 1.0
        val rGain = if (side == Side.LEFT) 0.0 else 1.0
        val beepFrames = SAMPLE_RATE * beepMs / 1000
        val fade = SAMPLE_RATE * 5 / 1000

        var pos = 0
        for (f in freqs) {
            for (i in 0 until beepFrames) {
                val t = i.toDouble() / SAMPLE_RATE
                val env = min(1.0, min(i, beepFrames - 1 - i).toDouble() / fade)
                val s = (sin(2 * PI * f * t) * 0.8 + sin(4 * PI * f * t) * 0.2) * env * 0.9 * Short.MAX_VALUE
                out[(pos + i) * 2] = (s * lGain).toInt().toShort()
                out[(pos + i) * 2 + 1] = (s * rGain).toInt().toShort()
            }
            pos += beepFrames + SAMPLE_RATE * gapMs / 1000
        }
        return out
    }

    companion object {
        private const val SAMPLE_RATE = 44_100
        private const val RAMP_MS = 4_000L
        private const val MAX_DURATION_MS = 2 * 60_000L
    }
}
