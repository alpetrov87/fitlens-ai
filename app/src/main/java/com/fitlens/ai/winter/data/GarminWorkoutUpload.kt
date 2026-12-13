package com.fitlens.ai.winter.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal sealed interface WorkoutUploadResult {
    data class Accepted(val id: String) : WorkoutUploadResult
    data object Authentication : WorkoutUploadResult
    data object Rejected : WorkoutUploadResult
    data object Pending : WorkoutUploadResult
    data object Unconfirmed : WorkoutUploadResult
}

internal fun workoutGatewayUrl(raw: String): HttpUrl? = raw.trim().toHttpUrlOrNull()?.takeIf {
    it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null
}

internal fun validWorkoutGatewayToken(token: String): Boolean =
    token.length in 1..8192 && token.all { it in '!'..'~' }

internal class GarminWorkoutUpload(
    private val endpoint: HttpUrl,
    client: OkHttpClient = OkHttpClient(),
) {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(20, TimeUnit.SECONDS).build()

    init { require(workoutGatewayUrl(endpoint.toString()) == endpoint) }

    fun upload(workout: ChatWorkout, token: String): WorkoutUploadResult {
        if (!validWorkoutGatewayToken(token)) return WorkoutUploadResult.Authentication
        val body = workout.uploadBody()
        val request = Request.Builder().url(endpoint)
            .header("Authorization", "Bearer $token")
            .header("Idempotency-Key", workoutKey(body))
            .post(body.toRequestBody("application/json".toMediaType())).build()
        return try {
            http.newCall(request).execute().use { response ->
                when (response.code) {
                    200, 201 -> {
                        val info = response.peekBody(4097).string()
                        val id = if (info.length <= 4096) runCatching { JSONObject(info).opt("workoutId").toString() }
                            .getOrNull()?.takeIf { it.matches(Regex("[1-9][0-9]{0,29}")) } else null
                        if (id == null) WorkoutUploadResult.Unconfirmed else WorkoutUploadResult.Accepted(id)
                    }
                    401, 403 -> WorkoutUploadResult.Authentication
                    400, 422 -> WorkoutUploadResult.Rejected
                    202, 409 -> WorkoutUploadResult.Pending
                    else -> WorkoutUploadResult.Unconfirmed
                }
            }
        } catch (_: IOException) {
            WorkoutUploadResult.Unconfirmed
        }
    }
}
