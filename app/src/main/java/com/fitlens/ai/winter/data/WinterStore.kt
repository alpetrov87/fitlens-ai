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

    fun load(): WinterPlan = prefs.getString("plan", null)?.let(::readPlan) ?: WinterPlan()

    fun observeEnabled() = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "plan") trySend(Unit)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.map { runCatching { load().settings.enabled }.getOrDefault(false) }
        .distinctUntilChanged().flowOn(Dispatchers.IO)

    fun update(transform: (WinterPlan) -> WinterPlan): WinterPlan = synchronized(lock) {
        val plan = transform(load())
        check(prefs.edit().putString("plan", writePlan(plan).toString()).commit())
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
    return JSONObject().put("schema", 2).put("adaptive", writeAdaptive(plan.adaptive)).put("settings", JSONObject()
        .put("enabled", settings.enabled).put("goal", settings.goal.name)
        .put("weekly", JSONObject(settings.weekly.mapKeys { it.key.name }.mapValues { it.value.name }))
        .put("equipment", JSONArray(settings.equipment.map(Equipment::name)))
        .put("target", settings.targetMinutes).put("max", settings.maxMinutes)
        .put("avoidPlank", settings.avoidPlank).put("avoidHeavyCore", settings.avoidHeavyCore)
        .put("city", settings.city).put("mountain", settings.mountain))
        .put("sessions", JSONArray(plan.sessions.values.map {
            JSONObject().put("date", it.date.toString()).put("sport", it.sport.name).put("minutes", it.minutes)
                .put("intensity", it.intensity.name).put("status", it.status.name).put("activityId", it.activityId)
                .put("replaces", it.replaces?.name).put("workoutId", it.workoutId).put("workoutVersion", it.workoutVersion)
                .put("followUp", it.followUp?.name).put("followUpMinutes", it.followUpMinutes)
        })).put("workouts", JSONArray(plan.workouts.map(::writeWorkout)))
        .put("bodyLogs", JSONArray(plan.bodyLogs.map { (date, value) ->
            JSONObject().put("date", date.toString()).put("weight", value.weight).put("expenditure", value.totalExpenditure)
        }))
}

internal fun readPlan(text: String): WinterPlan {
    val json = JSONObject(text)
    require(json.optInt("schema", 0) in 0..2)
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
        Session(LocalDate.parse(it.getString("date")), enumValueOf(it.getString("sport")), it.getInt("minutes"),
            enumValueOf(it.optString("intensity", Intensity.MODERATE.name)), enumValueOf(it.optString("status", Status.PLANNED.name)),
            it.optLong("activityId").takeIf { id -> id > 0 },
            it.optString("replaces").takeIf(String::isNotBlank)?.let(Sport::valueOf),
            it.optString("workoutId").takeIf(String::isNotBlank), it.optInt("workoutVersion").takeIf { version -> version > 0 },
            it.optString("followUp").takeIf(String::isNotBlank)?.let(Sport::valueOf), it.optInt("followUpMinutes"))
    }?.associateBy(Session::date).orEmpty(), json.optJSONArray("workouts")?.objects(::readWorkout).orEmpty(), json.optJSONArray("bodyLogs")?.objects {
        LocalDate.parse(it.getString("date")) to BodyLog((it.opt("weight") as? Number)?.toDouble(),
            (it.opt("expenditure") as? Number)?.toDouble())
    }?.toMap().orEmpty(), readAdaptive(json.optJSONObject("adaptive")))
}
