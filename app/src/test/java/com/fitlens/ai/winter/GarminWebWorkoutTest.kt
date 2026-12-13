package com.fitlens.ai.winter

import com.fitlens.ai.winter.data.*
import org.junit.Assert.*
import org.junit.Test

class GarminWebWorkoutTest {
    private val sample = requireNotNull(javaClass.getResource("/bair-18min.json")).readText()

    @Test fun mapsTimedHiitAndExpandedRoundsToBrowserDto() {
        val payload = parseChatWorkout(sample).garminWebPayload()
        assertEquals(1080, payload.getInt("estimatedDurationInSecs"))
        assertEquals("hiit", payload.getJSONObject("sportType").getString("sportTypeKey"))
        val steps = payload.getJSONArray("workoutSegments").getJSONObject(0).getJSONArray("workoutSteps")
        assertEquals(33, steps.length())
        assertEquals(120, steps.getJSONObject(0).getInt("endConditionValue"))
        assertEquals("SQUAT", steps.getJSONObject(1).getString("category"))
        assertEquals("SQUAT", steps.getJSONObject(1).getString("exerciseName"))
        assertEquals(40, steps.getJSONObject(1).getInt("endConditionValue"))
        assertEquals(20, steps.getJSONObject(2).getInt("endConditionValue"))
        assertEquals(33, steps.getJSONObject(32).getInt("stepOrder"))
        assertFalse(payload.has("workoutId"))
        assertFalse(payload.has("schedule"))
    }

    @Test fun strengthBandRowPreservesRepetitionsAndCatalogPair() {
        val workout = parseChatWorkout("""{"version":1,"name":"Band","sport":"strength","warmupSeconds":120,
            "cooldownSeconds":30,"groups":[{"rounds":2,"steps":[{"type":"exercise","exerciseId":"band_row","reps":12}]}]}""")
        val payload = workout.garminWebPayload()
        assertEquals("strength_training", payload.getJSONObject("sportType").getString("sportTypeKey"))
        val steps = payload.getJSONArray("workoutSegments").getJSONObject(0).getJSONArray("workoutSteps")
        val row = steps.getJSONObject(1)
        assertEquals("BANDED_EXERCISES", row.getString("category"))
        assertEquals("ROW", row.getString("exerciseName"))
        assertEquals("reps", row.getJSONObject("endCondition").getString("conditionTypeKey"))
        assertEquals(12, row.getInt("endConditionValue"))
        assertEquals(30, steps.getJSONObject(3).getInt("endConditionValue"))
    }

    @Test fun onlyExactGarminWorkoutPageCanHostTheRequest() {
        assertTrue(isGarminWorkoutPage(GARMIN_WORKOUTS_PAGE))
        assertTrue(isGarminWebPage("https://sso.garmin.com/signin"))
        assertFalse(isGarminWorkoutPage("https://connect.garmin.com/signin/"))
        assertFalse(isGarminWorkoutPage("https://connect.garmin.com/app/workouts/../signin"))
        assertFalse(isGarminWorkoutPage("https://connect.garmin.com.example/app/workouts"))
        assertFalse(isGarminWorkoutPage("https://user@connect.garmin.com/app/workouts"))
        assertFalse(isGarminWorkoutPage("https://connect.garmin.com:444/app/workouts"))
        assertFalse(isGarminWebPage("http://connect.garmin.com/app/workouts"))
        assertNull(garminWorkoutId("../workouts"))
        assertEquals("982", garminWorkoutId("982"))
    }
}
