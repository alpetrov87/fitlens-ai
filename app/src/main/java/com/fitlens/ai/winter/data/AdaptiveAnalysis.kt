package com.fitlens.ai.winter.data

import com.fitlens.ai.winter.domain.*
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.roundToInt

internal enum class Quality { ZERO, UNKNOWN, MISSING, PARTIAL, STALE, ESTIMATED, KNOWN }
internal enum class Readiness { GOOD, MODERATE, REDUCED, UNKNOWN }
internal enum class RecoveryReason { SLEEP, HRV, RESTING_HR, BATTERY, STRESS, LOAD, INTENSE, FEEDBACK, RESTRICTION, INSUFFICIENT }
internal data class ReadinessResult(val state: Readiness, val quality: Quality, val reasons: Set<RecoveryReason>,
    val hrv7: Double?, val hrv28: Double?, val status: String?, val sleepScore: Double?, val stress: Double?)

internal fun assessRecovery(plan: WinterPlan, signals: Signals, now: ZonedDateTime, fatigue: Int? = null,
    soreness: Int? = null): ReadinessResult {
    val today = now.toLocalDate()
    val profile = plan.adaptive.profile
    val current = signals.recoveryDays.firstOrNull { it.date == today.toString() }
    val raw = signals.recovery(today)
    fun baseline(days: Long): Double? = signals.recoveryDays.distinctBy { it.date }
        .filter { it.date in today.minusDays(days).toString()..today.minusDays(1).toString() }
        .mapNotNull { it.hrvLastNightMs }.takeIf { it.isNotEmpty() }?.average()
    val hrv7 = baseline(7)
    val hrv28 = baseline(28)
    val baselineDays = signals.recoveryDays.distinctBy { it.date }.count {
        it.hrvLastNightMs != null && it.date in today.minusDays(28).toString()..today.minusDays(1).toString()
    }
    val lowerReference = raw.hrvLowerBaseline ?: hrv28?.takeIf { baselineDays >= 7 }?.times(0.82)
    val recent = signals.recent(now)
    val hard = recent.any { listOfNotNull(it.aerobicEffect, it.anaerobicEffect).any { value -> value >= profile.hardEffect } }
    val status = current?.hrvStatus
    val sleepScore = current?.wellness?.get("sleepScore")
    val stress = current?.wellness?.get("stress")
    val reasons = buildSet {
        if (raw.sleepMinutes?.let { it < profile.minimumSleep } == true || sleepScore?.let { it < 55 } == true) add(RecoveryReason.SLEEP)
        if ((lowerReference != null && raw.hrv?.let { it < lowerReference } == true) ||
            status?.lowercase() in setOf("low", "unbalanced", "poor")) add(RecoveryReason.HRV)
        if (raw.restingHrBaseline?.let { baseline -> raw.restingHr?.let { it > baseline + 7 } } == true) add(RecoveryReason.RESTING_HR)
        if (raw.bodyBattery?.let { it < 25 } == true) add(RecoveryReason.BATTERY)
        if (stress?.let { it >= 65 } == true) add(RecoveryReason.STRESS)
        if (raw.typicalTwoDayLoad?.let { base -> raw.recentLoad?.let { it > base * profile.workloadRatio } } == true) add(RecoveryReason.LOAD)
        if (hard) add(RecoveryReason.INTENSE)
        if (recent.mapNotNull { plan.adaptive.feedback[it.id] }.any {
                it.discomfort || it.rpe >= 9 || (it.fatigue ?: 0) >= 7 || (it.soreness ?: 0) >= 7
            } || (fatigue ?: 0) >= 3 || (soreness ?: 0) >= 3) add(RecoveryReason.FEEDBACK)
        if (profile.temporary.isNotBlank() || profile.mode == TrainingMode.RECOVERY) add(RecoveryReason.RESTRICTION)
    }
    val essential = current?.sleepMinutes != null && current.hrvLastNightMs != null &&
        (lowerReference != null || status.equals("balanced", true))
    val readiness = when {
        reasons.any { it in setOf(RecoveryReason.INTENSE, RecoveryReason.FEEDBACK, RecoveryReason.RESTRICTION) } || reasons.size >= 2 -> Readiness.REDUCED
        reasons.isNotEmpty() -> Readiness.MODERATE
        essential -> Readiness.GOOD
        else -> Readiness.UNKNOWN
    }
    val quality = when {
        listOfNotNull(signals.lastSync, signals.recoveryWritten).any { it > now.toInstant() || Duration.between(it, now.toInstant()).toHours() > 36 } -> Quality.STALE
        current == null && reasons.isEmpty() -> Quality.MISSING
        !essential -> Quality.PARTIAL
        else -> Quality.KNOWN
    }
    return ReadinessResult(if (quality == Quality.STALE && readiness == Readiness.GOOD) Readiness.UNKNOWN else readiness,
        quality, reasons.ifEmpty { if (readiness == Readiness.UNKNOWN) setOf(RecoveryReason.INSUFFICIENT) else emptySet() },
        hrv7, hrv28, status, sleepScore, stress)
}

