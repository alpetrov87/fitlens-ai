package com.fitlens.ai.winter.domain

import java.time.DayOfWeek
import java.time.LocalDate

internal enum class Goal { MAINTENANCE, BASE, STRENGTH, WEIGHT, RECOVERY }
internal enum class Intensity { EASY, MODERATE, HARD }
internal enum class Equipment { SHOES, POOL, BIKE, TRAINER, SKIS, BANDS, SUPPORT }
internal enum class Status { PLANNED, COMPLETED, SKIPPED, REPLACED }
internal enum class Sport(val aerobic: Boolean, val muscular: Boolean, val outdoors: Boolean, val equipment: Equipment?) {
    TRAIL(true, true, true, Equipment.SHOES),
    WINTER_TRAIL(true, true, true, Equipment.SHOES),
    PARK_RUN(true, false, true, Equipment.SHOES),
    HIKE(true, true, true, Equipment.SHOES),
    WALK(true, false, true, Equipment.SHOES),
    SWIM(true, true, false, Equipment.POOL),
    CYCLE(true, false, true, Equipment.BIKE),
    INDOOR_CYCLE(true, false, false, Equipment.TRAINER),
    ALPINE_SKI(false, true, true, Equipment.SKIS),
    SKI_TOUR(true, true, true, Equipment.SKIS),
    STRENGTH(false, true, false, null),
    CALISTHENICS(false, true, false, null),
    BANDS(false, true, false, Equipment.BANDS),
    HIIT(true, true, false, null),
    MOBILITY(false, false, false, null),
    RECOVERY(false, false, false, null),
    REST(false, false, false, null),
}

internal val defaultWeek = DayOfWeek.entries.zip(listOf(
    Sport.SWIM, Sport.CALISTHENICS, Sport.SWIM, Sport.STRENGTH, Sport.SWIM, Sport.TRAIL, Sport.HIKE,
)).toMap()

internal data class Settings(
    val enabled: Boolean = false,
    val goal: Goal = Goal.MAINTENANCE,
    val weekly: Map<DayOfWeek, Sport> = defaultWeek,
    val equipment: Set<Equipment> = setOf(Equipment.SHOES),
    val targetMinutes: Int = 18,
    val maxMinutes: Int = 20,
    val avoidPlank: Boolean = false,
    val avoidHeavyCore: Boolean = false,
    val city: String = "",
    val mountain: String = "",
) {
    init { require(targetMinutes in 5..maxMinutes && maxMinutes <= 20) }
}

internal data class Session(
    val date: LocalDate,
    val sport: Sport,
    val minutes: Int?,
    val intensity: Intensity? = Intensity.MODERATE,
    val status: Status = Status.PLANNED,
    val activityId: Long? = null,
    val replaces: Sport? = null,
    val workoutId: String? = null,
    val workoutVersion: Int? = null,
    val followUp: Sport? = null,
    val followUpMinutes: Int = 0,
    val maximumMinutes: Int? = null,
    val title: String = "",
    val notes: String = "",
    val mode: SessionMode = SessionMode.PLANNED,
    val alternative: Alternative? = null,
    val templateHint: String? = null,
    val source: SessionSource = SessionSource.LOCAL,
    val timezone: String? = null,
    val ignoredActivityIds: Set<Long> = emptySet(),
    val followUpId: Long? = null,
) {
    val duration: MinuteRange? get() = minutes?.let { MinuteRange(it, maximumMinutes ?: it) }

    init {
        require(minutes != null || maximumMinutes == null)
        require(validDuration(sport, duration))
        require(validPlanText(title, 120, allowBlank = true) && validPlanText(notes, 500, allowBlank = true))
        require(templateHint == null || validPlanText(templateHint, 120))
        require(timezone == null || timezone in java.time.ZoneId.getAvailableZoneIds())
        require(if (followUp == null) followUpMinutes == 0 else followUpMinutes in 1..600)
    }
}

internal data class BodyLog(val weight: Double?, val totalExpenditure: Double?) {
    init {
        require(weight == null || weight.isFinite() && weight > 0)
        require(totalExpenditure == null || totalExpenditure.isFinite() && totalExpenditure > 0)
    }
}

internal data class WinterPlan(
    val settings: Settings = Settings(),
    val sessions: Map<LocalDate, Session> = emptyMap(),
    val workouts: List<Workout> = emptyList(),
    val bodyLogs: Map<LocalDate, BodyLog> = emptyMap(),
    val adaptive: AdaptiveData = AdaptiveData(),
    val weeks: Map<LocalDate, WeekInfo> = emptyMap(),
) {
    fun session(date: LocalDate): Session = sessions[date] ?: settings.weekly.getValue(date.dayOfWeek).let {
        Session(date, it, if (it == Sport.REST) 0 else if (it.outdoors || it == Sport.SWIM) 40 else settings.targetMinutes)
    }
}
