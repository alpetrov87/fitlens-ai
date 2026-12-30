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
    val session = plan?.sessions?.values?.filter {
        it.date >= today && it.activityId == null && it.status != Status.COMPLETED &&
            it.status != Status.SKIPPED && it.sport != Sport.REST
    }?.minByOrNull { it.date }
    Card(onClick = open, modifier = Modifier.fillMaxWidth()) {
        val workout: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (session == null || session.date == today) label("Today's workout", "Днешната тренировка")
                    else label("Next workout", "Следваща тренировка"), style = MaterialTheme.typography.titleSmall)
                if (session == null) Text(label("No saved workout", "Няма планирана тренировка"))
                else Text(listOfNotNull(session.title.ifBlank { sportName(session.sport) },
                    session.date.takeIf { it != today }?.format(java.time.format.DateTimeFormatter.ofPattern("d MMM")),
                    durationLabel(session.duration, session.mode), session.intensity?.let { intensityName(it) }).joinToString(" · "))
            }
        }
        if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Icon(sportIcon(session?.sport), null, tint = MaterialTheme.colorScheme.secondary)
                    Text(label("Plan →", "План →"), color = MaterialTheme.colorScheme.secondary)
                }
                workout(Modifier.fillMaxWidth())
            }
        } else Row(Modifier.padding(14.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(sportIcon(session?.sport), null, tint = MaterialTheme.colorScheme.secondary)
            workout(Modifier.weight(1f))
            Text(label("Plan →", "План →"), color = MaterialTheme.colorScheme.secondary)
        }
    }
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeeklyPlanScreen(
    store: WinterStore, plan: WinterPlan, signals: Signals, today: LocalDate,
    save: (LocalDate?, (WinterPlan) -> WinterPlan) -> Unit, refreshCache: (GarminMatchCache) -> Unit,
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
    val noChanges = label("No sessions changed.", "Няма променени тренировки.")
    val addedLabel = label("Added", "Добавени")
    val replacedLabel = label("Replaced", "Заменени")
    val keptLabel = label("Kept", "Запазени")
    val changed = label("The plan changed. Review the differences and confirm again.", "Планът се промени. Прегледай разликите и потвърди отново.")
    val copied = label("Weekly JSON copied.", "JSON за седмицата е копиран.")
    val exported = label("Weekly JSON exported.", "JSON за седмицата е експортиран.")
    suspend fun parse(text: String) {
        val review = withContext(Dispatchers.IO) {
            val current = store.load()
            reviewWeek(current, parseWeek(text, current.settings, allowPartial = true), LocalDate.now())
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
    val due = plan.execution().filter { it.required && it.date in monday..monday.plusDays(6) && it.date <= today }
    if (due.isNotEmpty()) Text(label("Required sessions completed", "Изпълнени задължителни сесии") +
        " · ${due.count { it.done }}/${due.size}")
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
            review.import.invalid.forEach { (field, problem) ->
                Text(label("Skipped", "Пропуснато") + " · $field · " + validationMessage(problem), color = MaterialTheme.colorScheme.error)
            }
            val eligible = review.eligibleDates
            val counts = review.counts(replace)
            Text(label("Selected for replacement", "Избрани за замяна") + " · ${counts.replaced}/${eligible.size}")
            Text("$addedLabel · ${counts.added}   $keptLabel · ${counts.kept}")
            OutlinedButton(enabled = !busy && counts.replaced < eligible.size, onClick = { replace = eligible }) {
                Text(label("Replace all eligible planned sessions", "Замени всички допустими планирани тренировки"))
            }
            TextButton(enabled = !busy && replace.isNotEmpty(), onClick = { replace = emptySet() }) {
                Text(label("Clear selection", "Изчисти избора"))
            }
            review.import.days.forEach { incoming ->
                val change = review.changes.getValue(incoming.date)
                Text("${incoming.date} · ${incoming.title} · " + sportName(incoming.sport) + " · " + durationLabel(incoming.duration, incoming.mode))
                incoming.intensity?.let { Text(intensityName(it)) }
                if (incoming.notes.isNotBlank()) Text(incoming.notes)
                incoming.templateHint?.let { Text(label("Template hint", "Предложен шаблон") + " · $it") }
                incoming.alternative?.let { Text(label("Optional", "Незадължителна") + " · ${it.title} · " + durationLabel(it.duration)) }
                val existing = review.existing[incoming.date]
                if (existing != null) {
                    Text(label("Saved session", "Запазена тренировка") + " · " + existing.title.ifBlank { sportName(existing.sport) } +
                        " · " + durationLabel(existing.duration, existing.mode) + " · " + statusName(existing.status))
                }
                when (change) {
                    WeekChange.ADD -> Text(label("Default schedule · add saved session", "График по подразбиране · добави запазена тренировка"))
                    WeekChange.IDENTICAL -> {
                        val reason = review.protected[incoming.date]?.let { " · " + protectionLabel(it) }.orEmpty()
                        Text(label("Keep · already identical", "Запази · съвпада с импорта") + reason)
                    }
                    WeekChange.KEEP -> Text(label("Keep", "Запази") + " · " + protectionLabel(review.protected.getValue(incoming.date)))
                    WeekChange.REPLACE_ALLOWED -> {
                        val checked = incoming.date in replace
                        TextButton(enabled = !busy, onClick = {
                            replace = if (checked) replace - incoming.date else replace + incoming.date
                        }) {
                            Text(if (checked) label("✓ Replace saved session", "✓ Замени запазената тренировка")
                                else label("○ Keep unless selected for replacement", "○ Запази, освен ако е избрана за замяна"))
                        }
                    }
                }
            }
            Button(enabled = !busy, onClick = {
                val selectedReplacements = replace
                fileOperation {
                    try {
                        val cache = withContext(Dispatchers.IO) {
                            val date = LocalDate.now()
                            val garmin = loadGarminMatchCache(context, date)
                            store.update {
                                if (LocalDate.now() != date) throw WeekChanged()
                                garmin.confirmImport(it, review, date, selectedReplacements)
                            }
                            garmin
                        }
                        refreshCache(cache)
                        goTo(review.import.monday)
                        preview = null
                        paste = ""
                        importOpen = false
                        val summary = review.counts(selectedReplacements)
                        val totals = "$addedLabel · ${summary.added}   $replacedLabel · ${summary.replaced}   $keptLabel · ${summary.kept}"
                        notice = if (summary.added + summary.replaced == 0) "$noChanges $totals" else totals
                    } catch (_: WeekChanged) {
                        val latest = withContext(Dispatchers.IO) { store.load() }
                        preview = reviewWeek(latest, review.import, LocalDate.now())
                        replace = emptySet()
                        notice = changed
                    }
                }
            }) { Text(label("Confirm import", "Потвърди импорта")) }
            HorizontalDivider()
        }
    }
    val matches = remember(plan, signals.activities, signals.historyWindow, today) {
        reviewGarminMatches(plan, signals.activities, signals.historyWindow, today)
    }
    (0L..6L).forEach { offset ->
        val date = monday.plusDays(offset)
        key(date) { SessionEditor(plan, plan.session(date), signals.activities, matches[date], save) }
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


@Composable
private fun protectionLabel(reason: WeekProtection): String = when (reason) {
    WeekProtection.PAST -> label("Past date", "Минала дата")
    WeekProtection.LINKED -> label("Linked to Garmin", "Свързана с Garmin")
    WeekProtection.COMPLETED -> label("Completed session", "Изпълнена тренировка")
    WeekProtection.SKIPPED -> label("Skipped session", "Пропусната тренировка")
}
