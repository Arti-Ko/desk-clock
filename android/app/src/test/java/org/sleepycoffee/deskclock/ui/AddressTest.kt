package org.sleepycoffee.deskclock.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressTest {
    @Test
    fun `адрес без порта получает порт DeskClock`() {
        assertEquals("192.168.1.5" to 47800, parseAddress(" 192.168.1.5 "))
    }

    @Test
    fun `порт можно указать`() {
        assertEquals("10.0.0.2" to 48000, parseAddress("10.0.0.2:48000"))
        assertEquals("desktop-pc.local" to 47800, parseAddress("desktop-pc.local"))
    }

    @Test
    fun `кривые адреса отбрасываются`() {
        assertNull(parseAddress(""))
        assertNull(parseAddress("300.1.1.1"))
        assertNull(parseAddress("1.2.3"))
        assertNull(parseAddress("10.0.0.2:99999"))
        assertNull(parseAddress("http://10.0.0.2"))
        assertNull(parseAddress("10.0.0.2:"))
    }
}
