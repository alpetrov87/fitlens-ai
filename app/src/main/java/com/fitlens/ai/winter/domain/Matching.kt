package com.fitlens.ai.winter.domain

import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId

internal data class RecordedActivity(
    val id: Long,
    val date: LocalDate,
    val sport: Sport?,
    val seconds: Double?,
    val distanceMeters: Double?,
    val elevationMeters: Double?,
    val heartRate: Int?,
    val aerobicEffect: Double?,
    val load: Double?,
    val hrZonesSeconds: Map<Int, Double> = emptyMap(),
    val name: String = "",
    val type: String = "",
    val workoutId: Long? = null,
    val workoutName: String? = null,
    val startedAt: java.time.LocalDateTime? = null,
    val exerciseNames: Set<String> = emptySet(),
    val anaerobicEffect: Double? = null,
    val instant: Instant? = null,
)

internal fun matchCandidates(plan: WinterPlan, session: Session, activities: List<RecordedActivity>): List<RecordedActivity> {
    val used = plan.sessions.values.flatMap { listOfNotNull(it.activityId, it.followUpId) }.toSet()
    return activities.distinctBy(RecordedActivity::id).filter {
        it.id > 0 && it.dateIn(session) == session.date && it.id !in used
    }
}

private fun RecordedActivity.dateIn(session: Session): LocalDate =
    instant?.let { time -> session.timezone?.let { time.atZone(ZoneId.of(it)).toLocalDate() } } ?: date

internal fun linkActivity(
    plan: WinterPlan, date: LocalDate, id: Long, activities: List<RecordedActivity>, allowDifferentSport: Boolean = false,
): WinterPlan {
    val session = plan.session(date)
    require(session.sport != Sport.REST && session.status != Status.SKIPPED && session.activityId == null)
    val activity = matchCandidates(plan, session, activities).firstOrNull { it.id == id }
    require(activity != null && (allowDifferentSport || compatibleSport(activity.sport, session.sport)))
    return plan.copy(sessions = plan.sessions + (date to session.copy(
        activityId = id, ignoredActivityIds = session.ignoredActivityIds - id,
        status = if (session.status == Status.REPLACED) Status.REPLACED else Status.COMPLETED,
    )))
}

internal fun unlinkActivity(plan: WinterPlan, expected: Session): WinterPlan {
    require(plan.sessions[expected.date] == expected)
    val id = requireNotNull(expected.activityId)
    return plan.copy(sessions = plan.sessions + (expected.date to expected.copy(
        activityId = null, ignoredActivityIds = expected.ignoredActivityIds + id,
        status = if (expected.status == Status.REPLACED) Status.REPLACED else Status.PLANNED,
    )))
}

internal fun compatibleSport(actual: Sport?, planned: Sport): Boolean =
    actual != null && (actual == planned ||
        actual == Sport.TRAIL && planned == Sport.WINTER_TRAIL ||
        actual == Sport.STRENGTH && planned in setOf(Sport.CALISTHENICS, Sport.BANDS))

internal sealed interface GarminMatch {
    data class Candidate(val id: Long) : GarminMatch
    enum class Unmatched : GarminMatch {
        HISTORY_UNAVAILABLE, NO_CANDIDATE, MULTIPLE_CANDIDATES, DURATION_OUTSIDE_TOLERANCE,
        SPORT_MISMATCH, SPORT_UNKNOWN, DURATION_UNKNOWN, NO_PLANNED_DURATION, FUTURE,
    }
}

internal fun reviewGarminMatches(
    plan: WinterPlan, activities: List<RecordedActivity>, historyWindow: Pair<LocalDate, LocalDate>?, today: LocalDate,
): Map<LocalDate, GarminMatch> {
    return reviewExecution(plan, activities, historyWindow, today)
        .filterKeys { !it.followUp }.mapKeys { it.key.date }
}

private data class Slot(val date: LocalDate, val followUp: Boolean)

private fun reviewExecution(
    plan: WinterPlan, activities: List<RecordedActivity>, historyWindow: Pair<LocalDate, LocalDate>?, today: LocalDate,
): Map<Slot, GarminMatch> {
    val results = buildMap {
        for (day in plan.sessions.values) {
            if (day.status == Status.SKIPPED) continue
            if (day.sport != Sport.REST && !day.done)
                put(Slot(day.date, false), reviewGarminMatch(plan, day, activities, historyWindow, today))
            if (day.followUp != null && day.followUpId == null)
                put(Slot(day.date, true), reviewGarminMatch(plan, day.secondSession(), activities, historyWindow, today))
        }
    }
    val claims = results.values.filterIsInstance<GarminMatch.Candidate>().groupingBy { it.id }.eachCount()
    return results.mapValues { (_, match) ->
        if (match is GarminMatch.Candidate && claims.getValue(match.id) > 1)
            GarminMatch.Unmatched.MULTIPLE_CANDIDATES else match
    }
}

