package org.sleepycoffee.deskclock.link

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.sleepycoffee.deskclock.BuildConfig
import org.sleepycoffee.deskclock.data.Prefs
import org.sleepycoffee.deskclock.media.GifRepo
import org.sleepycoffee.deskclock.media.NoteOutbox
import java.util.concurrent.TimeUnit

/**
 * Постоянная связь с Маком. Порядок поиска: кабель (adb reverse на 127.0.0.1),
 * Bonjour в Wi-Fi, адрес из настройки, последний удачный. Обрыв — сразу новая попытка,
 * дальше паузы растут до 30 с; смена сети и находка по Bonjour будят цикл раньше.
 */
class LinkClient(
    private val context: Context,
    private val prefs: Prefs,
    private val gifs: GifRepo,
    private val outbox: NoteOutbox,
    private val scope: CoroutineScope,
) {
    sealed interface Status {
        data object NotPaired : Status
        data class Searching(val attempt: Int) : Status
        data class Connected(val mac: String, val via: String) : Status
        data object Denied : Status
    }

    private data class Target(val host: String, val port: Int, val via: String)

    private enum class Outcome { WELCOMED, DENIED, FAILED }

    private sealed interface Event {
        data object Open : Event
        data class Text(val text: String) : Event
        data class Binary(val bytes: ByteString) : Event
        data object Closed : Event
    }

    private val _status = MutableStateFlow<Status>(if (prefs.token == null) Status.NotPaired else Status.Searching(0))
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _state = MutableStateFlow<MacState?>(null)
    val state: StateFlow<MacState?> = _state.asStateFlow()

    private val _results = MutableSharedFlow<MacMessage.Result>(extraBufferCapacity = 8)
    val results: SharedFlow<MacMessage.Result> = _results.asSharedFlow()

    private val client = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(PING_INTERVAL_S, TimeUnit.SECONDS)
        .build()
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private val finder = MacFinder(context) { kick.trySend(Unit) }

    @Volatile private var socket: WebSocket? = null
    /** Заметки, отправленные в этом соединении: ждём noteSaved, повторно не шлём. */
    private val sentNotes = mutableSetOf<String>()

    fun start() {
        finder.start()
        context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    kick.trySend(Unit)
                }

                override fun onLost(network: Network) {
                    socket?.cancel()
                }
            },
        )
        scope.launch { loop() }
        scope.launch { outbox.pending.collect { flushNotes() } }
    }

    /** Новые ключ или адрес из настройки: рвём текущее соединение и ищем заново. */
    fun reconfigure() {
        socket?.cancel()
        kick.trySend(Unit)
    }

    fun answerClaude(id: String, allow: Boolean): Boolean = send(PhoneMessages.claude(id, allow))

    fun media(command: MediaCommand): Boolean = send(PhoneMessages.media(command))

    private fun send(text: String): Boolean = socket?.send(text) ?: false

    private suspend fun loop() {
        var attempt = 0
        while (currentCoroutineContext().isActive) {
            val token = prefs.token
            if (token == null) {
                _status.value = Status.NotPaired
                kick.receive()
                continue
            }
            var outcome = Outcome.FAILED
            for (target in candidates()) {
                outcome = session(target, token)
                if (outcome != Outcome.FAILED) break
            }
            when (outcome) {
                Outcome.WELCOMED -> attempt = 0
                Outcome.DENIED -> {
                    _status.value = Status.Denied
                    withTimeoutOrNull(DENIED_RETRY_MS) { kick.receive() }
                }
                Outcome.FAILED -> {
                    _status.value = Status.Searching(attempt)
                    withTimeoutOrNull(Backoff.delayMs(attempt)) { kick.receive() }
                    attempt++
                }
            }
        }
    }

    private fun candidates(): List<Target> {
        val wifi = finder.hosts.map { Target(it.address, it.port, "Wi-Fi") } +
            listOfNotNull(prefs.manualHost, prefs.lastHost).map { Target(it, Prefs.PORT, "Wi-Fi") }
        return (listOf(Target(LOOPBACK, Prefs.PORT, "USB")) + wifi).distinctBy { it.host to it.port }
    }

    private suspend fun session(target: Target, token: String): Outcome {
        val events = Channel<Event>(Channel.UNLIMITED)
        val url = HttpUrl.Builder().scheme("http").host(target.host).port(target.port).build()
        val ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                events.trySend(Event.Open)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                events.trySend(Event.Text(text))
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                events.trySend(Event.Binary(bytes))
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(NORMAL_CLOSE, null)
                events.trySend(Event.Closed)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                events.trySend(Event.Closed)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                events.trySend(Event.Closed)
            }
        })

        var welcomed = false
        var pendingGif: MacMessage.Gif? = null
        try {
            if (withTimeoutOrNull(OPEN_TIMEOUT_MS) { events.receive() } != Event.Open) return Outcome.FAILED
            ws.send(PhoneMessages.hello(token, deviceName(), BuildConfig.VERSION_NAME, gifs.current.value?.sha))
            for (event in events) {
                when (event) {
                    is Event.Text -> when (val message = MacMessage.parse(event.text, System.currentTimeMillis())) {
                        is MacMessage.Welcome -> {
                            welcomed = true
                            synchronized(sentNotes) { sentNotes.clear() }
                            socket = ws
                            _status.value = Status.Connected(message.mac, target.via)
                            if (target.via != "USB") prefs.lastHost = target.host
                            flushNotes()
                        }
                        MacMessage.Denied -> return Outcome.DENIED
                        is MacMessage.StateUpdate -> _state.value = message.state
                        is MacMessage.Gif -> if (message.sha == null) gifs.clear() else pendingGif = message
                        is MacMessage.NoteSaved -> outbox.remove(message.id)
                        is MacMessage.Result -> _results.tryEmit(message)
                        null -> Unit
                    }
                    is Event.Binary -> {
                        val gif = pendingGif
                        pendingGif = null
                        val sha = gif?.sha
                        if (sha != null && event.bytes.size == gif.size) gifs.save(sha, gif.name, event.bytes.toByteArray())
                    }
                    Event.Closed -> break
                    Event.Open -> Unit
                }
            }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            Log.w(TAG, "сессия оборвалась", error)
        } finally {
            if (socket === ws) socket = null
            ws.cancel()
            events.close()
        }
        return if (welcomed) Outcome.WELCOMED else Outcome.FAILED
    }

    private fun flushNotes() {
        val ws = socket ?: return
        for (note in outbox.pending.value) {
            val fresh = synchronized(sentNotes) { sentNotes.add(note.id) }
            if (!fresh) continue
            val bytes = runCatching { note.audio.readBytes() }.getOrNull() ?: continue
            ws.send(PhoneMessages.note(note.id, note.created, note.seconds, bytes.size))
            ws.send(bytes.toByteString())
        }
    }

    private fun deviceName(): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            ?: "${Build.MANUFACTURER} ${Build.MODEL}"

    private companion object {
        const val TAG = "DeskClock"
        const val LOOPBACK = "127.0.0.1"
        const val CONNECT_TIMEOUT_S = 4L
        const val PING_INTERVAL_S = 15L
        const val OPEN_TIMEOUT_MS = 6_000L
        const val DENIED_RETRY_MS = 30_000L
        const val NORMAL_CLOSE = 1000
    }
}
