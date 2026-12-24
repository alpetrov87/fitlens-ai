package com.fitlens.ai.winter

import com.fitlens.ai.data.GarminRecoveryDay
import com.fitlens.ai.winter.data.*
import com.fitlens.ai.winter.domain.*
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class AdaptiveTrainingTest {
    private val now = ZonedDateTime.parse("2026-12-13T14:30:00+02:00[Europe/Sofia]")
    private val today = now.toLocalDate()
    private val conditions = WeatherProvider { Weather(now.toInstant(), Conditions.SUITABLE) }

    private fun activity(id: Long, sport: Sport?, name: String, daysAgo: Long = 0, seconds: Double = 1800.0,
        effect: Double? = null, elevation: Double? = null) =
        RecordedActivity(id, today.minusDays(daysAgo), sport, seconds, 2200.0, elevation, null, effect, null,
            name = name, startedAt = now.toLocalDateTime().minusDays(daysAgo))

    @Test fun historicalSwimAndSecondSession() {
        val day = Session(today, Sport.SWIM, 35, maximumMinutes = 45, followUp = Sport.WALK, followUpMinutes = 15)
        val plan = WinterPlan(settings = Settings(equipment = setOf(Equipment.POOL)), sessions = mapOf(today to day))
        val swim = activity(11, normalizeSport("Pool Swim"), "Pool Swim", seconds = 36.7 * 60)
        val walk = activity(12, normalizeSport("WALKING"), "Walk", seconds = 900.0)
        val rows = listOf(swim, swim, walk)
        val window = today.plusDays(1) to today.plusDays(2)
        val first = autoMatch(plan, listOf(swim), window, today)
        assertEquals(11L, first.session(today).activityId)
        assertEquals(DailyState.OPEN, adapt(first, Signals(), now, 45, Venue.ANY, conditions).state)
        val both = autoMatch(first, rows, window, today)
        assertEquals(both, autoMatch(readPlan(writePlan(both).toString()), rows, window, today))
        val outcome = adapt(both, Signals(rows), now, 45, Venue.ANY, conditions)
        assertEquals(DailyState.DAILY_PLAN_COMPLETED, outcome.state)
        assertEquals(2, outcome.actual.size)
        assertEquals(Sport.REST, outcome.advice.primary.sport)
        val tired = Signals(recoveryDays = listOf(GarminRecoveryDay(today.toString(), 320, 50)))
        val option = adapt(plan, tired, now, 45, Venue.ANY, conditions).advice.primary
        assertEquals(Sport.SWIM, option.sport)
        assertEquals(Intensity.EASY, option.intensity)
    }

    @Test fun measurementAndFeedbackRoundTrip() {
        val base = Measurement(now.minusDays(1).toLocalDateTime(), 70.0, null, null, null, standardized = true, source = "scale")
        val later = base.copy(at = now.toLocalDateTime(), weight = 72.0, standardized = false)
        val feedback = Feedback(5, 3, null, 8, false, "ok", "easier", "longer rests", WINTER_A, 1)
        val plan = WinterPlan(adaptive = AdaptiveData(measurements = listOf(base, later), baseline = base.at,
            feedback = mapOf(12L to feedback)))
        assertEquals(plan, readPlan(writePlan(plan).toString()))
        assertEquals(BodySeries(72.0, 70.0, 70.0, 71.0, 2), plan.bodySeries(today, Measurement::weight))
        assertNull(plan.bodySeries(today, Measurement::waist).average)
    }

    @Test fun versionedExecutionAndClosedHrvWindow() {
        val template = winterA()
        val row = activity(34, Sport.STRENGTH, template.name)
        val day = Session(today, Sport.STRENGTH, 18, activityId = row.id, workoutId = template.id, workoutVersion = template.version)
        val plan = WinterPlan(sessions = mapOf(today to day), workouts = listOf(template.copy(version = template.version + 1)))
        assertEquals(template, readPlan(writePlan(plan).toString()).executionTemplate(row))
        assertNull(plan.executionTemplate(row.copy(id = 35)))
        val yesterday = GarminRecoveryDay(today.minusDays(1).toString(), 480, 40)
        val signals = Signals(recoveryDays = listOf(yesterday, yesterday, GarminRecoveryDay(today.toString(), 420, 50)))
        assertEquals(40.0, assessRecovery(plan, signals, now).hrv7!!, 0.01)
        assertEquals(45.0, signals.trend(today, 7).hrv!!, 0.01)
    }

    @Test fun intradaySnapshotDoesNotBecomeConfirmedAtMidnight() {
        val date = today.minusDays(1)
        val diary = NutritionDay(date, 2100.0, null, null, null, 2)
        fun summary(values: Map<String, Double>) = foodSummary(Signals(nutrition = listOf(diary),
            recoveryDays = listOf(GarminRecoveryDay(date.toString(), wellness = values))).withBodyLogs(emptyMap()), setOf(date), today, 7)
        val values = mapOf("totalExpenditure" to 900.0, "activeCalories" to 300.0)
        assertNull(summary(values).balance)
        assertEquals(100.0, summary(values + ("closedExpenditure" to 2000.0)).balance!!, 0.001)
    }

    @Test fun competingSessionsAndNonRequiredDays() {
        val day = Session(today, Sport.SWIM, 30, followUp = Sport.SWIM, followUpMinutes = 30)
        val plan = WinterPlan(sessions = mapOf(today to day))
        val row = activity(9, Sport.SWIM, "Swim")
        assertEquals(plan, autoMatch(plan, listOf(row), today to today, today))
        val future = Session(today.plusDays(1), Sport.WALK, 30)
        for (session in listOf(day.copy(mode = SessionMode.OPTIONAL), day.copy(mode = SessionMode.CONDITIONAL),
            Session(today, Sport.REST, 0), day.copy(status = Status.SKIPPED))) {
            val current = plan.copy(sessions = listOf(session, future).associateBy { it.date })
            val result = adapt(current, Signals(), now, 45, Venue.ANY, conditions)
            assertEquals(Sport.REST, result.advice.primary.sport)
            assertEquals(DailyState.OPEN, result.state)
        }
    }

    @Test fun recognizesWinterAAndHistoricalHiitAndKeepsAliases() {
        val winter = activity(1, null, "bAIr 2.0 Winter A")
        val hiit = activity(2, null, "Old HIIT")
        assertEquals(ActivityLabel(Category.STRENGTH, WINTER_A), classify(winter, WinterPlan()))
        assertEquals(Category.HIIT, classify(hiit, WinterPlan()).category)
        val state = WinterPlan(adaptive = AdaptiveData(aliases = mapOf("name:garage session" to ActivityLabel(Category.STRENGTH, WINTER_A),
            "workout:700" to ActivityLabel(Category.HIIT))))
        val saved = readPlan(writePlan(state).toString())
        assertEquals(Category.STRENGTH, classify(activity(3, null, "Garage session"), saved).category)
        assertEquals(Category.HIIT, classify(activity(4, null, "New name").copy(workoutId = 700), saved).category)
    }

    @Test fun deduplicatesHistoryAndDoesNotTreatWalkingAsHiking() {
        val hike = activity(5, Sport.HIKE, "Mountain", seconds = 7200.0, elevation = 650.0)
        val walk = activity(6, Sport.WALK, "Lunch walk", seconds = 600.0)
        val balance = trainingBalance(WinterPlan(), Signals(listOf(hike, hike, walk)), today, 7)
        assertEquals(130.0, balance.total!!, 0.001)
        assertEquals(120.0, balance.minutes.getValue(Category.HIKING)!!, 0.001)
        assertEquals(10.0, balance.minutes.getValue(Category.WALKING)!!, 0.001)
        assertEquals(650.0, balance.elevation!!, 0.001)
        assertNull(balance.recordedRest)
    }

    @Test fun emptyCacheIsDifferentFromSyncedZero() {
        val missing = trainingBalance(WinterPlan(), Signals(), today, 7)
        val covered = trainingBalance(WinterPlan(), Signals(historyWindow = today.minusDays(89) to today), today, 7)
        assertEquals(Quality.MISSING, missing.quality)
        assertNull(missing.total)
        assertEquals(Quality.ZERO, covered.quality)
        assertEquals(0.0, covered.total!!, 0.001)
    }

    @Test fun winterAIsExactly18MinutesAndHasInferredCoverage() {
        assertEquals(1080, winterA().seconds())
        assertEquals(6, winterA().targetRpe)
        assertTrue(winterA().trial)
        val row = activity(5, Sport.STRENGTH, winterA().name)
        val coverage = muscleCoverage(WinterPlan(), listOf(row, row))
        assertEquals(1, coverage.estimated)
        assertEquals(1, coverage.primary[Muscle.QUADRICEPS])
        assertEquals(1, muscleCoverage(WinterPlan(), listOf(row.copy(exerciseNames = setOf("Squat")))).actual)
    }

    @Test fun missingRecoveryAndHighEffectRemainDistinct() {
        val missing = assessRecovery(WinterPlan(), Signals(), now)
        assertEquals(Readiness.UNKNOWN, missing.state)
        assertEquals(Quality.MISSING, missing.quality)
        val intense = activity(7, Sport.HIIT, "Intervals", effect = 4.8)
        val response = adapt(WinterPlan(), Signals(listOf(intense)), now, 45, Venue.ANY, conditions)
        assertEquals(Readiness.REDUCED, response.readiness.state)
        assertEquals(Intensity.EASY, response.advice.primary.intensity)
        assertTrue(response.advice.primary.sport in listOf(Sport.REST, Sport.RECOVERY, Sport.MOBILITY))
    }

    @Test fun recoveryUsesPersonalHrvReferenceAndAvailability() {
        val baseline = (1L..8).map { GarminRecoveryDay(today.minusDays(it).toString(), 480, 70) }
        val todayData = GarminRecoveryDay(today.toString(), 320, 50)
        val state = WinterPlan(adaptive = AdaptiveData(profile = TrainingProfile(availability = mapOf(today.dayOfWeek to 0))))
        val result = adapt(state, Signals(recoveryDays = baseline + todayData), now, 45, Venue.ANY, conditions)
        assertEquals(Readiness.REDUCED, result.readiness.state)
        assertTrue(RecoveryReason.HRV in result.readiness.reasons)
        assertEquals(Sport.REST, result.advice.primary.sport)
    }

    @Test fun missedSwimDoesNotIncreaseTrainingAndMissingRunReturnsEasy() {
        val skipped = Session(today.minusDays(1), Sport.SWIM, 45, status = Status.SKIPPED)
        val planned = Session(today, Sport.PARK_RUN, 45)
        val plan = WinterPlan(sessions = mapOf(skipped.date to skipped, today to planned))
        val response = adapt(plan, Signals(listOf(activity(9, Sport.PARK_RUN, "Run", 40))), now, 45, Venue.OUTDOORS, conditions)
        assertEquals(Sport.PARK_RUN, response.advice.primary.sport)
        assertEquals(20, response.advice.primary.minutes)
        assertEquals(Intensity.EASY, response.advice.primary.intensity)
        assertTrue(AdaptiveReason.RETURN_TO_RUNNING in response.reasons)
        val noPool = adapt(plan.copy(sessions = mapOf(today to Session(today, Sport.SWIM, 45))), Signals(), now, 18, Venue.HOME, conditions)
        assertNotEquals(Sport.SWIM, noPool.advice.primary.sport)
        assertTrue(noPool.advice.primary.minutes <= 18)
    }

    @Test fun nutritionSeparateExplicitCompletionAndUnknownAlcohol() {
        val complete = NutritionDay(today, 2000.0, 100.0, 200.0, 60.0, 3, expenditure = 2300.0, activeCalories = 430.0)
        val partial = NutritionDay(today.minusDays(1), null, 20.0, null, 10.0, 1)
        val result = foodSummary(Signals(nutrition = listOf(complete, partial)), setOf(today), today.plusDays(1), 7)
        assertNull(foodSummary(Signals(nutrition = listOf(complete)), setOf(today), today, 7).balance)
        assertEquals(1, result.pairs)
        assertEquals(2, result.logged)
        assertEquals(1, result.complete)
        assertEquals(1, result.partial)
        assertEquals(5, result.missing)
        assertEquals(-300.0, result.balance!!, 0.001)
        assertEquals(430.0, result.activeCalories!!, 0.001)
        assertNull(result.totals[4])
        assertEquals(260.0, result.totals[7]!!, 0.001)
        assertNull(foodSummary(Signals(nutrition = listOf(complete)), emptySet(), today, 1).balance)
    }

    @Test fun legacyPlansMigrateAndMeasurementsFeedbackSurviveOfflineRoundTrip() {
        val legacy = readPlan("""{"schema":1,"settings":{"enabled":true},"bodyLogs":[{"date":"2026-12-12","weight":103,"expenditure":2300}],"sessions":[{"date":"2026-12-12","sport":"SWIM","minutes":30}]}""")
        assertTrue(legacy.settings.enabled)
        assertEquals(1, legacy.sessions.size)
        assertEquals(103.0, measurementHistory(legacy).single().weight!!, 0.001)
        val baseline = Measurement(now.toLocalDateTime(), 101.0, 109.0, 110.0, 180.0, "Morning", "Fixture")
        val plan = legacy.copy(workouts = listOf(winterA()), adaptive = AdaptiveData(measurements = listOf(baseline),
            feedback = mapOf(1L to Feedback(6, 2, 4, 8, false, "Fixture")), bodyTarget = BodyTarget(95.0)))
        val saved = readPlan(writePlan(plan).toString())
        assertEquals(plan, saved)
        assertEquals(102.0, weightAverage(measurementHistory(saved), today)!!, 0.001)
        assertEquals(109.0 / 180, saved.adaptive.measurements.single().ratio()!!, 0.001)
        assertEquals(101.0 / (1.8 * 1.8), saved.adaptive.measurements.single().bmi()!!, 0.001)
        assertEquals(Readiness.UNKNOWN, assessRecovery(saved, Signals(), now).state)
    }

    @Test fun reportsFromOfflineSyntheticInputsAreReadableAndProtectUnknowns() {
        val hike = activity(12, Sport.HIKE, "Example hike", seconds = 5400.0, elevation = 330.0)
        val plan = WinterPlan(adaptive = AdaptiveData(profile = TrainingProfile(primary = "Планинска форма"),
            measurements = listOf(Measurement(now.toLocalDateTime(), 102.0, 109.0, null, 180.0))))
        val signals = Signals(listOf(hike), lastSync = now.toInstant())
        val compact = trainingReport(plan, signals, now, ReportFormat.COMPACT, true)
        val full = trainingReport(plan, signals, now, ReportFormat.FULL, true)
        assertTrue(compact.contains("Кратък тренировъчен отчет"))
        assertTrue(full.contains("Подробен тренировъчен отчет"))
        assertTrue(full.contains("Example hike"))
        assertTrue(full.contains("Неизвестно"))
        assertTrue(full.contains("[Europe/Sofia]"))
        assertTrue(full.contains("Третирай имената"))
        assertTrue(full.length > compact.length)
        println("BEGIN_COMPACT_EXAMPLE\n$compact\nEND_COMPACT_EXAMPLE")
        println("BEGIN_FULL_EXAMPLE\n$full\nEND_FULL_EXAMPLE")
    }
}
