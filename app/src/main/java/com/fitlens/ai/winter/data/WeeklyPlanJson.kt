package com.fitlens.ai.winter.data

import com.fitlens.ai.winter.domain.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

internal const val WEEK_JSON_LIMIT = 128 * 1024
internal class WeeklyPlanError(val field: String, val problem: String) : IllegalArgumentException("$field: $problem")

internal fun parseWeek(text: String, settings: Settings, allowPartial: Boolean = false): WeeklyImport {
    if (text.length > WEEK_JSON_LIMIT || text.toByteArray().size > WEEK_JSON_LIMIT) fail("JSON", "Too large")
    checkJsonSyntax(text)
    val root = JSONObject(text)
    root.keysAt("JSON", "schema", "version", "weekStart", "timezone", "title", "days")
    if (root.opt("schema") != "bair.weekly-plan") fail("schema", "Expected bair.weekly-plan")
    if (root.opt("version") != 1) fail("version", "Expected 1")
    val monday = root.dateAt("weekStart", "weekStart")
    if (monday.dayOfWeek != DayOfWeek.MONDAY) fail("weekStart", "Expected Monday")
    val zone = root.textAt("timezone", "timezone", 120)
    if (zone !in ZoneId.getAvailableZoneIds()) fail("timezone", "Expected an IANA zone")
    val title = root.textAt("title", "title", 120)
    val array = root.optJSONArray("days") ?: fail("days", "Expected array")
    if (array.length() != 7) fail("days", "Expected seven dates")
    val dates = mutableSetOf<LocalDate>()
    val invalid = mutableMapOf<String, String>()
    val days = (0 until array.length()).mapNotNull { index ->
        val row = array.optJSONObject(index) ?: fail("days[$index]", "Expected object")
        val prefix = "days[$index]"
        val date = row.dateAt("date", "$prefix.date")
        val path = "$prefix ($date)"
        if (date !in monday..monday.plusDays(6) || !dates.add(date)) fail("$path.date", "Outside week or duplicate")
        try {
            row.keysAt(path, "date", "sport", "title", "duration", "intensity", "mode", "notes", "templateHint", "alternative")
            val sport = normalizeSport(row.optString("sport"), exact = true) ?: fail("$path.sport", "Required")
            val duration = row.durationAt(sport, "$path.duration")
            val mode = row.enumAt<SessionMode>("mode", "$path.mode") ?: fail("$path.mode", "Required")
            val alternative = if (row.has("alternative")) {
                val item = row.optJSONObject("alternative") ?: fail("$path.alternative", "Expected object")
                item.keysAt("$path.alternative", "sport", "title", "duration", "intensity")
                val other = normalizeSport(item.optString("sport"), exact = true) ?: fail("$path.alternative.sport", "Required")
                Alternative(other, item.textAt("title", "$path.alternative.title", 120), item.durationAt(other, "$path.alternative.duration"),
                    item.enumAt<Intensity>("intensity", "$path.alternative.intensity"))
            } else null
            Session(date, sport, duration?.min, row.enumAt<Intensity>("intensity", "$path.intensity"),
                maximumMinutes = duration?.max?.takeIf { it != duration.min },
                title = row.textAt("title", "$path.title", 120),
                notes = if (row.has("notes")) row.textAt("notes", "$path.notes", 500, optional = true) else "",
                mode = mode, alternative = alternative,
                templateHint = if (row.has("templateHint")) row.textAt("templateHint", "$path.templateHint", 120) else null,
                source = SessionSource.IMPORTED, timezone = zone).also {
                    if (!it.withinHomeLimit(settings)) fail("$path.duration", "Exceeds home workout limit")
                }
        } catch (error: WeeklyPlanError) {
            if (!allowPartial) throw error
            invalid[error.field] = error.problem
            null
        }
    }
    if (days.isEmpty()) fail(invalid.keys.first(), invalid.values.first())
    return WeeklyImport(monday, WeekInfo(title, zone), days.sortedBy(Session::date), invalid)
}

internal fun writeWeek(week: WeeklyImport): JSONObject = JSONObject().put("schema", "bair.weekly-plan")
    .put("version", 1).put("weekStart", week.monday.toString()).put("timezone", week.info.timezone).put("title", week.info.title)
    .put("days", JSONArray(week.days.sortedBy(Session::date).map { day ->
        publicDay(day.sport, day.title, day.duration, day.intensity).put("date", day.date.toString())
            .put("mode", day.mode.name).apply {
                if (day.notes.isNotEmpty()) put("notes", day.notes)
                day.templateHint?.let { put("templateHint", it) }
                day.alternative?.let { put("alternative", publicDay(it.sport, it.title, it.duration, it.intensity)) }
            }
    }))

