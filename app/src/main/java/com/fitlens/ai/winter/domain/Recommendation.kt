package com.fitlens.ai.winter.domain

import java.time.Duration
import java.time.Instant

internal enum class Location { CITY, MOUNTAIN }
internal enum class Conditions { SUITABLE, WINTER_SUITABLE, UNSUITABLE }
internal data class Weather(
    val observedAt: Instant,
    val conditions: Conditions,
    val temperature: Double? = null,
    val feelsLike: Double? = null,
    val precipitation: Double? = null,
    val wind: Double? = null,
    val snow: Double? = null,
    val iceRisk: Boolean? = null,
    val daylight: Boolean? = null,
)
internal fun interface WeatherProvider { fun observation(location: Location): Weather? }

internal data class Recovery(
    val sleepMinutes: Int? = null,
    val hrv: Int? = null,
    val hrvLowerBaseline: Double? = null,
    val restingHr: Double? = null,
    val restingHrBaseline: Double? = null,
    val recentLoad: Double? = null,
    val recoveryHours: Double? = null,
    val bodyBattery: Double? = null,
    val recentHardSession: Boolean? = null,
    val typicalTwoDayLoad: Double? = null,
)
internal enum class Reason { SCHEDULE, RECOVERY, WEATHER, EQUIPMENT, TIME, EVENT, WINTER, DISABLED, UNKNOWN_RECOVERY, UNKNOWN_WEATHER }
internal enum class Confidence { LOW, MEDIUM, HIGH }
internal data class Option(val sport: Sport, val minutes: Int, val intensity: Intensity, val followUp: Sport? = null, val followUpMinutes: Int = 0)
internal data class Advice(val primary: Option, val alternatives: List<Option>, val reasons: Set<Reason>, val confidence: Confidence)

