package com.fitlens.ai.archive

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.KeyFactory
import java.security.KeyPair
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

class ReaderPairingTest {
    @Test fun pythonEnvelopeIsBoundToRequestAndExpires() {
        val fixture = JSONObject(checkNotNull(javaClass.getResourceAsStream("/pairing/synthetic.json"))
            .bufferedReader().use { it.readText() })
        val request = fixture.getJSONObject("request")
        val response = fixture.getString("response")
        val decoder = Base64.getUrlDecoder()
        val factory = KeyFactory.getInstance("RSA")
        val keys = KeyPair(factory.generatePublic(X509EncodedKeySpec(decoder.decode(request.getString("spki")))),
            factory.generatePrivate(PKCS8EncodedKeySpec(decoder.decode(fixture.getString("private")))))
        var time = 1893456000L
        fun pairing(origin: String = "https://archive.invalid/", account: String = "fixture",
            nonce: String = request.getString("nonce")) =
            ReaderPairing(origin, "Europe/Sofia", account, { time }, keys, nonce)
        val current = pairing()
        assertTrue(current.open(response).requireVpn)
        assertEquals("synthetic-only", current.open(response).token)
        assertThrows(Exception::class.java) { pairing(origin = "https://wrong.invalid/").open(response) }
        assertThrows(Exception::class.java) { pairing(account = "other").open(response) }
        assertThrows(Exception::class.java) { pairing(nonce = "other").open(response) }
        val fields = response.split('.').toMutableList()
        fields[3] = (if (fields[3][0] == 'A') "B" else "A") + fields[3].drop(1)
        assertThrows(Exception::class.java) { current.open(fields.joinToString(".")) }
        current.consume()
        assertThrows(Exception::class.java) { current.open(response) }
        val expiring = pairing()
        time += 181
        assertThrows(Exception::class.java) { expiring.open(response) }
    }
}
