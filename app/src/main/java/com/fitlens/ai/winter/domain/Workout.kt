package com.fitlens.ai.winter.domain

import java.util.UUID

internal enum class WorkoutKind { CUSTOM, BAIR_A, BAIR_B, BAIR_2_A, BAIR_2_B, HIIT }
internal enum class StepKind { WARMUP, TIMED, REPS, REST, COOLDOWN }
internal enum class Restriction { PLANK, HEAVY_CORE }

internal data class Step(
    val name: String,
    val kind: StepKind,
    val amount: Int,
    val secondsPerRep: Int = 3,
    val unilateral: Boolean = false,
    val equipment: Equipment? = null,
    val restrictions: Set<Restriction> = emptySet(),
    val substitution: String = "",
    val garminName: String = "",
    val execution: String = "",
    val primary: Set<Muscle> = emptySet(),
    val secondary: Set<Muscle> = emptySet(),
) {
    init { require(name.isNotBlank() && name.length <= 120 && amount in 1..1200 && secondsPerRep in 1..30 && substitution.length <= 120) }

    fun seconds(): Int = if (kind == StepKind.REPS) amount * secondsPerRep * if (unilateral) 2 else 1 else amount
}

internal data class Block(val rounds: Int = 1, val steps: List<Step>) {
    init { require(rounds in 1..12 && steps.size in 1..50) }
}

internal data class Workout(
    val id: String = UUID.randomUUID().toString(),
    val version: Int = 1,
    val name: String,
    val kind: WorkoutKind = WorkoutKind.CUSTOM,
    val difficulty: Intensity = Intensity.MODERATE,
    val weeklySeconds: Int = 0,
    val blocks: List<Block>,
    val targetRpe: Int? = null,
    val trial: Boolean = false,
) {
    init {
        require(id.isNotBlank() && id.length <= 120 && version in 1 until Int.MAX_VALUE)
        require(name.isNotBlank() && name.length <= 120 && blocks.size in 1..20 && weeklySeconds in 0..60)
    }

    fun seconds(week: Int = 0): Int = blocks.sumOf { block ->
        block.rounds * block.steps.sumOf { step ->
            step.seconds() + if (step.kind == StepKind.TIMED || step.kind == StepKind.REPS) weeklySeconds * week.coerceIn(0, 52) else 0
        }
    }

    fun valid(settings: Settings, week: Int = 0): Boolean {
        val warmupSeconds = blocks.first().steps.takeWhile { it.kind == StepKind.WARMUP }.sumOf(Step::seconds)
        return warmupSeconds >= 180 && seconds(week) <= settings.maxMinutes * 60 &&
            blocks.flatMap { it.steps }.any { it.kind == StepKind.TIMED || it.kind == StepKind.REPS } &&
            blocks.flatMap { it.steps }.none { step ->
                settings.avoidPlank && (Restriction.PLANK in step.restrictions || step.name.contains("plank", true) || step.name.contains("планк", true)) ||
                    settings.avoidHeavyCore && Restriction.HEAVY_CORE in step.restrictions ||
                    step.equipment?.let { it !in settings.equipment } == true
            }
    }
}
