package com.fitlens.ai.archive

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okio.BufferedSink
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.IOException
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

internal class Connection(
    origin: String, val token: String, timezone: String, val requireVpn: Boolean = false,
    val deadline: Instant? = null,
    private val invitationDeadline: Instant? = null,
) {
    // Manual and pre-0.2.1 records have no client-side grant deadline.
    fun checkDeadline() {
        if (deadline != null && Instant.now() >= deadline) throw Problem(Status.EXPIRED)
    }
    fun checkCommit() {
        checkDeadline()
        require(invitationDeadline == null || Instant.now() < invitationDeadline)
    }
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

internal enum class Status { OFF, READY, BUSY, OK, AUTH, NETWORK, UNAVAILABLE, INVALID, LIMITED, STORAGE, VPN, SCOPE, UNSUPPORTED, REJECTED, MALFORMED, EXPIRED }
internal enum class Stage { INPUT, VPN, REDEEM, GRANT, CAPABILITIES, HISTORY, STORAGE }
internal data class Diagnostic(val stage: Stage, val http: Int? = null)
internal class Problem(val status: Status, val until: Instant? = null, val diagnostic: Diagnostic? = null) : Exception()

private inline fun <T> parseSuccess(stage: Stage, block: () -> T): T = try {
    block()
} catch (cancel: kotlinx.coroutines.CancellationException) {
    throw cancel
} catch (error: Exception) {
    val status = (error as? Problem)?.status ?: if (stage == Stage.GRANT) Status.MALFORMED else Status.INVALID
    throw Problem(status, diagnostic = Diagnostic(stage, 200))
}

private fun retryAfter(header: String?): Instant {
    val now = Instant.now()
    val seconds = header?.toLongOrNull()?.takeIf { it >= 0 }
    if (seconds != null) return runCatching { now.plusSeconds(seconds) }.getOrDefault(Instant.MAX)
    return runCatching { ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }
        .getOrDefault(now.plusSeconds(60))
}

private fun capabilityFields(body: String): Map<String, Any?> = buildMap {
    JsonReader(body.reader()).use { reader ->
        reader.strictness = Strictness.STRICT
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            require(!containsKey(name))
            put(name, when (reader.peek()) {
                JsonToken.BOOLEAN -> reader.nextBoolean()
                JsonToken.STRING -> reader.nextString()
                JsonToken.NUMBER -> requireNotNull(reader.nextString().toIntOrNull())
                JsonToken.NULL -> {
                    reader.nextNull()
                    null
                }
                else -> throw IllegalArgumentException()
            })
        }
        reader.endObject()
        require(reader.peek() == JsonToken.END_DOCUMENT)
    }
}

private fun capabilities(body: String): LiveCapabilities.Available {
    val flags = capabilityFields(body).toMutableMap()
    require(listOf("backend_version", "release_id").all { name ->
        val value = flags.remove(name)
        value == null || value is String
    })
    val version = flags.remove("api_version")
    require(version == null || version == 1)
    require(flags.isNotEmpty() && flags.values.all { it is Boolean })
    val unsupported = setOf("sleep_seconds", "hrv_ms", "rhr_bpm").filterTo(mutableSetOf()) { flags[it] == false }
    return LiveCapabilities.Available(unsupported)
}

// Even a 503 with Retry-After: 0 must never replay a single-use invitation.
private class InvitationBody(payload: String) : RequestBody() {
    private val bytes = payload.toByteArray().also { require(it.size <= 128) }
    override fun contentType() = "application/json".toMediaType()
    override fun contentLength() = bytes.size.toLong()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
}

