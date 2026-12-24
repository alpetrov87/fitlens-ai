package com.fitlens.ai.data

import android.content.Context
import com.fitlens.ai.winter.data.*
import org.json.JSONArray
import org.json.JSONObject

/** Only parsed daily measurements are stored locally; source CSV files and account credentials are not. */
class SharedPreferencesImportedMetricsStore(context: Context) : ImportedMetricsStore {
    private val winterStore = WinterStore(context)
    private val preferences = context.getSharedPreferences("fitlens_imports", Context.MODE_PRIVATE)
    private val lock = GLOBAL_LOCK

    override fun latestGarmin(): ImportedDailyMetrics? = synchronized(lock) {
        readRows().filter { it.garminData || it.garminPersonalApiData }.maxByOrNull(ImportedDailyMetrics::date)
    }

    override fun latestMyFitnessPal(): ImportedDailyMetrics? = synchronized(lock) {
        readRows().filter(ImportedDailyMetrics::myFitnessPalData).maxByOrNull(ImportedDailyMetrics::date)
    }

    override fun clear() = synchronized(lock) {
        check(preferences.edit().remove(KEY_DAILY).remove(KEY_GARMIN_ACTIVITIES).remove(KEY_GARMIN_RECOVERY).remove("recovery_written").remove("garmin_history_from").remove("garmin_history_to").remove("garmin_activities_synced_at").commit()) { "Не успях да изтрия импортираните данни." }
    }

    override fun clearGarmin() = synchronized(lock) {
        val rows = readRows().map { row ->
            if (row.garminData || row.garminPersonalApiData) row.copy(
                steps = null, activeMinutes = null, distanceKm = null,
                garminCaloriesConsumed = null, garminNutritionJson = null, garminNutritionStatus = null,
                garminData = false, garminPersonalApiData = false,
            ) else row
        }.filter { it.myFitnessPalData }
        val array = JSONArray().apply { rows.forEach { put(it.toJson()) } }
        check(preferences.edit().putString(KEY_DAILY, array.toString()).remove(KEY_GARMIN_ACTIVITIES).remove(KEY_GARMIN_RECOVERY).remove("recovery_written").remove("garmin_history_from").remove("garmin_history_to").remove("garmin_activities_synced_at").commit()) { "Не успях да изтрия Garmin данните." }
    }

    internal fun lastActivitySync(): java.time.Instant? = synchronized(lock) {
        preferences.getLong("garmin_activities_synced_at", 0).takeIf { it > 0 && preferences.contains(KEY_GARMIN_ACTIVITIES) }
            ?.let(java.time.Instant::ofEpochMilli)
    }

    internal fun activityHistoryWindow(): Pair<java.time.LocalDate, java.time.LocalDate>? = synchronized(lock) {
        if (!preferences.contains(KEY_GARMIN_ACTIVITIES)) return@synchronized null
        val from = preferences.getString("garmin_history_from", null) ?: return@synchronized null
        val to = preferences.getString("garmin_history_to", null) ?: return@synchronized null
        runCatching { java.time.LocalDate.parse(from) to java.time.LocalDate.parse(to) }.getOrNull()
    }

    internal fun activityCacheBetween(start: String, end: String): CachedGarminActivities = synchronized(lock) {
        CachedGarminActivities(activitiesBetween(start, end), activityHistoryWindow(), lastActivitySync())
    }

    override fun activitiesForDate(date: String): List<GarminActivity> = synchronized(lock) {
        val activities = readActivities()
        (0 until activities.length()).mapNotNull { index ->
            runCatching { activities.getJSONObject(index).toActivity() }.getOrNull()
        }.filter { it.startTimeLocal.startsWith(date) }.sortedBy(GarminActivity::startTimeLocal)
    }

    override fun activitiesBetween(startDate: String, endDate: String): List<GarminActivity> = synchronized(lock) {
        readActivitiesList().filter { it.startTimeLocal.take(10) in startDate..endDate }
            .sortedBy(GarminActivity::startTimeLocal)
    }

    override fun replaceGarminActivities(date: String, activities: List<GarminActivity>) =
        replaceGarminActivitiesBetween(date, date, activities)

    override fun replaceGarminActivitiesBetween(startDate: String, endDate: String, activities: List<GarminActivity>) {
        val cache = synchronized(lock) {
            val retained = readActivitiesList().filterNot { it.startTimeLocal.take(10) in startDate..endDate }
            val rows = (retained + activities).asReversed().distinctBy(GarminActivity::activityId)
                .sortedBy(GarminActivity::startTimeLocal)
            val array = JSONArray().apply { rows.forEach { put(it.toJson()) } }
            val previous = activityHistoryWindow()
            val start = java.time.LocalDate.parse(startDate)
            val end = java.time.LocalDate.parse(endDate)
            val contiguous = previous != null && previous.second.plusDays(1) >= start && previous.first.minusDays(1) <= end
            val from = if (contiguous) minOf(previous!!.first, start) else start
            val to = if (contiguous) maxOf(previous!!.second, end) else end
            check(preferences.edit().putString(KEY_GARMIN_ACTIVITIES, array.toString())
                .putLong("garmin_activities_synced_at", System.currentTimeMillis())
                .putString("garmin_history_from", from.toString()).putString("garmin_history_to", to.toString())
                .commit()) { "Не успях да запазя Garmin историята." }
            GarminMatchCache(rows.mapNotNull { it.asWinterActivity() }, from to to, lastActivitySync())
        }
        // Never nest the preferences and plan locks.
        winterStore.update { cache.reconcile(it, java.time.LocalDate.now()) }
    }

