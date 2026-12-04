package org.sleepycoffee.deskclock.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.sleepycoffee.deskclock.MainActivity
import java.time.Instant
import java.time.ZoneId

/**
 * Будильник живёт на телефоне и работает без Мака. Срабатывание страхуется дважды:
 * AlarmManager будит телефон, а тикер экрана замечает срок, если приложение и так на виду.
 */
class AlarmRepo(private val context: Context, private val scope: CoroutineScope) {
    data class Sound(val title: String, val uri: String)

    private val store = context.getSharedPreferences("alarm", Context.MODE_PRIVATE)
    private val ringer = Ringer(context)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AlarmSettings> = _settings.asStateFlow()

    /** Ближайший запланированный звонок — будильник или «отложить». */
    private val _scheduled = MutableStateFlow<Long?>(store.getLong(KEY_SCHEDULED, 0).takeIf { it > 0 })
    val scheduled: StateFlow<Long?> = _scheduled.asStateFlow()

    private val _ringing = MutableStateFlow(false)
    val ringing: StateFlow<Boolean> = _ringing.asStateFlow()

    private val _sounds = MutableStateFlow<List<Sound>>(emptyList())
    val sounds: StateFlow<List<Sound>> = _sounds.asStateFlow()

    private var snoozeUntil: Long? = store.getLong(KEY_SNOOZE, 0).takeIf { it > System.currentTimeMillis() }
    private var autoStop: Job? = null

    fun start() {
        scope.launch(Dispatchers.IO) { _sounds.value = loadSounds() }
        schedule()
    }

    fun update(transform: (AlarmSettings) -> AlarmSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        save(next)
        schedule()
    }

    fun nextSound() {
        val list = _sounds.value
        if (list.isEmpty()) return
        val index = list.indexOfFirst { it.uri == _settings.value.soundUri }
        val sound = list[(index + 1) % list.size]
        update { it.copy(soundUri = sound.uri, soundTitle = sound.title) }
    }

    /** Звонок, на котором сейчас идёт рассвет (у «отложить» рассвета нет). */
    fun sunriseTrigger(): Long? = _scheduled.value?.takeIf { _settings.value.sunrise && it != snoozeUntil }

    /** Каждую секунду из экрана и из AlarmManager: пора ли звонить. */
    fun tick(now: Long = System.currentTimeMillis()) {
        val due = _scheduled.value ?: return
        if (now < due || _ringing.value) return
        if (now - due < STALE_MS) ring()
        if (snoozeUntil == due) snoozeUntil = null
        schedule(now)
    }

    fun snooze() {
        stopRinging()
        snoozeUntil = System.currentTimeMillis() + SNOOZE_MS
        schedule()
    }

    fun dismiss() {
        stopRinging()
        snoozeUntil = null
        schedule()
    }

    fun schedule(now: Long = System.currentTimeMillis()) {
        val zone = ZoneId.systemDefault()
        val alarm = _settings.value.next(Instant.ofEpochMilli(now).atZone(zone))?.toInstant()?.toEpochMilli()
        val next = listOfNotNull(alarm, snoozeUntil?.takeIf { it > now }).minOrNull()
        _scheduled.value = next
        store.edit {
            putLong(KEY_SCHEDULED, next ?: 0)
            putLong(KEY_SNOOZE, snoozeUntil ?: 0)
        }

        val manager = context.getSystemService(AlarmManager::class.java)
        val ring = ringIntent()
        if (next == null) {
            manager.cancel(ring)
            return
        }
        manager.setAlarmClock(AlarmManager.AlarmClockInfo(next, showIntent()), ring)
    }

    private fun ring() {
        _ringing.value = true
        ringer.start(_settings.value.soundUri)
        autoStop?.cancel()
        autoStop = scope.launch {
            delay(RING_LIMIT_MS)
            if (_ringing.value) dismiss()
        }
    }

    private fun stopRinging() {
        autoStop?.cancel()
        ringer.stop()
        _ringing.value = false
    }

    private fun ringIntent(): PendingIntent = PendingIntent.getActivity(
        context, REQUEST_RING,
        Intent(context, MainActivity::class.java).setAction(ACTION_RING).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun showIntent(): PendingIntent = PendingIntent.getActivity(
        context, REQUEST_SHOW,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun load(): AlarmSettings = AlarmSettings(
        enabled = store.getBoolean("enabled", true),
        minutes = store.getInt("minutes", 450),
        days = runCatching { AlarmDays.valueOf(store.getString("days", null) ?: "") }.getOrDefault(AlarmDays.WEEKDAYS),
        sunrise = store.getBoolean("sunrise", true),
        soundUri = store.getString("sound_uri", null),
        soundTitle = store.getString("sound_title", null),
    )

    private fun save(settings: AlarmSettings) = store.edit {
        putBoolean("enabled", settings.enabled)
        putInt("minutes", settings.minutes)
        putString("days", settings.days.name)
        putBoolean("sunrise", settings.sunrise)
        putString("sound_uri", settings.soundUri)
        putString("sound_title", settings.soundTitle)
    }

    private fun loadSounds(): List<Sound> = runCatching {
        val manager = RingtoneManager(context).apply { setType(RingtoneManager.TYPE_ALARM) }
        val cursor = manager.cursor
        buildList {
            while (cursor.moveToNext()) {
                add(Sound(cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX), manager.getRingtoneUri(cursor.position).toString()))
            }
        }
    }.getOrDefault(emptyList())

    companion object {
        const val ACTION_RING = "org.sleepycoffee.deskclock.RING"
        private const val REQUEST_RING = 1
        private const val REQUEST_SHOW = 2
        private const val KEY_SCHEDULED = "scheduled"
        private const val KEY_SNOOZE = "snooze"
        private const val SNOOZE_MS = 10 * 60 * 1000L
        /** Телефон был выключен в момент звонка — через час звонить уже незачем. */
        private const val STALE_MS = 60 * 60 * 1000L
        private const val RING_LIMIT_MS = 10 * 60 * 1000L
    }
}
