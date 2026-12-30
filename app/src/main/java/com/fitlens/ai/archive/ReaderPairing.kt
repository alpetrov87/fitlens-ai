package com.fitlens.ai.archive

import com.nimbusds.jose.*
import com.nimbusds.jose.crypto.RSADecrypter
import org.json.JSONObject
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64

internal fun pairingFingerprint(data: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(data).take(16).joinToString("") { "%02x".format(it) }

internal class ReaderPairing(
    origin: String,
    zone: String,
    val account: String,
    private val now: () -> Long = { Instant.now().epochSecond },
    private val keys: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(3072) }.generateKeyPair(),
    private val nonce: String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(SecureRandom()::nextBytes)),
) {
    private val target = Connection(origin, "placeholder", zone, true)
    private val expires = now() + 300
    private var consumed = false
    val fingerprint = pairingFingerprint(keys.public.encoded)
    val request: String get() = JSONObject().put("v", 1).put("origin", target.url.toString())
        .put("zone", target.zone.id).put("account", account).put("vpn", true).put("nonce", nonce)
        .put("exp", expires).put("spki", Base64.getUrlEncoder().withoutPadding().encodeToString(keys.public.encoded))
        .toString()

    init { require(account.matches(Regex("[A-Za-z0-9._-]{1,80}"))) }

    fun active(): Boolean = !consumed && now() < expires

    fun open(envelope: String): Connection {
        require(active() && envelope.length <= 16000)
        val jwe = JWEObject.parse(envelope)
        require(jwe.header.includedParams == setOf("alg", "enc"))
        require(jwe.header.algorithm == JWEAlgorithm.RSA_OAEP_256 && jwe.header.encryptionMethod == EncryptionMethod.A256GCM)
        jwe.decrypt(RSADecrypter(keys.private))
        val data = JSONObject(jwe.payload.toString())
        require(data.keys().asSequence().toSet() == setOf("v","origin","zone","account","vpn","nonce","exp","token"))
        require(data.get("v") == 1 && data.get("vpn") == true && data.getString("nonce") == nonce)
        require(data.getString("origin") == target.url.toString() && data.getString("zone") == target.zone.id)
        require(data.getString("account") == account)
        val deadline = data.get("exp")
        require((deadline is Int || deadline is Long) && (deadline as Number).toLong() in (now() + 1)..expires)
        return Connection(target.url.toString(), data.getString("token"), target.zone.id, true, invitationDeadline = java.time.Instant.ofEpochSecond(deadline.toLong()))
    }

    fun consume() { consumed = true }
}