    internal fun lastRecoveryWrite() = preferences.getLong("recovery_written", 0)
        .takeIf { it > 0 }?.let(java.time.Instant::ofEpochMilli)

    override fun recoveryBetween(startDate: String, endDate: String): List<GarminRecoveryDay> = synchronized(lock) {
        val array = readRecovery()
        (0 until array.length()).mapNotNull { i -> runCatching { array.getJSONObject(i).toRecovery() }.getOrNull() }
            .filter { it.date in startDate..endDate }.sortedBy(GarminRecoveryDay::date)
    }

    override fun replaceGarminRecoveryBetween(startDate: String, endDate: String, recovery: List<GarminRecoveryDay>) = synchronized(lock) {
        val all = recoveryBetween("0000-01-01", "9999-12-31").filterNot { it.date in startDate..endDate } + recovery
        val array = JSONArray().apply { all.sortedBy(GarminRecoveryDay::date).forEach { put(it.toJson()) } }
        check(preferences.edit().putString(KEY_GARMIN_RECOVERY, array.toString())
            .putLong("recovery_written", System.currentTimeMillis()).commit()) { "Не успях да запазя данните за сън и HRV." }
    }

    private fun readActivitiesList(): List<GarminActivity> {
        val current = readActivities()
        return (0 until current.length()).mapNotNull { index ->
            runCatching { current.getJSONObject(index).toActivity() }.getOrNull()
        }
    }

    override fun mergeAll(metrics: List<ImportedDailyMetrics>) = synchronized(lock) {
        val rows = readRows().associateBy(ImportedDailyMetrics::date).toMutableMap()
        for (metricsForDate in metrics) {
            val previous = rows[metricsForDate.date] ?: ImportedDailyMetrics(metricsForDate.date)
            rows[metricsForDate.date] = when {
                metricsForDate.garminData -> previous.copy(
                    steps = metricsForDate.steps ?: previous.steps,
                    activeMinutes = metricsForDate.activeMinutes ?: previous.activeMinutes,
                    distanceKm = metricsForDate.distanceKm ?: previous.distanceKm,
                    garminData = true,
                    garminPersonalApiData = false,
                    garminCaloriesConsumed = null, garminNutritionJson = null, garminNutritionStatus = null,
                )
                metricsForDate.garminPersonalApiData -> previous.copy(
                    steps = metricsForDate.steps,
                    activeMinutes = metricsForDate.activeMinutes,
                    distanceKm = metricsForDate.distanceKm,
                    garminCaloriesConsumed = metricsForDate.garminCaloriesConsumed,
                    garminNutritionJson = if (metricsForDate.garminNutritionStatus == "unavailable") previous.garminNutritionJson else metricsForDate.garminNutritionJson,
                    garminNutritionStatus = metricsForDate.garminNutritionStatus,
                    garminData = false,
                    garminPersonalApiData = true,
                )
                metricsForDate.myFitnessPalData -> previous.copy(
                    calories = metricsForDate.calories ?: previous.calories,
                    calorieGoal = metricsForDate.calorieGoal ?: previous.calorieGoal,
                    proteinGrams = metricsForDate.proteinGrams ?: previous.proteinGrams,
                    carbsGrams = metricsForDate.carbsGrams ?: previous.carbsGrams,
                    fatGrams = metricsForDate.fatGrams ?: previous.fatGrams,
                    myFitnessPalData = true,
                )
                else -> previous
            }
        }
        val array = JSONArray().apply { rows.values.sortedBy(ImportedDailyMetrics::date).forEach { put(it.toJson()) } }
        check(preferences.edit().putString(KEY_DAILY, array.toString()).commit()) {
            "Не успях да запазя импортираните данни на устройството."
        }
    }

    private fun readRows(): List<ImportedDailyMetrics> {
        val text = preferences.getString(KEY_DAILY, null) ?: return emptyList()
        val array = JSONArray(text)
        return (0 until array.length()).mapNotNull { index ->
            runCatching { array.getJSONObject(index).toMetrics() }.getOrNull()
        }
    }

    private fun ImportedDailyMetrics.toJson() = JSONObject()
        .put("date", date)
        .put("steps", steps.jsonValue())
        .put("activeMinutes", activeMinutes.jsonValue())
        .put("distanceKm", distanceKm.jsonValue())
        .put("calories", calories.jsonValue())
        .put("calorieGoal", calorieGoal.jsonValue())
        .put("proteinGrams", proteinGrams.jsonValue())
        .put("carbsGrams", carbsGrams.jsonValue())
        .put("fatGrams", fatGrams.jsonValue())
        .put("garminData", garminData)
        .put("garminPersonalApiData", garminPersonalApiData)
        .put("garminCaloriesConsumed", garminCaloriesConsumed.jsonValue())
        .put("garminNutritionJson", garminNutritionJson ?: JSONObject.NULL)
        .put("garminNutritionStatus", garminNutritionStatus ?: JSONObject.NULL)
        .put("myFitnessPalData", myFitnessPalData)

