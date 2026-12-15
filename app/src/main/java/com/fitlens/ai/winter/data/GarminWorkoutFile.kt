package com.fitlens.ai.winter.data

import com.fitlens.ai.winter.domain.Step
import com.fitlens.ai.winter.domain.StepKind
import com.fitlens.ai.winter.domain.Workout
import com.fitlens.ai.winter.domain.WorkoutKind
import java.io.ByteArrayOutputStream
import java.time.Instant

internal const val GARMIN_EXPORT_STEP_LIMIT = 50

private const val FIT_EPOCH_SECONDS = 631065600L
private const val ENUM = 0x00
private const val STRING = 0x07
private const val UINT16 = 0x84
private const val UINT32 = 0x86
private const val FILE_ID = 0
private const val WORKOUT = 26
private const val WORKOUT_STEP = 27

internal fun Workout.garminStepCount(): Int = blocks.sumOf { it.rounds * it.steps.size }

internal fun Workout.garminFile(
    now: Instant = Instant.now(),
    exerciseFor: (Step) -> Pair<Int, Int>? = { null },
    isCooldown: (Step) -> Boolean = { false },
): ByteArray {
    val count = garminStepCount()
    require(count <= GARMIN_EXPORT_STEP_LIMIT)
    val timestamp = (now.epochSecond - FIT_EPOCH_SECONDS).coerceIn(0, 0xFFFFFFFEL).toInt()
    val data = ByteArrayOutputStream().apply {
        record(0, FILE_ID, enumField(0, 5), u16Field(1, 255), u16Field(2, 0), u32Field(4, timestamp))
        val subSport = if (kind == WorkoutKind.HIIT) 70 else 20
        record(1, WORKOUT, enumField(4, 10), enumField(11, subSport), u16Field(6, count), textField(8, name))
        var index = 0
        for (block in blocks) repeat(block.rounds) {
            for (step in block.steps) {
                val reps = step.kind == StepKind.REPS
                val duration = if (reps) step.amount * (if (step.unilateral) 2 else 1) else step.seconds() * 1000
                val intensity = when (step.kind) {
                    StepKind.WARMUP -> 2
                    StepKind.COOLDOWN -> 3
                    StepKind.REST -> 1
                    else -> if (isCooldown(step)) 3 else 0
                }
                val notes = if (reps && step.unilateral) "${step.amount} repetitions per side" else ""
                val fields = mutableListOf(u16Field(254, index++), textField(0, step.name),
                    enumField(1, if (reps) 29 else 0), u32Field(2, duration), enumField(3, 2),
                    u32Field(4, 0), enumField(7, intensity), textField(8, notes))
                exerciseFor(step)?.let { (category, exercise) ->
                    fields += u16Field(10, category)
                    fields += u16Field(11, exercise)
                }
                record(2, WORKOUT_STEP, *fields.toTypedArray())
            }
        }
    }.toByteArray()

    return ByteArrayOutputStream().apply {
        write(14)
        write(0x10) // FIT protocol 1.0, standard records without developer fields
        write(le(21223, 2))
        write(le(data.size, 4))
        write(".FIT".toByteArray(Charsets.US_ASCII))
        write(le(crc(toByteArray()), 2))
        write(data)
        write(le(crc(toByteArray()), 2))
    }.toByteArray()
}

private data class Field(val number: Int, val type: Int, val value: ByteArray)

private fun enumField(number: Int, value: Int) = Field(number, ENUM, byteArrayOf(value.toByte()))
private fun u16Field(number: Int, value: Int) = Field(number, UINT16, le(value, 2))
private fun u32Field(number: Int, value: Int) = Field(number, UINT32, le(value, 4))

private fun textField(number: Int, text: String): Field {
    val clean = text.replace('\u0000', ' ')
    var end = clean.length
    var value = clean.toByteArray(Charsets.UTF_8)
    while (value.size > 254) {
        end -= Character.charCount(clean.codePointBefore(end))
        value = clean.substring(0, end).toByteArray(Charsets.UTF_8)
    }
    return Field(number, STRING, value + 0.toByte())
}

private fun ByteArrayOutputStream.record(local: Int, message: Int, vararg fields: Field) {
    // Definitions declare endianness and the UTF-8 field lengths for this record.
    write(0x40 or local)
    write(0)
    write(0)
    write(le(message, 2))
    write(fields.size)
    for (field in fields) {
        write(field.number)
        write(field.value.size)
        write(field.type)
    }
    write(local)
    for (field in fields) write(field.value)
}

private fun le(value: Int, size: Int) = ByteArray(size) { offset -> (value ushr (offset * 8)).toByte() }

private fun crc(bytes: ByteArray): Int {
    var value = 0
    for (byte in bytes) {
        value = value xor (byte.toInt() and 0xFF)
        repeat(8) {
            value = (value ushr 1) xor if (value and 1 == 1) 0xA001 else 0
        }
    }
    return value
}
