package com.kim.podlink

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * 에어팟을 귀에 꼈을 때 나는 '띠링' 소리.
 * 아이폰에서는 에어팟이 스스로 내지만 갤럭시에서는 안 나서, 앱이 대신 짧게 재생한다.
 */
object Chime {
    const val KEY_ENABLED = "ear_chime"

    /** 이 시각까지는 효과음이 재생 중 (귀 감지가 '음악 재생 중'으로 착각하지 않게) */
    @Volatile var busyUntil = 0L

    fun enabled(context: Context) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun play() {
        val now = SystemClock.elapsedRealtime()
        if (now < busyUntil) return
        val rate = 44_100
        // 블루투스 소리가 깨어나는 동안 앞부분이 잘리지 않게 앞에 무음 0.35초
        val lead = (rate * 0.35).toInt()
        val notes = listOf(1318.5 to 0.10, 1760.0 to 0.22) // 미 → 라
        val total = lead + notes.sumOf { (rate * it.second).toInt() }
        busyUntil = now + total * 1000L / rate + 300
        Thread({
            val pcm = ShortArray(total)
            var i = lead
            for ((freq, dur) in notes) {
                val n = (rate * dur).toInt()
                for (k in 0 until n) {
                    val t = k.toDouble() / rate
                    val attack = minOf(1.0, k / (rate * 0.006))
                    val env = attack * exp(-t * 9.0)
                    pcm[i++] = (sin(2 * PI * freq * t) * env * 0.33 * Short.MAX_VALUE).toInt().toShort()
                }
            }
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(total * 1000L / rate + 200)
                track.release()
            } catch (_: Exception) {
            }
        }, "chime").start()
    }
}