internal fun Signals.recent(now: ZonedDateTime): List<RecordedActivity> = activities.distinctBy(RecordedActivity::id).filter {
    val instant = it.instant
    if (instant != null) return@filter instant in now.toInstant().minus(Duration.ofHours(48))..now.toInstant()
    val local = it.startedAt
    if (local == null) it.date in now.toLocalDate().minusDays(1)..now.toLocalDate()
    else local in now.toLocalDateTime().minusHours(48)..now.toLocalDateTime()
}
internal data class Balance(val minutes: Map<Category, Double?>, val total: Double?, val aerobic: Double?,
    val elevation: Double?, val activeDays: Int?, val zoneCoverage: Double?, val quality: Quality, val recordedRest: Int?)

internal fun trainingBalance(plan: WinterPlan, signals: Signals, today: LocalDate, days: Int): Balance {
    val start = today.minusDays(days.toLong() - 1)
    val rows = signals.activities.distinctBy(RecordedActivity::id).filter { it.date in start..today }
    val complete = signals.historyWindow?.let { it.first <= start && it.second >= today } == true
    val durations = rows.mapNotNull(RecordedActivity::seconds)
    val total = durations.takeIf { it.isNotEmpty() || complete && rows.isEmpty() }?.sum()
    val classified = rows.groupBy { classify(it, plan).category }
    val aerobic = setOf(Category.HIIT, Category.SWIMMING, Category.EASY_RUNNING, Category.TRAIL_RUNNING,
        Category.HIKING, Category.WALKING, Category.CYCLING, Category.SKIING)
    val covered = rows.filter { it.seconds != null && it.hrZonesSeconds.isNotEmpty() }
    val zoneCoverage = if (total == null || total <= 0 || covered.isEmpty()) null else
        covered.sumOf { minOf(it.seconds ?: 0.0, it.hrZonesSeconds.values.sum()) } / total
    return Balance(classified.mapValues { (_, entries) -> entries.mapNotNull(RecordedActivity::seconds).sumPresent()?.div(60) },
        total?.div(60), aerobic.flatMap { classified[it].orEmpty() }.mapNotNull(RecordedActivity::seconds).sumPresent()?.div(60),
        rows.mapNotNull(RecordedActivity::elevationMeters).sumPresent(), rows.map(RecordedActivity::date).distinct().size.takeIf { rows.isNotEmpty() || complete },
        zoneCoverage, when {
            complete && total == 0.0 -> Quality.ZERO
            rows.isEmpty() -> Quality.MISSING
            durations.size != rows.size || !complete -> Quality.PARTIAL
            else -> Quality.KNOWN
        },
        if (!plan.settings.enabled) null else plan.sessions.values.count { it.date in today.minusDays(days.toLong() - 1)..today && it.sport == Sport.REST }.takeIf { it > 0 })
}
private fun List<Double>.sumPresent(): Double? = takeIf { it.isNotEmpty() }?.sum()

internal data class Coverage(val primary: Map<Muscle, Int>, val secondary: Map<Muscle, Int>,
    val actual: Int, val estimated: Int, val unknown: Int)
internal fun muscleCoverage(plan: WinterPlan, rows: List<RecordedActivity>): Coverage {
    val primary = mutableMapOf<Muscle, Int>()
    val secondary = mutableMapOf<Muscle, Int>()
    val templates = (plan.workouts + listOf(winterA())).groupBy(Workout::id)
    val exercises = templates.values.flatten()
        .flatMap { it.blocks.flatMap(Block::steps) }.groupBy { aliasKey(it.garminName.ifBlank { it.name }) }
    var actual = 0
    var estimated = 0
    var unknown = 0
    for (row in rows.distinctBy(RecordedActivity::id)) {
        val knownExercises = row.exerciseNames.mapNotNull { name ->
            exercises[aliasKey(name)]?.distinctBy { it.primary to it.secondary }?.singleOrNull()
        }.filter { it.primary.isNotEmpty() || it.secondary.isNotEmpty() }
        val template = plan.executionTemplate(row)
        val steps = knownExercises.ifEmpty { template?.blocks?.flatMap(Block::steps).orEmpty() }
            .filter { it.primary.isNotEmpty() || it.secondary.isNotEmpty() }
        when {
            steps.isEmpty() -> unknown++
            knownExercises.isNotEmpty() -> actual++
            else -> estimated++
        }
        steps.flatMap(Step::primary).toSet().forEach { primary[it] = (primary[it] ?: 0) + 1 }
        steps.flatMap(Step::secondary).toSet().forEach { secondary[it] = (secondary[it] ?: 0) + 1 }
    }
    return Coverage(primary, secondary, actual, estimated, unknown)
}

