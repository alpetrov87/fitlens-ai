package com.fitlens.ai.winter.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fitlens.ai.winter.data.*
import com.fitlens.ai.winter.domain.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BellyScreen(plan: WinterPlan, signals: Signals, now: ZonedDateTime, save: ((AdaptiveData) -> AdaptiveData) -> Unit) {
    var measure by rememberSaveable { mutableStateOf(false) }
    var diaries by rememberSaveable { mutableStateOf(false) }
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    val history = measurementHistory(plan)
    val today = now.toLocalDate()
    val weights = plan.bodySeries(today, Measurement::weight)
    val waists = plan.bodySeries(today, Measurement::waist)
    val weight = weights.latest
    val waist = waists.latest
    val height = history.lastOrNull { it.height != null }?.height
    val weightChange = weights.change
    val waistChange = waists.change
    CardGrid(listOf(
        { modifier -> MetricCard(label("Weight", "Тегло"), metric(weight, "kg"), label("From baseline", "От началото") + " · " + metric(weightChange, "kg"), modifier) },
        { modifier -> MetricCard(label("Waist", "Талия"), metric(waist, "cm"), label("From baseline", "От началото") + " · " + metric(waistChange, "cm"), modifier) },
    ))
    Button(onClick = { measure = true }, modifier = Modifier.fillMaxWidth()) { Text(label("New measurement", "Ново измерване")) }
    val recent = history.takeLast(28)
    if (history.isEmpty()) EmptyState(label("Add a measurement to start tracking changes.", "Добави измерване, за да проследиш промените."))
    else {
        Text(label("Baseline", "Начална стойност") + " · " + (plan.adaptive.baseline?.toString() ?: label("First entries", "Първи записи")))
        Text(label("Latest standardized", "Последно стандартно измерване") + " · " +
            metric(weights.comparable, "kg") + " / " + metric(waists.comparable, "cm"))
        MetricCard(label("7-day average", "Средно за 7 дни"),
            metric(weights.average, "kg") + " (n=${weights.samples}) · " + metric(waists.average, "cm") + " (n=${waists.samples})",
            modifier = Modifier.fillMaxWidth())
        BodyTrend(label("Weight trend", "Тегло във времето"), recent.filter { it.weight != null }.map { it.at to it.weight!! }, "kg")
        BodyTrend(label("Waist trend", "Талия във времето"), recent.filter { it.waist != null }.map { it.at to it.waist!! }, "cm")
        Text("BMI · " + metric(height?.let { h -> weight?.div(h * h / 10000) }) + "  •  WHtR · " +
            (height?.let { h -> waist?.div(h)?.let { String.format(Locale.getDefault(), "%.2f", it) } } ?: label("Unknown", "Неизвестно")),
            style = MaterialTheme.typography.bodySmall)
        history.lastOrNull { it.navel != null }?.let { Text(label("Navel", "На нивото на пъпа") + " · " + metric(it.navel, "cm")) }
        TextButton(onClick = { historyOpen = !historyOpen }) { Text(label("Measurement history", "История на измерванията")) }
        if (historyOpen) history.asReversed().filter { it.weight != null || it.waist != null || it.navel != null }.forEach { entry ->
            val it = entry
            TextButton(onClick = { save { data -> data.copy(baseline = entry.at) } }) {
                Text(label("Set baseline", "Избери начало") + " · ${entry.at}")
            }
            ListItem(headlineContent = { Text(it.at.toString().replace('T', ' ')) },
                supportingContent = { Text(listOf(metric(it.weight, "kg"), metric(it.waist, "cm"), it.conditions, it.source, it.notes)
                    .filter(String::isNotBlank).joinToString(" · ")) })
        }
    }
    val target = plan.adaptive.bodyTarget
    if (target.weight != null || target.waist != null || target.until != null) {
        MetricCard(label("Goals", "Цели"), listOfNotNull(target.weight?.let { metric(it, "kg") },
            target.waist?.let { metric(it, "cm") }).joinToString(" · ").ifBlank { "—" },
            target.until?.let { label("Check-in", "Контролно измерване") + " · $it" }, Modifier.fillMaxWidth())
    }
    SectionHeader(label("Nutrition · last 7 days", "Хранене · последни 7 дни"))
    val nutrition = foodSummary(signals, plan.adaptive.confirmedDiary, today, 7)
    if (nutrition.logged == 0) EmptyState(label("No cached MFP entries for this period.", "Няма кеширани MFP записи за периода."))
    val window = signals.nutrition.filter { it.hasDiary && it.date in today.minusDays(6)..today }.distinctBy { it.date }
    val confirmed = window.filter { it.date < today && it.date in plan.adaptive.confirmedDiary && it.validIntake }
    fun mean(values: List<Double>) = values.takeIf { it.isNotEmpty() }?.average()
    CardGrid(listOf(
        { modifier -> MetricCard(label("Average intake", "Среден прием"), metric(mean(confirmed.mapNotNull { it.calories }), "kcal"), null, modifier) },
        { modifier -> MetricCard(label("Energy balance", "Енергиен баланс"), metric(nutrition.balance, "kcal"),
            label("Intake − total · + surplus / − deficit", "Прием − разход · + излишък / − дефицит") + " · n=${nutrition.pairs}", modifier) },
        { modifier -> MetricCard(label("Protein", "Протеин"), metric(mean(confirmed.mapNotNull { it.protein }), "g"), null, modifier) },
        { modifier -> MetricCard(label("Carbohydrates", "Въглехидрати"), metric(mean(confirmed.mapNotNull { it.carbs }), "g"), null, modifier) },
        { modifier -> MetricCard(label("Fat", "Мазнини"), metric(mean(confirmed.mapNotNull { it.fat }), "g"), null, modifier) },
    ))
    Text(label("Logged / confirmed / partial / missing", "Записани / потвърдени / непълни / липсващи") +
        " · ${nutrition.logged} / ${nutrition.complete} / ${nutrition.partial} / ${nutrition.missing}")
    if (window.isNotEmpty()) OutlinedButton(onClick = { diaries = true }) { Text(label("Confirm diary entries", "Потвърди дневници")) }
    if (measure) ModalBottomSheet(onDismissRequest = { measure = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        MeasurementSheet(LocalDateTime.now(), save = { entry ->
            save { it.copy(measurements = (it.measurements.filterNot { old -> old.at == entry.at } + entry).sortedBy(Measurement::at)) }
            measure = false
        })
    }
    if (diaries) ModalBottomSheet(onDismissRequest = { diaries = false }) {
        Column(Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState())) {
            SectionHeader(label("Diary completeness", "Пълнота на дневниците"))
            window.sortedByDescending { it.date }.forEach { day ->
                Toggle(day.date.toString(), day.date in plan.adaptive.confirmedDiary) { on ->
                    save { it.copy(confirmedDiary = if (on) it.confirmedDiary + day.date else it.confirmedDiary - day.date) }
                }
            }
        }
    }
}

