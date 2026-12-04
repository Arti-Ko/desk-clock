package org.sleepycoffee.deskclock

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.sleepycoffee.deskclock.alarm.AlarmRepo
import org.sleepycoffee.deskclock.alarm.Chime
import org.sleepycoffee.deskclock.data.Prefs
import org.sleepycoffee.deskclock.link.LinkClient
import org.sleepycoffee.deskclock.media.GifRepo
import org.sleepycoffee.deskclock.media.NoteOutbox
import org.sleepycoffee.deskclock.media.Recorder
import org.sleepycoffee.deskclock.weather.WeatherRepo
import java.io.File

/** Всё, что живёт столько же, сколько процесс: связь с Маком не рвётся при пересоздании экрана. */
class AppGraph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val prefs = Prefs(app)
    val gifs = GifRepo(File(app.filesDir, "gif"))
    val outbox = NoteOutbox(File(app.filesDir, "notes"))
    val recorder = Recorder(app, outbox)
    val link = LinkClient(app, prefs, gifs, outbox, scope)
    val weather = WeatherRepo(prefs, scope)
    val alarms = AlarmRepo(app, scope)
    val chime = Chime()

    fun start() {
        link.start()
        weather.start()
        alarms.start()
    }
}

class DeskClockApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        graph.start()
    }
}
