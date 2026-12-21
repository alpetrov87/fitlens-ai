package com.fitlens.ai.winter.data

import android.content.Context
import com.fitlens.ai.data.*
import com.fitlens.ai.winter.domain.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

internal data class NutritionDay(
    val date: LocalDate,
    val calories: Double?,
    val protein: Double?,
    val carbs: Double?,
    val fat: Double?,
    val loggedMeals: Int,
    val hasDiary: Boolean = true,
    val expenditure: Double? = null,
    val weight: Double? = null,
    val sugar: Double? = null,
    val fiber: Double? = null,
    val alcoholCalories: Double? = null,
    val confirmed: Boolean = false,
    val activeCalories: Double? = null,
) {
    val macroDifference: Double? get() = if (calories != null && protein != null && carbs != null && fat != null)
        calories - (protein * 4 + carbs * 4 + fat * 9) else null
    val possiblyIncomplete: Boolean get() = loggedMeals < 3 || listOf(calories, protein, carbs, fat).any { it == null }
    // A total expenditure source already includes activity. MFP adjustments are not added.
    val balance: Double? get() = expenditure?.let { total -> calories?.takeUnless { possiblyIncomplete }?.minus(total) }
}

internal data class Signals(
    val activities: List<RecordedActivity> = emptyList(),
    val recoveryDays: List<GarminRecoveryDay> = emptyList(),
    val nutrition: List<NutritionDay> = emptyList(),
    val eventDays: Long? = null,
    val lastSync: java.time.Instant? = null,
    val events: List<CalendarEvent> = emptyList(),
    val historyWindow: Pair<LocalDate, LocalDate>? = null,
) {
    fun recovery(today: LocalDate): Recovery {
        val day = recoveryDays.firstOrNull { it.date == today.toString() }
        val recent = activities.filter { it.date in today.minusDays(1)..today }
        val loads = recent.mapNotNull(RecordedActivity::load)
        val effects = recent.mapNotNull(RecordedActivity::aerobicEffect)
        val windows = (2L..28L step 2).mapNotNull { offset ->
            val end = today.minusDays(offset)
            activities.filter { it.date in end.minusDays(1)..end }.mapNotNull(RecordedActivity::load).sumKnown()
        }
        return Recovery(day?.sleepMinutes, day?.hrvLastNightMs, day?.wellness?.get("hrvBaselineLow"),
            day?.wellness?.get("restingHr"), recoveryDays.filter { it.date in today.minusDays(28).toString()..today.minusDays(1).toString() }
                .mapNotNull { it.wellness["restingHr"] }.takeIf { it.size >= 7 }?.average(),
            loads.takeIf { it.isNotEmpty() }?.sum(), day?.wellness?.get("recoveryHours"),
            day?.wellness?.get("batteryLast"), effects.takeIf { it.isNotEmpty() }?.any { it >= 4 },
            windows.takeIf { it.size >= 4 }?.average()?.takeIf { it > 0 })
    }

    fun trend(today: LocalDate, days: Int): Trend {
        val period = today.minusDays((days - 1).toLong())..today
        val rows = activities.filter { it.date in period }.distinctBy(RecordedActivity::id)
        val food = nutrition.filter { it.date in period }
        val zones = (1..5).map { zone -> rows.mapNotNull { it.hrZonesSeconds[zone] }.sumKnown()?.div(60) }
        val recovery = recoveryDays.filter { it.date >= period.start.toString() && it.date <= today.toString() }
        return Trend(rows.map { it.date }.distinct().size.takeIf { rows.isNotEmpty() },
            rows.filter { it.sport?.aerobic == true }.mapNotNull(RecordedActivity::seconds).sumKnown()?.div(60),
            rows.filter { it.sport in listOf(Sport.TRAIL, Sport.WINTER_TRAIL, Sport.PARK_RUN) }.mapNotNull(RecordedActivity::distanceMeters).sumKnown()?.div(1000),
            rows.mapNotNull(RecordedActivity::elevationMeters).sumKnown(),
            rows.filter { it.sport in listOf(Sport.STRENGTH, Sport.BANDS, Sport.CALISTHENICS) }.mapNotNull(RecordedActivity::seconds).sumKnown()?.div(60),
            rows.filter { it.sport == Sport.SWIM }.mapNotNull(RecordedActivity::seconds).sumKnown()?.div(60),
            recovery.mapNotNull { it.hrvLastNightMs?.toDouble() }.averageKnown(),
            recovery.mapNotNull { it.wellness["restingHr"] }.averageKnown(),
            food.filterNot(NutritionDay::possiblyIncomplete).mapNotNull(NutritionDay::calories).averageKnown(),
            food.count(NutritionDay::hasDiary), food.mapNotNull(NutritionDay::weight).averageKnown(),
            recovery.mapNotNull { it.sleepMinutes?.toDouble() }.averageKnown(), zones,
            food.filterNot(NutritionDay::possiblyIncomplete).mapNotNull(NutritionDay::protein).averageKnown(),
            food.filterNot(NutritionDay::possiblyIncomplete).mapNotNull(NutritionDay::carbs).averageKnown(),
            food.filterNot(NutritionDay::possiblyIncomplete).mapNotNull(NutritionDay::fat).averageKnown(),
            food.mapNotNull(NutritionDay::balance).averageKnown())
    }
}

