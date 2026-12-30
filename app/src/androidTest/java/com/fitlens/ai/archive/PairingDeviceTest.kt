package com.fitlens.ai.archive

import org.junit.Assert.*
import org.junit.Test
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant

class PairingDeviceTest {
    @Test fun brokerResponseOnAndroidRuntime() {
        val token = "aB_9-".repeat(8) + "xyz"
        val body = """{"version":1,"reader_token":"$token","timezone":"Europe/Sofia","expires_at":"2099-01-01T00:00:00.123456Z"}"""
        val connection = grant("https://pair.example", body)
        assertTrue(connection.token == token && connection.requireVpn)
        assertEquals(Instant.parse("2099-01-01T00:00:00.123456Z"), connection.deadline)

        // Isolate the encrypted file from any configured reader.
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = java.nio.file.Files.createTempDirectory(target.cacheDir.toPath(), "pair").toFile()
        val context = object : android.content.ContextWrapper(target) {
            override fun getNoBackupFilesDir() = directory
        }
        val store = ArchiveStore(context)
        check(store.read() == null)
        store.write(connection)
        val restored = requireNotNull(ArchiveStore(context).read())
        assertEquals(connection.deadline, restored.deadline)
        assertTrue(restored.requireVpn && restored.token == token)
        assertThrows(Problem::class.java) {
            store.write(Connection("https://pair.example", token, "UTC", true, Instant.EPOCH))
        }
        assertEquals(connection.deadline, ArchiveStore(context).read()?.deadline)
    }
}
