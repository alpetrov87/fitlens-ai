package com.fitlens.ai.winter

import com.fitlens.ai.winter.data.*
import com.garmin.fit.Decode
import com.garmin.fit.ExerciseCategory
import com.garmin.fit.MesgListener
import com.garmin.fit.SquatExerciseName
import com.garmin.fit.WorkoutStepMesg
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ChatWorkoutImportTest {
    private val sample = requireNotNull(javaClass.getResource("/bair-18min.json")).readText()

    @Test fun sampleHas18MinutesAndMappedExercisesInFit() {
        val workout = parseChatWorkout(sample)
        assertEquals(1080, workout.totalSeconds)
        assertEquals(33, workout.asWorkout().garminStepCount())
        val steps = mutableListOf<WorkoutStepMesg>()
        val bytes = workout.asFit()
        assertTrue(Decode().checkFileIntegrity(bytes.inputStream()))
        assertTrue(Decode().read(bytes.inputStream(), MesgListener {
            if (it.num == 27) steps += WorkoutStepMesg(it)
        }))
        assertEquals(ExerciseCategory.SQUAT, steps[1].exerciseCategory.toInt())
        assertEquals(SquatExerciseName.SQUAT, steps[1].exerciseName.toInt())
        assertEquals(40f, steps[1].durationTime, 0f)
        assertEquals(33, steps.size)
    }

    @Test fun validatesVersionBoundsSportNestingAndMappings() {
        val invalid = listOf(
            sample.replace("\"version\": 1", "\"version\": 2"),
            sample.replace("squat", "imaginary_exercise"),
            sample.replace("hiit", "running"),
            sample.replace("\"seconds\":40", "\"seconds\":0"),
            sample.replace("\"rounds\": 4", "\"rounds\": 8"),
            sample.replace("\"type\":\"rest\"", "\"type\":\"repeat\""),
            sample + "{}",
            "[".repeat(200) + "]".repeat(200),
        )
        invalid.forEach { raw ->
            assertTrue(runCatching { parseChatWorkout(raw) }.exceptionOrNull() is ChatWorkoutError)
        }
    }

    @Test fun estimatesStrengthRepDurationAndRejectsTimedOnlyRepFormat() {
        val json = """{"version":1,"name":"Strength","sport":"strength","warmupSeconds":120,
            "cooldownSeconds":30,"groups":[{"rounds":3,"steps":[{"type":"exercise",
            "exerciseId":"squat","reps":10,"secondsPerRep":4},{"type":"rest","seconds":20}]}]}"""
        assertEquals(330, parseChatWorkout(json).totalSeconds)
        assertTrue(runCatching { parseChatWorkout(json.replace("strength", "hiit")) }.isFailure)
        assertTrue(runCatching { parseChatWorkout(json.replace("\"reps\":10", "\"reps\":101")) }.isFailure)
    }

    @Test fun sameNormalizedWorkoutUsesSameKeyAfterUncertainFailure() {
        val requests = mutableListOf<String>()
        val client = gateway { chain ->
            val request = chain.request()
            assertEquals("POST", request.method)
            assertEquals("Bearer fake-token", request.header("Authorization"))
            requests += requireNotNull(request.header("Idempotency-Key"))
            if (requests.size == 1) throw IOException("request outcome unknown")
            response(chain, 200, """{"workoutId":"731"}""")
        }
        assertEquals(WorkoutUploadResult.Unconfirmed, client.upload(parseChatWorkout(sample), "fake-token"))
        val reformatted = JSONObject(sample).toString()
        assertEquals(WorkoutUploadResult.Accepted("731"), client.upload(parseChatWorkout(reformatted), "fake-token"))
        assertEquals(2, requests.size)
        assertEquals(requests[0], requests[1])
        assertNotEquals(requests[0], workoutKey(parseChatWorkout(sample.replace("18 минути", "нова")).uploadBody()))
    }

    @Test fun rendersGatewayFailuresWithoutClaimingUploadSuccess() {
        val workout = parseChatWorkout(sample)
        assertEquals(WorkoutUploadResult.Authentication, gateway { response(it, 403, "") }.upload(workout, "token"))
        assertEquals(WorkoutUploadResult.Rejected, gateway { response(it, 422, "") }.upload(workout, "token"))
        assertEquals(WorkoutUploadResult.Pending, gateway { response(it, 409, "") }.upload(workout, "token"))
        assertEquals(WorkoutUploadResult.Unconfirmed, gateway { response(it, 201, "{}") }.upload(workout, "token"))
        assertNull(workoutGatewayUrl("http://gateway.example/workouts"))
        assertNull(workoutGatewayUrl("https://user:secret@gateway.example/workouts"))
    }

    private fun gateway(interceptor: Interceptor) = GarminWorkoutUpload(
        requireNotNull(workoutGatewayUrl("https://gateway.example/workouts")),
        OkHttpClient.Builder().addInterceptor(interceptor).build(),
    )

    private fun response(chain: Interceptor.Chain, code: Int, body: String) = Response.Builder()
        .request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("Mock")
        .body(body.toResponseBody()).build()
}
