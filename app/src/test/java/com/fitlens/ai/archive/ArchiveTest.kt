package com.fitlens.ai.archive

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.*
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import okhttp3.mockwebserver.SocketPolicy

class ArchiveTest {
    private val zone = ZoneId.of("Europe/Sofia")
    private val end = LocalDate.of(2025, 3, 30)

    private fun unavailableCapabilities() = MockResponse().setResponseCode(503)
        .setHeader("Content-Type", "application/json")
        .setBody("""{"code":"provider_unavailable","retry_after_seconds":null}""")

    private fun fixture(w: Window, n: Int, version: Int = 1): JSONObject {
        val dates = (0 until n).map { w.end.minusDays(it.toLong()) }.reversed()
        val coverage = JSONObject().put("coverage", if (n == w.days) "complete" else "partial")
            .put("covered_dates", JSONArray(dates.map { it.toString() }))
        fun measure(samples: Int, valid: Int = 0) = JSONObject()
            .put("value", if (valid == 0) JSONObject.NULL else 0)
            .put("valid_samples", valid).put("missing_samples", samples - valid)
            .put("freshness", if (valid == 0) "unknown" else "stale")
        val count = if (n == 0) 0 else 1
        val totals = JSONObject().put("activity_count", if (n == 0) JSONObject.NULL else 1)
            .put("count_freshness", if (n == 0) "unknown" else "stale")
            .put("distance_m", measure(count, count)).put("timer_seconds", measure(count))
            .put("elevation_gain_m", measure(count))
        val summary = JSONObject().put("days", w.days).put("start_date", w.start.toString())
            .put("end_date", w.end.toString()).put("timezone", zone.id).put("current_day_incomplete", false)
            .put("algorithm", "training-v1").put("source", "derived")
            .put("computed_at", "${w.end.plusDays(1)}T12:00:00Z")
            .put("wellness_coverage", coverage).put("activity_coverage", coverage)
            .put("overall", totals).put("by_sport", JSONObject().apply { if (n > 0) put("run", totals) })
            .put("mean_sleep_seconds", measure(n)).put("mean_hrv_ms", measure(n)).put("mean_rhr_bpm", measure(n))
        val evidence = JSONArray()
        dates.forEach { date ->
            val day = if (version == 1) date.plusDays(1) else w.end.plusDays(1)
            evidence.put(JSONObject().put("date", date.toString()).put("fetched_at", "${day}T08:00:00Z").apply {
                if (version == 2) put("kind", "backfill").put("first_day", date.toString()).put("last_day", date.toString())
            })
        }
        return JSONObject().put("source", "archive").put("version", version).put("summary", summary).put("evidence", evidence)
    }

    @Test fun versionsCoverageAndMeasuredZero() {
        for (days in listOf(7, 28, 90)) for (version in 1..2) for (n in listOf(0, 3, days)) {
            val w = Window(days, end, zone)
            val a = parseArchive(fixture(w, n, version).toString(), w)
            assertEquals(n, a.activities)
            assertEquals(n, a.wellness)
            assertNull(a.overall.timer.value)
            if (n > 0) assertEquals(0.0, a.groups.getValue("run").distance.value!!, 0.0)
            else assertNull(a.overall.count)
        }
    }

    @Test fun malformedResponses() {
        val w = Window(28, end, zone)
        fun reject(change: (JSONObject) -> Unit) {
            val body = fixture(w, 7, 2).also(change).toString()
            assertThrows(Exception::class.java) { parseArchive(body, w) }
        }
        reject { it.put("version", 3) }
        reject { it.getJSONObject("summary").put("start_date", "2025-02-31") }
        reject { it.getJSONObject("summary").getJSONObject("by_sport").put("flying", JSONObject()) }
        reject { it.getJSONObject("summary").getJSONObject("overall").getJSONObject("distance_m").put("unit", "km") }
        reject { it.getJSONArray("evidence").getJSONObject(0).put("kind", "rolling") }
        reject { it.getJSONArray("evidence").remove(0) }
        reject { it.getJSONObject("summary").getJSONObject("activity_coverage").put("coverage", "complete") }
        reject { it.getJSONObject("summary").getJSONObject("mean_hrv_ms").put("value", "NaN") }
    }

