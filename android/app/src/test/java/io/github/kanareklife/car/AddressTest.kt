package io.github.kanareklife.car

import io.github.kanareklife.car.data.address
import org.junit.Assert.assertEquals
import org.junit.Test

class AddressTest {
    @Test
    fun addsHttps() {
        assertEquals("https://car.example.com", address(" car.example.com/ "))
        assertEquals("http://localhost:8088", address("http://localhost:8088"))
        assertEquals("", address(" "))
    }
}
