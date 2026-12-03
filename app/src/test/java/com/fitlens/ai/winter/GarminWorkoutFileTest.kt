package com.fitlens.ai.winter

import com.fitlens.ai.winter.data.garminFile
import com.fitlens.ai.winter.domain.Block
import com.fitlens.ai.winter.domain.Step
import com.fitlens.ai.winter.domain.StepKind
import com.fitlens.ai.winter.domain.Workout
import com.fitlens.ai.winter.domain.WorkoutKind
import com.garmin.fit.Decode
import com.garmin.fit.File
import com.garmin.fit.FileIdMesg
import com.garmin.fit.Intensity
import com.garmin.fit.Mesg
import com.garmin.fit.MesgListener
import com.garmin.fit.SubSport
import com.garmin.fit.WktStepDuration
import com.garmin.fit.WorkoutMesg
import com.garmin.fit.WorkoutStepMesg
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class GarminWorkoutFileTest {
    @Test fun fitRoundTripPreservesStepOrderTimingRepsAndRepeatedRounds() {
        val workout = Workout(name = "Зимна тренировка", kind = WorkoutKind.HIIT, blocks = listOf(
            Block(steps = listOf(Step("Warm up", StepKind.WARMUP, 180))),
            Block(2, listOf(Step("Row", StepKind.REPS, 8, unilateral = true),
                Step("Rest", StepKind.REST, 20), Step("Work", StepKind.TIMED, 30))),
        ))
        val bytes = workout.garminFile(Instant.parse("2026-12-03T11:00:00Z"))
        assertTrue(Decode().checkFileIntegrity(bytes.inputStream()))
        val messages = mutableListOf<Mesg>()
        assertTrue(Decode().read(bytes.inputStream(), MesgListener { messages += it }))
        assertEquals(File.WORKOUT, FileIdMesg(messages[0]).type)
        val header = WorkoutMesg(messages[1])
        assertEquals(workout.name, header.wktName)
        assertEquals(SubSport.HIIT, header.subSport)
        assertEquals(7, header.numValidSteps.toInt())
        val steps = messages.drop(2).map(::WorkoutStepMesg)
        assertEquals((0..6).toList(), steps.map { it.messageIndex.toInt() })
        assertEquals(listOf("Warm up", "Row", "Rest", "Work", "Row", "Rest", "Work"), steps.map { it.wktStepName })
        assertEquals(Intensity.WARMUP, steps[0].intensity)
        assertEquals(180f, steps[0].durationTime, 0f)
        assertEquals(WktStepDuration.REPS, steps[1].durationType)
        assertEquals(16L, steps[1].durationReps.toLong())
        assertEquals(Intensity.REST, steps[2].intensity)
        assertEquals(20f, steps[2].durationTime, 0f)
        assertEquals(30f, steps[3].durationTime, 0f)
    }

    @Test fun oversizeExportFailsBeforeWriting() {
        val oversized = Workout(name = "Large", blocks = listOf(Block(2, List(26) {
            Step("Step", StepKind.TIMED, 1)
        })))
        assertTrue(runCatching { oversized.garminFile() }.exceptionOrNull() is IllegalArgumentException)
    }
}
