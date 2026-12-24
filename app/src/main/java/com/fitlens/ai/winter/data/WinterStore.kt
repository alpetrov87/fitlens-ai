package com.fitlens.ai.winter.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import com.fitlens.ai.winter.domain.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate

internal class WinterStore(context: Context) {
    private val prefs = context.getSharedPreferences("winter_training", Context.MODE_PRIVATE)

    fun load(): WinterPlan = synchronized(lock) {
        prefs.getString("plan", null)?.let(::readPlan) ?: WinterPlan()
    }

    fun observePlan() = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "plan") trySend(Unit)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.map { runCatching { load() }.getOrNull() }
        .distinctUntilChanged().flowOn(Dispatchers.IO)

    fun observeEnabled() = observePlan().map { it?.settings?.enabled ?: false }.distinctUntilChanged()

    fun update(transform: (WinterPlan) -> WinterPlan): WinterPlan = synchronized(lock) {
        val raw = prefs.getString("plan", null)
        val previous = raw?.let(::readPlan) ?: WinterPlan()
        val plan = transform(previous)
        if (plan != previous) {
            val encoded = writePlan(plan).toString()
            if (!prefs.edit().putString("plan", encoded).commit()) {
                prefs.edit().putString("plan", raw).commit()
                error("Could not save winter plan")
            }
        }
        plan
    }

    private companion object { val lock = Any() }
}

internal fun <T> JSONArray.objects(read: (JSONObject) -> T): List<T> =
    (0 until length()).map { read(getJSONObject(it)) }

private inline fun <reified T : Enum<T>> JSONArray.enums(): Set<T> =
    (0 until length()).map { enumValueOf<T>(getString(it)) }.toSet()

internal fun writeWorkout(workout: Workout): JSONObject = JSONObject()
    .put("schema", 1).put("id", workout.id).put("version", workout.version).put("name", workout.name)
    .put("kind", workout.kind.name).put("difficulty", workout.difficulty.name).put("weeklySeconds", workout.weeklySeconds).put("targetRpe", workout.targetRpe).put("trial", workout.trial)
    .put("blocks", JSONArray(workout.blocks.map { block ->
        JSONObject().put("rounds", block.rounds).put("steps", JSONArray(block.steps.map {
            JSONObject().put("name", it.name).put("kind", it.kind.name).put("amount", it.amount)
                .put("secondsPerRep", it.secondsPerRep).put("unilateral", it.unilateral)
                .put("equipment", it.equipment?.name).put("restrictions", JSONArray(it.restrictions.map(Restriction::name)))
                .put("substitution", it.substitution).put("garminName", it.garminName).put("execution", it.execution)
                .put("primary", JSONArray(it.primary.map { m -> m.name })).put("secondary", JSONArray(it.secondary.map { m -> m.name }))
        }))
    }))

internal fun readWorkout(json: JSONObject): Workout {
    require(json.optInt("schema", 1) == 1)
    return Workout(
        id = json.getString("id"), version = json.getInt("version"), name = json.getString("name"),
        kind = enumValueOf(json.getString("kind")), difficulty = enumValueOf(json.getString("difficulty")),
        weeklySeconds = json.optInt("weeklySeconds"),
        targetRpe = (json.opt("targetRpe") as? Number)?.toInt(), trial = json.optBoolean("trial"),
        blocks = json.getJSONArray("blocks").objects { block ->
            Block(block.getInt("rounds"), block.getJSONArray("steps").objects {
                Step(it.getString("name"), enumValueOf(it.getString("kind")), it.getInt("amount"),
                    it.optInt("secondsPerRep", 3), it.optBoolean("unilateral"),
                    it.optString("equipment").takeIf(String::isNotBlank)?.let(Equipment::valueOf),
                    it.optJSONArray("restrictions")?.enums() ?: emptySet(), it.optString("substitution"), it.optString("garminName"), it.optString("execution"),
                    it.optJSONArray("primary").strings().map(Muscle::valueOf).toSet(),
                    it.optJSONArray("secondary").strings().map(Muscle::valueOf).toSet())
            })
        },
    )
}

