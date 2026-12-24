package com.fitlens.ai.winter.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

internal enum class SessionMode { PLANNED, CONDITIONAL, OPTIONAL }
internal enum class SessionSource { LOCAL, IMPORTED }
internal data class MinuteRange(val min: Int, val max: Int) {
    init { require(min in 0..600 && max in min..600) }
}
internal data class Alternative(val sport: Sport, val title: String, val duration: MinuteRange?, val intensity: Intensity?) {
    init {
        require(validPlanText(title, 120))
        require(validDuration(sport, duration))
    }
}
internal data class WeekInfo(val title: String, val timezone: String) {
    init {
        require(validPlanText(title, 120))
        require(timezone in ZoneId.getAvailableZoneIds())
    }
}
internal data class WeeklyImport(val monday: LocalDate, val info: WeekInfo, val days: List<Session>,
    val invalid: Map<String, String> = emptyMap()) {
    init {
        require(monday.dayOfWeek == DayOfWeek.MONDAY)
        require(days.isNotEmpty() && days.size + invalid.size == 7)
        require(days.all { it.date in monday..monday.plusDays(6) } && days.distinctBy(Session::date).size == days.size)
    }
}
internal fun LocalDate.monday(): LocalDate = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

private val planLink = Regex("""(?i)(?:https?://|javascript:|data:|file://|content://)""")

internal fun validPlanText(text: String, limit: Int, allowBlank: Boolean = false): Boolean =
    text.length <= limit && (allowBlank || text.isNotBlank()) &&
        text.none { it.isISOControl() && it !in "\r\n\t" } && !planLink.containsMatchIn(text)

internal fun validDuration(sport: Sport, duration: MinuteRange?): Boolean =
    if (sport == Sport.REST) duration == MinuteRange(0, 0) else duration == null || duration.min > 0

internal val homeSports = setOf(Sport.STRENGTH, Sport.CALISTHENICS, Sport.BANDS, Sport.HIIT, Sport.MOBILITY, Sport.RECOVERY)
internal fun Session.withinHomeLimit(settings: Settings): Boolean =
    (sport !in homeSports || (duration?.max ?: 0) <= settings.maxMinutes) &&
        (alternative == null || alternative.sport !in homeSports || (alternative.duration?.max ?: 0) <= settings.maxMinutes)

internal fun WinterPlan.templateChoices(): List<Workout> =
    (workouts + listOf(winterA()).filterNot { builtIn -> workouts.any { it.id == builtIn.id && it.version == builtIn.version } })
        .filter { it.id !in adaptive.archived }
        .sortedWith(compareBy<Workout> { it.name }.thenByDescending { it.version })

internal fun WinterPlan.assignedTemplate(session: Session): Workout? =
    (workouts + winterA()).firstOrNull { it.id == session.workoutId && it.version == session.workoutVersion }

internal fun WinterPlan.templateCompatible(workout: Workout, day: Session): Boolean {
    val excluded = adaptive.profile.excluded.split(',').map(::aliasKey).filter(String::isNotBlank)
    val fitsSport = if (workout.kind == WorkoutKind.HIIT) day.sport == Sport.HIIT
        else day.sport in setOf(Sport.STRENGTH, Sport.CALISTHENICS, Sport.BANDS)
    return fitsSport && !(workout.kind == WorkoutKind.BAIR_2_B && workout.trial) && workout.id !in adaptive.archived && workout.valid(settings) &&
        day.duration?.let { workout.seconds() <= it.max * 60 } != false &&
        workout.blocks.flatMap(Block::steps).none { step -> excluded.any { aliasKey(step.name).contains(it) } }
}

internal fun WinterPlan.editSession(original: Session?, updated: Session, expectedDestination: Session?, replace: Boolean): WinterPlan {
    require(updated.withinHomeLimit(settings))
    require(original == null || sessions[original.date] == original) { "Session changed. Reopen the editor." }
    val actualDestination = sessions[updated.date]
    require(actualDestination == expectedDestination) { "Destination changed. Reopen the editor." }
    if (actualDestination != null && original?.date != updated.date) {
        require(replace && actualDestination.followUpId == null && actualDestination.activityId == null && actualDestination.status != Status.COMPLETED)
    }
    val workout = assignedTemplate(updated)
    if (original?.workoutId != updated.workoutId || original?.workoutVersion != updated.workoutVersion) {
        require(updated.workoutId == null || workout != null && templateCompatible(workout, updated))
    }
    require(original?.followUpId == null || (updated.followUpId == original.followUpId && original.followUp == updated.followUp))
    val retained = if (original == null) sessions else sessions - original.date
    require(updated.activityId == null || retained.values.none { it.date != updated.date && it.activityId == updated.activityId })
    return copy(sessions = retained + (updated.date to updated))
}

internal fun WinterPlan.deleteSession(expected: Session): WinterPlan {
    require(sessions[expected.date] == expected)
    require(expected.followUpId == null && expected.activityId == null && expected.status != Status.COMPLETED) { "Keep completed or linked history." }
    return copy(sessions = sessions - expected.date)
}
