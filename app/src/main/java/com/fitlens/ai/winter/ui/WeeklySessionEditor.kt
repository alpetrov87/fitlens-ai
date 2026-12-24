package com.fitlens.ai.winter.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fitlens.ai.winter.domain.*
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

@Composable
internal fun durationLabel(duration: MinuteRange?, mode: SessionMode = SessionMode.PLANNED): String =
    when {
        duration == null && mode == SessionMode.CONDITIONAL -> label("Depending on conditions", "Според условията")
        duration == null -> label("Duration unknown", "Неизвестно време")
        duration.min == duration.max -> "${duration.min} " + label("min", "мин")
        else -> "${duration.min}–${duration.max} " + label("min", "мин")
    }

@Composable
internal fun SessionEditor(
    plan: WinterPlan, session: Session, activities: List<RecordedActivity>,
    match: GarminMatch?, save: (LocalDate?, (WinterPlan) -> WinterPlan) -> Unit,
) {
    val original = plan.sessions[session.date]
    val actual = activities.firstOrNull { it.id == session.activityId }
    val unknown = label("Unknown", "Неизвестно")
    var editing by remember { mutableStateOf(false) }
    var candidatesOpen by remember { mutableStateOf(false) }
    var confirmation by remember(session) { mutableStateOf<(() -> Unit)?>(null) }
    var confirmationText by remember(session) { mutableStateOf("") }
    var blocked by remember(session) { mutableStateOf(false) }
    var templateOpen by remember(session) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(session.date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " · ${session.date}",
                style = MaterialTheme.typography.labelMedium)
            Text(session.title.ifBlank { sportName(session.sport) }, style = MaterialTheme.typography.titleMedium)
            Text(listOfNotNull(sportName(session.sport), durationLabel(session.duration, session.mode),
                session.intensity?.let { intensityName(it) }).joinToString(" · "))
            Text(if (original == null) label("Default schedule", "График по подразбиране")
                else label("Saved session", "Запазена тренировка"), style = MaterialTheme.typography.bodySmall)
            if (original != null) Text(when {
                session.activityId != null -> statusName(session.status) + " · Garmin #${session.activityId}"
                session.status == Status.COMPLETED -> label("Completed manually", "Изпълнена ръчно")
                session.sport == Sport.REST && session.status != Status.SKIPPED -> label("Planned rest", "Планирана почивка")
                else -> statusName(session.status)
            }, style = MaterialTheme.typography.bodySmall)
            if (session.mode == SessionMode.OPTIONAL) Text(label("Optional", "По избор"))
            if (session.required && !session.done && session.status != Status.SKIPPED) {
                if (session.date < LocalDate.now()) Text(label("Overdue", "Просрочена"))
                if (session.date > LocalDate.now()) Text(label("Upcoming", "Предстояща"))
            }
            if (session.mode == SessionMode.CONDITIONAL) Text(label("Conditional", "Условна тренировка"))
            if (session.notes.isNotBlank()) Text(session.notes)
            session.alternative?.let {
                Text(label("Optional alternative", "Незадължителна алтернатива") + " · ${it.title} · " +
                    sportName(it.sport) + " · " + durationLabel(it.duration) +
                    (it.intensity?.let { intensity -> " · " + intensityName(intensity) } ?: ""))
            }
            session.followUp?.let { Text(label("Follow-up", "Допълнение") + " · " + sportName(it) + " · ${session.followUpMinutes} " + label("min", "мин")) }
            if (session.followUp != null && session.status != Status.SKIPPED) {
                val id = session.followUpId
                if (id != null) TextButton(onClick = { save(null) { it.setSecondLink(session, null, activities) } }) {
                    Text("Garmin #$id · " + label("Unlink", "Премахни връзката"))
                } else matchCandidates(plan, session, activities).filter { compatibleSport(it.sport, session.followUp) }.forEach { row ->
                    TextButton(onClick = { save(null) { it.setSecondLink(session, row.id, activities) } }) {
                        Text(label("Link second session", "Свържи втората сесия") + " · ${row.name} #${row.id}")
                    }
                }
            }
            session.replaces?.let { Text(label("Replaces", "Заменя") + " · " + sportName(it)) }
            val assigned = plan.assignedTemplate(session)
            assigned?.let {
                TextButton(onClick = { templateOpen = !templateOpen }) { Text("${it.name} · v${it.version}") }
                if (templateOpen) WorkoutDetails(it, plan.settings)
            }
            session.sport.equipment?.takeIf { it !in plan.settings.equipment }?.let {
                Text(label("Equipment or facility missing from settings", "Оборудването или съоръжението липсва в настройките") +
                    " · " + equipmentName(it), style = MaterialTheme.typography.bodySmall)
            }
            if (session.workoutId != null && (assigned == null || !plan.templateCompatible(assigned, session))) {
                Text(label("Assigned template is unavailable or conflicts with current settings.",
                    "Шаблонът липсва или е несъвместим с текущите настройки."), color = MaterialTheme.colorScheme.error)
            }
            if (actual != null) {
                val metrics = listOfNotNull(
                    actual.seconds?.takeIf { it > 0 }?.let { metric(it / 60, label("min", "мин")) },
                    actual.heartRate?.let { "$it bpm" }, actual.aerobicEffect?.let { "TE $it" },
                    actual.anaerobicEffect?.let { "TE anaerobic $it" }, actual.load?.let { label("Load", "Натоварване") + " $it" },
                    actual.distanceMeters?.let { metric(it / 1000, "km") }, actual.elevationMeters?.let { metric(it, "m ↑") },
                )
                Text(actual.name.ifBlank { actual.sport?.let { sportName(it) } ?: "Garmin" })
                if (metrics.isNotEmpty()) Text(metrics.joinToString(" · "))
                var feedback by remember(actual.id) { mutableStateOf(false) }
                TextButton(onClick = { feedback = !feedback }) { Text(label("Feedback", "Обратна връзка")) }
                if (feedback) ActivityPanel(plan, actual) { change -> save(null) { it.copy(adaptive = change(it.adaptive)) } }
            } else if (session.activityId != null) {
                Text(label("Linked Garmin activity is absent from the current import.", "Свързаната Garmin активност липсва от текущия импорт."))
            }
            if (match is GarminMatch.Unmatched) {
                Text(garminMatchMessage(match), style = MaterialTheme.typography.bodySmall)
            }
            Row {
                TextButton(onClick = { editing = !editing }) {
                    Text(if (editing) label("Close", "Затвори") else if (original == null) label("Add", "Добави") else label("Edit", "Редактирай"))
                }
                if (session.activityId != null) TextButton(onClick = { save(null) { unlinkActivity(it, session) } }) {
                    Text(label("Unlink", "Премахни връзката"))
                }
                if (session.activityId == null && session.sport != Sport.REST && session.status != Status.SKIPPED) {
                    TextButton(onClick = { candidatesOpen = !candidatesOpen }) { Text(label("Match Garmin", "Свържи Garmin")) }
                }
            }
            if (editing) {
                val protectedMessage = label("This date has a completed or linked session.", "На тази дата има изпълнена или свързана сесия.")
                val replaceMessage = label("Replace the existing session?", "Да се замени записаната сесия?")
                val linkedMessage = label("Move the session and keep its Garmin link?", "Да се премести сесията и да се запази връзката с Garmin?")
                SessionFields(plan, session) { updated ->
                    val destination = plan.sessions[updated.date]
                    val collision = updated.date != session.date && destination != null
                    val protected = collision && (destination?.activityId != null || destination?.status == Status.COMPLETED)
                    val action = {
                        save(updated.date) { it.editSession(original, updated, destination, replace = collision) }
                        editing = false
                    }
                    if (updated.date != session.date && (collision || session.activityId != null)) {
                        confirmationText = when {
                            protected -> protectedMessage
                            collision -> replaceMessage +
                                " ${destination?.date} · ${destination?.title?.ifBlank { destination.sport.name }} · " +
                                destination?.status?.name.orEmpty() +
                                if (session.activityId != null) " · Garmin #${session.activityId}" else ""
                            else -> linkedMessage
                        }
                        blocked = protected
                        confirmation = action
                    } else action()
                }
                if (original != null && original.activityId == null && original.followUpId == null && original.status != Status.COMPLETED) {
                    val message = label("Delete this saved session?", "Да се изтрие записаната сесия?")
                    TextButton(onClick = { confirmationText = message; blocked = false; confirmation = { save(null) { it.deleteSession(original) }; editing = false } }) {
                        Text(label("Delete", "Изтрий"))
                    }
                }
            }
            if (candidatesOpen && session.activityId == null && session.sport != Sport.REST && session.status != Status.SKIPPED) {
                val candidates = matchCandidates(plan, session, activities)
                if (candidates.isEmpty()) Text(label("No unlinked Garmin activities on this date.", "Няма свободни Garmin активности на тази дата."))
                candidates.forEach { item ->
                    val different = !compatibleSport(item.sport, session.sport)
                    val warning = label("Link this activity with a different or unknown sport?", "Да се свърже активност с различен или неизвестен спорт?")
                    OutlinedButton(onClick = {
                        val action = {
                            save(null) {
                                require(it.sessions[session.date] == original)
                                linkActivity(it, session.date, item.id, activities, allowDifferentSport = different)
                            }
                            candidatesOpen = false
                        }
                        if (different) { confirmationText = warning; blocked = false; confirmation = action } else action()
                    }) {
                        Text("${item.name.ifBlank { "Garmin" }} · ${item.sport?.let { sportName(it) } ?: unknown} · " +
                            "${item.seconds?.takeIf { it > 0 }?.let { metric(it / 60, label("min", "мин")) } ?: unknown} · #${item.id}")
                    }
                }
            }
        }
    }
    confirmation?.let { action ->
        AlertDialog(onDismissRequest = { confirmation = null }, text = { Text(confirmationText) },
            confirmButton = {
                TextButton(onClick = { confirmation = null; if (!blocked) action() }) {
                    Text(if (blocked) label("Close", "Затвори") else label("Confirm", "Потвърди"))
                }
            },
            dismissButton = { if (!blocked) TextButton(onClick = { confirmation = null }) { Text(label("Cancel", "Отказ")) } })
    }
}

