package com.fitlens.ai.winter.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.fitlens.ai.winter.data.*
import com.fitlens.ai.winter.domain.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

@Composable
internal fun TodayPlanCard(open: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { WinterStore(context) }
    val plan by remember(store) { store.observePlan() }.collectAsState(initial = null)
    val today = LocalDate.now()
    val session = plan?.session(today)
    Card(onClick = open, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label("Today's workout", "Днешната тренировка"), style = MaterialTheme.typography.titleSmall)
            if (session != null) {
                Text(session.title.ifBlank { sportName(session.sport) } + " · " + durationLabel(session.duration, session.mode))
                if (plan?.sessions?.containsKey(today) == false) Text(label("Default schedule", "График по подразбиране"),
                    style = MaterialTheme.typography.bodySmall)
            }
            Text(winterTitle(WinterRoute.CALENDAR), color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeeklyPlanScreen(
    store: WinterStore, plan: WinterPlan, activities: List<RecordedActivity>, today: LocalDate,
    save: ((WinterPlan) -> WinterPlan) -> Unit, refresh: (WinterPlan) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val monday = selected?.let(LocalDate::parse) ?: today.monday()
    fun goTo(date: LocalDate) { selected = date.monday().toString() }
    var chooseDate by remember { mutableStateOf(false) }
    var importOpen by rememberSaveable { mutableStateOf(false) }
    var paste by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<WeekReview?>(null) }
    var replace by remember { mutableStateOf(emptySet<LocalDate>()) }
    var problem by remember { mutableStateOf<WeeklyPlanError?>(null) }
    var notice by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var exportText by remember { mutableStateOf<String?>(null) }
    val failure = label("Could not read or save the weekly plan.", "Седмичният план не можа да се прочете или запази.")
    val saved = label("Weekly plan saved.", "Седмичният план е запазен.")
    val changed = label("The plan changed. Review the differences and confirm again.", "Планът се промени. Прегледай разликите и потвърди отново.")
    val copied = label("Weekly JSON copied.", "JSON за седмицата е копиран.")
    val exported = label("Weekly JSON exported.", "JSON за седмицата е експортиран.")
    suspend fun parse(text: String) {
        val review = withContext(Dispatchers.IO) {
            val current = store.load()
            reviewWeek(current, parseWeek(text, current.settings), today)
        }
        preview = review
        replace = emptySet()
        goTo(review.import.monday)
    }
    fun fileOperation(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        notice = ""
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (invalid: WeeklyPlanError) {
                problem = invalid
            } catch (_: Exception) {
                notice = failure
            } finally { busy = false }
        }
    }
    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) fileOperation {
            preview = null
            val contents = withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openInputStream(uri)).use { stream ->
                    val bytes = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        if (bytes.size() + count > WEEK_JSON_LIMIT) throw WeeklyPlanError("JSON", "Too large")
                        bytes.write(buffer, 0, count)
                    }
                    Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString()
                }
            }
            parse(contents)
        }
    }
    val createDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = exportText
        exportText = null
        if (uri != null && text != null) fileOperation {
            withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(text.toByteArray()) }
            }
            notice = exported
        }
    }
    val info = plan.weeks[monday]
    val weekTitle = label("Weekly training plan", "Седмичен тренировъчен план")
    Text(info?.title ?: weekTitle, style = MaterialTheme.typography.titleMedium)
    Text("$monday – ${monday.plusDays(6)}" + (info?.let { " · ${it.timezone}" } ?: ""))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { goTo(monday.minusWeeks(1)) }) { Text(label("Previous", "Предишна")) }
        TextButton(onClick = { selected = null }) { Text(label("Current", "Текуща")) }
        TextButton(onClick = { goTo(monday.plusWeeks(1)) }) { Text(label("Next", "Следваща")) }
    }
    TextButton(onClick = { chooseDate = true }) { Text(label("Jump to date", "Избери дата")) }
    if (chooseDate) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = monday.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(onDismissRequest = { chooseDate = false }, confirmButton = {
            TextButton(onClick = {
                picker.selectedDateMillis?.let { goTo(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                chooseDate = false
            }) { Text(label("Open week", "Отвори седмицата")) }
        }, dismissButton = { TextButton(onClick = { chooseDate = false }) { Text(label("Cancel", "Отказ")) } }) {
            DatePicker(picker)
        }
    }
    val sportTitles = Sport.entries.associateWith { sportName(it) }
    fun payload() = writeWeek(exportWeek(plan, monday, weekTitle, sportTitles::getValue, ZoneId.systemDefault())).toString(2)
    OutlinedButton(onClick = { importOpen = !importOpen }, enabled = !busy) {
        Text(if (importOpen) label("Close import", "Затвори импорта") else label("Import weekly JSON", "Импорт на седмичен JSON"))
    }
    Row {
        TextButton(enabled = !busy, onClick = { clipboard.setText(AnnotatedString(payload())); notice = copied }) { Text(label("Copy JSON", "Копирай JSON")) }
        TextButton(enabled = !busy, onClick = {
            exportText = payload()
            createDocument.launch("weekly-plan-$monday.json")
        }) { Text(label("Save JSON file", "Запази JSON файл")) }
    }
    if (notice.isNotBlank()) Text(notice)
    problem?.let { Text("${it.field} · " + validationMessage(it.problem), color = MaterialTheme.colorScheme.error) }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (importOpen) {
        Field(paste, label("Weekly JSON from ChatGPT", "Седмичен JSON от ChatGPT")) {
            paste = it.take(WEEK_JSON_LIMIT + 1)
            preview = null
        }
        Row {
            TextButton(enabled = !busy && paste.isNotBlank(), onClick = {
                val text = paste
                fileOperation { parse(text) }
            }) { Text(label("Preview", "Прегледай")) }
            TextButton(enabled = !busy, onClick = { openDocument.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) {
                Text(label("Open JSON file", "Отвори JSON файл"))
            }
        }
        preview?.let { review ->
            HorizontalDivider()
            Text("${review.import.info.title} · ${review.import.info.timezone}", style = MaterialTheme.typography.titleMedium)
            if (review.existingInfo != null && review.existingInfo != review.import.info) {
                Text(label("Previous week details", "Предишни данни за седмицата") + " · ${review.existingInfo.title} · ${review.existingInfo.timezone}")
            }
            review.import.days.forEach { incoming ->
                val change = review.changes.getValue(incoming.date)
                Text("${incoming.date} · ${incoming.title} · " + sportName(incoming.sport) + " · " + durationLabel(incoming.duration, incoming.mode))
                incoming.intensity?.let { Text(intensityName(it)) }
                if (incoming.notes.isNotBlank()) Text(incoming.notes)
                incoming.templateHint?.let { Text(label("Template hint", "Предложен шаблон") + " · $it") }
                incoming.alternative?.let { Text(label("Optional", "Незадължителна") + " · ${it.title} · " + durationLabel(it.duration)) }
                val existing = review.existing[incoming.date]
                if (existing != null && change != WeekChange.IDENTICAL) {
                    Text(label("Saved", "Запазена") + " · " + existing.title.ifBlank { sportName(existing.sport) } +
                        " · " + durationLabel(existing.duration, existing.mode) + " · " + statusName(existing.status))
                }
                when (change) {
                    WeekChange.ADD -> Text(label("Add", "Добавяне"))
                    WeekChange.IDENTICAL -> Text(label("Already saved", "Вече е запазена"))
                    WeekChange.KEEP -> Text(label("Keep saved session", "Запази съществуващата сесия"))
                    WeekChange.REPLACE_ALLOWED -> Toggle(label("Replace saved session", "Замени съществуващата сесия"), incoming.date in replace) {
                        replace = if (it) replace + incoming.date else replace - incoming.date
                    }
                }
            }
            Button(enabled = !busy, onClick = {
                val selectedReplacements = replace
                fileOperation {
                    try {
                        val updated = withContext(Dispatchers.IO) {
                            store.update { confirmWeek(it, review, today, selectedReplacements) }
                        }
                        refresh(updated)
                        goTo(review.import.monday)
                        preview = null
                        paste = ""
                        importOpen = false
                        notice = saved
                    } catch (_: WeekChanged) {
                        val latest = withContext(Dispatchers.IO) { store.load() }
                        refresh(latest)
                        preview = reviewWeek(latest, review.import, today)
                        replace = emptySet()
                        notice = changed
                    }
                }
            }) { Text(label("Confirm import", "Потвърди импорта")) }
            HorizontalDivider()
        }
    }
    (0L..6L).forEach { offset ->
        val date = monday.plusDays(offset)
        key(date) { SessionEditor(plan, plan.session(date), activities, save) }
    }
}

@Composable
private fun validationMessage(problem: String): String = when (problem) {
    "Too large" -> label(problem, "Файлът е твърде голям")
    "Unknown field" -> label(problem, "Неподдържано поле")
    "Outside week or duplicate" -> label(problem, "Датата е извън седмицата или е повторена")
    "Exceeds home workout limit" -> label(problem, "Надвишава домашния лимит")
    "Expected seven dates" -> label(problem, "Нужни са седем дати")
    "Expected Monday" -> label(problem, "Началната дата трябва да е понеделник")
    "Expected an IANA zone" -> label(problem, "Нужна е часова зона от IANA")
    "Invalid range" -> label(problem, "Невалиден диапазон")
    "Required" -> label(problem, "Задължително поле")
    "Invalid text or link" -> label(problem, "Невалиден текст или връзка")
    else -> label(problem, "Невалидна стойност или формат")
}
