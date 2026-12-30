package com.fitlens.ai.archive

import java.time.Instant

private const val GROUP = "[0-9A-HJKMNP-TV-Z]{4}"

internal fun invitation(raw: String): String {
    require(raw.matches(Regex("(?:$GROUP){3}|$GROUP-$GROUP-$GROUP")))
    return raw.replace("-", "")
}

// The broker emits only unescaped ASCII identifiers and UTC timestamps.
internal fun grant(origin: String, body: String): Connection {
    val member = """"([a-z_]+)" *: *(1|"[A-Za-z0-9_+./:-]{1,128}")"""
    require(body.length <= 1024 && body.matches(Regex(""" *\{ *$member(?: *, *$member){3} *} *""")))
    val fields = Regex(member).findAll(body).associate { it.groupValues[1] to it.groupValues[2] }
    require(fields.keys == setOf("version", "reader_token", "timezone", "expires_at"))
    require(fields["version"] == "1")
    fun string(key: String) = fields.getValue(key).also { require(it.startsWith('"')) }.trim('"')
    val token = string("reader_token")
    require(token.matches(Regex("[A-Za-z0-9_-]{32,128}")))
    val expiry = string("expires_at")
    require(expiry.endsWith("Z"))
    return Connection(origin, token, string("timezone"), true, Instant.parse(expiry)).also { it.checkDeadline() }
}