@Composable
private fun garminMatchMessage(reason: GarminMatch.Unmatched): String = when (reason) {
    GarminMatch.Unmatched.HISTORY_UNAVAILABLE ->
        label("Garmin history does not cover this date.", "Историята на Garmin не покрива тази дата.")
    GarminMatch.Unmatched.NO_CANDIDATE ->
        label("No eligible unlinked Garmin activity on this date.", "Няма подходяща несвързана Garmin активност на тази дата.")
    GarminMatch.Unmatched.MULTIPLE_CANDIDATES ->
        label("Multiple possible Garmin matches. Choose manually.", "Има повече от едно възможно съвпадение с Garmin. Избери ръчно.")
    GarminMatch.Unmatched.DURATION_OUTSIDE_TOLERANCE ->
        label("Garmin duration is outside the planned tolerance.", "Продължителността в Garmin е извън допустимия диапазон.")
    GarminMatch.Unmatched.SPORT_MISMATCH ->
        label("Garmin sport differs from the planned sport.", "Спортът в Garmin се различава от планирания.")
    GarminMatch.Unmatched.SPORT_UNKNOWN ->
        label("A Garmin candidate has an unknown sport.", "Възможно съвпадение в Garmin е с неизвестен спорт.")
    GarminMatch.Unmatched.DURATION_UNKNOWN ->
        label("The Garmin activity has no valid duration.", "Garmin активността няма валидна продължителност.")
    GarminMatch.Unmatched.NO_PLANNED_DURATION ->
        label("Set a planned duration or choose a Garmin activity manually.", "Задай планирана продължителност или избери Garmin активност ръчно.")
    GarminMatch.Unmatched.FUTURE ->
        label("Garmin matching starts on the planned date.", "Търсенето на Garmin съвпадение започва на планираната дата.")
}

