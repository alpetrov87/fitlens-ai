package com.fitlens.ai.winter.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.fitlens.ai.winter.domain.*
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.ceil

internal enum class SeasonSection { MODE, WEEK, EQUIPMENT, RESTRICTIONS, TIME, WEATHER }

@Composable
internal fun SettingsEditor(initial: Settings, section: SeasonSection, save: (Settings) -> Unit) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var target by remember(initial) { mutableStateOf(initial.targetMinutes.toString()) }
    var max by remember(initial) { mutableStateOf(initial.maxMinutes.toString()) }
    if (section == SeasonSection.MODE) Choice(draft.goal, Goal.entries, label("Seasonal profile", "Сезонен профил"), {
        when (it) {
            Goal.MAINTENANCE -> label("Maintenance", "Поддържане")
            Goal.BASE -> label("Base Building", "Аеробна основа")
            Goal.STRENGTH -> label("Strength Focus", "Силов фокус")
            Goal.WEIGHT -> label("Weight Management", "Управление на теглото")
            Goal.RECOVERY -> label("Recovery", "Възстановяване")
        }
    }) { draft = draft.copy(goal = it) }
    if (section == SeasonSection.WEEK) {
    Text(label("Weekly defaults", "Седмичен график по подразбиране"), style = MaterialTheme.typography.titleMedium)
    draft.weekly.forEach { (day, sport) ->
        Choice(sport, Sport.entries, day.getDisplayName(TextStyle.FULL, Locale.getDefault()), { sportName(it) }) {
            draft = draft.copy(weekly = draft.weekly + (day to it))
        }
    }
    }
    if (section == SeasonSection.EQUIPMENT) {
    Text(label("Available equipment and facilities", "Налично оборудване и съоръжения"), style = MaterialTheme.typography.titleMedium)
    Equipment.entries.forEach { item ->
        Toggle(equipmentName(item), item in draft.equipment) { enabled ->
            draft = draft.copy(equipment = if (enabled) draft.equipment + item else draft.equipment - item)
        }
    }
    }
    if (section == SeasonSection.RESTRICTIONS) {
    Toggle(label("Exclude plank", "Изключи планк"), draft.avoidPlank) { draft = draft.copy(avoidPlank = it) }
    Toggle(label("Exclude heavy core loading", "Изключи силно натоварване на торса"), draft.avoidHeavyCore) { draft = draft.copy(avoidHeavyCore = it) }
    }
    if (section == SeasonSection.TIME) {
    Field(target, label("Home workout target (min)", "Цел за домашна тренировка (мин)")) { target = it }
    Field(max, label("Home limit (5–20 min)", "Домашен лимит (5–20 мин)")) { max = it }
    }
    if (section == SeasonSection.WEATHER) {
    Field(draft.city, label("City latitude, longitude", "Градска ширина, дължина")) { draft = draft.copy(city = it.take(80)) }
    Field(draft.mountain, label("Mountain latitude, longitude", "Планинска ширина, дължина")) { draft = draft.copy(mountain = it.take(80)) }
    }
    val next = runCatching { draft.copy(targetMinutes = target.toInt(), maxMinutes = max.toInt()) }.getOrNull()
    Button(enabled = next != null, onClick = { next?.let(save) }) { Text(label("Save settings", "Запази настройките")) }
}

