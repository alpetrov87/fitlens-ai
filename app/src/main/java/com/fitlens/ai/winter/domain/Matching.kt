package com.fitlens.ai.winter.domain

import java.time.LocalDate
import kotlin.math.abs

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
)

internal fun matchCandidates(plan: WinterPlan, session: Session, activities: List<RecordedActivity>): List<RecordedActivity> {
    val used = plan.sessions.values.filter { it.date != session.date }.mapNotNull(Session::activityId).toSet()
    return activities.distinctBy(RecordedActivity::id).filter { it.date == session.date && it.id !in used }
}

internal fun linkActivity(plan: WinterPlan, date: LocalDate, id: Long, activities: List<RecordedActivity>): WinterPlan {
    val session = plan.session(date)
    require(matchCandidates(plan, session, activities).any { it.id == id })
    return plan.copy(sessions = plan.sessions + (date to session.copy(
        activityId = id, status = if (session.status == Status.REPLACED) Status.REPLACED else Status.COMPLETED,
    )))
}

private fun sameSport(actual: Sport?, planned: Sport): Boolean =
    actual != null && (actual == planned ||
        actual in listOf(Sport.TRAIL, Sport.WINTER_TRAIL) && planned in listOf(Sport.TRAIL, Sport.WINTER_TRAIL) ||
        actual == Sport.STRENGTH && planned in listOf(Sport.CALISTHENICS, Sport.BANDS))

internal fun autoMatch(plan: WinterPlan, activities: List<RecordedActivity>): WinterPlan =
    plan.sessions.values.sortedBy(Session::date).fold(plan) { current, session ->
        if (session.sport == Sport.REST || session.activityId != null || session.status !in listOf(Status.PLANNED, Status.REPLACED)) return@fold current
        val match = matchCandidates(current, session, activities).filter {
            sameSport(it.sport, session.sport) &&
                it.seconds?.let { seconds -> abs(seconds / 60 - session.minutes) <= maxOf(5.0, session.minutes * 0.25) } == true
        }.singleOrNull() ?: return@fold current
        linkActivity(current, session.date, match.id, activities)
    }
