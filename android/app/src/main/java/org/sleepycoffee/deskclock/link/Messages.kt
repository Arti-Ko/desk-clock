package org.sleepycoffee.deskclock.link

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull

/** Снимок с Мака (docs/protocol.md). Время — миллисекунды по часам Мака. */
data class MacState(
    val at: Long,
    /** Когда снимок пришёл — по часам телефона; так мы узнаём сдвиг между часами. */
    val receivedAt: Long,
    val claude: Claude,
    val music: Music?,
    val event: Event?,
    val reminders: Int?,
    val vpn: Vpn?,
    val telegram: Int?,
    val gif: GifRef?,
) {
    /** «Сейчас» по часам Мака: все его отметки времени сравниваются с этим. */
    fun macNow(phoneNow: Long): Long = at + (phoneNow - receivedAt)
}

data class Claude(
    val state: State,
    val project: String?,
    val since: Long?,
    val message: String?,
    val request: Request?,
) {
    enum class State { OFFLINE, IDLE, WORKING, WAITING, DONE }

    data class Request(
        val id: String,
        val kind: String,
        val tool: String,
        val title: String,
        val detail: String,
        val canAnswer: Boolean,
    )
}

data class Music(
    val title: String,
    val artist: String,
    val app: String?,
    val playing: Boolean,
    val elapsed: Double,
    val duration: Double?,
    val at: Long,
) {
    /** Позиция сейчас: пока играет, досчитываем от момента измерения. */
    fun position(macNow: Long): Double {
        val raw = if (playing) elapsed + (macNow - at) / 1000.0 else elapsed
        val upper = duration ?: Double.MAX_VALUE
        return raw.coerceIn(0.0, upper)
    }
}

data class Event(val title: String, val start: Long, val end: Long)

data class Vpn(val name: String, val ms: Int?)

data class GifRef(val sha: String, val name: String)

/** Что может прийти с Мака. */
sealed interface MacMessage {
    /** [id] — постоянный адрес компьютера (у старых DeskClock его нет). */
    data class Welcome(val mac: String, val id: String?) : MacMessage
    /** Компьютер подтвердил пару: ключ запоминаем, соединение дальше работает как после hello. */
    data class Paired(val token: String, val id: String?, val mac: String) : MacMessage
    data object Denied : MacMessage
    data class StateUpdate(val state: MacState) : MacMessage
    /** sha == null — гифку убрали; иначе следующий двоичный кадр размером [size]. */
    data class Gif(val sha: String?, val name: String, val size: Int) : MacMessage
    data class NoteSaved(val id: String, val text: String?) : MacMessage
    data class Result(val id: String, val ok: Boolean) : MacMessage

    companion object {
        fun parse(text: String, receivedAt: Long): MacMessage? {
            val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
            return when (root.string("t")) {
                "welcome" -> Welcome(root.string("mac") ?: "Мак", root.string("id"))
                "paired" -> root.string("token")?.takeIf { it.length >= 16 }
                    ?.let { Paired(it, root.string("id"), root.string("mac") ?: "Компьютер") }
                "denied" -> Denied
                "state" -> parseState(root, receivedAt)?.let(::StateUpdate)
                "gif" -> Gif(root.string("sha"), root.string("name") ?: "gif", root.int("size") ?: 0)
                "noteSaved" -> root.string("id")?.let { NoteSaved(it, root.string("text")) }
                "result" -> root.string("id")?.let { Result(it, root.bool("ok") ?: false) }
                else -> null
            }
        }

        private fun parseState(root: JsonObject, receivedAt: Long): MacState? {
            val at = root.long("at") ?: return null
            return MacState(
                at = at,
                receivedAt = receivedAt,
                claude = root.obj("claude")?.let(::parseClaude) ?: Claude(Claude.State.OFFLINE, null, null, null, null),
                music = root.obj("music")?.let(::parseMusic),
                event = root.obj("event")?.let { event ->
                    val start = event.long("start") ?: return@let null
                    Event(event.string("title") ?: "Без названия", start, event.long("end") ?: start)
                },
                reminders = root.int("reminders"),
                vpn = root.obj("vpn")?.let { Vpn(it.string("name") ?: "VPN", it.int("ms")) },
                telegram = root.int("telegram"),
                gif = root.obj("gif")?.let { gif -> gif.string("sha")?.let { GifRef(it, gif.string("name") ?: "gif") } },
            )
        }

        private fun parseClaude(claude: JsonObject): Claude {
            val state = when (claude.string("state")) {
                "idle" -> Claude.State.IDLE
                "working" -> Claude.State.WORKING
                "waiting" -> Claude.State.WAITING
                "done" -> Claude.State.DONE
                else -> Claude.State.OFFLINE
            }
            val request = claude.obj("request")?.let { request ->
                request.string("id")?.let { id ->
                    Claude.Request(
                        id = id,
                        kind = request.string("kind") ?: "permission",
                        tool = request.string("tool") ?: "",
                        title = request.string("title") ?: "Claude ждёт ответа",
                        detail = request.string("detail") ?: "",
                        canAnswer = request.bool("canAnswer") ?: false,
                    )
                }
            }
            return Claude(state, claude.string("project"), claude.long("since"), claude.string("message"), request)
        }

        private fun parseMusic(music: JsonObject): Music? {
            val title = music.string("title")?.takeIf { it.isNotBlank() } ?: return null
            return Music(
                title = title,
                artist = music.string("artist") ?: "",
                app = music.string("app"),
                playing = music.bool("playing") ?: false,
                elapsed = music.double("elapsed") ?: 0.0,
                duration = music.double("duration")?.takeIf { it > 0 },
                at = music.long("at") ?: 0,
            )
        }
    }
}

/** Что телефон шлёт Маку. */
object PhoneMessages {
    fun hello(token: String, device: String, app: String, gifSha: String?): String = buildJsonObject {
        put("t", "hello")
        put("token", token)
        put("device", device)
        put("app", app)
        put("gif", gifSha?.let(::JsonPrimitive) ?: JsonNull)
    }.toString()

    fun pair(device: String, code: String, app: String): String = buildJsonObject {
        put("t", "pair")
        put("device", device)
        put("code", code)
        put("app", app)
    }.toString()

    fun claude(id: String, allow: Boolean): String = buildJsonObject {
        put("t", "claude")
        put("id", id)
        put("choice", if (allow) "allow" else "deny")
    }.toString()

    fun media(command: MediaCommand): String = buildJsonObject {
        put("t", "media")
        put("cmd", command.wire)
    }.toString()

    fun note(id: String, created: Long, seconds: Double, size: Int): String = buildJsonObject {
        put("t", "note")
        put("id", id)
        put("created", created)
        put("seconds", seconds)
        put("size", size)
    }.toString()
}

enum class MediaCommand(val wire: String) { TOGGLE("toggle"), NEXT("next"), PREV("prev") }

private fun JsonObject.primitive(key: String): JsonPrimitive? = (get(key) as? JsonPrimitive)?.takeUnless { it is JsonNull }
private fun JsonObject.string(key: String): String? = primitive(key)?.contentOrNull
private fun JsonObject.long(key: String): Long? = primitive(key)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
private fun JsonObject.int(key: String): Int? = primitive(key)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() }
private fun JsonObject.double(key: String): Double? = primitive(key)?.doubleOrNull
private fun JsonObject.bool(key: String): Boolean? = primitive(key)?.booleanOrNull
private fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject
