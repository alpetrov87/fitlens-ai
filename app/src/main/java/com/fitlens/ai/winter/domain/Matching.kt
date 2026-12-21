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
    val used = plan.sessions.values.filter { it.date != session.date }.mapNotNull(Session::activityId).toSet()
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
        status = if (expected.status == Status.REPLACED) Status.REPLACED else Status.COMPLETED,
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
    val results = plan.sessions.values.filter {
        it.sport != Sport.REST && it.activityId == null && it.status in setOf(Status.PLANNED, Status.REPLACED)
    }.associate { session -> session.date to reviewGarminMatch(plan, session, activities, historyWindow, today) }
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
    if (historyWindow == null || session.date !in historyWindow.first..historyWindow.second)
        return GarminMatch.Unmatched.HISTORY_UNAVAILABLE
    val candidates = matchCandidates(plan, session, activities).filter { it.id !in session.ignoredActivityIds }
    if (candidates.isEmpty()) return GarminMatch.Unmatched.NO_CANDIDATE
    val compatible = candidates.filter { compatibleSport(it.sport, session.sport) }
    if (compatible.size > 1) return GarminMatch.Unmatched.MULTIPLE_CANDIDATES
    if (candidates.any { it.sport == null }) return GarminMatch.Unmatched.SPORT_UNKNOWN
    val match = compatible.singleOrNull() ?: return GarminMatch.Unmatched.SPORT_MISMATCH
    val seconds = match.seconds?.takeIf { it.isFinite() && it > 0 } ?: return GarminMatch.Unmatched.DURATION_UNKNOWN
    val tolerance = if (duration.min == duration.max) maxOf(5.0, duration.min * 0.25) else 5.0
    return if (seconds / 60 in (duration.min - tolerance)..(duration.max + tolerance)) GarminMatch.Candidate(match.id)
        else GarminMatch.Unmatched.DURATION_OUTSIDE_TOLERANCE
}

internal fun autoMatch(
    plan: WinterPlan, activities: List<RecordedActivity>, historyWindow: Pair<LocalDate, LocalDate>?, today: LocalDate,
    dates: Set<LocalDate>? = null,
): WinterPlan = reviewGarminMatches(plan, activities, historyWindow, today).entries.fold(plan) { current, (date, match) ->
    if (match is GarminMatch.Candidate && (dates == null || date in dates))
        linkActivity(current, date, match.id, activities) else current
}
