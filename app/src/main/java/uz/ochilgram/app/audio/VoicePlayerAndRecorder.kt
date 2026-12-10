package uz.ochilgram.app.audio

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class VoicePlayerAndRecorder(private val context: Context) {
    private var player: MediaPlayer? = null
    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null

    private val _playingMessageId = MutableStateFlow<Long?>(null)
    val playingMessageId: StateFlow<Long?> = _playingMessageId.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    fun togglePlay(messageId: Long, filePath: String, onCompleted: () -> Unit = {}) {
        if (_playingMessageId.value == messageId && player?.isPlaying == true) {
            stopPlaying()
            return
        }
        stopPlaying()
        runCatching {
            val mp = MediaPlayer().apply {
                setDataSource(filePath)
                prepare()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    playbackParams = playbackParams.setSpeed(_playbackSpeed.value)
                }
                setOnCompletionListener {
                    _playingMessageId.value = null
                    release()
                    player = null
                    onCompleted()
                }
                start()
            }
            player = mp
            _playingMessageId.value = messageId
        }
    }

    fun cycleSpeed(): Float {
        val next = when (_playbackSpeed.value) {
            1.0f -> 1.5f
            1.5f -> 2.0f
            2.0f -> 0.5f
            else -> 1.0f
        }
        _playbackSpeed.value = next
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                player?.let { it.playbackParams = it.playbackParams.setSpeed(next) }
            }
        }
        return next
    }

    fun seekRelative(deltaMs: Int) {
        val mp = player ?: return
        runCatching {
            val target = (mp.currentPosition + deltaMs).coerceIn(0, mp.duration)
            mp.seekTo(target)
        }
    }

    fun stopPlaying() {
        runCatching {
            player?.stop()
            player?.release()
        }
        player = null
        _playingMessageId.value = null
    }

    fun startRecording(): Boolean {
        if (_isRecording.value) return false
        return runCatching {
            val outFile = File(context.cacheDir, "voice_${System.currentTimeMillis()}.m4a")
            recordFile = outFile
            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            rec.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44100)
                setAudioEncodingBitRate(96000)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            recorder = rec
            _isRecording.value = true
            true
        }.getOrDefault(false)
    }

    fun stopRecording(): File? {
        if (!_isRecording.value) return null
        return runCatching {
            recorder?.stop()
            recorder?.release()
            recorder = null
            _isRecording.value = false
            recordFile
        }.getOrElse {
            recorder = null
            _isRecording.value = false
            null
        }
    }
}
