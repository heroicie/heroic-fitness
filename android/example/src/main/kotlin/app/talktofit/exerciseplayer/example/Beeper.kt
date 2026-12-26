package app.talktofit.exerciseplayer.example

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.audiofx.LoudnessEnhancer
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Beeps made here at full scale, rather than ToneGenerator's quieter ones, with a loudness boost on top.
 * They follow the media volume of the phone or the TV.
 */
class Beeper {
    private val rate = 44100
    private val worker = Executors.newSingleThreadExecutor()
    /** The last seconds of a section: short and high. */
    private val tick = tone(listOf(1800.0 to 0.12))
    /** The end of a section: two long beeps, the second higher. */
    private val change = tone(listOf(1500.0 to 0.22, 0.0 to 0.08, 2000.0 to 0.35))

    private fun tone(parts: List<Pair<Double, Double>>): ShortArray {
        val out = ArrayList<Short>()
        for ((hz, seconds) in parts) {
            val n = (rate * seconds).toInt()
            val fade = rate / 200 // 5 ms in and out, so it does not click
            for (i in 0 until n) {
                if (hz == 0.0) { out += 0; continue }
                val t = i.toDouble() / rate
                // A sine with some of its third harmonic sounds louder at the same level.
                val v = 0.8 * sin(2 * PI * hz * t) + 0.2 * sin(6 * PI * hz * t)
                val edge = min(1.0, min(i, n - 1 - i).toDouble() / fade)
                out += (v * edge * Short.MAX_VALUE * 0.98).toInt().toShort()
            }
        }
        return out.toShortArray()
    }

    private fun play(samples: ShortArray) = worker.execute {
        runCatching {
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build()
            val boost = runCatching { LoudnessEnhancer(track.audioSessionId).apply { setTargetGain(900); enabled = true } }.getOrNull()
            track.write(samples, 0, samples.size)
            track.play()
            Thread.sleep(samples.size * 1000L / rate + 100)
            boost?.release()
            track.release()
        }
    }

    fun tick() = play(tick)
    fun change() = play(change)
    fun release() = worker.shutdown()
}
