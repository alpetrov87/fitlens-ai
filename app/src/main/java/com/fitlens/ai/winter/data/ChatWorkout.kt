package com.fitlens.ai.winter.data

import com.fitlens.ai.winter.domain.Block
import com.fitlens.ai.winter.domain.Step
import com.fitlens.ai.winter.domain.StepKind
import com.fitlens.ai.winter.domain.Workout
import com.fitlens.ai.winter.domain.WorkoutKind
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.security.MessageDigest

internal enum class ChatSport { STRENGTH, HIIT }

internal enum class GarminExercise(
    val id: String, val title: String, val category: Int, val exercise: Int,
    val webCategory: String, val webExercise: String,
) {
    SQUAT("squat", "Клек", 28, 61, "SQUAT", "SQUAT"),
    PUSH_UP("push_up", "Лицева опора", 22, 77, "PUSH_UP", "PUSH_UP"),
    LUNGE("lunge", "Напад", 17, 32, "LUNGE", "LUNGE"),
    PLANK("plank", "Планк", 19, 43, "PLANK", "PLANK"),
    BAND_ROW("band_row", "Гребане с ластик", 37, 35, "BANDED_EXERCISES", "ROW"),
}

internal data class ChatStep(val step: Step, val exercise: GarminExercise? = null)
internal data class ChatGroup(val rounds: Int, val steps: List<ChatStep>)

internal data class ChatWorkout(
    val name: String, val sport: ChatSport, val warmupSeconds: Int,
    val groups: List<ChatGroup>, val cooldownSeconds: Int?,
) {
    val totalSeconds: Int get() = warmupSeconds + groups.sumOf { group ->
        group.rounds * group.steps.sumOf { it.step.seconds() }
    } + (cooldownSeconds ?: 0)

    fun asWorkout() = Workout(name = name, kind = if (sport == ChatSport.HIIT) WorkoutKind.HIIT else WorkoutKind.CUSTOM,
        blocks = listOf(Block(steps = listOf(Step("Загрявка", StepKind.WARMUP, warmupSeconds)))) +
            groups.map { Block(it.rounds, it.steps.map(ChatStep::step)) } +
            listOfNotNull(cooldownSeconds?.let { Block(steps = listOf(Step("Разпускане", StepKind.TIMED, it))) }))

    fun asFit(): ByteArray {
        val catalog = groups.flatMap(ChatGroup::steps).associate { it.step.name to it.exercise }
        return asWorkout().garminFile(exerciseFor = { step -> catalog[step.name]?.let { it.category to it.exercise } },
            isCooldown = { it.name == "Разпускане" })
    }

    fun uploadBody(): String = JSONObject().put("version", 1).put("name", name).put("sport", sport.name.lowercase(java.util.Locale.ROOT))
        .put("warmupSeconds", warmupSeconds).put("groups", JSONArray(groups.map { group ->
            JSONObject().put("rounds", group.rounds).put("steps", JSONArray(group.steps.map { item ->
                JSONObject().put("type", if (item.exercise == null) "rest" else "exercise").apply {
                    item.exercise?.let {
                        put("exerciseId", it.id)
                        put("garminCategory", it.category)
                        put("garminExercise", it.exercise)
                    }
                    val step = item.step
                    if (step.kind == StepKind.REPS) {
                        put("reps", step.amount)
                        put("secondsPerRep", step.secondsPerRep)
                    } else put("seconds", step.amount)
                }
            }))
        })).apply { cooldownSeconds?.let { put("cooldownSeconds", it) } }.toString()
}

internal fun workoutKey(body: String): String = MessageDigest.getInstance("SHA-256")
    .digest(body.toByteArray()).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

internal class ChatWorkoutError(message: String) : IllegalArgumentException(message)

