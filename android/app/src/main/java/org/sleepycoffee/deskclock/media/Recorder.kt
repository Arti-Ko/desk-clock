package org.sleepycoffee.deskclock.media

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** Запись голосовой заметки: AAC в .m4a, моно 64 кбит/с — минута весит меньше полумегабайта. */
class Recorder(private val context: Context, private val outbox: NoteOutbox) {
    sealed interface State {
        data object Idle : State
        data class Recording(val id: String, val startedAt: Long) : State
        data class Saved(val seconds: Double, val at: Long) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var recorder: MediaRecorder? = null

    fun toggle() {
        when (_state.value) {
            is State.Recording -> stop()
            State.Idle, is State.Saved -> start()
        }
    }

    fun clearSaved() {
        if (_state.value is State.Saved) _state.value = State.Idle
    }

    private fun start() {
        val id = UUID.randomUUID().toString()
        val file = outbox.audioFile(id)
        val media = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        val started = runCatching {
            media.setAudioSource(MediaRecorder.AudioSource.MIC)
            media.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            media.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            media.setAudioChannels(1)
            media.setAudioSamplingRate(SAMPLE_RATE)
            media.setAudioEncodingBitRate(BIT_RATE)
            media.setMaxDuration(MAX_DURATION_MS)
            media.setOutputFile(file.absolutePath)
            media.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) stop()
            }
            media.prepare()
            media.start()
        }
        if (started.isFailure) {
            Log.w(TAG, "микрофон не включился", started.exceptionOrNull())
            media.release()
            file.delete()
            return
        }
        recorder = media
        _state.value = State.Recording(id, System.currentTimeMillis())
    }

    private fun stop() {
        val recording = _state.value as? State.Recording ?: return
        val media = recorder ?: return
        recorder = null
        val stopped = runCatching { media.stop() }
        media.release()
        val file = outbox.audioFile(recording.id)
        val now = System.currentTimeMillis()
        // Слишком короткая запись — MediaRecorder бросает исключение и файл пустой.
        if (stopped.isFailure || file.length() == 0L) {
            file.delete()
            _state.value = State.Idle
            return
        }
        val seconds = (now - recording.startedAt) / 1000.0
        outbox.add(recording.id, recording.startedAt, seconds)
        _state.value = State.Saved(seconds, now)
    }

    private companion object {
        const val TAG = "DeskClock"
        const val SAMPLE_RATE = 44_100
        const val BIT_RATE = 64_000
        const val MAX_DURATION_MS = 10 * 60 * 1000
    }
}
