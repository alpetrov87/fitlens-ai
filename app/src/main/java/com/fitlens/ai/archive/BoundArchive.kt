package com.fitlens.ai.archive

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean

/** One lease spans capabilities and history. No sockets or pending calls shared with other readers. */
internal suspend fun <T> withArchiveVpn(
    base: OkHttpClient,
    vpn: ArchiveVpn,
    host: String,
    block: suspend (OkHttpClient) -> T,
): T {
    val revoked = AtomicBoolean()
    val dispatcher = Dispatcher(base.dispatcher.executorService)
    val pool = ConnectionPool()
    fun revoke() {
        revoked.set(true)
        dispatcher.cancelAll()
    }
    fun valid(address: InetAddress? = null): Boolean {
        if (revoked.get()) return false
        return try {
            vpn.usable(address)
        } catch (_: SecurityException) {
            revoke()
            false
        } catch (_: IllegalStateException) {
            revoke()
            false
        }
    }
    var listener: AutoCloseable? = null
    try {
        listener = vpn.watch(::revoke)
        if (!valid()) throw Problem(Status.VPN)
        val client = base.newBuilder().dispatcher(dispatcher).connectionPool(pool)
            .proxy(Proxy.NO_PROXY).socketFactory(vpn.sockets)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    if (hostname != host || !valid()) throw UnknownHostException()
                    val addresses = try {
                        vpn.resolve(hostname).filter { valid(it) }
                    } catch (_: SecurityException) {
                        emptyList()
                    } catch (_: IllegalStateException) {
                        emptyList()
                    }
                    if (addresses.isEmpty()) {
                        revoke()
                        throw UnknownHostException()
                    }
                    return addresses
                }
            })
            .addNetworkInterceptor { chain ->
                // Recheck the actual peer immediately before OkHttp sends any HTTP headers.
                val address = chain.connection()?.route()?.socketAddress?.address
                if (address == null || !valid(address) || chain.request().url.host != host) {
                    revoke()
                    throw UnknownHostException()
                }
                chain.proceed(chain.request())
            }.build()
        return block(client).also { if (!valid()) throw Problem(Status.VPN) }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (problem: Problem) {
        if (problem.status == Status.NETWORK && !valid()) throw Problem(Status.VPN)
        throw problem
    } catch (_: SecurityException) {
        throw Problem(Status.VPN)
    } catch (_: IllegalStateException) {
        throw Problem(Status.VPN)
    } finally {
        revoke()
        try {
            listener?.close()
        } catch (_: SecurityException) {
            // Access may have been withdrawn during the request.
        } catch (_: IllegalArgumentException) {
            // Callback already removed by the system.
        } catch (_: IllegalStateException) {
            // Network service is shutting down.
        }
        pool.evictAll()
    }
}