internal fun parseChatWorkout(raw: String): ChatWorkout {
    if (raw.length !in 1..16_384) throw ChatWorkoutError("Постави JSON до 16 KB.")
    // Bound nesting before handing untrusted text to the platform's recursive JSON decoder.
    var depth = 0
    var quote: Char? = null
    var escaped = false
    for (char in raw) {
        if (quote != null) {
            when {
                escaped -> escaped = false
                char == '\\' -> escaped = true
                char == quote -> quote = null
            }
        } else when (char) {
            '"', '\'' -> quote = char
            '{', '[' -> if (++depth > 8) throw ChatWorkoutError("JSON съдържа прекалено дълбоко влагане.")
            '}', ']' -> if (--depth < 0) throw ChatWorkoutError("Невалиден JSON.")
        }
    }
    val doc = try {
        val parser = JSONTokener(raw)
        val root = parser.nextValue() as? JSONObject
        if (root == null || parser.nextClean() != '\u0000') throw ChatWorkoutError("Очаква се един JSON обект.")
        root
    } catch (_: org.json.JSONException) {
        throw ChatWorkoutError("Невалиден JSON.")
    }
    doc.fields("version", "name", "sport", "warmupSeconds", "groups", "cooldownSeconds")
    doc.number("version", 1..1)
    val name = (doc.opt("name") as? String)?.trim()?.takeIf { it.length in 1..80 && it.none(Char::isISOControl) }
        ?: throw ChatWorkoutError("Името трябва да съдържа от 1 до 80 знака.")
    val sport = when (doc.opt("sport")) {
        "strength" -> ChatSport.STRENGTH
        "hiit" -> ChatSport.HIIT
        else -> throw ChatWorkoutError("Поддържаните спортове са strength и hiit.")
    }
    val warmup = doc.number("warmupSeconds", 1..600)
    val cooldown = if (doc.has("cooldownSeconds")) doc.number("cooldownSeconds", 1..600) else null
    val groups = doc.rows("groups", 1..12).map { group ->
        group.fields("rounds", "steps")
        val rounds = group.number("rounds", 1..12)
        val steps = group.rows("steps", 1..24).map { row ->
            when (row.opt("type")) {
                "rest" -> {
                    row.fields("type", "seconds")
                    ChatStep(Step("Почивка", StepKind.REST, row.number("seconds", 1..600)))
                }
                "exercise" -> {
                    row.fields("type", "exerciseId", "seconds", "reps", "secondsPerRep")
                    val exercise = GarminExercise.entries.firstOrNull { it.id == row.opt("exerciseId") }
                        ?: throw ChatWorkoutError("Неподдържано упражнение. Избери squat, push_up, lunge, plank или band_row.")
                    val step = if (row.has("reps") && !row.has("seconds") && sport == ChatSport.STRENGTH) {
                        if (exercise == GarminExercise.PLANK) throw ChatWorkoutError("Планкът трябва да е по време.")
                        Step(exercise.title, StepKind.REPS, row.number("reps", 1..100),
                            if (row.has("secondsPerRep")) row.number("secondsPerRep", 1..10) else 3)
                    } else if (row.has("seconds") && !row.has("reps") && !row.has("secondsPerRep")) {
                        Step(exercise.title, StepKind.TIMED, row.number("seconds", 1..600))
                    } else throw ChatWorkoutError("Въведи време или повторения за упражнението. HIIT приема само време.")
                    ChatStep(step, exercise)
                }
                else -> throw ChatWorkoutError("Стъпките могат да са exercise или rest. Вложени групи не се поддържат.")
            }
        }
        if (steps.none { it.exercise != null }) throw ChatWorkoutError("Всяка група трябва да има упражнение.")
        ChatGroup(rounds, steps)
    }
    val workout = ChatWorkout(name, sport, warmup, groups, cooldown)
    if (workout.totalSeconds > 7200 || workout.asWorkout().garminStepCount() > GARMIN_EXPORT_STEP_LIMIT)
        throw ChatWorkoutError("Лимитът е 120 минути и 50 стъпки, включително повторените кръгове.")
    return workout
}

private fun JSONObject.fields(vararg allowed: String) {
    if (keys().asSequence().any { it !in allowed }) throw ChatWorkoutError("JSON съдържа неподдържано поле.")
}

private fun JSONObject.number(field: String, range: IntRange): Int {
    val value = opt(field) as? Number
    val integer = value?.toInt()
    if (integer == null || value.toDouble() != integer.toDouble() || integer !in range)
        throw ChatWorkoutError("Полето $field изисква цяло число от ${range.first} до ${range.last}.")
    return integer
}

private fun JSONObject.rows(field: String, range: IntRange): List<JSONObject> {
    val array = optJSONArray(field)
    if (array == null || array.length() !in range) throw ChatWorkoutError("Невалиден списък $field.")
    return (0 until array.length()).map {
        array.optJSONObject(it) ?: throw ChatWorkoutError("Невалидна стъпка в $field.")
    }
}
