package com.fitlens.ai.archive

import org.junit.Assert.*
import org.junit.Test

class PairingDeviceTest {
    @Test fun brokerResponseOnAndroidRuntime() {
        val token = "aB_9-".repeat(8) + "xyz"
        val body = """{"version":1,"reader_token":"$token","timezone":"Europe/Sofia","expires_at":"2099-01-01T00:00:00.123456Z"}"""
        val connection = grant("https://pair.example", body)
        assertTrue(connection.token == token && connection.requireVpn)
    }
}
