package com.fitlens.ai.winter.data

import com.fitlens.ai.winter.domain.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

internal fun writeAdaptive(data: AdaptiveData): JSONObject {
    val profile = data.profile
    return JSONObject().put("profile", JSONObject()
        .put("mode", profile.mode.name).put("primary", profile.primary).put("secondary", profile.secondary)
        .put("preferred", JSONArray(profile.preferred.map { it.name }))
        .put("frequency", profile.frequency).put("maxMinutes", profile.maxMinutes).put("venue", profile.venue.name)
        .put("excluded", profile.excluded).put("temporary", profile.temporary)
        .put("availability", JSONObject(profile.availability.mapKeys { it.key.name }))
        .put("returnDays", profile.easyReturnDays).put("hardEffect", profile.hardEffect)
        .put("minimumSleep", profile.minimumSleep).put("workloadRatio", profile.workloadRatio)
        .put("weeklyTargets", JSONObject(profile.weeklyTargets.mapKeys { it.key.name })))
        .put("aliases", JSONObject(data.aliases.mapValues {
            JSONObject().put("category", it.value.category.name).put("templateId", it.value.templateId).put("version", it.value.version)
        }))
        .put("baseline", data.baseline?.toString())
        .put("measurements", JSONArray(data.measurements.map {
            JSONObject().put("at", it.at.toString()).put("weight", it.weight).put("waist", it.waist)
                .put("standardized", it.standardized).put("source", it.source)
                .put("navel", it.navel).put("height", it.height).put("conditions", it.conditions).put("notes", it.notes)
        }))
        .put("target", JSONObject().put("weight", data.bodyTarget.weight).put("waist", data.bodyTarget.waist)
            .put("until", data.bodyTarget.until?.toString()))
        .put("feedback", JSONObject(data.feedback.mapKeys { it.key.toString() }.mapValues {
            val f = it.value
            JSONObject().put("rpe", f.rpe).put("fatigue", f.fatigue).put("soreness", f.soreness)
                .put("comparison", f.comparison).put("changes", f.changes)
                .put("templateId", f.templateId).put("version", f.version)
                .put("enjoyment", f.enjoyment).put("discomfort", f.discomfort).put("notes", f.notes)
        }))
        .put("confirmedDiary", JSONArray(data.confirmedDiary.map(LocalDate::toString)))
        .put("archived", JSONArray(data.archived.toList()))
}
internal fun readAdaptive(json: JSONObject?): AdaptiveData {
    if (json == null) return AdaptiveData()
    val p = json.optJSONObject("profile") ?: JSONObject()
    val t = json.optJSONObject("target") ?: JSONObject()
    return AdaptiveData(
        profile = TrainingProfile(TrainingMode.valueOf(p.optString("mode", "WINTER")), p.optString("primary"),
            p.optString("secondary"), p.optJSONArray("preferred").strings().map(Sport::valueOf).toSet(),
            p.optInt("frequency", 5), p.optInt("maxMinutes", 60), Venue.valueOf(p.optString("venue", "ANY")),
            p.optString("excluded"), p.optString("temporary"),
            p.optJSONObject("availability").entries { k, v -> DayOfWeek.valueOf(k) to (v as Number).toInt() },
            p.optInt("returnDays", 14), p.optDouble("hardEffect", 4.0), p.optInt("minimumSleep", 360),
            p.optDouble("workloadRatio", 1.5),
            p.optJSONObject("weeklyTargets").entries { k, v -> Sport.valueOf(k) to (v as Number).toInt() }),
        aliases = json.optJSONObject("aliases").entries { key, v ->
            val item = v as JSONObject
            key to ActivityLabel(Category.valueOf(item.getString("category")), item.optString("templateId").ifBlank { null }, item.number("version")?.toInt())
        },
        baseline = json.optString("baseline").ifBlank { null }?.let(LocalDateTime::parse),
        measurements = json.optJSONArray("measurements")?.objects {
            Measurement(LocalDateTime.parse(it.getString("at")), it.number("weight"), it.number("waist"),
                it.number("navel"), it.number("height"), it.optString("conditions"), it.optString("notes"),
                it.optBoolean("standardized"), it.optString("source"))
        }.orEmpty(),
        bodyTarget = BodyTarget(t.number("weight"), t.number("waist"), t.optString("until").ifBlank { null }?.let(LocalDate::parse)),
        feedback = json.optJSONObject("feedback").entries { key, v ->
            val f = v as JSONObject
            key.toLong() to Feedback(f.getInt("rpe"), f.number("fatigue")?.toInt(), f.number("soreness")?.toInt(),
                f.number("enjoyment")?.toInt(), f.optBoolean("discomfort"), f.optString("notes"),
                f.optString("comparison"), f.optString("changes"), f.optString("templateId").ifBlank { null }, f.number("version")?.toInt())
        },
        confirmedDiary = json.optJSONArray("confirmedDiary").strings().map(LocalDate::parse).toSet(),
        archived = json.optJSONArray("archived").strings().toSet(),
    )
}
internal fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map(::getString)
private fun JSONObject.number(key: String) = (opt(key) as? Number)?.toDouble()
private fun <K,V> JSONObject?.entries(transform: (String, Any) -> Pair<K,V>): Map<K,V> =
    if (this == null) emptyMap() else keys().asSequence().associate { transform(it, get(it)) }