internal enum class AdaptiveReason { RECOVERY, STRENGTH_BALANCE, WEEKLY_BALANCE, RETURN_TO_RUNNING, FREQUENCY, AVAILABILITY, PREFERENCE, NO_COMPATIBLE_TEMPLATE }
internal enum class DailyState { OPEN, DAILY_PLAN_COMPLETED }
internal data class AdaptiveAdvice(val advice: Advice, val readiness: ReadinessResult, val reasons: Set<AdaptiveReason>, val workout: Workout?,
    val state: DailyState = DailyState.OPEN, val actual: List<RecordedActivity> = emptyList(), val next: Session? = null)

internal fun adapt(plan: WinterPlan, signals: Signals, now: ZonedDateTime, time: Int, venue: Venue,
    weather: WeatherProvider, fatigue: Int? = null, soreness: Int? = null): AdaptiveAdvice {
    val profile = plan.adaptive.profile
    val today = now.toLocalDate()
    val recent = signals.recent(now)
    val week = trainingBalance(plan, signals, today, 7)
    val month = trainingBalance(plan, signals, today, 28)
    val readiness = assessRecovery(plan, signals, now, fatigue, soreness)
    val limit = minOf(time.coerceAtLeast(0), profile.maxMinutes, profile.availability[today.dayOfWeek] ?: profile.maxMinutes)
    val reasons = linkedSetOf<AdaptiveReason>()
    if (limit < time) reasons += AdaptiveReason.AVAILABILITY
    val restricted = readiness.state == Readiness.REDUCED
    val rest = Option(Sport.REST, 0, Intensity.EASY)
    val saved = plan.execution().filter { it.date == today }
    val required = saved.filter { it.required }
    val pending = required.firstOrNull { !it.done && it.status != Status.SKIPPED }
    if (required.isNotEmpty() && required.all { it.done }) {
        val ids = saved.mapNotNull { it.activityId }
        return AdaptiveAdvice(Advice(rest, emptyList(), emptySet(), Confidence.HIGH), readiness, emptySet(), null,
            DailyState.DAILY_PLAN_COMPLETED, signals.activities.distinctBy { it.id }.filter { it.id in ids },
            plan.execution().filter { it.date > today && it.required && !it.done && it.status != Status.SKIPPED }.minByOrNull { it.date })
    }
    if (profile.temporary.isNotBlank())
        return AdaptiveAdvice(Advice(rest, emptyList(), setOf(Reason.RECOVERY), Confidence.LOW), readiness, setOf(AdaptiveReason.RECOVERY), null)
    if (saved.isNotEmpty() && pending == null)
        return AdaptiveAdvice(Advice(rest, emptyList(), setOf(Reason.SCHEDULE), Confidence.HIGH), readiness, emptySet(), null)
    if (venue == Venue.REST || limit < 5) {
        return AdaptiveAdvice(Advice(rest, emptyList(), emptySet(), Confidence.LOW), readiness, reasons + AdaptiveReason.AVAILABILITY, null)
    }
    val goalMet = week.activeDays?.let { it >= profile.frequency } == true
    val selectedVenue = if (venue == Venue.ANY) profile.venue else venue
    val home = setOf(Sport.STRENGTH, Sport.CALISTHENICS, Sport.BANDS, Sport.HIIT, Sport.MOBILITY, Sport.RECOVERY)
    fun fits(sport: Sport): Boolean = (sport.equipment == null || sport.equipment in plan.settings.equipment) && when (selectedVenue) {
        Venue.HOME -> sport in home
        Venue.POOL -> sport == Sport.SWIM
        Venue.OUTDOORS -> sport.outdoors
        else -> true
    }
    var sport = pending?.sport ?: plan.session(today).sport
    val lackingStrength = week.activeDays != null && month.activeDays != null &&
        Category.STRENGTH !in week.minutes && recent.none { classify(it, plan).category == Category.STRENGTH }
    val weekRows = signals.activities.distinctBy(RecordedActivity::id).filter { it.date in today.minusDays(6)..today }
    val weeklyCandidate = profile.weeklyTargets.entries.filter { (candidate, count) ->
        count > 0 && fits(candidate) && weekRows.count { it.sport == candidate } < count
    }.maxByOrNull { (candidate, count) -> count - weekRows.count { it.sport == candidate } }?.key
    when {
        restricted -> { sport = Sport.RECOVERY; reasons += AdaptiveReason.RECOVERY }
        pending != null && fits(sport) -> {
            if (readiness.state != Readiness.GOOD || goalMet || saved.any { it.done }) reasons += AdaptiveReason.RECOVERY
        }
        goalMet -> { sport = Sport.RECOVERY; reasons += AdaptiveReason.FREQUENCY }
        readiness.state == Readiness.GOOD && lackingStrength && fits(Sport.CALISTHENICS) -> {
            sport = Sport.CALISTHENICS; reasons += AdaptiveReason.STRENGTH_BALANCE
        }
        weeklyCandidate != null && sport != Sport.REST -> { sport = weeklyCandidate; reasons += AdaptiveReason.WEEKLY_BALANCE }
        !fits(sport) || (profile.preferred.isNotEmpty() && sport !in profile.preferred && sport != Sport.REST) -> {
            sport = profile.preferred.firstOrNull(::fits) ?: when (selectedVenue) {
                Venue.POOL -> Sport.SWIM
                Venue.OUTDOORS -> Sport.WALK
                else -> Sport.MOBILITY
            }
            reasons += AdaptiveReason.PREFERENCE
        }
    }
    val lastRun = signals.activities.filter { classify(it, plan).category in setOf(Category.EASY_RUNNING, Category.TRAIL_RUNNING) }
        .maxOfOrNull(RecordedActivity::date)
    val runningReturn = sport in setOf(Sport.PARK_RUN, Sport.TRAIL, Sport.WINTER_TRAIL) &&
        (lastRun == null || lastRun < today.minusDays(profile.easyReturnDays.toLong()))
    if (runningReturn) { sport = Sport.PARK_RUN; reasons += AdaptiveReason.RETURN_TO_RUNNING }
    val plannedLimit = pending?.duration?.let { if (AdaptiveReason.RECOVERY in reasons) it.min else it.max } ?: limit
    val available = minOf(limit, plannedLimit, if (runningReturn) 20 else limit)
    val desired = if (sport in home) minOf(available, plan.settings.targetMinutes) else available
    val intensity = if (readiness.state != Readiness.GOOD || AdaptiveReason.RECOVERY in reasons || pending?.intensity == Intensity.EASY || runningReturn || (signals.eventDays ?: Long.MAX_VALUE) in 0..2) Intensity.EASY
        else if (profile.mode in setOf(TrainingMode.PERFORMANCE, TrainingMode.RACE) && sport == Sport.HIIT) Intensity.HARD
        else Intensity.MODERATE
    val session = Session(today, sport, if (sport == Sport.REST) 0 else desired, intensity)
    val previousRecovery = signals.recovery(today)
    val base = recommend(session, plan.settings.copy(enabled = true, goal = if (restricted) Goal.RECOVERY else plan.settings.goal),
        available, previousRecovery, fatigue, soreness, signals.eventDays, weather, now.toInstant(), reducedOverride = restricted)
    val scope = if (selectedVenue in setOf(Venue.ANY, Venue.REST)) base else {
        val choices = (listOf(base.primary) + base.alternatives).filter { fits(it.sport) || it.sport == Sport.REST || restricted }
        base.copy(primary = choices.firstOrNull() ?: rest, alternatives = choices.drop(1))
    }
    val advice = scope.copy(alternatives = scope.alternatives.take(2), confidence = when (readiness.quality) {
        Quality.KNOWN -> scope.confidence
        else -> Confidence.LOW
    })
    val coverage = muscleCoverage(plan, recent)
    val exclusions = profile.excluded.split(',').map(::aliasKey).filter(String::isNotBlank)
    val workout = if (advice.primary.sport in setOf(Sport.CALISTHENICS, Sport.STRENGTH, Sport.BANDS) && readiness.state == Readiness.GOOD) {
        val lastTemplate = recent.sortedByDescending { it.startedAt }.mapNotNull { classify(it, plan).templateId }.firstOrNull()
        (plan.workouts + winterA()).groupBy(Workout::id).values.map { it.maxBy(Workout::version) }
            .filter { w -> w.id !in plan.adaptive.archived && (w.kind != WorkoutKind.BAIR_2_B || !w.trial) &&
                w.valid(plan.settings) && w.seconds() <= advice.primary.minutes * 60 &&
                w.blocks.flatMap(Block::steps).none { step -> exclusions.any { aliasKey(step.name).contains(it) } } }
            .sortedWith(compareByDescending<Workout> { it.id == pending?.workoutId && it.version == pending?.workoutVersion }.thenBy { it.id == lastTemplate }.thenBy {
                it.blocks.flatMap(Block::steps).flatMap(Step::primary).distinct().sumOf { m -> coverage.primary[m] ?: 0 }
            }).firstOrNull()
    } else null
    val needsTemplate = advice.primary.sport in setOf(Sport.STRENGTH, Sport.CALISTHENICS, Sport.BANDS, Sport.HIIT) &&
        (exclusions.isNotEmpty() || plan.settings.avoidPlank || plan.settings.avoidHeavyCore)
    if (needsTemplate && workout == null) {
        val safer = if (selectedVenue in setOf(Venue.ANY, Venue.HOME)) Option(Sport.MOBILITY, minOf(limit, 15), Intensity.EASY) else rest
        return AdaptiveAdvice(advice.copy(primary = safer, alternatives = listOf(rest).filter { it != safer }),
            readiness, reasons + AdaptiveReason.NO_COMPATIBLE_TEMPLATE, null)
    }
    return AdaptiveAdvice(advice, readiness, reasons, workout)
}

