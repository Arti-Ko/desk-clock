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
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Постоянная связь с компьютером (Мак или Windows). Порядок поиска: кабель (adb reverse на 127.0.0.1),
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

    /** Экран «Подключить компьютер»: код на телефоне ждёт подтверждения на компьютере. */
    sealed interface Pairing {
        data object Idle : Pairing
        data class Waiting(val name: String, val code: String) : Pairing
        data class Done(val name: String) : Pairing
        data class Failed(val name: String, val reason: String) : Pairing
    }

    private data class Target(val host: String, val port: Int, val via: String)

    private data class PairRequest(val target: Target, val name: String, val code: String)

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

    private val _pairing = MutableStateFlow<Pairing>(Pairing.Idle)
    val pairing: StateFlow<Pairing> = _pairing.asStateFlow()

    private val _results = MutableSharedFlow<MacMessage.Result>(extraBufferCapacity = 8)
    val results: SharedFlow<MacMessage.Result> = _results.asSharedFlow()

    private val client = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(PING_INTERVAL_S, TimeUnit.SECONDS)
        .build()
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private val finder = MacFinder(context) { kick.trySend(Unit) }

    /** Найденные в Wi-Fi компьютеры — для экрана пары. */
    val computers: StateFlow<Map<String, MacFinder.Host>> get() = finder.found

    @Volatile private var socket: WebSocket? = null
    /** Сокет, который сейчас открывается или открыт, — чтобы просьба о паре могла его оборвать. */
    @Volatile private var opening: WebSocket? = null
    @Volatile private var pairRequest: PairRequest? = null
    private val random = SecureRandom()
    /** Заметки, отправленные в этом соединении: ждём noteSaved, повторно не шлём. */
    private val sentNotes = mutableSetOf<String>()

    fun start() {
        startDiscovery()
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
        startDiscovery()
        opening?.cancel()
        kick.trySend(Unit)
    }

    /** Android 17+: до разрешения на локальную сеть Bonjour показал бы системный выбор устройства. */
    private fun startDiscovery() {
        if (LocalNetwork.isGranted(context)) finder.start()
    }

    /**
     * Попросить пару у компьютера по адресу [host]. Телефон показывает код, компьютер — окно
     * с тем же кодом; человек подтверждает там. Текущее соединение рвётся.
     */
    fun pair(host: String, port: Int, name: String) {
        val code = "%04d".format(random.nextInt(PAIR_CODES))
        val via = if (host == LOOPBACK) "USB" else "Wi-Fi"
        pairRequest = PairRequest(Target(host, port, via), name, code)
        _pairing.value = Pairing.Waiting(name, code)
        reconfigure()
    }

    fun cancelPairing() {
        val pending = pairRequest
        pairRequest = null
        if (_pairing.value is Pairing.Waiting) {
            _pairing.value = Pairing.Idle
            if (pending == null) reconfigure()
        }
    }

    fun clearPairingResult() {
        if (_pairing.value !is Pairing.Waiting) _pairing.value = Pairing.Idle
    }

    fun answerClaude(id: String, allow: Boolean): Boolean = send(PhoneMessages.claude(id, allow))

    fun media(command: MediaCommand): Boolean = send(PhoneMessages.media(command))

    private fun send(text: String): Boolean = socket?.send(text) ?: false

    private suspend fun loop() {
        var attempt = 0
        while (currentCoroutineContext().isActive) {
            pairRequest?.let { request ->
                pairRequest = null
                if (runPairing(request)) attempt = 0
                continue
            }
            val token = prefs.token
            if (token == null) {
                _status.value = Status.NotPaired
                kick.receive()
                continue
            }
            // Отказ одного компьютера (чужой Мак в той же Wi-Fi) — не повод не пробовать остальные.
            var outcome = Outcome.FAILED
            var denied = false
            for (target in candidates()) {
                if (pairRequest != null) break
                outcome = session(target, Auth.Hello(token))
                if (outcome == Outcome.WELCOMED) break
                if (outcome == Outcome.DENIED) denied = true
            }
            when {
                pairRequest != null -> Unit
                outcome == Outcome.WELCOMED -> attempt = 0
                denied -> {
                    _status.value = Status.Denied
                    withTimeoutOrNull(DENIED_RETRY_MS) { kick.receive() }
                }
                else -> {
                    _status.value = Status.Searching(attempt)
                    withTimeoutOrNull(Backoff.delayMs(attempt)) { kick.receive() }
                    attempt++
                }
            }
        }
    }

    /** true — пара получилась и соединение уже отработало. */
    private suspend fun runPairing(request: PairRequest): Boolean {
        val outcome = session(request.target, Auth.Pair(request.code, request.name))
        val state = _pairing.value
        if (state is Pairing.Waiting && state.code == request.code) {
            _pairing.value = when {
                outcome == Outcome.DENIED -> Pairing.Failed(request.name, "Компьютер не подтвердил пару")
                !LocalNetwork.isGranted(context) ->
                    Pairing.Failed(request.name, "Нет доступа к локальной сети — разрешите его часам в настройках Android")
                else -> Pairing.Failed(request.name, "Компьютер не отвечает — проверьте, что DeskClock запущен и вы в одной сети")
            }
        }
        return outcome == Outcome.WELCOMED
    }

    private sealed interface Auth {
        data class Hello(val token: String) : Auth
        data class Pair(val code: String, val name: String) : Auth
    }

    private fun candidates(): List<Target> {
        // Ключ подходит только своему компьютеру: чужие в той же Wi-Fi не дёргаем.
        val mine = prefs.hostId
        val found = finder.hosts.filter { mine == null || it.id == null || it.id == mine }
        val wifi = found.map { Target(it.address, it.port, "Wi-Fi") } +
            listOfNotNull(prefs.manualHost, prefs.lastHost).map { Target(it, Prefs.PORT, "Wi-Fi") }
        return (listOf(Target(LOOPBACK, Prefs.PORT, "USB")) + wifi).distinctBy { it.host to it.port }
    }

    private suspend fun session(target: Target, auth: Auth): Outcome {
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
                Log.d(TAG, "${target.via} ${target.host}:${target.port} — ${t.javaClass.simpleName}: ${t.message}")
                events.trySend(Event.Closed)
            }
        })
        opening = ws

        var welcomed = false
        var pendingGif: MacMessage.Gif? = null
        try {
            if (withTimeoutOrNull(OPEN_TIMEOUT_MS) { events.receive() } != Event.Open) return Outcome.FAILED
            ws.send(
                when (auth) {
                    is Auth.Hello -> PhoneMessages.hello(auth.token, deviceName(), BuildConfig.VERSION_NAME, gifs.current.value?.sha)
                    is Auth.Pair -> PhoneMessages.pair(deviceName(), auth.code, BuildConfig.VERSION_NAME)
                },
            )
            for (event in events) {
                when (event) {
                    is Event.Text -> when (val message = MacMessage.parse(event.text, System.currentTimeMillis())) {
                        is MacMessage.Paired -> {
                            if (auth !is Auth.Pair) continue
                            remember(target, message.token, message.id, message.mac)
                            _pairing.value = Pairing.Done(message.mac)
                        }
                        is MacMessage.Welcome -> {
                            if (auth is Auth.Pair && prefs.token == null) return Outcome.FAILED
                            if (prefs.hostId == null) message.id?.let { prefs.hostId = it }
                            prefs.hostName = message.mac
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
            if (opening === ws) opening = null
            ws.cancel()
            events.close()
        }
        return if (welcomed) Outcome.WELCOMED else Outcome.FAILED
    }

    /** Новая пара заменяет старую целиком: другой компьютер — другой ключ и адрес. */
    private fun remember(target: Target, token: String, id: String?, name: String) {
        prefs.token = token
        prefs.hostId = id
        prefs.hostName = name
        if (target.via != "USB") {
            prefs.manualHost = target.host
            prefs.lastHost = target.host
        }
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
        const val PAIR_CODES = 10_000
    }
}