    private fun JSONObject.toMetrics() = ImportedDailyMetrics(
        date = getString("date"),
        steps = optNullableInt("steps"),
        activeMinutes = optNullableInt("activeMinutes"),
        distanceKm = optNullableDouble("distanceKm"),
        calories = optNullableInt("calories"),
        calorieGoal = optNullableInt("calorieGoal"),
        proteinGrams = optNullableInt("proteinGrams"),
        carbsGrams = optNullableInt("carbsGrams"),
        fatGrams = optNullableInt("fatGrams"),
        garminData = optBoolean("garminData"),
        garminPersonalApiData = optBoolean("garminPersonalApiData"),
        garminCaloriesConsumed = optNullableInt("garminCaloriesConsumed"),
        myFitnessPalData = optBoolean("myFitnessPalData"),
        garminNutritionJson = optString("garminNutritionJson").takeUnless { isNull("garminNutritionJson") || it.isBlank() },
        garminNutritionStatus = optString("garminNutritionStatus").takeUnless { isNull("garminNutritionStatus") || it.isBlank() },
    )

    private fun Int?.jsonValue(): Any = this ?: JSONObject.NULL
    private fun Double?.jsonValue(): Any = this ?: JSONObject.NULL
    private fun JSONObject.optNullableInt(key: String): Int? = if (isNull(key)) null else optInt(key)
    private fun JSONObject.optNullableDouble(key: String): Double? = if (isNull(key)) null else optDouble(key)

    private fun readActivities(): JSONArray = JSONArray(preferences.getString(KEY_GARMIN_ACTIVITIES, "[]"))

    private fun readRecovery(): JSONArray = JSONArray(preferences.getString(KEY_GARMIN_RECOVERY, "[]"))

    private fun GarminRecoveryDay.toJson() = JSONObject().put("date", date)
        .put("sleepMinutes", sleepMinutes.jsonValue()).put("hrvLastNightMs", hrvLastNightMs.jsonValue())
        .put("hrvStatus", hrvStatus ?: JSONObject.NULL).put("wellness", JSONObject(wellness))

    private fun JSONObject.toRecovery() = GarminRecoveryDay(getString("date"), optNullableInt("sleepMinutes"),
        optNullableInt("hrvLastNightMs"), optString("hrvStatus").takeIf { it.isNotBlank() && it != "null" }, readWellness(optJSONObject("wellness")))

    private fun GarminActivity.toJson() = JSONObject()
        .put("wellness", JSONObject(wellness)).put("activityId", activityId).put("name", name).put("activityTypeKey", activityTypeKey)
        .put("startTimeLocal", startTimeLocal).put("durationSeconds", durationSeconds.jsonValue())
        .put("startTimeGmt", startTimeGmt)
        .put("distanceMeters", distanceMeters.jsonValue()).put("calories", calories.jsonValue())
        .put("steps", steps.jsonValue()).put("averageHeartRate", averageHeartRate.jsonValue())
        .put("maxHeartRate", maxHeartRate.jsonValue()).put("elevationGainMeters", elevationGainMeters.jsonValue())
        .put("workoutId", workoutId).put("workoutName", workoutName).put("exerciseNames", JSONArray(exerciseNames.toList()))

    private fun JSONObject.toActivity() = GarminActivity(
        activityId = getLong("activityId"), name = getString("name"),
        activityTypeKey = getString("activityTypeKey"), startTimeLocal = getString("startTimeLocal"),
        startTimeGmt = optString("startTimeGmt").ifBlank { null },
        durationSeconds = optNullableDouble("durationSeconds"), distanceMeters = optNullableDouble("distanceMeters"),
        calories = optNullableInt("calories"), steps = optNullableInt("steps"),
        averageHeartRate = optNullableInt("averageHeartRate"), maxHeartRate = optNullableInt("maxHeartRate"),
        elevationGainMeters = optNullableDouble("elevationGainMeters"),
        workoutId = (opt("workoutId") as? Number)?.toLong(),
        workoutName = opt("workoutName") as? String,
        exerciseNames = optJSONArray("exerciseNames")?.let { rows ->
            (0 until rows.length()).mapNotNull { rows.opt(it) as? String }.toSet()
        }.orEmpty(),
        wellness = readWellness(optJSONObject("wellness")),
    )

    private companion object {
        val GLOBAL_LOCK = Any()
        const val KEY_DAILY = "daily_metrics_v1"
        const val KEY_GARMIN_ACTIVITIES = "garmin_activities_v1"
        const val KEY_GARMIN_RECOVERY = "garmin_recovery_v1"
    }
}


internal data class CachedGarminActivities(
    val rows: List<GarminActivity>,
    val historyWindow: Pair<java.time.LocalDate, java.time.LocalDate>?,
    val lastSync: java.time.Instant?,
)
