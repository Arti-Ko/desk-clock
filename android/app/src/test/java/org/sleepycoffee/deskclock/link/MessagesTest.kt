package org.sleepycoffee.deskclock.link

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagesTest {
    /** Снимок ровно в том виде, в каком его прислал DeskClock на Маке 21.10.2026. */
    private val snapshot = """
        {"at":1792590063898,"claude":{"project":"mac","since":1792590028405,"state":"working"},
         "event":{"end":1792591200000,"start":1792587600000,"title":"Синх по гигапротоколу"},"gif":null,
         "music":{"app":"Dia","artist":"DeaDem","at":1792588498000,"duration":2966.141,"elapsed":332.833081,
         "playing":false,"title":"Я НЕ ОЖИДАЛ ТАКОГО ОТ ЭТИХ КРЕСТЬЯН!"},"reminders":0,"t":"state","telegram":58,
         "vpn":{"ms":23,"name":"NL"}}
    """.trimIndent()

    @Test
    fun `state from the Mac is parsed field by field`() {
        val state = (MacMessage.parse(snapshot, receivedAt = 1_000) as MacMessage.StateUpdate).state
        assertEquals(Claude.State.WORKING, state.claude.state)
        assertEquals("mac", state.claude.project)
        assertEquals("Синх по гигапротоколу", state.event?.title)
        assertEquals("Dia", state.music?.app)
        assertEquals(false, state.music?.playing)
        assertEquals(0, state.reminders)
        assertEquals(58, state.telegram)
        assertEquals(23, state.vpn?.ms)
        assertNull(state.gif)
    }

    @Test
    fun `mac time follows the phone clock from the moment of receipt`() {
        val state = (MacMessage.parse(snapshot, receivedAt = 1_000) as MacMessage.StateUpdate).state
        assertEquals(1792590063898 + 5_000, state.macNow(6_000))
    }

    @Test
    fun `waiting request keeps everything needed for the buttons`() {
        val text = """{"t":"state","at":10,"claude":{"state":"waiting","project":"clock","since":5,
            "request":{"id":"R1","kind":"permission","tool":"Bash","title":"Выполнить команду?","detail":"ls","canAnswer":true}}}"""
        val claude = (MacMessage.parse(text, 0) as MacMessage.StateUpdate).state.claude
        assertEquals(Claude.State.WAITING, claude.state)
        assertEquals("R1", claude.request?.id)
        assertTrue(claude.request?.canAnswer == true)
    }

    @Test
    fun `playing track keeps running and stops at its end`() {
        val music = Music("Song", "Band", null, playing = true, elapsed = 10.0, duration = 20.0, at = 1_000)
        assertEquals(15.0, music.position(6_000), 0.001)
        assertEquals(20.0, music.position(60_000), 0.001)
        assertEquals(10.0, music.copy(playing = false).position(60_000), 0.001)
    }

    @Test
    fun `small messages and garbage`() {
        assertEquals(MacMessage.Welcome("MacBook", null), MacMessage.parse("""{"t":"welcome","mac":"MacBook"}""", 0))
        assertEquals(
            MacMessage.Welcome("PC", "win-1"),
            MacMessage.parse("""{"t":"welcome","mac":"PC","id":"win-1","os":"windows"}""", 0),
        )
        assertEquals(
            MacMessage.Paired("0123456789abcdef0123", "mac-1", "MacBook"),
            MacMessage.parse("""{"t":"paired","token":"0123456789abcdef0123","id":"mac-1","mac":"MacBook"}""", 0),
        )
        // Короткий ключ — не ключ.
        assertEquals(null, MacMessage.parse("""{"t":"paired","token":"abc"}""", 0))
        assertEquals(MacMessage.Denied, MacMessage.parse("""{"t":"denied"}""", 0))
        assertEquals(MacMessage.Gif(null, "gif", 0), MacMessage.parse("""{"t":"gif","sha":null}""", 0))
        assertEquals(MacMessage.NoteSaved("n1", null), MacMessage.parse("""{"t":"noteSaved","id":"n1","text":null}""", 0))
        assertEquals(MacMessage.Result("r", true), MacMessage.parse("""{"t":"result","id":"r","ok":true}""", 0))
        assertNull(MacMessage.parse("не json", 0))
        assertNull(MacMessage.parse("""{"t":"state"}""", 0))
        assertNull(MacMessage.parse("""{"t":"reboot"}""", 0))
    }

    @Test
    fun `phone messages follow the protocol`() {
        val hello = Json.parseToJsonElement(PhoneMessages.hello("tok", "Redmi 9T", "0.1.0", null)).jsonObject
        assertEquals("hello", hello["t"]?.jsonPrimitive?.content)
        assertEquals("null", hello["gif"].toString())
        val answer = Json.parseToJsonElement(PhoneMessages.claude("R1", allow = false)).jsonObject
        assertEquals("deny", answer["choice"]?.jsonPrimitive?.content)
        val media = Json.parseToJsonElement(PhoneMessages.media(MediaCommand.PREV)).jsonObject
        assertEquals("prev", media["cmd"]?.jsonPrimitive?.content)
    }

    @Test
    fun `reconnect pauses grow and stop at thirty seconds`() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 30_000L, 30_000L), (0..6).map(Backoff::delayMs))
        assertEquals(1_000L, Backoff.delayMs(-1))
    }

    @Test
    fun pairRequestCarriesCode() {
        val json = PhoneMessages.pair("Redmi 9T", "0427", "0.2.0")
        assertEquals("""{"t":"pair","device":"Redmi 9T","code":"0427","app":"0.2.0"}""", json)
    }
}
