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

internal fun autoMatch(
    plan: WinterPlan, activities: List<RecordedActivity>, historyWindow: Pair<LocalDate, LocalDate>?, today: LocalDate,
): WinterPlan {
    val (first, last) = historyWindow ?: return plan
    val potential = plan.sessions.values.mapNotNull { session ->
        val duration = session.duration ?: return@mapNotNull null
        if (session.date !in first..minOf(last, today) || session.sport == Sport.REST ||
            session.activityId != null || session.status !in setOf(Status.PLANNED, Status.REPLACED)) return@mapNotNull null
        val candidates = matchCandidates(plan, session, activities).filter { it.id !in session.ignoredActivityIds }
        if (candidates.any { it.sport == null || compatibleSport(it.sport, session.sport) &&
                it.seconds?.let { seconds -> seconds.isFinite() && seconds > 0 } != true }) return@mapNotNull null
        val match = candidates.singleOrNull { compatibleSport(it.sport, session.sport) } ?: return@mapNotNull null
        val tolerance = if (duration.min == duration.max) maxOf(5.0, duration.min * 0.25) else 5.0
        val minutes = match.seconds?.div(60) ?: return@mapNotNull null
        if (minutes !in (duration.min - tolerance)..(duration.max + tolerance)) return@mapNotNull null
        session.date to match.id
    }
    val unique = potential.groupingBy { it.second }.eachCount()
    return potential.filter { unique[it.second] == 1 }.fold(plan) { current, (date, id) ->
        linkActivity(current, date, id, activities)
    }
}
