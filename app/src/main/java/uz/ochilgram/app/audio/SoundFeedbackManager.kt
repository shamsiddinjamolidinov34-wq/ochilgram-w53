package uz.ochilgram.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import uz.ochilgram.app.settings.SoundLevel
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class SoundFeedbackManager(private val context: Context) {
    private val scope = CoroutineScope(Dispatchers.Default)

    fun playSend(level: SoundLevel) {
        if (level == SoundLevel.OFF) return
        playClickTone(startFreq = 620.0, endFreq = 1040.0, durationMs = 55, gain = level.gain)
    }

    fun playReceive(level: SoundLevel) {
        if (level == SoundLevel.OFF) return
        playClickTone(startFreq = 980.0, endFreq = 580.0, durationMs = 65, gain = level.gain)
    }

    fun playDone(level: SoundLevel) {
        if (level == SoundLevel.OFF) return
        playClickTone(startFreq = 880.0, endFreq = 1320.0, durationMs = 90, gain = level.gain)
        vibrateShort()
    }

    fun vibrateShort() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(35)
        }
    }

    private fun playClickTone(startFreq: Double, endFreq: Double, durationMs: Int, gain: Float) {
        scope.launch {
            runCatching {
                val sampleRate = 44100
                val count = (sampleRate * durationMs) / 1000
                val buffer = ShortArray(count)
                var phase = 0.0
                for (i in 0 until count) {
                    val t = i.toDouble() / count
                    val freq = startFreq + (endFreq - startFreq) * t
                    val envelope = exp(-5.0 * t)
                    phase += 2.0 * PI * freq / sampleRate
                    val sample = (sin(phase) * envelope * gain * Short.MAX_VALUE).toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    buffer[i] = sample.toShort()
                }

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(buffer.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(buffer, 0, buffer.size)
                track.play()
                Thread.sleep(durationMs.toLong() + 40)
                track.release()
            }
        }
    }
}
