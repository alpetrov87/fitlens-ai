package com.fitlens.ai.winter.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.fitlens.ai.winter.data.readWorkout
import com.fitlens.ai.winter.data.writeWorkout
import com.fitlens.ai.winter.domain.*
import org.json.JSONObject
import java.util.UUID

private data class StepDraft(
    val name: String = "", val kind: StepKind = StepKind.TIMED, val amount: String = "30",
    val tempo: String = "3", val unilateral: Boolean = false, val equipment: Equipment? = null,
    val restrictions: Set<Restriction> = emptySet(), val substitution: String = "",
    val garmin: String = "", val execution: String = "",
    val primary: Set<Muscle> = emptySet(), val secondary: Set<Muscle> = emptySet(),
) {
    fun build() = Step(name.trim(), kind, amount.toInt(), tempo.toInt(), unilateral, equipment, restrictions, substitution.trim(), garmin.trim(), execution.trim(), primary, secondary)
}
private data class BlockDraft(val rounds: String = "1", val steps: List<StepDraft> = listOf(StepDraft(kind = StepKind.WARMUP, amount = "180"), StepDraft()))
private fun Block.draft() = BlockDraft(rounds.toString(), steps.map {
    StepDraft(it.name, it.kind, it.amount.toString(), it.secondsPerRep.toString(), it.unilateral, it.equipment, it.restrictions, it.substitution, it.garminName, it.execution, it.primary, it.secondary)
})
private fun <T> List<T>.up(index: Int): List<T> = toMutableList().apply { add(index - 1, removeAt(index)) }

@Composable
private fun kindName(kind: WorkoutKind) = when (kind) {
    WorkoutKind.CUSTOM -> label("Custom", "Потребителска")
    WorkoutKind.BAIR_A -> "bAIr A"
    WorkoutKind.BAIR_B -> "bAIr B"
    WorkoutKind.BAIR_2_A -> "bAIr 2.0 A"
    WorkoutKind.BAIR_2_B -> "bAIr 2.0 B"
    WorkoutKind.HIIT -> "HIIT"
}

@Composable
internal fun WorkoutBuilder(plan: WinterPlan, activities: List<RecordedActivity>, archive: (String, Boolean) -> Unit,
    exit: () -> Unit, save: (Workout) -> Unit) {
    var editing by remember { mutableStateOf<Workout?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var imports by rememberSaveable { mutableStateOf(false) }
    var archived by rememberSaveable { mutableStateOf(false) }
    var transfer by rememberSaveable { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    val current = (plan.workouts + winterA()).groupBy(Workout::id).values.map { it.maxBy(Workout::version) }
        .sortedWith(compareBy<Workout> { it.id != WINTER_A }.thenBy(Workout::name))
    val workout = current.firstOrNull { it.id == selected }
    fun back() {
        when {
            showEditor -> { showEditor = false; editing = null }
            imports -> imports = false
            selected != null -> selected = null
            else -> exit()
        }
    }
    BackHandler(enabled = showEditor || imports || selected != null) { back() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, label("Back", "Назад")) }
        Text(when {
            showEditor -> label("Workout editor", "Редактор на тренировка")
            imports -> label("Import", "Импорт")
            workout != null -> label("Workout details", "Подробности")
            else -> winterTitle(WinterRoute.LIBRARY)
        }, style = MaterialTheme.typography.titleLarge)
    }
    if (showEditor) {
        WorkoutEditor(editing, plan.settings, existing = editing?.let { item -> current.any { it.id == item.id } } == true,
            cancel = ::back, save = { result ->
                save(result)
                if (editing?.id == selected || selected == null) selected = result.id
                showEditor = false
                imports = false
                editing = null
            })
        return
    }
    if (imports) {
        ChatWorkoutImport()
        Field(transfer, label("Workout JSON", "JSON на тренировка")) { transfer = it.take(100_000) }
        OutlinedButton(enabled = transfer.isNotBlank(), onClick = {
            editing = runCatching { readWorkout(JSONObject(transfer)).copy(id = UUID.randomUUID().toString(), version = 1) }.getOrNull()
            if (editing?.kind == WorkoutKind.BAIR_2_B) editing = editing?.copy(trial = true)
            invalid = editing == null
            if (!invalid) showEditor = true
        }) { Text(label("Import for review", "Импортирай за проверка")) }
        if (invalid) Text(label("Invalid workout JSON.", "Невалиден JSON."), color = MaterialTheme.colorScheme.error)
        return
    }
    if (workout != null) {
        WorkoutDetails(workout, plan.settings)
        val previous = (plan.workouts + winterA()).filter { it.id == workout.id && it.version < workout.version }.distinctBy { it.version }
        previous.sortedByDescending { it.version }.forEach { old ->
            var expanded by remember(old) { mutableStateOf(false) }
            TextButton(onClick = { expanded = !expanded }) { Text("${old.name} · v${old.version}") }
            if (expanded) WorkoutDetails(old, plan.settings)
        }
        val isArchived = workout.id in plan.adaptive.archived
        OutlinedButton(onClick = { editing = workout; showEditor = true }) { Text(label("Edit workout", "Редактирай тренировката")) }
        OutlinedButton(onClick = { editing = workout.copy(id = UUID.randomUUID().toString(), version = 1); showEditor = true }) {
            Text(label("Duplicate", "Дублирай"))
        }
        TextButton(onClick = { archive(workout.id, !isArchived); selected = null }) {
            Text(if (isArchived) label("Restore", "Възстанови") else label("Archive", "Архивирай"))
        }
        val found = activities.distinctBy(RecordedActivity::id).filter { classify(it, plan).templateId == workout.id }
            .sortedByDescending(RecordedActivity::date)
        if (found.isNotEmpty()) {
            SectionHeader(label("Recent executions", "Скорошни изпълнения"))
            found.take(5).forEach { row ->
                Text("${row.date} · " + metric(row.seconds?.div(60), "min") + " · HR " +
                    metric(row.heartRate?.toDouble(), "bpm") + " · TE " + metric(row.aerobicEffect) + " · Load " + metric(row.load))
            }
        }
        return
    }
    Button(onClick = { editing = null; showEditor = true }, modifier = Modifier.fillMaxWidth()) { Text(label("New workout", "Нова тренировка")) }
    OutlinedButton(onClick = { imports = true }, modifier = Modifier.fillMaxWidth()) { Text(label("Import a workout", "Импортирай тренировка")) }
    PeriodSelector(listOf(false, true), archived, { if (it) label("Archive", "Архив") else label("Library", "Библиотека") }) { archived = it }
    WorkoutLibraryCards(plan, activities, archived) { selected = it }
}

