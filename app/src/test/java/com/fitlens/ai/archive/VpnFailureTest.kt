package com.fitlens.ai.archive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import javax.net.SocketFactory

class VpnFailureTest {
    private fun network(listener: () -> AutoCloseable) = object : ArchiveVpn {
        override val sockets: SocketFactory get() = SocketFactory.getDefault()
        override fun resolve(host: String) = error("No request expected")
        override fun usable(destination: InetAddress?) = true
        override fun watch(lost: () -> Unit) = listener()
    }

    @Test fun registrationFailureBlocksBeforeAnyRead() = runBlocking {
        val failure = runCatching {
            withArchiveVpn(OkHttpClient(), network { throw SecurityException() }, "archive.invalid") {
                fail("No read may start")
            }
        }.exceptionOrNull() as Problem
        assertEquals(Status.VPN, failure.status)
    }

    @Test fun cleanupFailureDoesNotMaskCancellation() = runBlocking {
        val failure = runCatching {
            withArchiveVpn(OkHttpClient(), network { AutoCloseable { throw IllegalArgumentException() } }, "archive.invalid") {
                throw CancellationException()
            }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }
}
