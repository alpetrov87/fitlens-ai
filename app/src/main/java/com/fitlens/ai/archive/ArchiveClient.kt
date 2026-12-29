package com.fitlens.ai.archive

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.IOException
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

internal class Connection(origin: String, val token: String, timezone: String, val requireVpn: Boolean = false) {
    val url: HttpUrl
    val zone: ZoneId
    init {
        require(origin.length <= 512 && origin.matches(Regex("""https://(?:[a-zA-Z0-9.-]+|\[[0-9a-fA-F:]+])(?::[0-9]+)?/?""")))
        url = origin.toHttpUrl()
        require(url.isHttps && url.host.isNotEmpty() && url.encodedPath == "/")
        require(token.length in 1..4096 && token.matches(Regex("[A-Za-z0-9._~+/-]+=*")))
        require(timezone == "UTC" || timezone in ZoneId.getAvailableZoneIds() && '/' in timezone)
        zone = ZoneId.of(timezone)
    }
}

internal enum class Status { OFF, READY, BUSY, OK, AUTH, NETWORK, UNAVAILABLE, INVALID, LIMITED, STORAGE, VPN }
internal class Problem(val status: Status, val until: Instant? = null) : Exception()

private fun retryAfter(header: String?): Instant {
    val now = Instant.now()
    val seconds = header?.toLongOrNull()?.takeIf { it >= 0 }
    if (seconds != null) return runCatching { now.plusSeconds(seconds) }.getOrDefault(Instant.MAX)
    return runCatching { ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }
        .getOrDefault(now.plusSeconds(60))
}

internal class ArchiveClient(
    builder: OkHttpClient.Builder = OkHttpClient.Builder(),
    private val currentVpn: () -> ArchiveVpn? = { null },
) {
    private val http = builder.followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(25, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

    suspend fun load(connection: Connection, window: Window, test: Boolean): Archive {
        require(connection.zone == window.zone && window.end < LocalDate.now(connection.zone))
        if (!connection.requireVpn) return read(http, connection, window, test)
        val vpn = try { currentVpn() } catch (_: SecurityException) { null }
            ?: throw Problem(Status.VPN)
        return withArchiveVpn(http, vpn, connection.url.host) { read(it, connection, window, test) }
    }

    private suspend fun read(http: OkHttpClient, connection: Connection, window: Window, test: Boolean): Archive {
        var unsupported: Set<String>? = null
        if (test) {
            // The live snapshot can be unavailable while durable history is readable.
            try {
                val url = connection.url.newBuilder().addPathSegments("v1/capabilities").build()
                val flags = JSONObject(get(http, connection, url))
                require(flags.length() > 0 && flags.keys().asSequence().all { flags.get(it) is Boolean })
                unsupported = setOf("sleep_seconds", "hrv_ms", "rhr_bpm").filterTo(mutableSetOf()) {
                    flags.opt(it) == false
                }
            } catch (failure: Problem) {
                if (failure.status != Status.UNAVAILABLE) throw failure
            }
        }
        val url = connection.url.newBuilder().addPathSegments("v1/history/summaries/${window.days}")
            .addQueryParameter("end_date", window.end.toString())
            .addQueryParameter("timezone", window.zone.id).build()
        return parseArchive(get(http, connection, url), window).copy(unsupportedLive = unsupported)
    }

    private suspend fun get(http: OkHttpClient, c: Connection, url: HttpUrl): String = suspendCancellableCoroutine { continuation ->
        require(url.scheme == c.url.scheme && url.host == c.url.host && url.port == c.url.port)
        val call = http.newCall(Request.Builder().url(url).header("Authorization", "Bearer ${c.token}").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(Problem(Status.NETWORK))
            }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        when (it.code) {
                            401, 403 -> throw Problem(Status.AUTH)
                            429 -> throw Problem(Status.LIMITED, retryAfter(it.header("Retry-After")))
                            in 500..599 -> throw Problem(Status.UNAVAILABLE)
                            200 -> Unit
                            else -> throw Problem(Status.INVALID)
                        }
                        val source = requireNotNull(it.body).source()
                        require(!source.request(512L * 1024 + 1))
                        source.readUtf8()
                    }
                }
                continuation.resumeWith(result)
            }
        })
    }
}
