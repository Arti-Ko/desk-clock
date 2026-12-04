package org.sleepycoffee.deskclock

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.sleepycoffee.deskclock.alarm.AlarmDays
import org.sleepycoffee.deskclock.alarm.AlarmSettings
import org.sleepycoffee.deskclock.link.Claude
import org.sleepycoffee.deskclock.link.MediaCommand
import org.sleepycoffee.deskclock.media.Recorder

class ClockViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as DeskClockApp).graph

    /** Секундный тик, выровненный по границе секунды — двоеточие мигает ровно. */
    val now: StateFlow<Long> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(TICK_MS - System.currentTimeMillis() % TICK_MS)
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, System.currentTimeMillis())

    val link = graph.link.status
    val pairing = graph.link.pairing
    val computers = graph.link.computers

    /** Обучение: номер шага или null. При первом запуске открывается само. */
    private val _tourStep = MutableStateFlow(if (graph.prefs.tourDone) null else 0)
    val tourStep: StateFlow<Int?> = _tourStep.asStateFlow()
    val tour get() = org.sleepycoffee.deskclock.ui.Tour.steps(paired = graph.prefs.token != null)

    /** Экран «Подключить компьютер». Без пары открывается сам — после обучения. */
    private val _pairOpen = MutableStateFlow(graph.prefs.token == null && graph.prefs.tourDone)
    val pairOpen: StateFlow<Boolean> = _pairOpen.asStateFlow()
    val pairedName: String? get() = graph.prefs.hostName
    val mac = graph.link.state
    val weather = graph.weather.weather
    val recording = graph.recorder.state
    val pendingNotes: StateFlow<Int> = graph.outbox.pending.map { it.size }
        .stateIn(viewModelScope, SharingStarted.Eagerly, graph.outbox.pending.value.size)
    val gif = graph.gifs.current
    val alarm = graph.alarms.settings
    val scheduled = graph.alarms.scheduled
    val ringing = graph.alarms.ringing

    /** 0..1 — насколько разгорелся рассвет; во время звонка — полная яркость. */
    val sunrise: StateFlow<Float> = combine(now, ringing) { time, isRinging ->
        if (isRinging) 1f else AlarmSettings.sunriseLevel(graph.alarms.sunriseTrigger(), time)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0f)

    private val _answered = MutableStateFlow<Set<String>>(emptySet())
    /** Запросы Claude, на которые уже ответили с часов: кнопки гаснут, пока Мак не обновит снимок. */
    val answered: StateFlow<Set<String>> = _answered.asStateFlow()

    init {
        viewModelScope.launch {
            now.collect { time ->
                graph.alarms.tick(time)
                val saved = recording.value as? Recorder.State.Saved
                if (saved != null && time - saved.at > SAVED_BANNER_MS) graph.recorder.clearSaved()
            }
        }
        viewModelScope.launch {
            // Пара удалась — через мгновение закрываем экран, чтобы было видно «Подключено».
            graph.link.pairing.collect { state ->
                if (state is org.sleepycoffee.deskclock.link.LinkClient.Pairing.Done && _pairOpen.value) {
                    delay(PAIRED_CLOSE_MS)
                    closePairing()
                }
            }
        }
        viewModelScope.launch {
            var previous: Claude.State? = null
            mac.map { it?.claude?.state }.distinctUntilChanged().collect { state ->
                if (state == Claude.State.DONE && (previous == Claude.State.WORKING || previous == Claude.State.WAITING)) graph.chime.done()
                if (state == Claude.State.WAITING && previous != null && previous != Claude.State.WAITING) graph.chime.attention()
                previous = state
            }
        }
    }

    fun answer(id: String, allow: Boolean) {
        if (graph.link.answerClaude(id, allow)) _answered.update { it + id }
    }

    fun startTour() {
        _pairOpen.value = false
        _tourStep.value = 0
    }

    fun nextTourStep() {
        val step = _tourStep.value ?: return
        if (step + 1 < tour.size) _tourStep.value = step + 1 else finishTour()
    }

    /** Пропустили или прошли: больше сам не появится; без пары дальше — экран подключения. */
    fun finishTour() {
        graph.prefs.tourDone = true
        _tourStep.value = null
        if (graph.prefs.token == null) openPairing()
    }

    fun openPairing() {
        graph.link.clearPairingResult()
        _pairOpen.value = true
    }

    fun closePairing() {
        graph.link.cancelPairing()
        graph.link.clearPairingResult()
        _pairOpen.value = false
    }

    fun pair(host: String, port: Int, name: String) = graph.link.pair(host, port, name)

    fun cancelPairing() = graph.link.cancelPairing()

    fun media(command: MediaCommand) {
        graph.link.media(command)
    }

    fun toggleRecording() = graph.recorder.toggle()

    fun shiftAlarm(minutes: Int) = graph.alarms.update { it.shifted(minutes) }

    fun setDays(days: AlarmDays) = graph.alarms.update { it.copy(days = days) }

    fun toggleSunrise() = graph.alarms.update { it.copy(sunrise = !it.sunrise) }

    fun toggleAlarm() = graph.alarms.update { it.copy(enabled = !it.enabled) }

    fun nextSound() = graph.alarms.nextSound()

    fun snooze() = graph.alarms.snooze()

    fun dismiss() = graph.alarms.dismiss()

    private companion object {
        const val TICK_MS = 1_000L
        const val SAVED_BANNER_MS = 4_000L
        const val PAIRED_CLOSE_MS = 1_500L
    }
}
