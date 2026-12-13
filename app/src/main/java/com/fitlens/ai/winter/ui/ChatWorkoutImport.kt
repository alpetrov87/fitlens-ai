package com.fitlens.ai.winter.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.fitlens.ai.R
import com.fitlens.ai.winter.data.*
import com.fitlens.ai.winter.domain.StepKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ChatWorkoutImport() {
    var open by rememberSaveable { mutableStateOf(false) }
    var paste by rememberSaveable { mutableStateOf("") }
    var workout by remember { mutableStateOf<ChatWorkout?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var token by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<WorkoutUploadResult?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val address = stringResource(R.string.fitlens_workout_gateway)
    val gateway = remember(address) { workoutGatewayUrl(address)?.let(::GarminWorkoutUpload) }

    OutlinedButton(enabled = !busy, onClick = { open = !open }) { Text("Импорт от ChatGPT за Garmin") }
    if (!open) return

    OutlinedTextField(paste, onValueChange = {
        paste = it.take(16_385)
        workout = null
        failure = null
        result = null
    }, enabled = !busy, label = { Text("JSON от ChatGPT") }, maxLines = 6)
    Button(enabled = paste.isNotBlank() && !busy, onClick = {
        try {
            workout = parseChatWorkout(paste)
            failure = null
        } catch (error: ChatWorkoutError) {
            workout = null
            failure = error.message
        }
    }) { Text("Провери и прегледай") }
    failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    val reviewed = workout ?: return
    val export = remember(reviewed) { reviewed.asWorkout() }
    Text(reviewed.name, style = MaterialTheme.typography.titleMedium)
    Text("${if (reviewed.sport == ChatSport.HIIT) "HIIT" else "Силова"} · Общо ${reviewed.totalSeconds / 60} мин ${reviewed.totalSeconds % 60} сек")
    Text("Загрявка · ${reviewed.warmupSeconds} сек")
    reviewed.groups.forEachIndexed { index, group ->
        Text("Група ${index + 1} · ${group.rounds} кръга")
        group.steps.forEach {
            val step = it.step
            val dose = if (step.kind == StepKind.REPS) "${step.amount} повторения (~${step.seconds()} сек)" else "${step.amount} сек"
            Text("${step.name} · $dose")
        }
    }
    reviewed.cooldownSeconds?.let { Text("Разпускане · $it сек") }
    if (Build.VERSION.SDK_INT >= 28) {
        Button(enabled = !busy, onClick = {
            context.startActivity(Intent(context, GarminWebWorkoutActivity::class.java)
                .putExtra(GarminWebWorkoutActivity.EXTRA_WORKOUT, paste))
        }) { Text("Garmin Connect · вход и създаване") }
    }
    OutlinedButton(enabled = !busy, onClick = {
        clipboard.setText(AnnotatedString(reviewed.garminChecklist()))
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GARMIN_WORKOUTS_PAGE)))
        } catch (_: ActivityNotFoundException) {
            failure = "Няма браузър. Стъпките на тренировката са копирани."
        }
    }) { Text("Копирай стъпките и отвори Garmin в браузър") }
    GarminWorkoutExport(export, !busy, reviewed::asFit)
    if (gateway == null) {
        return
    }

    val accepted = result as? WorkoutUploadResult.Accepted
    if (accepted == null) {
        OutlinedTextField(token, { token = it.take(8192) }, enabled = !busy, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), label = { Text("Токен за услугата за качване") })
        Button(enabled = !busy && validWorkoutGatewayToken(token), onClick = { confirm = true }) { Text("Качи в Garmin Connect") }
    }
    if (busy) LinearProgressIndicator()
    when (val state = result) {
        is WorkoutUploadResult.Accepted -> Text("Качено в Garmin Connect. ID ${state.id}. Избери тренировката в Garmin Connect и я изпрати към Enduro 3.")
        WorkoutUploadResult.Authentication -> Text("Услугата отказа достъп. Провери токена за качване.")
        WorkoutUploadResult.Rejected -> Text("Услугата отхвърли тренировката или профила.")
        WorkoutUploadResult.Pending -> Text("Заявката още се обработва. Повтори проверката със същата тренировка.")
        WorkoutUploadResult.Unconfirmed -> Text("Качването не е потвърдено. Повторната заявка използва същия ключ срещу дубликати.")
        null -> Unit
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Качване в Garmin Connect") },
        text = { Text("Да се създаде ли нова тренировка „${reviewed.name}“ в свързания Garmin акаунт?") },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отказ") } },
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                busy = true
                val credential = token
                scope.launch {
                    try {
                        result = withContext(Dispatchers.IO) { gateway.upload(reviewed, credential) }
                        if (result is WorkoutUploadResult.Accepted) token = ""
                    } finally { busy = false }
                }
            }) { Text("Потвърди") }
        },
    )
}