internal fun writePlan(plan: WinterPlan): JSONObject {
    val settings = plan.settings
    return JSONObject().put("schema", 3).put("adaptive", writeAdaptive(plan.adaptive)).put("settings", JSONObject()
        .put("enabled", settings.enabled).put("goal", settings.goal.name)
        .put("weekly", JSONObject(settings.weekly.mapKeys { it.key.name }.mapValues { it.value.name }))
        .put("equipment", JSONArray(settings.equipment.map(Equipment::name)))
        .put("target", settings.targetMinutes).put("max", settings.maxMinutes)
        .put("avoidPlank", settings.avoidPlank).put("avoidHeavyCore", settings.avoidHeavyCore)
        .put("city", settings.city).put("mountain", settings.mountain))
        .put("sessions", JSONArray(plan.sessions.values.map {
            JSONObject().put("date", it.date.toString()).put("sport", it.sport.name).put("minutes", it.minutes)
                .put("intensity", it.intensity?.name).put("status", it.status.name).put("activityId", it.activityId)
                .put("replaces", it.replaces?.name).put("workoutId", it.workoutId).put("workoutVersion", it.workoutVersion)
                .put("followUpId", it.followUpId).put("followUp", it.followUp?.name).put("followUpMinutes", it.followUpMinutes)
                .put("maxMinutes", it.maximumMinutes).put("title", it.title).put("notes", it.notes)
                .put("mode", it.mode.name).put("templateHint", it.templateHint).put("source", it.source.name)
                .put("timezone", it.timezone).put("ignoredIds", JSONArray(it.ignoredActivityIds.toList()))
                .put("alternative", it.alternative?.let { alt ->
                    JSONObject().put("sport", alt.sport.name).put("title", alt.title)
                        .put("min", alt.duration?.min).put("max", alt.duration?.max).put("intensity", alt.intensity?.name)
                })
        })).put("weeks", JSONArray(plan.weeks.map { (monday, info) ->
            JSONObject().put("monday", monday.toString()).put("title", info.title).put("timezone", info.timezone)
        })).put("workouts", JSONArray(plan.workouts.map(::writeWorkout)))
        .put("bodyLogs", JSONArray(plan.bodyLogs.map { (date, value) ->
            JSONObject().put("date", date.toString()).put("weight", value.weight).put("expenditure", value.totalExpenditure)
        }))
}

internal fun readPlan(text: String): WinterPlan {
    val json = JSONObject(text)
    val schema = if (json.has("schema")) json.opt("schema") else 0
    require(schema is Int && schema in 0..3)
    val raw = json.optJSONObject("settings") ?: JSONObject()
    val weekly = raw.optJSONObject("weekly")
    val settings = Settings(
        raw.optBoolean("enabled"), Goal.valueOf(raw.optString("goal", Goal.MAINTENANCE.name)),
        defaultWeek.mapValues { (day, sport) -> Sport.valueOf(weekly?.optString(day.name, sport.name) ?: sport.name) },
        raw.optJSONArray("equipment")?.enums() ?: Settings().equipment,
        raw.optInt("target", 18), raw.optInt("max", 20), raw.optBoolean("avoidPlank"),
        raw.optBoolean("avoidHeavyCore"), raw.optString("city"), raw.optString("mountain"),
    )
    return WinterPlan(settings, json.optJSONArray("sessions")?.objects {
        Session(LocalDate.parse(it.getString("date")), enumValueOf(it.getString("sport")), if (schema < 3) it.getInt("minutes") else it.number("minutes"),
            it.optString("intensity").takeIf(String::isNotBlank)?.let(Intensity::valueOf)
                ?: Intensity.MODERATE.takeIf { schema < 3 }, enumValueOf(it.optString("status", Status.PLANNED.name)),
            it.optLong("activityId").takeIf { id -> id > 0 },
            it.optString("replaces").takeIf(String::isNotBlank)?.let(Sport::valueOf),
            it.optString("workoutId").takeIf(String::isNotBlank), it.optInt("workoutVersion").takeIf { version -> version > 0 },
            it.optString("followUp").takeIf(String::isNotBlank)?.let(Sport::valueOf), it.optInt("followUpMinutes"),
            maximumMinutes = it.number("maxMinutes"), title = it.optString("title"), notes = it.optString("notes"),
            mode = SessionMode.valueOf(it.optString("mode", SessionMode.PLANNED.name)),
            alternative = it.optJSONObject("alternative")?.let { alt ->
                Alternative(Sport.valueOf(alt.getString("sport")), alt.getString("title"),
                    alt.number("min")?.let { min -> MinuteRange(min, alt.getInt("max")) },
                    alt.optString("intensity").takeIf(String::isNotBlank)?.let(Intensity::valueOf))
            },
            templateHint = it.optString("templateHint").takeIf(String::isNotBlank),
            source = SessionSource.valueOf(it.optString("source", SessionSource.LOCAL.name)),
            timezone = it.optString("timezone").takeIf(String::isNotBlank),
            followUpId = (it.opt("followUpId") as? Number)?.toLong(),
            ignoredActivityIds = it.optJSONArray("ignoredIds")?.let { ids ->
                (0 until ids.length()).map(ids::getLong).toSet()
            }.orEmpty())
    }?.associateBy(Session::date).orEmpty(), json.optJSONArray("workouts")?.objects(::readWorkout).orEmpty(), json.optJSONArray("bodyLogs")?.objects {
        LocalDate.parse(it.getString("date")) to BodyLog((it.opt("weight") as? Number)?.toDouble(),
            (it.opt("expenditure") as? Number)?.toDouble())
    }?.toMap().orEmpty(), readAdaptive(json.optJSONObject("adaptive")),
        json.optJSONArray("weeks")?.objects {
            LocalDate.parse(it.getString("monday")) to WeekInfo(it.getString("title"), it.getString("timezone"))
        }?.toMap().orEmpty())
}

private fun JSONObject.number(key: String): Int? = (opt(key) as? Number)?.toInt()