private data class WorkoutFields(val sport: Sport, val title: String, val min: String, val max: String, val intensity: Intensity?) {
    constructor(sport: Sport, title: String, duration: MinuteRange?, intensity: Intensity?) :
        this(sport, title, duration?.min?.toString().orEmpty(), duration?.max?.toString().orEmpty(), intensity)

    fun duration(): MinuteRange? = when {
        sport == Sport.REST -> MinuteRange(0, 0)
        min.isBlank() && max.isBlank() -> null
        else -> MinuteRange(min.toInt(), if (max.isBlank()) min.toInt() else max.toInt())
    }
}

@Composable
private fun WorkoutFieldsEditor(fields: WorkoutFields, linkedSport: Boolean = false, change: (WorkoutFields) -> Unit) {
    if (!linkedSport) Choice(fields.sport, Sport.entries, label("Sport", "Спорт"), { sportName(it) }) {
        change(if (fields.sport == Sport.REST) fields.copy(sport = it, min = "", max = "") else fields.copy(sport = it))
    }
    Field(fields.title, label("Title", "Заглавие")) { change(fields.copy(title = it.take(120))) }
    if (fields.sport != Sport.REST) {
        Field(fields.min, label("Minimum minutes", "Минимум минути")) { change(fields.copy(min = it.take(3))) }
        Field(fields.max, label("Maximum minutes", "Максимум минути")) { change(fields.copy(max = it.take(3))) }
    }
    Choice(fields.intensity, listOf(null) + Intensity.entries, label("Intensity", "Интензивност"), {
        it?.let { intensityName(it) } ?: label("Unknown", "Неизвестна")
    }) { change(fields.copy(intensity = it)) }
}

