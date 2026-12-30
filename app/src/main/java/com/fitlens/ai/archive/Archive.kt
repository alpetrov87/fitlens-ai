package com.fitlens.ai.archive

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

internal val sports = "run trail_run ride mtb swim pool_swim open_water_swim walk hike strength hiit mobility alpine_ski ski_touring other unknown".split(" ")
internal data class Window(val days: Int, val end: LocalDate, val zone: ZoneId) {
    init { require(days in listOf(7, 28, 90)) }
    val start = end.minusDays(days - 1L)
}

internal data class Measure(val value: Double?, val valid: Int, val missing: Int)
internal data class Totals(val count: Int?, val timer: Measure, val distance: Measure, val ascent: Measure)
internal sealed interface LiveCapabilities {
    data class Available(val unsupported: Set<String>) : LiveCapabilities
    data object Unavailable : LiveCapabilities
}

internal data class Archive(
    val window: Window, val activities: Int, val wellness: Int, val latest: Instant?,
    val overall: Totals, val groups: Map<String, Totals>,
    val sleep: Measure, val hrv: Measure, val rhr: Measure,
    val live: LiveCapabilities? = null,
)

private fun JSONObject.integer(key: String) = (get(key) as Int).also { require(it >= 0) }
private fun JSONObject.date(key: String) = LocalDate.parse(get(key) as String)
private fun JSONObject.utc(key: String) = Instant.parse((get(key) as String).also { require(it.endsWith("Z")) })
private fun JSONObject.fields(vararg names: String) {
    require(keys().asSequence().toSet() == names.toSet())
}
private fun JSONObject.checkAge(key: String, known: Boolean) {
    require(get(key) == if (known) "stale" else "unknown")
}

private fun JSONObject.measure(key: String, samples: Int): Measure {
    val m = getJSONObject(key)
    m.fields("value", "valid_samples", "missing_samples", "freshness")
    val valid = m.integer("valid_samples")
    val missing = m.integer("missing_samples")
    require(valid <= samples && missing == samples - valid)
    val value = if (m.isNull("value")) null else (m.get("value") as Number).toDouble()
    require((value != null) == (valid > 0))
    require(value == null || value.isFinite() && value >= 0)
    m.checkAge("freshness", value != null)
    return Measure(value, valid, missing)
}

private fun JSONObject.totals(covered: Boolean): Totals {
    fields("activity_count", "count_freshness", "timer_seconds", "distance_m", "elevation_gain_m")
    val count = if (isNull("activity_count")) null else integer("activity_count")
    require(covered == (count != null))
    checkAge("count_freshness", covered)
    return Totals(count, measure("timer_seconds", count ?: 0), measure("distance_m", count ?: 0),
        measure("elevation_gain_m", count ?: 0))
}

private fun JSONObject.coverage(key: String, w: Window): List<LocalDate> {
    val obj = getJSONObject(key)
    val array = obj.getJSONArray("covered_dates")
    require(array.length() <= w.days)
    val dates = (0 until array.length()).map { LocalDate.parse(array.get(it) as String) }
    require(dates.all { it in w.start..w.end } && dates == dates.distinct().sorted())
    require(obj.get("coverage") == if (dates.size == w.days) "complete" else "partial")
    return dates
}

private fun JSONArray.validate(version: Int, w: Window, dates: List<LocalDate>, computed: Instant): Instant? {
    require(length() == dates.size)
    return dates.mapIndexed { i, date ->
        val item = getJSONObject(i)
        val fetched = item.utc("fetched_at")
        require(item.date("date") == date && fetched <= computed)
        val day = fetched.atZone(w.zone).toLocalDate()
        if (version == 1) {
            item.fields("date", "fetched_at")
            require(date in day.minusDays(7)..day.minusDays(1))
        } else {
            item.fields("date", "fetched_at", "kind", "first_day", "last_day")
            val first = item.date("first_day")
            val last = item.date("last_day")
            require(date in first..last && last < day)
            when (item.get("kind")) {
                "rolling" -> require(first == day.minusDays(7) && last == day.minusDays(1))
                "backfill" -> require(first >= day.minusDays(90) && ChronoUnit.DAYS.between(first, last) <= 6)
                else -> error("kind")
            }
        }
        fetched
    }.maxOrNull()
}

internal fun parseArchive(body: String, w: Window): Archive {
    val root = JSONObject(body)
    val version = root.integer("version")
    require(version in 1..2 && root.get("source") == "archive")
    val s = root.getJSONObject("summary")
    require(s.integer("days") == w.days && s.date("start_date") == w.start && s.date("end_date") == w.end)
    require(s.get("timezone") == w.zone.id && s.get("current_day_incomplete") == false)
    require(s.get("source") == "derived" && s.get("algorithm") == "training-v1")
    val computed = s.utc("computed_at")
    require(w.end < computed.atZone(w.zone).toLocalDate())
    val a = s.coverage("activity_coverage", w)
    val b = s.coverage("wellness_coverage", w)
    val latest = root.getJSONArray("evidence").validate(version, w, (a + b).distinct().sorted(), computed)
    val overall = s.getJSONObject("overall").totals(a.isNotEmpty())
    val bySport = s.getJSONObject("by_sport")
    val groups = bySport.keys().asSequence().associateWith {
        require(it in sports)
        bySport.getJSONObject(it).totals(true).also { row -> require(row.count!! > 0) }
    }
    require(groups.values.sumOf { it.count!!.toLong() } == (overall.count ?: 0).toLong())
    for (field in listOf(Totals::timer, Totals::distance, Totals::ascent)) {
        val total = field(overall)
        val parts = groups.values.map(field)
        require(parts.sumOf { it.valid.toLong() } == total.valid.toLong())
        val sum = parts.sumOf { it.value ?: 0.0 }
        require(sum.isFinite() && abs(sum - (total.value ?: 0.0)) <= 1e-6 * maxOf(1.0, sum))
    }
    return Archive(w, a.size, b.size, latest, overall, groups,
        s.measure("mean_sleep_seconds", b.size), s.measure("mean_hrv_ms", b.size), s.measure("mean_rhr_bpm", b.size))
}
