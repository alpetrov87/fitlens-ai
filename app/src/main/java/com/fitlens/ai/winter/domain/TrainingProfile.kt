package com.fitlens.ai.winter.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

internal enum class TrainingMode { WINTER, MAINTENANCE, PERFORMANCE, RACE, RECOVERY }
internal enum class Venue { ANY, HOME, POOL, OUTDOORS, REST }
internal enum class Muscle {
    CHEST, SHOULDERS, UPPER_BACK, LOWER_BACK, TRICEPS, BICEPS, FOREARMS, ABDOMINALS, OBLIQUES,
    GLUTES, QUADRICEPS, HAMSTRINGS, CALVES, HIP_FLEXORS, HIP_ADDUCTORS, HIP_ABDUCTORS
}
internal enum class Category {
    STRENGTH, HIIT, SWIMMING, EASY_RUNNING, TRAIL_RUNNING, HIKING, WALKING, CYCLING, SKIING, MOBILITY, RECOVERY, OTHER, UNKNOWN
}
internal data class TrainingProfile(
    val mode: TrainingMode = TrainingMode.WINTER,
    val primary: String = "",
    val secondary: String = "",
    val preferred: Set<Sport> = emptySet(),
    val frequency: Int = 5,
    val maxMinutes: Int = 60,
    val venue: Venue = Venue.ANY,
    val excluded: String = "",
    val temporary: String = "",
    val availability: Map<DayOfWeek, Int> = emptyMap(),
    val easyReturnDays: Int = 14,
    val hardEffect: Double = 4.0,
    val minimumSleep: Int = 360,
    val workloadRatio: Double = 1.5,
    val weeklyTargets: Map<Sport, Int> = emptyMap(),
) {
    init {
        require(frequency in 1..7 && maxMinutes in 5..600 && easyReturnDays in 7..90 && hardEffect in 2.0..5.0)
        require(minimumSleep in 240..600 && workloadRatio in 1.1..3.0 && availability.values.all { it in 0..600 })
        require(weeklyTargets.values.all { it in 0..7 })
    }
}
internal data class ActivityLabel(val category: Category, val templateId: String? = null, val version: Int? = null)
internal data class Measurement(
    val at: LocalDateTime, val weight: Double?, val waist: Double?, val navel: Double?, val height: Double?,
    val conditions: String = "", val notes: String = "",
    val standardized: Boolean = false, val source: String = "",
) {
    init {
        require(listOf(weight, waist, navel, height).any { it != null })
        require(weight == null || weight in 20.0..500.0)
        require(listOf(waist, navel, height).all { it == null || it in 30.0..300.0 })
    }
    fun ratio() = if (waist != null && height != null) waist / height else null
    fun bmi() = if (weight != null && height != null) weight / (height / 100 * (height / 100)) else null
}
internal data class BodyTarget(val weight: Double? = null, val waist: Double? = null, val until: LocalDate? = null) {
    init { require((weight == null || weight in 20.0..500.0) && (waist == null || waist in 30.0..300.0)) }
}
internal data class Feedback(val rpe: Int, val fatigue: Int?, val soreness: Int?, val enjoyment: Int?,
    val discomfort: Boolean, val notes: String,
    val comparison: String = "", val changes: String = "", val templateId: String? = null, val version: Int? = null) {
    init { require(rpe in 1..10 && listOf(fatigue, soreness, enjoyment).all { it == null || it in 0..10 }) }
}
internal data class AdaptiveData(
    val profile: TrainingProfile = TrainingProfile(),
    val aliases: Map<String, ActivityLabel> = emptyMap(),
    val measurements: List<Measurement> = emptyList(),
    val bodyTarget: BodyTarget = BodyTarget(),
    val feedback: Map<Long, Feedback> = emptyMap(),
    val confirmedDiary: Set<LocalDate> = emptySet(),
    val archived: Set<String> = emptySet(),
    val baseline: LocalDateTime? = null,
)

internal fun aliasKey(value: String): String = value.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

internal const val WINTER_A = "bair-winter-a"
internal const val WINTER_B = "bair-winter-b"