@Composable
internal fun SessionEditor(
    plan: WinterPlan, session: Session, activities: List<RecordedActivity>,
    save: (Session) -> Unit, link: (Long) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val actual = activities.firstOrNull { it.id == session.activityId }
    val unknown = label("Unknown", "Неизвестно")
    if (expanded) {
        HorizontalDivider()
        Text("${session.date} · " + sportName(session.sport), style = MaterialTheme.typography.titleMedium)
    }
    TextButton(onClick = { expanded = !expanded }) {
        Text(session.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " ${session.date} · " +
            sportName(session.sport) + " · ${session.minutes} min · " + statusName(session.status))
    }
    if (!expanded) return
    session.replaces?.let { Text(label("Replaces", "Заменя") + " · " + sportName(it)) }
    session.followUp?.let { Text(label("Follow-up", "Допълнение") + " · " + sportName(it) + " · ${session.followUpMinutes} min") }
    val assigned = plan.workouts.firstOrNull { it.id == session.workoutId && it.version == session.workoutVersion }
    if (assigned != null) {
        Text("${assigned.name} · v${assigned.version}", style = MaterialTheme.typography.titleSmall)
        assigned.blocks.forEach { block ->
            Text(label("Rounds", "Кръгове") + " · ${block.rounds}")
            block.steps.forEach { step ->
                val dose = if (step.kind == StepKind.REPS) {
                    "${step.amount} " + if (step.unilateral) label("reps per side", "повторения на страна") else label("reps", "повторения")
                } else "${step.amount} s"
                Text("${step.name} · $dose")
            }
        }
    }
    if (actual != null) {
        Text(label("Actual duration / avg HR / aerobic TE / load", "Реално време / среден пулс / аеробен ефект / натоварване") +
            " · ${actual.seconds?.div(60)?.toInt() ?: unknown} min / ${actual.heartRate ?: unknown} bpm / ${actual.aerobicEffect ?: unknown} / ${actual.load ?: unknown}")
    } else if (session.activityId != null) {
        Text(label("Linked Garmin activity is absent from the current import.", "Свързаната Garmin активност липсва от текущия импорт."))
    }
    var sport by remember(session) { mutableStateOf(session.sport) }
    var minutes by remember(session) { mutableStateOf(session.minutes.toString()) }
    var intensity by remember(session) { mutableStateOf(session.intensity) }
    var status by remember(session) { mutableStateOf(session.status) }
    var workout by remember(session) {
        mutableStateOf(assigned)
    }
    var candidatesOpen by remember { mutableStateOf(false) }
    Choice(sport, Sport.entries, label("Sport", "Спорт"), { sportName(it) }) {
        sport = it
        workout = null
        minutes = if (it == Sport.REST) "0" else minutes.takeUnless { value -> value == "0" } ?: plan.settings.targetMinutes.toString()
    }
    Field(minutes, label("Planned minutes", "Планирани минути")) { minutes = it.take(3) }
    Choice(intensity, Intensity.entries, label("Intensity", "Интензивност"), { intensityName(it) }) { intensity = it }
    Choice(status, Status.entries, label("Status", "Статус"), { statusName(it) }) { status = it }
    val home = listOf(Sport.STRENGTH, Sport.CALISTHENICS, Sport.BANDS, Sport.HIIT)
    if (sport in home) {
        val options = plan.workouts.filter { it.id !in plan.adaptive.archived }.groupBy(Workout::id).values.map { it.maxBy(Workout::version) }.filter { it.valid(plan.settings) }
        Choice(workout, listOf(null) + options, label("Workout", "Тренировка"), {
            it?.let { item -> "${item.name} · v${item.version}" } ?: label("None", "Без шаблон")
        }) {
            workout = it
            if (it != null) {
                minutes = ceil(it.seconds() / 60.0).toInt().toString()
                intensity = it.difficulty
            }
        }
    }
    val next = runCatching {
        val sportChanged = sport != session.sport
        val linked = if (sportChanged || status == Status.SKIPPED || status == Status.PLANNED) null else session.activityId
        val duration = if (sport == Sport.REST) 0 else minutes.toInt()
        require(workout?.let { it.valid(plan.settings) && duration * 60 >= it.seconds() && duration <= plan.settings.maxMinutes } != false)
        session.copy(sport = sport, minutes = duration, intensity = intensity, status = status, activityId = linked,
            replaces = if (status == Status.REPLACED) session.replaces ?: session.sport.takeIf { sportChanged } else null,
            workoutId = workout?.id, workoutVersion = workout?.version,
            followUp = session.followUp.takeUnless { sportChanged }, followUpMinutes = if (sportChanged) 0 else session.followUpMinutes)
    }.getOrNull()
    Row {
        Button(onClick = { next?.let(save) }, enabled = next != null) { Text(label("Save session", "Запази сесията")) }
        if (session.activityId != null) TextButton(onClick = { save(session.copy(activityId = null, status = Status.COMPLETED)) }) {
            Text(label("Unlink", "Премахни връзката"))
        }
    }
    if (session.sport != Sport.REST) {
        TextButton(onClick = { candidatesOpen = !candidatesOpen }) { Text(label("Match Garmin activity", "Свържи Garmin активност")) }
        if (candidatesOpen) {
            val candidates = matchCandidates(plan, session, activities)
            if (candidates.isEmpty()) Text(label("No unlinked Garmin activities on this date.", "Няма свободни Garmin активности на тази дата."))
            candidates.forEach { item ->
                val sport = item.sport?.let { sportName(it) } ?: unknown
                OutlinedButton(onClick = { link(item.id); candidatesOpen = false }) {
                    Text("$sport · ${item.seconds?.div(60)?.toInt() ?: unknown} min · #${item.id}")
                }
            }
        }
    }
}

@Composable
internal fun BodyLogEditor(log: BodyLog?, save: (BodyLog) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) { Text(label("Log weight or total expenditure", "Въведи тегло или общ енергиен разход")) }
    if (!expanded) return
    var weight by remember(log) { mutableStateOf(log?.weight?.toString().orEmpty()) }
    var expenditure by remember(log) { mutableStateOf(log?.totalExpenditure?.toString().orEmpty()) }
    Field(weight, label("Weight (kg)", "Тегло (kg)")) { weight = it.take(10) }
    Field(expenditure, label("Total daily expenditure (kcal)", "Общ дневен енергиен разход (kcal)")) { expenditure = it.take(10) }
    Text(label("Include exercise in the total only once. Garmin's daily total takes precedence when available.",
        "Включи тренировките в общия разход само веднъж. При налични данни се използва дневната сума от Garmin."))
    val draft = runCatching {
        BodyLog(weight.takeUnless(String::isBlank)?.replace(',', '.')?.toDouble(),
            expenditure.takeUnless(String::isBlank)?.replace(',', '.')?.toDouble())
    }.getOrNull()
    Button(enabled = draft != null, onClick = { draft?.let(save) }) { Text(label("Save daily values", "Запази дневните стойности")) }
}