@Composable
private fun BodyTrend(title: String, data: List<Pair<LocalDateTime, Double>>, unit: String) {
    if (data.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(title, "${data.first().first.toLocalDate()} – ${data.last().first.toLocalDate()} · " +
                metric(data.last().second, unit))
            val start = data.first().first
            val span = java.time.Duration.between(start, data.last().first).seconds.coerceAtLeast(1)
            val positions = data.map { (at, _) -> java.time.Duration.between(start, at).seconds.toFloat() / span }
            TrendChart(data.map { it.second }, ink = winterAccents().body, xPositions = positions)
            if (data.size == 1) Text(label("One measurement", "Едно измерване"), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun MeasurementSheet(now: LocalDateTime, save: (Measurement) -> Unit) {
    var timestamp by rememberSaveable { mutableStateOf(now.withNano(0).toString()) }
    var weight by rememberSaveable { mutableStateOf("") }
    var waist by rememberSaveable { mutableStateOf("") }
    var navel by rememberSaveable { mutableStateOf("") }
    var standardized by rememberSaveable { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf("") }
    var conditions by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf("") }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(16.dp).imePadding().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(label("New measurement", "Ново измерване"), timestamp.replace('T', ' ').take(16))
        Field(weight, label("Weight (kg)", "Тегло (kg)")) { weight = it.take(8) }
        Field(waist, label("Waist (cm)", "Талия (cm)")) { waist = it.take(8) }
        TextButton(onClick = { advanced = !advanced }) { Text(label("More fields", "Допълнителни полета")) }
        if (advanced) {
            Field(navel, label("Navel circumference (cm)", "Обиколка при пъпа (cm)")) { navel = it.take(8) }
            Field(timestamp, label("Date and time (YYYY-MM-DDTHH:MM)", "Дата и час (ГГГГ-ММ-ДДTЧЧ:ММ)")) { timestamp = it.take(30) }
            Toggle(label("Morning, fasting, after toilet", "Сутрин, на гладно, след тоалетна"), standardized) { standardized = it }
            Field(source, label("Source", "Източник")) { source = it.take(80) }
            Field(conditions, label("Measurement conditions", "Условия на измерване")) { conditions = it.take(200) }
            Field(notes, label("Notes", "Бележки")) { notes = it.take(400) }
        }
        if (error) Text(label("Check the date and measurement ranges.", "Провери датата и диапазоните на измерванията."),
            color = MaterialTheme.colorScheme.error)
        Button(enabled = listOf(weight, waist, navel).any(String::isNotBlank), modifier = Modifier.fillMaxWidth(), onClick = {
            val value = runCatching {
                val at = LocalDateTime.parse(timestamp)
                require(!at.isAfter(LocalDateTime.now()))
                Measurement(at, weight.asNumber(), waist.asNumber(), navel.asNumber(), null, conditions.trim(), notes.trim(), standardized, source.trim())
            }.getOrNull()
            error = value == null
            value?.let(save)
        }) { Text(label("Save measurement", "Запази измерването")) }
    }
}

@Composable
internal fun BodySettings(plan: WinterPlan, save: ((AdaptiveData) -> AdaptiveData) -> Unit) {
    val heightValue = measurementHistory(plan).lastOrNull { it.height != null }?.height
    val target = plan.adaptive.bodyTarget
    var height by remember(heightValue) { mutableStateOf(heightValue?.toString().orEmpty()) }
    var targetWeight by remember(target) { mutableStateOf(target.weight?.toString().orEmpty()) }
    var targetWaist by remember(target) { mutableStateOf(target.waist?.toString().orEmpty()) }
    var until by remember(target) { mutableStateOf(target.until?.toString().orEmpty()) }
    var error by remember { mutableStateOf(false) }
    Field(height, label("Height (cm)", "Ръст (cm)")) { height = it.take(8) }
    Field(targetWeight, label("Weight goal", "Целево тегло")) { targetWeight = it.take(8) }
    Field(targetWaist, label("Waist goal", "Целева талия")) { targetWaist = it.take(8) }
    Field(until, label("Check-in date (YYYY-MM-DD)", "Дата за контролно измерване (ГГГГ-ММ-ДД)")) { until = it.take(10) }
    if (error) Text(label("Check the date and ranges.", "Провери датата и диапазоните."), color = MaterialTheme.colorScheme.error)
    Button(onClick = {
        val result = runCatching {
            val newHeight = height.asNumber()
            val entry = newHeight?.takeIf { it != heightValue }?.let {
                Measurement(LocalDateTime.now(), null, null, null, it)
            }
            BodyTarget(targetWeight.asNumber(), targetWaist.asNumber(), until.ifBlank { null }?.let(LocalDate::parse)) to entry
        }.getOrNull()
        error = result == null
        result?.let { (newTarget, entry) ->
            save { it.copy(bodyTarget = newTarget, measurements = if (entry == null) it.measurements else it.measurements + entry) }
        }
    }) { Text(label("Save measurements and goals", "Запази измервания и цели")) }
}
private fun String.asNumber(): Double? = trim().ifBlank { null }?.replace(',', '.')?.toDouble()