internal fun measurementHistory(plan: WinterPlan): List<Measurement> =
    (plan.bodyLogs.mapNotNull { (date, log) -> log.weight?.let { Measurement(date.atStartOfDay(), it, null, null, null) } } +
        plan.adaptive.measurements).distinct().sortedBy(Measurement::at)

internal fun weightAverage(history: List<Measurement>, day: LocalDate): Double? =
    history.filter { it.at.toLocalDate() in day.minusDays(6)..day && it.weight != null }
        .groupBy { it.at.toLocalDate() }.values.map { measures -> measures.mapNotNull(Measurement::weight).average() }
        .takeIf { it.isNotEmpty() }?.average()

internal data class FoodSummary(val logged: Int, val complete: Int, val partial: Int, val missing: Int,
    val totals: List<Double?>, val balance: Double?, val activeCalories: Double?, val totalExpenditure: Double?, val pairs: Int, val expenditureDays: Int)
internal fun foodSummary(signals: Signals, confirmed: Set<LocalDate>, today: LocalDate, days: Int): FoodSummary {
    val window = signals.nutrition.distinctBy(NutritionDay::date)
        .filter { it.date in today.minusDays(days.toLong() - 1)..today }
    val rows = window.filter(NutritionDay::hasDiary)
    val complete = rows.filter { it.date < today && it.date in confirmed && it.validIntake }
    val pairs = complete.filter { it.validTotal }
    val totalsByDay = window.filter { it.date < today && it.validTotal }.mapNotNull { it.closedTotal }
    val totals = listOf<(NutritionDay) -> Double?>(
        { it.calories }, { it.protein }, { it.carbs }, { it.fat }, { it.alcoholCalories }, { it.sugar }, { it.fiber }, { it.macroDifference }
    ).map { field -> rows.mapNotNull(field).sumPresent() }
    return FoodSummary(rows.size, complete.size, rows.size - complete.size, days - rows.size, totals,
        pairs.mapNotNull { row -> row.closedTotal?.let { total -> row.calories?.minus(total) } }.sumPresent(),
        window.mapNotNull(NutritionDay::activeCalories).sumPresent(), totalsByDay.sumPresent(), pairs.size, totalsByDay.size)
}

internal fun displayNumber(value: Double?): String = value?.let { ((it * 10).roundToInt() / 10.0).toString() } ?: "Unknown"

internal data class BodySeries(val latest: Double?, val comparable: Double?, val baseline: Double?,
    val average: Double?, val samples: Int) {
    val change get() = baseline?.let { latest?.minus(it) }
}

internal fun WinterPlan.bodySeries(today: LocalDate, field: (Measurement) -> Double?): BodySeries {
    val rows = measurementHistory(this).filter { it.at.toLocalDate() <= today && field(it) != null }
    val recent = rows.filter { it.at.toLocalDate() >= today.minusDays(6) }
    val means = recent.groupBy { it.at.toLocalDate() }.values.map { it.mapNotNull(field).average() }
    val baseline = if (adaptive.baseline == null) rows.firstOrNull() else rows.find { it.at == adaptive.baseline }
    return BodySeries(rows.lastOrNull()?.let(field), rows.lastOrNull { it.standardized }?.let(field),
        baseline?.let(field), means.takeIf { it.isNotEmpty() }?.average(), recent.size)
}
