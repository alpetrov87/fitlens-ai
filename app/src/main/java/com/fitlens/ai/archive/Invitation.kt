package com.fitlens.ai.archive

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.time.OffsetDateTime

private const val GROUP = "[0-9A-HJKMNP-TV-Z]{4}"

internal fun invitation(raw: String): String {
    require(raw.matches(Regex("(?:$GROUP){3}|$GROUP-$GROUP-$GROUP")))
    return raw.replace("-", "")
}

internal fun grant(origin: String, body: String): Connection {
    require(body.length <= 1024 && body.toByteArray().size <= 1024)
    val fields = mutableMapOf<String, String>()
    JsonReader(body.reader()).use { reader ->
        reader.strictness = Strictness.STRICT
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            require(name !in fields)
            fields[name] = when (name) {
                "version" -> {
                    require(reader.peek() == JsonToken.NUMBER)
                    reader.nextString().also { require(it == "1") }
                }
                "reader_token", "timezone", "expires_at" -> {
                    require(reader.peek() == JsonToken.STRING)
                    reader.nextString()
                }
                else -> throw IllegalArgumentException()
            }
        }
        reader.endObject()
        require(fields.size == 4 && reader.peek() == JsonToken.END_DOCUMENT)
    }
    val token = fields.getValue("reader_token")
    require(token.matches(Regex("[A-Za-z0-9_-]{32,128}")))
    val expiry = fields.getValue("expires_at")
    require(expiry.matches(Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,9})?Z""")))
    val deadline = OffsetDateTime.parse(expiry).toInstant()
    return Connection(origin, token, fields.getValue("timezone"), true, deadline).also { it.checkDeadline() }
}
