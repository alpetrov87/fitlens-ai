package com.fitlens.ai.winter.data

import com.fitlens.ai.winter.domain.StepKind
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

internal const val GARMIN_CONNECT = "https://connect.garmin.com"
internal const val GARMIN_WORKOUTS_PAGE = "$GARMIN_CONNECT/app/workouts"

internal fun isGarminWebPage(raw: String): Boolean {
    val uri = runCatching { URI(raw) }.getOrNull() ?: return false
    return uri.scheme == "https" && uri.host in setOf("connect.garmin.com", "sso.garmin.com") &&
        uri.userInfo == null && uri.port in listOf(-1, 443)
}

internal fun isGarminWorkoutPage(raw: String): Boolean {
    if (!isGarminWebPage(raw)) return false
    val uri = URI(raw)
    return uri.host == "connect.garmin.com" && uri.path.trimEnd('/') == "/app/workouts"
}

internal fun garminWorkoutId(value: String): String? = value.takeIf { it.matches(Regex("[1-9][0-9]{0,29}")) }

internal fun ChatWorkout.garminWebPayload(): JSONObject {
    val strength = sport == ChatSport.STRENGTH
    val sportId = if (strength) 5 else 9
    val sportType = JSONObject().put("sportTypeId", sportId)
        .put("sportTypeKey", if (strength) "strength_training" else "hiit").put("displayOrder", sportId)
    var order = 0
    fun timeCondition() = JSONObject().put("conditionTypeId", 2).put("conditionTypeKey", "time")
        .put("displayOrder", 2).put("displayable", true)
    fun step(type: String, typeId: Int, amount: Int, exercise: GarminExercise? = null, reps: Boolean = false): JSONObject {
        val condition = if (reps) JSONObject().put("conditionTypeId", 10).put("conditionTypeKey", "reps")
            .put("displayOrder", 10).put("displayable", true) else timeCondition()
        return JSONObject().put("type", "ExecutableStepDTO").put("stepOrder", ++order)
            .put("stepType", JSONObject().put("stepTypeId", typeId).put("stepTypeKey", type).put("displayOrder", typeId))
            .put("endCondition", condition).put("endConditionValue", amount)
            .put("targetType", JSONObject().put("workoutTargetTypeId", 1).put("workoutTargetTypeKey", "no.target")
                .put("displayOrder", 1)).apply {
                exercise?.let {
                    put("category", it.webCategory)
                    put("exerciseName", it.webExercise)
                }
            }
    }
    val steps = JSONArray().put(step("warmup", 1, warmupSeconds))
    // Expand repeats so that each step has one sequence number. The importer already bounds the total.
    for (group in groups) repeat(group.rounds) {
        group.steps.forEach {
            steps.put(if (it.exercise == null) step("rest", 5, it.step.amount)
            else step("interval", 3, it.step.amount, it.exercise, it.step.kind == StepKind.REPS))
        }
    }
    cooldownSeconds?.let { steps.put(step("cooldown", 2, it)) }
    return JSONObject().put("workoutName", name).put("sportType", sportType)
        .put("estimatedDurationInSecs", totalSeconds).put("author", JSONObject())
        .put("workoutSegments", JSONArray().put(JSONObject().put("segmentOrder", 1)
            .put("sportType", sportType).put("workoutSteps", steps)))
}

internal fun ChatWorkout.garminChecklist() = buildString {
    appendLine(name)
    appendLine(if (sport == ChatSport.STRENGTH) "Силова" else "HIIT")
    appendLine("Загрявка · $warmupSeconds сек")
    for (group in groups) {
        appendLine("${group.rounds} кръга")
        group.steps.forEach {
            val unit = if (it.step.kind == StepKind.REPS) "повт." else "сек"
            appendLine("${it.step.name} · ${it.step.amount} $unit")
        }
    }
    cooldownSeconds?.let { appendLine("Разпускане · $it сек") }
}