internal fun recommend(
    session: Session,
    settings: Settings,
    time: Int,
    recovery: Recovery,
    fatigue: Int?,
    soreness: Int?,
    eventDays: Long?,
    weather: WeatherProvider,
    now: Instant,
    reducedOverride: Boolean? = null,
): Advice {
    val rest = Option(Sport.REST, 0, Intensity.EASY)
    if (!settings.enabled) return Advice(rest, emptyList(), setOf(Reason.DISABLED), Confidence.LOW)
    val reasons = linkedSetOf(Reason.SCHEDULE)
    val recoveryKnown = listOf(recovery.sleepMinutes, recovery.hrv, recovery.restingHr, recovery.bodyBattery,
        recovery.recentLoad, fatigue, soreness).count { it != null }
    if (recoveryKnown == 0) reasons += Reason.UNKNOWN_RECOVERY
    val reduced = reducedOverride ?: ((recovery.sleepMinutes ?: 360) < 360 ||
        (recovery.hrv != null && recovery.hrvLowerBaseline != null && recovery.hrv < recovery.hrvLowerBaseline) ||
        (recovery.restingHr != null && recovery.restingHrBaseline != null && recovery.restingHr > recovery.restingHrBaseline + 7) ||
        (recovery.recoveryHours ?: 0.0) > 24 || (recovery.bodyBattery ?: 100.0) < 25 ||
        (recovery.recentLoad != null && recovery.typicalTwoDayLoad != null &&
            recovery.recentLoad > recovery.typicalTwoDayLoad * 1.5) ||
        recovery.recentHardSession == true || (fatigue ?: 0) >= 3 || (soreness ?: 0) >= 3 ||
        settings.goal == Goal.RECOVERY)
    if (reduced) reasons += Reason.RECOVERY
    val eventNear = eventDays != null && eventDays in 0..2
    if (eventNear) reasons += Reason.EVENT

    fun conditions(sport: Sport): Conditions? {
        val location = when (sport) {
            Sport.TRAIL, Sport.WINTER_TRAIL, Sport.HIKE, Sport.ALPINE_SKI, Sport.SKI_TOUR -> Location.MOUNTAIN
            else -> Location.CITY
        }
        val value = weather.observation(location) ?: return null
        if (value.observedAt > now || Duration.between(value.observedAt, now) > Duration.ofHours(6)) return null
        return if (value.iceRisk == true || value.daylight == false) Conditions.UNSUITABLE else value.conditions
    }
    fun available(sport: Sport): Boolean =
        (sport.equipment == null || sport.equipment in settings.equipment) &&
            (!sport.outdoors || conditions(sport)?.let {
                it != Conditions.UNSUITABLE && (sport !in listOf(Sport.ALPINE_SKI, Sport.SKI_TOUR) || it == Conditions.WINTER_SUITABLE)
            } == true)

    // A recommendation can use available time as a working input. It never writes an imported duration.
    val recommendationTarget = session.duration?.max ?: time.coerceIn(0, 600)
    val minutes = minOf(time.coerceIn(0, 600), recommendationTarget)
    if (minutes < recommendationTarget) reasons += Reason.TIME
    val planned = session.sport
    if (planned.equipment != null && planned.equipment !in settings.equipment) reasons += Reason.EQUIPMENT
    if (planned.outdoors) {
        val condition = conditions(planned)
        if (condition == null) reasons += Reason.UNKNOWN_WEATHER
        else if (!available(planned) && (planned.equipment == null || planned.equipment in settings.equipment)) reasons += Reason.WEATHER
    }
    val intensity = when {
        reduced || eventNear || recoveryKnown == 0 -> Intensity.EASY
        settings.goal in listOf(Goal.BASE, Goal.WEIGHT) && planned.aerobic -> Intensity.EASY
        else -> session.intensity ?: Intensity.EASY
    }
    fun option(sport: Sport): Option {
        if (sport == Sport.REST) return rest
        val cap = when {
            reduced -> minOf(20, settings.targetMinutes)
            sport in listOf(Sport.CALISTHENICS, Sport.STRENGTH, Sport.BANDS, Sport.HIIT) -> settings.targetMinutes
            sport == Sport.PARK_RUN && planned in listOf(Sport.TRAIL, Sport.WINTER_TRAIL) &&
                minutes >= 40 && available(Sport.HIKE) -> minOf(40, minutes - 10)
            sport == Sport.PARK_RUN -> 40
            else -> minutes
        }
        return Option(sport, minOf(minutes, cap), if (sport == Sport.RECOVERY || sport == Sport.MOBILITY) Intensity.EASY else intensity)
    }
    val candidates = when {
        reduced -> listOf(Sport.RECOVERY, Sport.MOBILITY)
        planned in listOf(Sport.TRAIL, Sport.WINTER_TRAIL, Sport.HIKE) -> listOf(Sport.SKI_TOUR, Sport.PARK_RUN, Sport.INDOOR_CYCLE, Sport.CALISTHENICS)
        planned in listOf(Sport.CYCLE, Sport.INDOOR_CYCLE) -> listOf(Sport.INDOOR_CYCLE, Sport.PARK_RUN, Sport.WALK, Sport.CALISTHENICS)
        planned == Sport.SWIM -> listOf(Sport.CALISTHENICS, Sport.BANDS, Sport.MOBILITY)
        else -> listOf(if (settings.goal == Goal.STRENGTH) Sport.STRENGTH else Sport.CALISTHENICS, Sport.MOBILITY)
    }
    val alternatives = candidates.distinct().filter { it != planned && available(it) }.map {
        val candidate = option(it)
        val hikeTime = minOf(30, minutes - candidate.minutes)
        if (it == Sport.PARK_RUN && planned in listOf(Sport.TRAIL, Sport.WINTER_TRAIL) && hikeTime >= 10 && available(Sport.HIKE)) {
            candidate.copy(followUp = Sport.HIKE, followUpMinutes = hikeTime)
        } else candidate
    }
    val primary = when {
        minutes < 5 -> rest
        reduced -> option(Sport.RECOVERY)
        planned == Sport.HIIT && intensity == Intensity.EASY -> option(Sport.MOBILITY)
        available(planned) -> option(planned)
        else -> alternatives.firstOrNull() ?: rest
    }
    if (primary.sport == Sport.SKI_TOUR && primary.sport != planned) reasons += Reason.WINTER
    val confidence = when {
        recoveryKnown <= 1 || Reason.UNKNOWN_WEATHER in reasons -> Confidence.LOW
        recoveryKnown >= 4 -> Confidence.HIGH
        else -> Confidence.MEDIUM
    }
    return Advice(primary, (if (minutes >= 5) alternatives + rest else listOf(rest)).filter { it != primary }, reasons, confidence)
}
