package com.fitlens.ai.archive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal interface Credentials {
    fun read(): Connection?
    fun write(connection: Connection?)
}

// Only serialized inside the AES-GCM envelope. Missing expiry is the legacy/manual format.
internal fun encodeConnection(connection: Connection): ByteArray =
    JSONObject().put("origin", connection.url.toString()).put("token", connection.token)
        .put("zone", connection.zone.id).put("requireVpn", connection.requireVpn)
        .apply { connection.deadline?.let { put("expires_at", it.toString()) } }
        .toString().toByteArray()

internal fun decodeConnection(bytes: ByteArray): Connection {
    val data = JSONObject(String(bytes, Charsets.UTF_8))
    val deadline = if (data.has("expires_at")) Instant.parse(data.get("expires_at") as String) else null
    return Connection(data.getString("origin"), data.getString("token"), data.getString("zone"),
        data.optBoolean("requireVpn", true), deadline)
}

// Only the connection survives process death. Summaries never leave RAM except via explicit sharing.
internal class ArchiveStore(context: Context) : Credentials {
    private val file = AtomicFile(File(context.noBackupFilesDir, "archive-reader"))
    private val alias = "bair.archive.reader.v1"
    private val store by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }

    override fun read(): Connection? {
        if (!file.baseFile.exists()) return null
        val bytes = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, store.getKey(alias, null), GCMParameterSpec(128, bytes, 0, 12))
        return decodeConnection(cipher.doFinal(bytes, 12, bytes.size - 12))
    }

    override fun write(connection: Connection?) {
        if (connection == null) {
            file.delete()
            store.deleteEntry(alias)
            return
        }
        val key = store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val data = encodeConnection(connection)
        val output = file.startWrite()
        try {
            output.write(cipher.iv)
            output.write(cipher.doFinal(data))
            connection.checkCommit()
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }
}
