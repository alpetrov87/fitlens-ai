package com.fitlens.ai.winter

import com.fitlens.ai.winter.data.*
import com.fitlens.ai.winter.domain.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class WinterTrainingTest {
    private val today = LocalDate.of(2026, 12, 3)
    private val now = Instant.parse("2026-12-03T11:00:00Z")
    private val settings = Settings(enabled = true, equipment = setOf(Equipment.SHOES, Equipment.BANDS))
    private val trail = Session(today, Sport.TRAIL, 45)
    private val warmup = Step("Warmup", StepKind.WARMUP, 180)
    private val workout = Workout(name = "Test template", blocks = listOf(
        Block(steps = listOf(warmup)), Block(2, listOf(Step("Band row", StepKind.REPS, 8, 3, true, Equipment.BANDS),
            Step("Rest", StepKind.REST, 20))),
    ))

    @Test fun offlinePlanAndVersionedWorkoutRoundTrip() {
        val session = trail.copy(status = Status.REPLACED, sport = Sport.PARK_RUN, replaces = Sport.TRAIL,
            followUp = Sport.HIKE, followUpMinutes = 10)
        val state = WinterPlan(settings, mapOf(today to session), listOf(workout, workout.copy(version = 2)),
            mapOf(today to BodyLog(75.0, 2150.0)))
        assertEquals(state, readPlan(writePlan(state).toString()))
        assertEquals(workout, readWorkout(writeWorkout(workout)))
    }

    @Test fun readsVersionZeroWithoutOverwritingPriorSettings() {
        val raw = """{"settings":{"enabled":true,"weekly":{"THURSDAY":"REST"}},"sessions":[{"date":"2026-12-03","sport":"WALK","minutes":25}]}"""
        val plan = readPlan(raw)
        assertTrue(plan.settings.enabled)
        assertEquals(Sport.REST, plan.settings.weekly[today.dayOfWeek])
        assertEquals(18, plan.settings.targetMinutes)
        assertEquals(Session(today, Sport.WALK, 25), plan.session(today))
        assertEquals(plan, readPlan(writePlan(plan).toString()))
        assertTrue(runCatching { readPlan("""{"schema":999}""") }.isFailure)
    }

    @Test fun durationIncludesRoundsUnilateralRepetitionsRestAndProgression() {
        assertEquals(316, workout.seconds())
        assertEquals(356, workout.copy(weeklySeconds = 10).seconds(2))
        assertTrue(workout.valid(settings))
        assertFalse(workout.valid(settings.copy(equipment = emptySet())))
        assertFalse(workout.copy(weeklySeconds = 60).valid(settings, 10))
        assertFalse(workout.copy(blocks = listOf(Block(steps = listOf(Step("Plank", StepKind.TIMED, 30))))).valid(settings))
        val core = workout.copy(blocks = listOf(Block(steps = listOf(warmup,
            Step("Forearm plank", StepKind.TIMED, 60, restrictions = setOf(Restriction.HEAVY_CORE))))))
        assertTrue(core.valid(settings))
        assertFalse(core.valid(settings.copy(avoidPlank = true)))
        assertFalse(core.valid(settings.copy(avoidHeavyCore = true)))
    }

    @Test fun staleOrAbsentMountainWeatherNeverInheritsCityConditions() {
        val source = WeatherProvider {
            if (it == Location.CITY) Weather(now, Conditions.SUITABLE)
            else Weather(now.minusSeconds(25_200), Conditions.SUITABLE)
        }
        val advice = recommend(trail, settings, 35, Recovery(), null, null, null, source, now)
        assertEquals(Sport.PARK_RUN, advice.primary.sport)
        assertEquals(35, advice.primary.minutes)
        assertNull(advice.primary.followUp)
        assertTrue(Reason.UNKNOWN_WEATHER in advice.reasons)
        assertTrue(Reason.UNKNOWN_RECOVERY in advice.reasons)
        assertEquals(Confidence.LOW, advice.confidence)
    }

    @Test fun recoveryAndLimitedTimeReduceIntensityWithoutProviderData() {
        val advice = recommend(trail, settings, 12, Recovery(hrv = 32, hrvLowerBaseline = 45.0),
            null, null, 2, WeatherProvider { null }, now)
        assertEquals(Option(Sport.RECOVERY, 12, Intensity.EASY), advice.primary)
        assertTrue(advice.reasons.containsAll(listOf(Reason.RECOVERY, Reason.TIME, Reason.EVENT)))
        assertTrue(advice.alternatives.any { it.sport == Sport.REST })
    }

    @Test fun highRelativeActivityLoadReducesIntensity() {
        val advice = recommend(trail, settings, 45, Recovery(recentLoad = 180.0, typicalTwoDayLoad = 100.0),
            null, null, null, WeatherProvider { Weather(now, Conditions.SUITABLE) }, now)
        assertEquals(Sport.RECOVERY, advice.primary.sport)
        assertTrue(Reason.RECOVERY in advice.reasons)
    }

    private fun recorded(id: Long, sport: Sport = Sport.TRAIL) =
        RecordedActivity(id, today, sport, 2400.0, 6000.0, 120.0, 145, 2.4, 60.0)

    @Test fun autoMatchDeduplicatesAndAmbiguitiesRequireConfirmation() {
        val plan = WinterPlan(settings, mapOf(today to trail))
        val first = recorded(123)
        val second = recorded(456)
        val automatic = autoMatch(plan, listOf(first, first), today to today, today)
        assertEquals(123L, automatic.session(today).activityId)
        assertEquals(Status.COMPLETED, automatic.session(today).status)
        assertEquals(automatic, autoMatch(automatic, listOf(first), today to today, today))
        assertEquals(plan, autoMatch(plan, listOf(first, second), today to today, today))
        val linked = linkActivity(plan, today, second.id, listOf(first, second))
        assertEquals(456L, linked.session(today).activityId)
        val another = plan.copy(sessions = mapOf(today.minusDays(1) to trail.copy(date = today.minusDays(1), activityId = first.id)))
        assertEquals(listOf(second), matchCandidates(another, trail, listOf(first, first, second)))
    }

    @Test fun nutritionUsesOneTotalExpenditureAndFlagsIncompleteLogs() {
        val log = NutritionDay(today, 2000.0, 100.0, 200.0, 60.0, 3)
        val signals = Signals(activities = listOf(recorded(123), recorded(123)), nutrition = listOf(log),
            recoveryDays = listOf(com.fitlens.ai.data.GarminRecoveryDay(today.toString(), wellness = mapOf("totalExpenditure" to 2300.0))))
        val combined = signals.withBodyLogs(mapOf(today to BodyLog(70.0, 2500.0)))
        assertEquals(-300.0, combined.nutrition.single().balance)
        assertEquals(70.0, combined.nutrition.single().weight)
        assertEquals(40.0, combined.trend(today, 7).aerobicMinutes)
        assertEquals(1, combined.trend(today, 7).foodDays)
        assertNull(log.copy(loggedMeals = 1, expenditure = 2300.0).balance)
    }

    @Test fun automatedWeatherDoesNotConfirmSkiSafety() {
        val row = JSONObject("""{"weather_code":71,"wind_speed_10m":10,"temperature_2m":-4,"apparent_temperature":-7,"precipitation":1,"snowfall":2,"is_day":1}""")
        assertEquals(Conditions.SUITABLE, OpenMeteo.parseCurrent(row, now).conditions)
        row.put("weather_code", 66)
        assertEquals(Conditions.UNSUITABLE, OpenMeteo.parseCurrent(row, now).conditions)
    }
}