private fun reviewGarminMatch(
    plan: WinterPlan, session: Session, activities: List<RecordedActivity>,
    historyWindow: Pair<LocalDate, LocalDate>?, today: LocalDate,
): GarminMatch {
    if (session.date > today) return GarminMatch.Unmatched.FUTURE
    val duration = session.duration ?: return GarminMatch.Unmatched.NO_PLANNED_DURATION
    if (historyWindow == null) return GarminMatch.Unmatched.HISTORY_UNAVAILABLE
    // A short refresh replaces the coverage metadata, but retains earlier rows.
    val candidates = matchCandidates(plan, session, activities).filter { it.id !in session.ignoredActivityIds }
    if (candidates.isEmpty()) return if (session.date in historyWindow.first..historyWindow.second)
        GarminMatch.Unmatched.NO_CANDIDATE else GarminMatch.Unmatched.HISTORY_UNAVAILABLE
    val compatible = candidates.filter { compatibleSport(it.sport, session.sport) }
    if (compatible.isEmpty()) return if (candidates.any { it.sport == null })
        GarminMatch.Unmatched.SPORT_UNKNOWN else GarminMatch.Unmatched.SPORT_MISMATCH
    val tolerance = if (duration.min == duration.max) maxOf(5.0, duration.min * 0.25) else 5.0
    val timed = compatible.filter { it.seconds != null && it.seconds.isFinite() && it.seconds > 0 }
    if (timed.isEmpty()) return GarminMatch.Unmatched.DURATION_UNKNOWN
    if (timed.size < compatible.size) return GarminMatch.Unmatched.MULTIPLE_CANDIDATES
    val fits = timed.filter { it.seconds!! / 60 in (duration.min - tolerance)..(duration.max + tolerance) }
    if (fits.isEmpty()) return GarminMatch.Unmatched.DURATION_OUTSIDE_TOLERANCE
    val template = plan.assignedTemplate(session)?.name ?: session.templateHint
    val preferred = fits.filter { template != null && aliasKey(template) == aliasKey(it.workoutName ?: it.name) }
    return preferred.ifEmpty { fits }.singleOrNull()?.let { GarminMatch.Candidate(it.id) }
        ?: GarminMatch.Unmatched.MULTIPLE_CANDIDATES
}

internal fun autoMatch(
    plan: WinterPlan, activities: List<RecordedActivity>, historyWindow: Pair<LocalDate, LocalDate>?, today: LocalDate,
    dates: Set<LocalDate>? = null,
): WinterPlan {
    return reviewExecution(plan, activities, historyWindow, today).entries.fold(plan) { current, (slot, match) ->
        if (match !is GarminMatch.Candidate || dates != null && slot.date !in dates) current
        else if (slot.followUp) current.setSecondLink(current.session(slot.date), match.id, activities)
        else linkActivity(current, slot.date, match.id, activities)
    }
}

internal fun Session.secondSession() = Session(date, requireNotNull(followUp), followUpMinutes,
    mode = mode, timezone = timezone, activityId = followUpId, ignoredActivityIds = ignoredActivityIds,
    status = if (status == Status.SKIPPED) Status.SKIPPED else if (followUpId == null) Status.PLANNED else Status.COMPLETED)

internal fun WinterPlan.execution() = sessions.values.flatMap {
    if (it.followUp == null) listOf(it) else listOf(it, it.secondSession())
}

internal val Session.done get() = activityId != null || status == Status.COMPLETED
internal val Session.required get() = mode == SessionMode.PLANNED && sport != Sport.REST


internal fun normalizeSport(raw: String, exact: Boolean = false): Sport? {
    val key = aliasKey(raw).replace(' ', '_')
    Sport.entries.firstOrNull { it.name.equals(key, true) }?.let { return it }
    when (key) {
        "pool_swim", "pool_swimming", "swimming", "lap_swimming" -> return Sport.SWIM
        "walking" -> return Sport.WALK
        "trail_run", "trail_running" -> return Sport.TRAIL
        "strength_training" -> return Sport.STRENGTH
    }
    if (exact) return null
    return when {
        "trail" in key && "run" in key -> Sport.TRAIL
        "run" in key -> Sport.PARK_RUN
        "hik" in key -> Sport.HIKE
        "walk" in key -> Sport.WALK
        "swim" in key -> Sport.SWIM
        ("cycl" in key || "bik" in key) && ("indoor" in key || "virtual" in key) -> Sport.INDOOR_CYCLE
        "cycl" in key || "bik" in key -> Sport.CYCLE
        "backcountry_ski" in key || "ski_tour" in key -> Sport.SKI_TOUR
        key in setOf("resort_skiing", "alpine_skiing", "downhill_skiing", "skiing") -> Sport.ALPINE_SKI
        "strength" in key -> Sport.STRENGTH
        "mobility" in key || "yoga" in key || "stretch" in key -> Sport.MOBILITY
        "recovery" in key -> Sport.RECOVERY
        "hiit" in key -> Sport.HIIT
        else -> null
    }
}

internal fun WinterPlan.setSecondLink(day: Session, id: Long?, rows: List<RecordedActivity>): WinterPlan {
    require(sessions[day.date] == day && day.followUp != null)
    require(id == null || matchCandidates(this, day, rows).any { it.id == id && compatibleSport(it.sport, day.followUp) })
    val ignored = if (id == null) day.ignoredActivityIds + requireNotNull(day.followUpId) else day.ignoredActivityIds - id
    return copy(sessions = sessions + (day.date to day.copy(followUpId = id, ignoredActivityIds = ignored)))
}
