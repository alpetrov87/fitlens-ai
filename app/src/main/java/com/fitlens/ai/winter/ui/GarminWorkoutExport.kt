package com.fitlens.ai.winter.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.fitlens.ai.winter.data.GARMIN_EXPORT_STEP_LIMIT
import com.fitlens.ai.winter.data.garminFile
import com.fitlens.ai.winter.data.garminStepCount
import com.fitlens.ai.winter.domain.Workout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun GarminWorkoutExport(workout: Workout, valid: Boolean, encode: () -> ByteArray = { workout.garminFile() }) {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    var saved by remember(workout) { mutableStateOf<Boolean?>(null) }
    var busy by remember(workout) { mutableStateOf(false) }
    val withinLimit = workout.garminStepCount() <= GARMIN_EXPORT_STEP_LIMIT
    val currentEncoder by rememberUpdatedState(encode)
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) {
            busy = false
        } else {
            val selected = currentEncoder
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val bytes = selected()
                        checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                    }
                    saved = true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    saved = false
                } finally {
                    busy = false
                }
            }
        }
    }
    OutlinedButton(enabled = valid && withinLimit && !busy, onClick = {
        saved = null
        busy = true
        val safeName = workout.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").take(40).trim().ifBlank { "bAIr" }
        pickFile.launch("$safeName-v${workout.version}.fit")
    }) { Text(label("Save Garmin FIT", "Запази Garmin FIT")) }
    if (!withinLimit) Text(label("Garmin export supports up to 50 steps including repeated rounds.",
        "Garmin експортът поддържа до 50 стъпки, включително повторените кръгове."))
    when (saved) {
        true -> Text(label("FIT saved. On compatible watches, copy it by USB into Garmin/NewFiles, then open Workouts on the watch.",
            "FIT файлът е записан. При съвместим часовник го копирай през USB в Garmin/NewFiles и отвори Тренировки на часовника."))
        false -> Text(label("Could not save the FIT file.", "FIT файлът не можа да се запази."), color = MaterialTheme.colorScheme.error)
        null -> Unit
    }
}