@Composable
internal fun WorkoutLibraryCards(plan: WinterPlan, activities: List<RecordedActivity>, archived: Boolean = false, open: (String) -> Unit) {
    val workouts = (plan.workouts + winterA()).groupBy(Workout::id).values.map { it.maxBy(Workout::version) }
        .filter { (it.id in plan.adaptive.archived) == archived }.sortedWith(compareBy<Workout> { it.id != WINTER_A }.thenBy(Workout::name))
    if (workouts.isEmpty()) EmptyState(label("No workouts here yet.", "Тук все още няма тренировки."))
    workouts.forEach { workout ->
        val last = activities.filter { classify(it, plan).templateId == workout.id }.maxOfOrNull(RecordedActivity::date)
        val steps = workout.blocks.flatMap(Block::steps)
        val unknown = label("Unspecified", "Без запис")
        val muscles = steps.flatMap(Step::primary).distinct().take(4).map { muscleName(it) }
        val equipment = steps.mapNotNull(Step::equipment).distinct().map { equipmentName(it) }
        Card(onClick = { open(workout.id) }, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.FitnessCenter, null, tint = MaterialTheme.colorScheme.primary)
                    Text(workout.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                }
                Text("${kindName(workout.kind)} · ${workout.seconds() / 60} min · v${workout.version}")
                Text(listOf(equipment.joinToString().ifBlank { label("Bodyweight / no equipment listed", "Собствено тегло / без описано оборудване") },
                    muscles.joinToString().ifBlank { unknown }).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                val status = when {
                    archived -> label("Archived", "Архивирана")
                    workout.trial -> label("Trial", "Тестова")
                    else -> label("Active", "Активна")
                }
                Text("$status · " + label("Last completed", "Последно изпълнение") + " · ${last ?: unknown}", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    if (!archived && workouts.none { it.kind == WorkoutKind.BAIR_2_B }) {
        EmptyState(label("Winter B · Draft", "Winter B · Проект"))
    }
}

@Composable
internal fun WorkoutDetails(workout: Workout, settings: Settings) {
    val clipboard = LocalClipboardManager.current
    val mins = label("min", "мин")
    val reps = label("reps", "повт.")
    val seconds = label("sec", "сек")
    SectionHeader(workout.name, "${kindName(workout.kind)} · ${workout.seconds() / 60}:"
        + (workout.seconds() % 60).toString().padStart(2, '0') + " $mins · v${workout.version}")
    for (block in workout.blocks) {
        val section = when {
            block.steps.all { it.kind == StepKind.WARMUP } -> label("Warm-up", "Загрявка")
            block.steps.all { it.kind == StepKind.COOLDOWN } -> label("Cool-down", "Разпускане")
            block.steps.all { it.kind == StepKind.REST } -> label("Rest", "Почивка")
            else -> label("Main circuit", "Основен кръг")
        }
        SectionHeader(section, if (block.rounds > 1) "${block.rounds} ×" else null)
        block.steps.forEach { step ->
            val duration = "${step.amount} " + if (step.kind == StepKind.REPS) reps else seconds
            val note = if (step.kind == StepKind.REST) label("Rest", "Почивка") else step.execution
            ListItem(headlineContent = { Text(step.name) },
                supportingContent = note.takeIf(String::isNotBlank)?.let { summary -> { Text(summary) } },
                trailingContent = { Text(duration) })
        }
    }
    OutlinedButton(onClick = {
        val text = buildString {
            appendLine(workout.name)
            workout.blocks.forEach { block ->
                appendLine("${block.rounds} ×")
                block.steps.forEach { step ->
                    val duration = "${step.amount} " + if (step.kind == StepKind.REPS) reps else seconds
                    appendLine("• ${step.garminName.ifBlank { step.name }} · $duration" + step.execution.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty())
                }
            }
        }
        clipboard.setText(AnnotatedString(text))
    }) { Text(label("Copy steps for Garmin Connect", "Копирай стъпките за Garmin Connect")) }
    TextButton(onClick = { clipboard.setText(AnnotatedString(writeWorkout(workout).toString(2))) }) {
        Text(label("Copy workout JSON", "Копирай JSON на тренировката"))
    }
    GarminWorkoutExport(workout, workout.valid(settings))
}

@Composable
private fun WorkoutEditor(initial: Workout?, settings: Settings, existing: Boolean, cancel: () -> Unit, save: (Workout) -> Unit) {
    val id = remember { initial?.id ?: UUID.randomUUID().toString() }
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var kind by remember { mutableStateOf(initial?.kind ?: WorkoutKind.CUSTOM) }
    var difficulty by remember { mutableStateOf(initial?.difficulty ?: Intensity.MODERATE) }
    var progression by remember { mutableStateOf((initial?.weeklySeconds ?: 0).toString()) }
    var trial by remember { mutableStateOf(initial?.trial ?: (initial?.kind == WorkoutKind.BAIR_2_B)) }
    var week by remember { mutableStateOf("0") }
    var blocks by remember { mutableStateOf(initial?.blocks?.map(Block::draft) ?: listOf(BlockDraft())) }
    val previewWeek = week.toIntOrNull()?.takeIf { it in 0..52 }
    val workout = runCatching {
        Workout(id, if (existing) initial!!.version + 1 else 1, name.trim(), kind, difficulty, progression.toInt(),
            blocks.map { block -> Block(block.rounds.toInt(), block.steps.map(StepDraft::build)) }, initial?.targetRpe, trial)
    }.getOrNull()
    val valid = workout != null && previewWeek != null && workout.valid(settings, previewWeek)
    HorizontalDivider()
    Field(name, label("Workout name", "Име на тренировката")) { name = it.take(120) }
    Choice(kind, WorkoutKind.entries, label("Template", "Шаблон"), { kindName(it) }) { kind = it; if (it == WorkoutKind.BAIR_2_B) trial = true }
    Toggle(label("Trial version", "Тестова версия"), trial) { trial = it }
    Choice(difficulty, Intensity.entries, label("Difficulty", "Трудност"), { intensityName(it) }) { difficulty = it }
    Field(progression, label("Extra seconds per work step per week", "Допълнителни секунди на работна стъпка за седмица")) { progression = it }
    Field(week, label("Preview week (0–52)", "Седмица за преглед (0–52)")) { week = it }
    blocks.forEachIndexed { index, block ->
        HorizontalDivider()
        Text(label("Block", "Блок") + " ${index + 1}")
        Row {
            if (index > 0) TextButton(onClick = { blocks = blocks.up(index) }) { Text(label("Move block up", "Премести блока нагоре")) }
            if (blocks.size > 1) TextButton(onClick = { blocks = blocks.filterIndexed { i, _ -> i != index } }) { Text(label("Remove block", "Премахни блока")) }
        }
        fun update(next: BlockDraft) { blocks = blocks.toMutableList().apply { set(index, next) } }
        Field(block.rounds, label("Rounds / sets", "Кръгове / серии")) { update(block.copy(rounds = it)) }
        block.steps.forEachIndexed { stepIndex, step ->
            StepEditor(step, { next -> update(block.copy(steps = block.steps.toMutableList().apply { set(stepIndex, next) })) })
            Row {
                if (stepIndex > 0) TextButton(onClick = { update(block.copy(steps = block.steps.up(stepIndex))) }) { Text(label("Move step up", "Премести стъпката нагоре")) }
                if (block.steps.size > 1) TextButton(onClick = { update(block.copy(steps = block.steps.filterIndexed { i, _ -> i != stepIndex })) }) { Text(label("Remove step", "Премахни стъпката")) }
            }
        }
        TextButton(enabled = block.steps.size < 50, onClick = { update(block.copy(steps = block.steps + StepDraft())) }) { Text(label("Add step", "Добави стъпка")) }
    }
    OutlinedButton(enabled = blocks.size < 20, onClick = { blocks = blocks + BlockDraft(steps = listOf(StepDraft())) }) { Text(label("Add block", "Добави блок")) }
    if (workout != null && previewWeek != null) {
        val seconds = workout.seconds(previewWeek)
        Text(label("Estimated duration", "Очаквана продължителност") + " · ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')} / ${settings.targetMinutes} min")
    }
    if (!valid) Text(label("Check step names, equipment, exclusions, at least 3 minutes of initial warmup and the duration limit.",
        "Провери имената, оборудването, изключенията, поне 3 минути начална загрявка и лимита за продължителност."))
    Row {
        Button(enabled = valid, onClick = { workout?.let(save) }) { Text(label("Save workout", "Запази тренировката")) }
        TextButton(onClick = cancel) { Text(label("Cancel", "Отказ")) }
    }
}

@Composable
private fun StepEditor(step: StepDraft, update: (StepDraft) -> Unit) {
    Field(step.name, label("Exercise or step", "Упражнение или стъпка")) { update(step.copy(name = it.take(120))) }
    var details by remember { mutableStateOf(false) }
    TextButton(onClick = { details = !details }) { Text(label("Exercise details and muscles", "Детайли и мускули")) }
    if (details) {
        Field(step.garmin, label("Garmin exercise name", "Име на упражнението в Garmin")) { update(step.copy(garmin = it.take(120))) }
        Field(step.execution, label("Actual execution", "Реално изпълнение")) { update(step.copy(execution = it.take(400))) }
        for (muscle in Muscle.entries) {
            val name = muscleName(muscle)
            Toggle(label("Primary", "Основен") + " · $name", muscle in step.primary) {
                update(step.copy(primary = if (it) step.primary + muscle else step.primary - muscle))
            }
            Toggle(label("Secondary", "Вторичен") + " · $name", muscle in step.secondary) {
                update(step.copy(secondary = if (it) step.secondary + muscle else step.secondary - muscle))
            }
        }
    }
    Choice(step.kind, StepKind.entries, label("Step type", "Вид стъпка"), {
        when (it) {
            StepKind.WARMUP -> label("Warmup", "Загрявка")
            StepKind.COOLDOWN -> label("Cooldown", "Разпускане")
            StepKind.TIMED -> label("Timed", "По време")
            StepKind.REPS -> label("Repetitions", "Повторения")
            StepKind.REST -> label("Rest", "Почивка")
        }
    }) { update(step.copy(kind = it)) }
    Field(step.amount, if (step.kind == StepKind.REPS) label("Reps", "Повторения") else label("Seconds", "Секунди")) { update(step.copy(amount = it)) }
    if (step.kind == StepKind.REPS) {
        Field(step.tempo, label("Seconds per rep", "Секунди на повторение")) { update(step.copy(tempo = it)) }
        Toggle(label("Reps per side", "Повторения на страна"), step.unilateral) { update(step.copy(unilateral = it)) }
    }
    Choice(step.equipment, listOf(null, Equipment.BANDS, Equipment.SUPPORT), label("Equipment", "Оборудване"), {
        if (it == null) label("Bodyweight", "Собствено тегло") else equipmentName(it)
    }) { update(step.copy(equipment = it)) }
    Toggle(label("Plank", "Планк"), Restriction.PLANK in step.restrictions) {
        update(step.copy(restrictions = if (it) step.restrictions + Restriction.PLANK else step.restrictions - Restriction.PLANK))
    }
    Toggle(label("Heavy core loading", "Силно натоварване на торса"), Restriction.HEAVY_CORE in step.restrictions) {
        update(step.copy(restrictions = if (it) step.restrictions + Restriction.HEAVY_CORE else step.restrictions - Restriction.HEAVY_CORE))
    }
    Field(step.substitution, label("Substitute exercise", "Заместващо упражнение")) { update(step.copy(substitution = it.take(120))) }
    if (step.kind in listOf(StepKind.TIMED, StepKind.REPS) && step.substitution.isNotBlank()) {
        TextButton(onClick = { update(step.copy(name = step.substitution, substitution = step.name)) }) {
            Text(label("Swap exercises and review step settings", "Размени упражненията и провери настройките"))
        }
    }
}