internal fun classify(activity: RecordedActivity, plan: WinterPlan): ActivityLabel {
    val name = aliasKey(activity.workoutName.orEmpty().ifBlank { activity.name })
    val type = aliasKey(activity.type)
    plan.adaptive.aliases["activity:${activity.id}"]?.let { return it }
    plan.sessions.values.firstOrNull { it.activityId == activity.id && it.workoutId != null }?.let {
        val template = plan.assignedTemplate(it)
        return ActivityLabel(if (template?.kind == WorkoutKind.HIIT) Category.HIIT else Category.STRENGTH, it.workoutId, it.workoutVersion)
    }
    activity.workoutId?.let { plan.adaptive.aliases["workout:$it"]?.let { found -> return found } }
    plan.adaptive.aliases["name:$name"]?.let { return it }
    if (name.isNotBlank()) {
        val matches = plan.workouts.filter { aliasKey(it.name) == name }.distinctBy(Workout::id)
        matches.singleOrNull()?.let { return ActivityLabel(if (it.kind == WorkoutKind.HIIT) Category.HIIT else Category.STRENGTH, it.id) }
    }
    if (name in setOf("bair 2 0 winter a", "bair winter a")) return ActivityLabel(Category.STRENGTH, WINTER_A)
    if (name in setOf("bair 2 0 winter b", "bair winter b")) return ActivityLabel(Category.STRENGTH, WINTER_B)
    if (Regex("\\bhiit\\b").containsMatchIn(name)) return ActivityLabel(Category.HIIT)
    return ActivityLabel(when (activity.sport) {
        Sport.STRENGTH, Sport.BANDS, Sport.CALISTHENICS -> Category.STRENGTH
        Sport.HIIT -> Category.HIIT
        Sport.SWIM -> Category.SWIMMING
        Sport.PARK_RUN -> Category.EASY_RUNNING
        Sport.TRAIL, Sport.WINTER_TRAIL -> Category.TRAIL_RUNNING
        Sport.HIKE -> Category.HIKING
        Sport.WALK -> Category.WALKING
        Sport.CYCLE, Sport.INDOOR_CYCLE -> Category.CYCLING
        Sport.SKI_TOUR, Sport.ALPINE_SKI -> Category.SKIING
        Sport.MOBILITY -> Category.MOBILITY
        Sport.RECOVERY, Sport.REST -> Category.RECOVERY
        null -> if (type in setOf("", "unknown", "uncategorized")) Category.UNKNOWN else Category.OTHER
    })
}

internal fun winterA(): Workout {
    fun step(name: String, seconds: Int, primary: Set<Muscle> = emptySet(), secondary: Set<Muscle> = emptySet(),
        note: String = "", warmup: Boolean = false, equipment: Equipment? = null) =
        Step(name, if (warmup) StepKind.WARMUP else StepKind.TIMED, seconds, equipment = equipment,
            garminName = name, execution = note, primary = primary, secondary = secondary)
    val warm = Block(steps = listOf(step("March in Place", 60, warmup = true), step("Arm Circles", 30, warmup = true),
        step("Body Weight Squat", 30, warmup = true), step("Reverse Lunge", 30, warmup = true),
        step("Jumping Jack", 30, note = "Step Jack", warmup = true)))
    val circuit = listOf(
        step("Squat", 45, setOf(Muscle.QUADRICEPS, Muscle.GLUTES), setOf(Muscle.CALVES), "Add calf raise / Повдигане на пръсти"),
        step("Walking High Knees", 45, setOf(Muscle.HIP_FLEXORS), setOf(Muscle.CALVES), "No jumps / Без подскоци"),
        step("Incline Push-up", 45, setOf(Muscle.CHEST, Muscle.TRICEPS), setOf(Muscle.SHOULDERS), "Stable high support / Стабилна висока опора", equipment = Equipment.SUPPORT),
        step("Reverse Lunge with Reach Back", 45, setOf(Muscle.GLUTES, Muscle.QUADRICEPS), setOf(Muscle.HAMSTRINGS), "Controlled motion / Контролирано движение"),
        step("Standing I Raise", 45, setOf(Muscle.SHOULDERS, Muscle.UPPER_BACK), note = "Neutral lower back / Неутрален кръст"),
        step("Lateral Slide", 45, setOf(Muscle.HIP_ABDUCTORS, Muscle.HIP_ADDUCTORS), setOf(Muscle.QUADRICEPS), "No jumps / Без подскоци"),
    )
    return Workout(id = WINTER_A, name = "bAIr 2.0 Winter A", kind = WorkoutKind.BAIR_2_A,
        blocks = listOf(warm, Block(2, circuit + Step("Rest / Почивка", StepKind.REST, 30)), Block(steps = circuit),
            Block(steps = listOf(Step("Easy walk / Спокойно ходене", StepKind.COOLDOWN, 30)))), targetRpe = 6, trial = true)
}

// An unversioned name cannot identify a revision once more than one exists.
internal fun WinterPlan.executionTemplate(row: RecordedActivity): Workout? {
    val label = classify(row, this)
    val feedback = adaptive.feedback[row.id]
    val id = label.templateId ?: feedback?.templateId ?: return null
    val version = label.version ?: feedback?.takeIf { it.templateId == id }?.version
    val candidates = (workouts + winterA()).filter { it.id == id }.distinctBy { it.version }
    return candidates.singleOrNull { version == null || it.version == version }
}
