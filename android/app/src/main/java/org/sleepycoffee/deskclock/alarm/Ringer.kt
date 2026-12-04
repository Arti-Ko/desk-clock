package org.sleepycoffee.deskclock.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log

/** Звонок будильника: громкость нарастает за полминуты, звук берётся из будильников телефона. */
class Ringer(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var volume = START_VOLUME

    fun start(soundUri: String?) {
        stop()
        val uri = soundUri?.let(Uri::parse)
            ?: RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                setDataSource(context, uri)
                isLooping = true
                volume = START_VOLUME
                setVolume(volume, volume)
                prepare()
                start()
            }
        }.onFailure { Log.w("DeskClock", "звук будильника не включился", it) }.getOrNull()
        main.postDelayed(ramp, RAMP_STEP_MS)
    }

    fun stop() {
        main.removeCallbacks(ramp)
        player?.runCatching {
            stop()
            release()
        }
        player = null
    }

    private val ramp = object : Runnable {
        override fun run() {
            val current = player ?: return
            volume = (volume + RAMP_INCREMENT).coerceAtMost(1f)
            current.setVolume(volume, volume)
            if (volume < 1f) main.postDelayed(this, RAMP_STEP_MS)
        }
    }

    private companion object {
        const val START_VOLUME = 0.15f
        const val RAMP_STEP_MS = 1_000L
        const val RAMP_INCREMENT = 0.03f
    }
}

/** Короткие сигналы часов: Claude ждёт ответа, Claude закончил. */
class Chime {
    private val tones = runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, VOLUME) }.getOrNull()

    fun attention() {
        tones?.startTone(ToneGenerator.TONE_PROP_PROMPT, 200)
    }

    fun done() {
        tones?.startTone(ToneGenerator.TONE_PROP_ACK, 300)
    }

    private companion object {
        const val VOLUME = 70
    }
}