internal data class Trend(
    val activeDays: Int?, val aerobicMinutes: Double?, val runningKm: Double?, val elevation: Double?,
    val strengthMinutes: Double?, val swimMinutes: Double?, val hrv: Double?, val restingHr: Double?,
    val calories: Double?, val foodDays: Int, val weight: Double?, val sleepMinutes: Double?,
    val zonesMinutes: List<Double?>, val protein: Double?, val carbs: Double?, val fat: Double?, val balance: Double?,
)

private fun List<Double>.sumKnown() = takeIf { it.isNotEmpty() }?.sum()
private fun List<Double>.averageKnown() = takeIf { it.isNotEmpty() }?.average()

internal fun GarminActivity.asWinterActivity(): RecordedActivity? {
    val date = runCatching { LocalDate.parse(startTimeLocal.take(10)) }.getOrNull() ?: return null
    if (activityId <= 0) return null
    val key = activityTypeKey.lowercase(Locale.ROOT)
    val sport = when {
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
    return RecordedActivity(activityId, date, sport, durationSeconds, distanceMeters, elevationGainMeters,
        averageHeartRate, wellness["aerobic"], wellness["trainingLoad"],
        (1..5).mapNotNull { zone -> wellness["hrZone$zone"]?.let { zone to it } }.toMap(), name, activityTypeKey, workoutId, workoutName,
        runCatching { java.time.LocalDateTime.parse(startTimeLocal.replace(' ', 'T')) }.getOrNull(), exerciseNames, wellness["anaerobic"],
        startTimeGmt?.let { raw ->
            val iso = raw.replace(' ', 'T')
            runCatching { java.time.Instant.parse(iso) }.getOrNull()
                ?: runCatching { java.time.LocalDateTime.parse(iso).toInstant(java.time.ZoneOffset.UTC) }.getOrNull()
        })
}

internal fun Signals.withBodyLogs(logs: Map<LocalDate, BodyLog>): Signals {
    val diary = nutrition.associateBy(NutritionDay::date)
    val active = recoveryDays.associate { it.date to it.wellness["activeCalories"] }
    val expenditure = recoveryDays.mapNotNull { day -> day.wellness["totalExpenditure"]?.let { LocalDate.parse(day.date) to it } }.toMap()
    return copy(nutrition = (diary.keys + logs.keys + expenditure.keys).map { date ->
        val day = diary[date] ?: NutritionDay(date, null, null, null, null, 0, hasDiary = false)
        val log = logs[date]
        day.copy(weight = log?.weight, expenditure = expenditure[date] ?: log?.totalExpenditure, activeCalories = active[date.toString()])
    })
}

internal data class GarminMatchCache(
    val activities: List<RecordedActivity>,
    val historyWindow: Pair<LocalDate, LocalDate>?,
    val lastSync: java.time.Instant?,
) {
    fun reconcile(plan: WinterPlan, today: LocalDate, dates: Set<LocalDate>? = null): WinterPlan =
        autoMatch(plan, activities, historyWindow, today, dates)

    fun confirmImport(plan: WinterPlan, preview: WeekReview, today: LocalDate, replace: Set<LocalDate>): WinterPlan {
        val updated = confirmWeek(plan, preview, today, replace)
        val changed = preview.changedDates(replace)
        return if (changed.isEmpty()) updated else reconcile(updated, today, changed)
    }
}

internal fun loadGarminMatchCache(context: Context, today: LocalDate): GarminMatchCache {
    val cached = SharedPreferencesImportedMetricsStore(context).activityCacheBetween(
        today.minusDays(89).toString(), today.toString())
    return GarminMatchCache(cached.rows.mapNotNull(GarminActivity::asWinterActivity), cached.historyWindow, cached.lastSync)
}

internal fun Signals.withGarminMatchCache(cache: GarminMatchCache): Signals =
    copy(activities = cache.activities, historyWindow = cache.historyWindow, lastSync = cache.lastSync)

internal fun loadSignals(context: Context, today: LocalDate): Signals {
    val store = SharedPreferencesImportedMetricsStore(context)
    val from = today.minusDays(89).toString()
    val diary = MfpHistoryStore(context).days().mapNotNull {
        val date = runCatching { LocalDate.parse(it.date) }.getOrNull() ?: return@mapNotNull null
        NutritionDay(date, it.totals["calories"], it.totals["protein"], it.totals["carbs"], it.totals["fat"],
            it.foods.map(MfpFoodPreview::meal).filter(String::isNotBlank).distinct().size,
            sugar = it.totals["sugar"], fiber = it.totals["fiber"], alcoholCalories = it.totals["alcoholCalories"])
    }
    val csv = store.latestMyFitnessPal()?.let { metrics ->
        val date = runCatching { LocalDate.parse(metrics.date) }.getOrNull()
        date?.let {
            NutritionDay(it, metrics.calories?.toDouble(), metrics.proteinGrams?.toDouble(),
                metrics.carbsGrams?.toDouble(), metrics.fatGrams?.toDouble(), 0)
        }
    }
    val days = (diary + listOfNotNull(csv)).distinctBy(NutritionDay::date)
    val events = CalendarEventStore(context).all()
    val event = events.mapNotNull {
        runCatching { LocalDate.parse(it.date) }.getOrNull()
    }.filter { it >= today }.minOrNull()
    return Signals(recoveryDays = store.recoveryBetween(from, today.toString()), nutrition = days,
        eventDays = event?.let { ChronoUnit.DAYS.between(today, it) }, events = events)
        .withGarminMatchCache(loadGarminMatchCache(context, today))
}