@Composable
private fun SessionFields(plan: WinterPlan, session: Session, save: (Session) -> Unit) {
    var date by remember(session) { mutableStateOf(session.date.toString()) }
    var fields by remember(session) { mutableStateOf(WorkoutFields(session.sport, session.title, session.duration, session.intensity)) }
    var notes by remember(session) { mutableStateOf(session.notes) }
    var status by remember(session) { mutableStateOf(session.status) }
    var second by remember(session) { mutableStateOf(session.followUp) }
    var extraMinutes by remember(session) { mutableStateOf(session.followUpMinutes.toString()) }
    var mode by remember(session) { mutableStateOf(session.mode) }
    var alternative by remember(session) { mutableStateOf(session.alternative?.let { WorkoutFields(it.sport, it.title, it.duration, it.intensity) }) }
    var replaces by remember(session) { mutableStateOf(session.replaces) }
    val assigned = plan.assignedTemplate(session)
    var template by remember(session) { mutableStateOf(assigned) }
    var clearTemplate by remember(session) { mutableStateOf(false) }
    Field(date, label("Date (YYYY-MM-DD)", "Дата (ГГГГ-ММ-ДД)")) { date = it.take(10) }
    WorkoutFieldsEditor(fields, linkedSport = session.activityId != null) {
        if (fields.sport != it.sport) {
            replaces = replaces ?: session.sport
            if (status == Status.PLANNED) status = Status.REPLACED
            template = null
            clearTemplate = true
        }
        fields = it
    }
    Field(notes, label("Notes", "Бележки")) { notes = it.take(500) }
    Choice(mode, SessionMode.entries, label("Mode", "Режим"), {
        if (it == SessionMode.PLANNED) label("Planned", "Планирана") else if (it == SessionMode.OPTIONAL) label("Optional", "По избор") else label("Conditional", "Условна")
    }) { mode = it }
    if (session.followUpId == null && fields.sport != Sport.REST) {
        Choice(second, listOf(null) + Sport.entries.filter { it != Sport.REST }, label("Second session", "Втора сесия"),
            { it?.let { sportName(it) } ?: "—" }) { second = it }
        if (second != null) Field(extraMinutes, label("Minutes", "Минути")) { extraMinutes = it.take(3) }
    }
    if (session.activityId == null && session.followUpId == null) Choice(status, Status.entries, label("Status", "Статус"), {
        if (it == Status.COMPLETED) label("Completed manually", "Изпълнена ръчно") else statusName(it)
    }) { status = it }
    session.templateHint?.let { Text(label("Template hint", "Предложен шаблон") + " · $it") }
    val duration = runCatching { fields.duration() }
    val selection = runCatching { session.copy(sport = fields.sport, minutes = duration.getOrThrow()?.min, maximumMinutes = duration.getOrThrow()?.max) }.getOrNull()
    val choices = plan.templateChoices().filter { choice -> selection?.let { plan.templateCompatible(choice, it) } == true }
    if (choices.isNotEmpty() || session.workoutId != null || template != null) {
        Choice(template, listOf(null) + choices, label("Template revision", "Ревизия на шаблона"), {
            it?.let { revision -> "${revision.name} · v${revision.version}" } ?: label("None", "Без шаблон")
        }) { template = it; clearTemplate = it == null }
    }
    if (session.activityId == null) {
        val currentAlternative = alternative
        if (currentAlternative == null) {
            TextButton(onClick = { alternative = WorkoutFields(Sport.WALK, "", null, null) }) {
                Text(label("Add optional alternative", "Добави незадължителна алтернатива"))
            }
        } else {
            Text(label("Optional alternative", "Незадължителна алтернатива"), style = MaterialTheme.typography.titleSmall)
            WorkoutFieldsEditor(currentAlternative) { alternative = it }
            Row {
                TextButton(onClick = { alternative = null }) { Text(label("Remove", "Премахни")) }
                TextButton(onClick = {
                    fields = currentAlternative
                    alternative = null
                    status = Status.REPLACED
                    replaces = replaces ?: session.sport
                    mode = SessionMode.PLANNED
                    template = null
                    clearTemplate = true
                }) { Text(label("Use as primary", "Избери за основна")) }
            }
        }
    }
    val next = runCatching {
        val parsed = LocalDate.parse(date)
        val range = duration.getOrThrow()
        val alternate = alternative?.let { Alternative(it.sport, it.title, it.duration(), it.intensity) }
        val changedSport = fields.sport != session.sport
        val updated = session.copy(date = parsed, sport = fields.sport, title = fields.title, minutes = range?.min,
            maximumMinutes = range?.max?.takeIf { it != range.min }, intensity = fields.intensity, status = status, mode = mode,
            notes = notes, alternative = alternate, replaces = replaces.takeIf { status == Status.REPLACED },
            templateHint = session.templateHint.takeUnless { changedSport },
            workoutId = template?.id ?: session.workoutId.takeUnless { clearTemplate },
            workoutVersion = template?.version ?: session.workoutVersion.takeUnless { clearTemplate },
            followUp = second, followUpMinutes = if (second == null) 0 else extraMinutes.toInt(),
            timezone = session.timezone ?: plan.weeks[parsed.monday()]?.timezone)
        require(second == null || fields.sport != Sport.REST && updated.secondSession().withinHomeLimit(plan.settings))
        require(updated.withinHomeLimit(plan.settings))
        require(template == null || template == assigned || plan.templateCompatible(requireNotNull(template), updated))
        updated
    }.getOrNull()
    if (next == null) Text(label("Check the date, text, durations, home limit and template.", "Провери датата, текста, минутите, домашния лимит и шаблона."),
        color = MaterialTheme.colorScheme.error)
    Button(enabled = next != null, onClick = { next?.let(save) }) { Text(label("Save session", "Запази сесията")) }
}