internal class ArchiveClient(
    builder: OkHttpClient.Builder = OkHttpClient.Builder(),
    private val currentVpn: () -> ArchiveVpn? = { null },
) {
    private val http = builder.protocols(listOf(Protocol.HTTP_1_1)).followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(25, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

    private fun vpn(): ArchiveVpn = try {
        currentVpn() ?: throw Problem(Status.VPN)
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (_: RuntimeException) {
        throw Problem(Status.VPN)
    }

    suspend fun redeem(origin: String, input: String): Connection {
        val target = Connection(origin, "placeholder", "UTC", true)
        val payload = JSONObject().put("version", 1).put("code", invitation(input)).toString()
        val vpn = vpn()
        return withArchiveVpn(http, vpn, target.url.host) { client ->
            val url = target.url.newBuilder().addPathSegments("v1/pair/redeem").build()
            val body = get(client, target, url, Stage.REDEEM, payload)
            parseSuccess(Stage.GRANT) { grant(origin, body) }
        }
    }

    suspend fun load(connection: Connection, window: Window, test: Boolean): Archive {
        connection.checkDeadline()
        require(connection.zone == window.zone && window.end < LocalDate.now(connection.zone))
        if (!connection.requireVpn) return read(http, connection, window, test)
        val vpn = vpn()
        return withArchiveVpn(http, vpn, connection.url.host) { read(it, connection, window, test) }
    }

    private suspend fun read(http: OkHttpClient, connection: Connection, window: Window, test: Boolean): Archive {
        val live = if (test) {
            try {
                val url = connection.url.newBuilder().addPathSegments("v1/capabilities").build()
                val body = get(http, connection, url, Stage.CAPABILITIES)
                parseSuccess(Stage.CAPABILITIES) { capabilities(body) }
            } catch (failure: Problem) {
                if (failure.status != Status.UNAVAILABLE || failure.diagnostic?.http != 503) throw failure
                LiveCapabilities.Unavailable
            }
        } else null
        val url = connection.url.newBuilder().addPathSegments("v1/history/summaries/${window.days}")
            .addQueryParameter("end_date", window.end.toString())
            .addQueryParameter("timezone", window.zone.id).build()
        val body = get(http, connection, url, Stage.HISTORY)
        connection.checkDeadline()
        return parseSuccess(Stage.HISTORY) { parseArchive(body, window).copy(live = live) }
    }

    private suspend fun get(http: OkHttpClient, c: Connection, url: HttpUrl, stage: Stage, payload: String? = null): String = suspendCancellableCoroutine { continuation ->
        c.checkDeadline()
        require(url.scheme == c.url.scheme && url.host == c.url.host && url.port == c.url.port)
        val call = http.newCall(Request.Builder().url(url).apply {
            if (payload == null) header("Authorization", "Bearer ${c.token}")
            else post(InvitationBody(payload))
        }.build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(Problem(Status.NETWORK, diagnostic = Diagnostic(stage)))
            }
            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    Result.success(response.use {
                        fun failure(status: Status, until: Instant? = null) =
                            Problem(status, until, Diagnostic(stage, it.code))
                        val liveUnavailable = stage == Stage.CAPABILITIES && it.code == 503
                        when (it.code) {
                            400, 410 -> throw failure(if (payload != null) Status.REJECTED else Status.INVALID)
                            401 -> throw failure(Status.AUTH)
                            403 -> throw failure(Status.SCOPE)
                            404, 405 -> throw failure(if (payload != null) Status.UNSUPPORTED else Status.INVALID)
                            429 -> throw failure(Status.LIMITED, retryAfter(it.header("Retry-After")))
                            in 500..599 -> if (!liveUnavailable) throw failure(Status.UNAVAILABLE)
                            200 -> Unit
                            else -> throw failure(Status.INVALID)
                        }
                        val body = requireNotNull(it.body)
                        if (payload != null || liveUnavailable) {
                            val type = body.contentType()
                            require(type?.type == "application" && type.subtype == "json")
                            if (payload != null) require(it.cacheControl.noStore)
                        }
                        val source = body.source()
                        require(!source.request(if (payload == null) 512L * 1024 + 1 else 1025L))
                        val content = source.readUtf8()
                        if (liveUnavailable) {
                            // Validate the gateway error before treating a 503 as an archive-only state.
                            val error = capabilityFields(content)
                            require(error.keys == setOf("code", "retry_after_seconds"))
                            require(error["code"] in setOf("provider_unavailable", "stale", "partial"))
                            val retry = error["retry_after_seconds"]
                            require(retry == null || retry is Int && retry >= 0)
                            throw failure(Status.UNAVAILABLE)
                        }
                        content
                    })
                } catch (error: Exception) {
                    val malformed = if (payload != null) Status.MALFORMED else Status.INVALID
                    val at = if (payload != null) Stage.GRANT else stage
                    Result.failure(error as? Problem ?: Problem(if (error is IOException) Status.NETWORK else malformed,
                        diagnostic = Diagnostic(at, response.code)))
                }
                continuation.resumeWith(result)
            }
        })
    }
}