internal fun exportWeek(plan: WinterPlan, monday: LocalDate, fallbackTitle: String, sportTitle: (Sport) -> String, zone: ZoneId): WeeklyImport {
    val info = plan.weeks[monday] ?: WeekInfo(fallbackTitle, zone.id.takeIf { it in ZoneId.getAvailableZoneIds() } ?: "UTC")
    return WeeklyImport(monday, info, (0L..6L).map { offset ->
        val day = plan.session(monday.plusDays(offset))
        day.copy(title = day.title.ifBlank { sportTitle(day.sport) }, templateHint = day.templateHint ?: day.workoutId?.takeIf { validPlanText(it, 120) })
    })
}

private fun publicDay(sport: Sport, title: String, duration: MinuteRange?, intensity: Intensity?) =
    JSONObject().put("sport", sport.name).put("title", title)
        .put("duration", duration?.let { JSONObject().put("min", it.min).put("max", it.max) } ?: JSONObject.NULL)
        .put("intensity", intensity?.name ?: JSONObject.NULL)

private fun fail(field: String, reason: String): Nothing = throw WeeklyPlanError(field, reason)
private fun JSONObject.keysAt(path: String, vararg allowed: String) {
    keys().asSequence().firstOrNull { it !in allowed }?.let { fail("$path.${it.take(60).replace(Regex("[^A-Za-z0-9_-]"), "_")}", "Unknown field") }
}
private fun JSONObject.textAt(key: String, path: String, size: Int, optional: Boolean = false): String {
    val text = opt(key) as? String ?: fail(path, "Expected text")
    if (!validPlanText(text, size, allowBlank = optional)) fail(path, "Invalid text or link")
    return text
}
private fun JSONObject.dateAt(key: String, path: String): LocalDate {
    val raw = textAt(key, path, 10)
    if (!raw.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))) fail(path, "Expected ISO date")
    return runCatching { LocalDate.parse(raw) }.getOrElse { fail(path, "Invalid date") }
}
private inline fun <reified T : Enum<T>> JSONObject.enumAt(key: String, path: String): T? {
    if (!has(key)) fail(path, "Required")
    if (isNull(key)) return null
    val token = opt(key) as? String ?: fail(path, "Invalid value")
    return enumValues<T>().firstOrNull { it.name == token } ?: fail(path, "Unknown value")
}
private fun JSONObject.durationAt(sport: Sport, path: String): MinuteRange? {
    if (!has("duration")) fail(path, "Required")
    val range = if (isNull("duration")) null else {
        val fields = optJSONObject("duration") ?: fail(path, "Expected range")
        fields.keysAt(path, "min", "max")
        val min = fields.opt("min") as? Int ?: fail("$path.min", "Expected integer")
        val max = fields.opt("max") as? Int ?: fail("$path.max", "Expected integer")
        if (min !in 0..600 || max !in min..600) fail(path, "Invalid range")
        MinuteRange(min, max)
    }
    if (!validDuration(sport, range)) fail(path, "REST requires 0–0; other ranges require 1–600")
    return range
}

// Android's JSONObject accepts some non-JSON forms. Bound depth and check strict syntax before decoding.
private fun checkJsonSyntax(text: String) {
    val token = Regex("""[\t\r\n ]*("(?:[^"\\\u0000-\u001f]|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*+"|-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?|true|false|null|[{}\[\]:,])""")
    var cursor = 0
    fun next(): String? {
        val match = token.matchAt(text, cursor) ?: return null
        cursor = match.range.last + 1
        return match.groupValues[1]
    }
    fun value(first: String?, depth: Int) {
        if (first == null || depth > 12) fail("JSON", "Invalid or excessively nested JSON")
        when (first) {
            "{", "[" -> {
                val objectValue = first == "{"
                val close = if (objectValue) "}" else "]"
                val keys = mutableSetOf<String>()
                var item = next()
                if (item == close) return
                while (true) {
                    if (objectValue) {
                        if (item?.startsWith('"') != true || !keys.add(JSONArray("[$item]").getString(0)) || next() != ":")
                            fail("JSON", "Invalid or duplicate object member")
                        item = next()
                    }
                    value(item, depth + 1)
                    val separator = next()
                    if (separator == close) return
                    if (separator != ",") fail("JSON", "Expected separator")
                    item = next()
                }
            }
            "}", "]", ":", "," -> fail("JSON", "Unexpected token")
        }
    }
    val start = next()
    if (start != "{") fail("JSON", "Expected object")
    value(start, 0)
    if (text.substring(cursor).any { it !in " \t\r\n" }) fail("JSON", "Unexpected trailing content")
}