    @Test fun httpsReadOnlyAndErrors() = runBlocking {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val client = ArchiveClient(OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager))
        MockWebServer().use { server ->
            server.useHttps(serverTls.sslSocketFactory(), false)
            server.start()
            val connection = Connection("https://localhost:${server.port}", "synthetic", zone.id)
            val w = Window(7, end, zone)
            server.enqueue(MockResponse().setBody("""{"sleep_seconds":false}"""))
            server.enqueue(MockResponse().setBody(fixture(w, 3).toString()))
            val partial = client.load(connection, w, true)
            assertEquals(3, partial.activities)
            assertEquals(LiveCapabilities.Available(setOf("sleep_seconds")), partial.live)
            assertEquals("/v1/capabilities", server.takeRequest().path)
            assertEquals("/v1/history/summaries/7?end_date=$end&timezone=Europe%2FSofia", server.takeRequest().path)
            server.enqueue(unavailableCapabilities())
            server.enqueue(MockResponse().setBody(fixture(w, 7, 2).toString()))
            val archiveOnly = client.load(connection, w, true)
            assertEquals(7, archiveOnly.activities)
            assertEquals(LiveCapabilities.Unavailable, archiveOnly.live)
            assertEquals("/v1/capabilities", server.takeRequest().path)
            assertTrue(server.takeRequest().path!!.startsWith("/v1/history/summaries/"))
            for ((code, status) in mapOf(302 to Status.INVALID, 401 to Status.AUTH, 403 to Status.SCOPE,
                429 to Status.LIMITED, 503 to Status.UNAVAILABLE)) {
                server.enqueue(MockResponse().setResponseCode(code).setHeader("Location", "/elsewhere")
                    .setHeader("Retry-After", "90"))
                val error = runCatching { client.load(connection, w, false) }.exceptionOrNull() as Problem
                assertEquals(status, error.status)
                if (code == 429) assertTrue(error.until!! > Instant.now().plusSeconds(60))
                val request = server.takeRequest()
                assertEquals("GET", request.method)
                assertEquals("Bearer synthetic", request.getHeader("Authorization"))
                assertTrue(request.path!!.startsWith("/v1/history/summaries/"))
            }
            assertEquals(9, server.requestCount)
        }
    }

    private class SyntheticVpn : ArchiveVpn {
        var routed = false
        var online = true
        var lookups = 0
        var socketSelections = 0
        var lost: (() -> Unit)? = null
        override val sockets: SocketFactory get() {
            socketSelections++
            return SocketFactory.getDefault()
        }
        override fun resolve(host: String): List<InetAddress> {
            check(host == "archive.invalid")
            lookups++
            return listOf(InetAddress.getByName("127.0.0.1"))
        }
        override fun usable(destination: InetAddress?) = online && (destination == null || routed)
        override fun watch(lost: () -> Unit): AutoCloseable {
            this.lost = lost
            return AutoCloseable { this.lost = null }
        }
    }

    @Test fun vpnRequiredNeverFallsBack() = runBlocking {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("archive.invalid").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val vpn = SyntheticVpn()
        var active: ArchiveVpn? = null
        val client = ArchiveClient(OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)) { active }
        MockWebServer().use { server ->
            server.useHttps(serverTls.sslSocketFactory(), false)
            server.start()
            val connection = Connection("https://archive.invalid:${server.port}", "synthetic", zone.id, requireVpn = true)
            val w = Window(7, end, zone)
            suspend fun denied(): Status {
                val failure = runCatching { client.load(connection, w, false) }.exceptionOrNull()
                return (failure as Problem).status
            }
            assertEquals(Status.VPN, denied())
            active = vpn
            assertEquals(Status.VPN, denied())
            assertEquals(0, server.requestCount)
            assertNull(vpn.lost)
            vpn.routed = true
            server.enqueue(MockResponse().setBody(fixture(w, 3).toString()))
            assertEquals(3, client.load(connection, w, false).activities)
            assertEquals("Bearer synthetic", server.takeRequest().getHeader("Authorization"))
            assertTrue(vpn.lookups >= 2 && vpn.socketSelections >= 2)
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val pending = async(start = CoroutineStart.UNDISPATCHED) { denied() }
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            vpn.online = false
            vpn.lost!!.invoke()
            assertEquals(Status.VPN, withTimeout(5000) { pending.await() })
            assertNull(vpn.lost)
            assertEquals(Status.VPN, denied())
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun redeemBoundToVpn() = runBlocking {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("archive.invalid").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val vpn = SyntheticVpn().apply { routed = true }
        val client = ArchiveClient(OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)) { vpn }
        MockWebServer().use { server ->
            server.useHttps(tls.sslSocketFactory(), false)
            server.start()
            val origin = "https://archive.invalid:${server.port}"
            val code = "0123-4567-89AB"
            val token = "x".repeat(43)
            val body = """{"version":1,"reader_token":"$token","timezone":"UTC","expires_at":"2099-01-01T00:00:00Z"}"""
            for (bad in listOf(body.replace("2099", "2000"), body.replace("UTC", "invalid"),
                body.replace(token, "bad"), body.replace("{", """{"version":1,"""))) {
                assertThrows(Exception::class.java) { grant(origin, bad) }
            }
            listOf("0123-4567-89AI", " 0123456789AB", "0123456789ab").forEach {
                assertThrows(Exception::class.java) { invitation(it) }
            }
            server.enqueue(MockResponse().setHeader("Cache-Control", "no-store")
                .setHeader("Content-Type", "application/json").setBody(body))
            assertEquals(token, client.redeem(origin, code).token)
            val request = server.takeRequest()
            assertEquals("/v1/pair/redeem", request.path)
            assertEquals("POST", request.method)
            assertEquals("application/json", request.getHeader("Content-Type"))
            assertNull(request.getHeader("Authorization"))
            assertEquals("0123456789AB", JSONObject(request.body.readUtf8()).getString("code"))
            for ((error, expected) in mapOf(400 to Status.REJECTED, 404 to Status.UNSUPPORTED,
                429 to Status.LIMITED, 503 to Status.UNAVAILABLE, 302 to Status.INVALID)) {
                server.enqueue(MockResponse().setResponseCode(error).setHeader("Location", "/elsewhere"))
                val failure = runCatching { client.redeem(origin, code) }.exceptionOrNull() as Problem
                assertEquals(expected, failure.status)
            }
            assertEquals(6, server.requestCount)
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body))
            suspend fun rejected(): Problem = runCatching { client.redeem(origin, code) }.exceptionOrNull() as Problem
            assertEquals(Diagnostic(Stage.REDEEM, 503), rejected().diagnostic)
            assertEquals(7, server.requestCount)
            assertEquals(Diagnostic(Stage.GRANT, 200), rejected().diagnostic)
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setHeader("Cache-Control", "no-store").setBody(body + "x".repeat(1025)))
            assertEquals(Status.MALFORMED, rejected().status)
            val candidate = grant(origin, body)
            val window = Window(7, end, candidate.zone)
            suspend fun validationError(): Problem =
                runCatching { client.load(candidate, window, true) }.exceptionOrNull() as Problem
            server.enqueue(MockResponse().setResponseCode(403))
            assertEquals(Diagnostic(Stage.CAPABILITIES, 403), validationError().diagnostic)
            server.enqueue(MockResponse().setBody("""{"daily":true}"""))
            server.enqueue(MockResponse().setResponseCode(429))
            assertEquals(Diagnostic(Stage.HISTORY, 429), validationError().diagnostic)
            repeat(11) { requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val pending = async(start = CoroutineStart.UNDISPATCHED) { rejected() }
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            vpn.online = false
            vpn.lost!!.invoke()
            assertEquals(Status.VPN, withTimeout(5000) { pending.await() }.status)
            assertNull(vpn.lost)
            assertEquals(13, server.requestCount)
        }
    }

    @Test fun grantIsStrictAndDeadlineSurvivesRestart() = runBlocking {
        val origin = "https://archive.invalid"
        val token = "A_0-".repeat(10)
        val expiry = "2099-12-01T04:05:06.123456Z"
        val body = """{"version":1,"reader_token":"$token","timezone":"Europe/Sofia","expires_at":"$expiry"}"""
        val saved = decodeConnection(encodeConnection(grant(origin, body)))
        assertEquals(Instant.parse(expiry), saved.deadline)
        assertTrue(saved.requireVpn && saved.token == token)
        assertNull(decodeConnection(encodeConnection(Connection(origin, token, "UTC", true))).deadline)
        for (invalid in listOf(
            body.replace(":1,", ":1.0,"), body.replace(":1,", ":true,"), body.replace(":1,", ":\"1\","),
            body.replace("{", """{"extra":1,"""), body.replace("{", """{"version":1,"""),
            body.replace("Europe/Sofia", "Europe/Unknown"), body.replace("Europe/Sofia", "+01:00"),
            body.replace(expiry, "2099-02-29T04:05:06Z"), body.replace("Z", "+00:00"),
            body.replace(token, "a".repeat(129)), body.replace(token, "a".repeat(31)),
            body.replace(token, token + "/"), body + "{}", body.dropLast(1) + ",}",
        )) assertThrows(Exception::class.java) { grant(origin, invalid) }
        val expired = decodeConnection(encodeConnection(Connection(origin, token, "UTC", true, Instant.EPOCH)))
        val client = ArchiveClient(currentVpn = { error("Expired grant reached VPN selection") })
        val failure = runCatching { client.load(expired, Window(7, end, expired.zone), true) }.exceptionOrNull()
        assertEquals(Status.EXPIRED, (failure as Problem).status)
    }

    @Test fun originValidation() {
        listOf("http://demo.invalid", "https://user@demo.invalid", "https://demo.invalid/path",
            "https://demo.invalid?x", "https://demo.invalid#x").forEach {
            assertThrows(Exception::class.java) { Connection(it, "synthetic", zone.id) }
        }
        assertThrows(Exception::class.java) { Connection("https://demo.invalid", "bad\nheader", zone.id) }
    }

    @Test fun archiveOnlyEnrollmentRestartsAndRecoversLiveCapabilities() = runBlocking {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("archive.invalid").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val vpn = SyntheticVpn().apply { routed = true }
        val client = ArchiveClient(OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)) { vpn }
        var stored: ByteArray? = null
        var writes = 0
        val credentials = object : Credentials {
            override fun read(): Connection? = stored?.let(::decodeConnection)
            override fun write(connection: Connection?) {
                stored = connection?.let(::encodeConnection)
                writes++
            }
        }
        MockWebServer().use { server ->
            server.useHttps(tls.sslSocketFactory(), false)
            server.start()
            val origin = "https://archive.invalid:${server.port}"
            val token = "x".repeat(43)
            val expiry = "2099-12-01T04:05:06.123456Z"
            val window = Window(7, LocalDate.now(zone).minusDays(1), zone)
            fun enqueueGrant() {
                server.enqueue(MockResponse().setHeader("Cache-Control", "no-store")
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"version":1,"reader_token":"$token","timezone":"Europe/Sofia","expires_at":"$expiry"}"""))
            }
            fun enqueueHistory(days: Int = 7) {
                server.enqueue(MockResponse().setBody(fixture(window.copy(days = days), 3, 2).toString()))
            }
            fun expect(path: String, method: String = "GET") {
                val request = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals(path, request.requestUrl?.encodedPath)
                assertEquals(method, request.method)
                assertEquals(if (method == "GET") "Bearer $token" else null, request.getHeader("Authorization"))
                if (path.startsWith("/v1/history/")) {
                    assertEquals(window.end.toString(), request.requestUrl?.queryParameter("end_date"))
                    assertEquals(zone.id, request.requestUrl?.queryParameter("timezone"))
                }
            }
            val session = ArchiveSession(this, credentials, client::load)
            withTimeout(5000) { session.state.first { it.status == Status.OFF } }
            suspend fun pair() = session.validatePairing({ true }) {
                client.redeem(origin, "0123-4567-89AB")
            }

            enqueueGrant()
            server.enqueue(unavailableCapabilities())
            enqueueHistory()
            assertEquals(Status.OK, pair())
            expect("/v1/pair/redeem", "POST")
            expect("/v1/capabilities")
            expect("/v1/history/summaries/7")
            val good = session.state.value.result
            assertEquals(LiveCapabilities.Unavailable, good?.data?.live)
            assertTrue(session.state.value.selected)
            assertEquals(1, writes)
            assertEquals(Instant.parse(expiry), credentials.read()?.deadline)

            for ((code, status) in mapOf(401 to Status.AUTH, 403 to Status.SCOPE, 502 to Status.UNAVAILABLE,
                200 to Status.INVALID, 503 to Status.INVALID)) {
                enqueueGrant()
                server.enqueue(MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json")
                    .setBody("""{"daily":true,"daily":false}"""))
                assertEquals(status, pair())
                assertEquals(Diagnostic(Stage.CAPABILITIES, code), session.pairingDiagnostic)
                expect("/v1/pair/redeem", "POST")
                expect("/v1/capabilities")
            }
            for ((code, status) in mapOf(401 to Status.AUTH, 200 to Status.INVALID)) {
                enqueueGrant()
                server.enqueue(unavailableCapabilities())
                server.enqueue(MockResponse().setResponseCode(code)
                    .setBody(fixture(window.copy(days = 28), 3, 2).toString()))
                assertEquals(status, pair())
                assertEquals(Diagnostic(Stage.HISTORY, code), session.pairingDiagnostic)
                expect("/v1/pair/redeem", "POST")
                expect("/v1/capabilities")
                expect("/v1/history/summaries/7")
            }
            assertEquals(1, writes)
            assertSame(good, session.state.value.result)

            val restarted = ArchiveSession(this, credentials, client::load)
            withTimeout(5000) { restarted.state.first { it.status == Status.READY } }
            assertEquals(origin + "/", restarted.origin)
            server.enqueue(unavailableCapabilities())
            enqueueHistory()
            restarted.select(true)
            val degraded = withTimeout(5000) { restarted.state.first { it.status == Status.OK } }
            assertEquals(LiveCapabilities.Unavailable, degraded.result?.data?.live)
            expect("/v1/capabilities")
            expect("/v1/history/summaries/7")

            enqueueHistory(28)
            restarted.refresh(28)
            val alternate = withTimeout(5000) { restarted.state.first { it.status == Status.OK && it.days == 28 } }
            assertEquals(LiveCapabilities.Unavailable, alternate.result?.data?.live)
            expect("/v1/history/summaries/28")

            server.enqueue(MockResponse().setBody("""{"backend_version":"0.2.1","api_version":1,"release_id":"synthetic","daily":true,"sleep_seconds":false}"""))
            enqueueHistory(28)
            restarted.refresh()
            val recovered = withTimeout(5000) { restarted.state.first { it.status == Status.OK } }
            assertEquals(LiveCapabilities.Available(setOf("sleep_seconds")), recovered.result?.data?.live)
            expect("/v1/capabilities")
            expect("/v1/history/summaries/28")
            assertEquals(24, server.requestCount)
            assertEquals(1, writes)
        }
    }

    @Test fun enrollCommitsValidatedWindowOnce() = runBlocking {
        var saved: Connection? = null
        var broken = false
        val credentials = object : Credentials {
            override fun read(): Connection? = null
            override fun write(connection: Connection?) {
                if (broken) throw java.io.IOException()
                saved = connection
            }
        }
        val next = Connection("https://archive.invalid", "synthetic", zone.id, true)
        val session = ArchiveSession(this, credentials) { _, window, _ ->
            parseArchive(fixture(window, 3).toString(), window).copy(live = LiveCapabilities.Available(emptySet()))
        }
        withTimeout(5000) { session.state.first { it.status == Status.OFF } }
        assertEquals(Status.OK, session.validatePairing({ true }) { next })
        assertTrue(session.state.value.selected)
        assertSame(next, saved)
        session.refresh(28)
        val good = withTimeout(5000) { session.state.first { it.status == Status.OK } }.result
        assertEquals(28, good?.data?.window?.days)
        broken = true
        assertEquals(Status.STORAGE, session.validatePairing({ true }) {
            Connection("https://other.invalid", "replacement", zone.id, true)
        })
        assertSame(next, saved)
        assertSame(good, session.state.value.result)
        assertEquals(Status.INVALID, session.validatePairing({ false }) { next })
    }

    @Test fun cacheCancellationAndAccountIsolation() = runBlocking {
        val first = Connection("https://one.invalid", "first", zone.id)
        val second = Connection("https://two.invalid", "second", zone.id)
        var saved: Connection? = first
        val credentials = object : Credentials {
            override fun read() = saved
            override fun write(connection: Connection?) { saved = connection }
        }
        var failure: Status? = null
        var calls = 0
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val session = ArchiveSession(this, credentials) { _, window, _ ->
            calls++
            if (window.days == 90) {
                started.complete(Unit)
                try { awaitCancellation() } finally { cancelled.complete(Unit) }
            }
            failure?.let { throw Problem(it) }
            parseArchive(fixture(window, 3).toString(), window).copy(live = LiveCapabilities.Available(emptySet()))
        }
        suspend fun ready() = withTimeout(5000) { session.state.first { it.status != Status.BUSY } }
        ready()
        session.select(true)
        session.refresh()
        val good = ready().result
        assertNotNull(good)
        assertEquals(1, calls)
        assertEquals(Status.EXPIRED, session.validatePairing({ true }) {
            Connection("https://two.invalid", "second", zone.id, true, Instant.EPOCH)
        })
        assertSame(first, saved)
        assertSame(good, ready().result)
        for (error in listOf(Status.AUTH, Status.SCOPE, Status.LIMITED)) {
            failure = error
            session.refresh()
            assertSame(good, ready().result)
            assertSame(first, saved)
        }
        failure = Status.VPN
        session.refresh()
        assertSame(good, ready().result)
        failure = Status.UNAVAILABLE
        session.refresh()
        assertSame(good, ready().result)
        session.refresh(28)
        assertNull(ready().result)
        session.refresh(90)
        withTimeout(5000) { started.await() }
        session.configure(second)
        withTimeout(5000) { cancelled.await() }
        assertNull(ready().result)
        assertSame(second, saved)
        failure = Status.AUTH
        session.refresh()
        assertEquals(Status.AUTH, ready().status)
        assertSame(second, saved)
        session.configure(null)
        assertFalse(ready().configured)
    }
}
