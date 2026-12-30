package com.fitlens.ai.winter.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fitlens.ai.winter.data.*
import com.fitlens.ai.winter.domain.*
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

@Composable
internal fun BalanceScreen(plan: WinterPlan, signals: Signals, now: ZonedDateTime, calendar: () -> Unit, activity: (Long) -> Unit) {
    if (com.fitlens.ai.archive.ArchivePanel() != null) {
        ComparisonEntry(signals.activities)
        return
    }
    var days by rememberSaveable { mutableIntStateOf(7) }
    val today = now.toLocalDate()
    val balance = trainingBalance(plan, signals, today, days)
    val rows = signals.activities.distinctBy(RecordedActivity::id).filter { it.date in today.minusDays(days - 1L)..today }
    val min = label("min", "мин")
    PeriodSelector(listOf(7, 28, 90), days, { "$it " + label("days", "дни") }) { days = it }
    CardGrid(listOf(
        { modifier -> MetricCard(label("Active days", "Активни дни"), metric(balance.activeDays?.toDouble()), qualityName(balance.quality), modifier) },
        { modifier -> MetricCard(label("Aerobic volume", "Аеробен обем"), metric(balance.aerobic, min), null, modifier) },
        { modifier -> MetricCard(label("Elevation gain", "Денивелация"), metric(balance.elevation, "m"), null, modifier) },
        { modifier -> MetricCard(label("Heart rate coverage", "Покритие на пулса"), metric(balance.zoneCoverage?.times(100), "%"), null, modifier) },
    ))
    val observed = rows.groupBy(RecordedActivity::date)
    val volume = (days - 1 downTo 0).map { offset ->
        observed[today.minusDays(offset.toLong())]?.mapNotNull(RecordedActivity::seconds)?.takeIf { it.isNotEmpty() }?.sum()?.div(60)
    }
    LocalActivityInsights(signals.activities, days, today)
    SectionHeader(label("Training volume", "Тренировъчен обем"), metric(balance.total, min))
    if (volume.any { it != null }) TrendChart(volume) else EmptyState(label("No recorded duration in this period.", "Няма записана продължителност за периода."))
    SectionHeader(label("Last seven days", "Последните седем дни"))
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            (6 downTo 0).forEach { offset ->
                val date = today.minusDays(offset.toLong())
                val row = signals.activities.filter { it.date == date }.maxByOrNull { it.seconds ?: -1.0 }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), style = MaterialTheme.typography.labelSmall)
                    if (row != null) Icon(sportIcon(row.sport), categoryName(classify(row, plan).category), Modifier.size(19.dp))
                    else Text("—", style = MaterialTheme.typography.labelSmall)
                    Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    OutlinedButton(onClick = calendar, modifier = Modifier.fillMaxWidth()) { Text(label("Open weekly plan", "Отвори седмичния план")) }
    SectionHeader(label("Sports", "Спортове"))
    val sports = listOf(Category.STRENGTH, Category.HIIT, Category.SWIMMING, Category.EASY_RUNNING, Category.TRAIL_RUNNING, Category.HIKING)
    CardGrid(sports.map { sport ->
        @Composable { modifier: Modifier -> MetricCard(categoryName(sport), metric(balance.minutes[sport], min), null, modifier) }
    })
    SectionHeader(label("Recent activities", "Последни активности"))
    if (rows.isEmpty()) EmptyState(label("No activities in the selected period.", "Няма активности за избрания период."))
    rows.sortedWith(compareByDescending<RecordedActivity> { it.date }.thenByDescending { it.startedAt }).take(12).forEach { row ->
        ActivityCard(row, plan) { activity(row.id) }
    }
}

@Composable
private fun ActivityCard(row: RecordedActivity, plan: WinterPlan, open: () -> Unit) {
    Card(onClick = open, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(sportIcon(row.sport), null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(row.name.ifBlank { categoryName(classify(row, plan).category) }, style = MaterialTheme.typography.titleSmall)
                Text("${row.date} · " + categoryName(classify(row, plan).category) + " · " + metric(row.seconds?.div(60), label("min", "мин")),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun RecoveryScreen(signals: Signals, now: ZonedDateTime, readiness: ReadinessResult,
    connected: Boolean, syncing: Boolean, sync: () -> Unit) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    MetricCard(label("Local recovery estimate", "Локална оценка за възстановяване"), readinessName(readiness.state),
        qualityName(readiness.quality), Modifier.fillMaxWidth())
    Text(label("GOOD is not medical clearance or a requirement to train.", "GOOD не е медицинско разрешение или задължение за тренировка."))
    Text(label("HRV baseline · previous 7 / 28 days, excluding today", "HRV база · предходни 7 / 28 дни без днес") +
        " · " + metric(readiness.hrv7, "ms") + " / " + metric(readiness.hrv28, "ms"))
    readiness.reasons.forEach { Text("• " + recoveryReason(it), style = MaterialTheme.typography.bodyMedium) }
    Text(syncLabel(signals, now), style = MaterialTheme.typography.bodySmall)
    if (connected) OutlinedButton(onClick = sync, enabled = !syncing) {
        Text(if (syncing) label("Syncing…", "Синхронизиране…") else label("Refresh Garmin data", "Обнови Garmin данните"))
    }
    PeriodSelector(listOf(7, 28, 90), days, { "$it " + label("days", "дни") }) { days = it }
    val rows = signals.recoveryDays.associateBy { it.date }
    val dates = (days - 1 downTo 0).map { now.toLocalDate().minusDays(it.toLong()).toString() }
    val metrics = listOf(
        Triple("HRV", "ms", { date: String -> rows[date]?.hrvLastNightMs?.toDouble() }),
        Triple(label("Sleep", "Сън"), label("min", "мин"), { date: String -> rows[date]?.sleepMinutes?.toDouble() }),
        Triple(label("Resting pulse", "Пулс в покой"), "bpm", { date: String -> rows[date]?.wellness?.get("restingHr") }),
        Triple("Body Battery", "", { date: String -> rows[date]?.wellness?.get("batteryLast") }),
        Triple(label("Stress", "Стрес"), "", { date: String -> rows[date]?.wellness?.get("stress") }),
    )
    metrics.forEach { (title, unit, get) ->
        val recent = dates.map(get)
        val lastDate = rows.keys.filter { it <= dates.last() && get(it) != null }.maxOrNull()
        val mean = recent.filterNotNull().takeIf { it.isNotEmpty() }?.average()
        val detail = label("Last observation", "Последно измерване") + " · " + (lastDate ?: label("Unknown", "Неизвестно")) +
            "  •  " + label("Period mean", "Средно за периода") + " · " + metric(mean, unit) + " · n=${recent.count { it != null }}/$days"
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(title, detail)
                Text(metric(lastDate?.let(get), unit), style = MaterialTheme.typography.headlineSmall)
                if (recent.any { it != null }) TrendChart(recent)
            }
        }
    }
}

@Composable
internal fun MuscleScreen(plan: WinterPlan, signals: Signals, now: ZonedDateTime, open: (Long) -> Unit) {
    var window by rememberSaveable { mutableIntStateOf(48) }
    var selected by rememberSaveable { mutableStateOf<Muscle?>(null) }
    PeriodSelector(listOf(48, 7, 28), window, { if (it == 48) label("48 h", "48 ч") else "$it " + label("days", "дни") }) {
        window = it
        selected = null
    }
    val today = now.toLocalDate()
    val rows = if (window == 48) signals.recent(now) else signals.activities.filter { it.date in today.minusDays(window - 1L)..today }
    val coverage = remember(plan, rows) { muscleCoverage(plan, rows) }
    val color = MaterialTheme.colorScheme
    val secondaryMuscle = winterAccents().secondaryMuscle
    Text(label("Primary · Secondary · No recorded coverage", "Основно · Вторично · Без отчетено покритие"), style = MaterialTheme.typography.labelLarge)
    Text(label("Exercise details / templates / unknown", "Известни упражнения / шаблони / неизвестни") +
        " · ${coverage.actual} / ${coverage.estimated} / ${coverage.unknown}", style = MaterialTheme.typography.bodySmall)
    if (coverage.actual + coverage.estimated == 0) EmptyState(label("No mapped exercises for this period.", "Няма разпознати упражнения за периода."))
    CardGrid(Muscle.entries.map { muscle ->
        @Composable { modifier: Modifier ->
            val primary = coverage.primary[muscle]
            val secondary = coverage.secondary[muscle]
            val shade = when {
                primary != null -> color.errorContainer
                secondary != null -> secondaryMuscle
                else -> color.surfaceVariant
            }
            Surface(onClick = { selected = muscle }, modifier = modifier.heightIn(min = 70.dp),
                color = shade, contentColor = if (primary != null) color.onErrorContainer else color.onSurface, shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(muscleName(muscle), style = MaterialTheme.typography.titleSmall)
                    Text(when {
                        primary != null -> label("Primary", "Основно") + " · $primary"
                        secondary != null -> label("Secondary", "Вторично") + " · $secondary"
                        coverage.unknown > 0 || rows.isEmpty() -> label("Unknown", "Неизвестно")
                        else -> label("No mapped load", "Без отчетено натоварване")
                    }, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    })
    selected?.let { muscle ->
        val matched = rows.distinctBy(RecordedActivity::id).filter {
            val one = muscleCoverage(plan, listOf(it))
            muscle in one.primary || muscle in one.secondary
        }
        AlertDialog(onDismissRequest = { selected = null }, title = { Text(muscleName(muscle)) }, text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if (matched.isEmpty()) EmptyState(label("No mapped activity for this group.", "Няма разпозната активност за тази група."))
                matched.take(4).forEach { row ->
                    val template = classify(row, plan).templateId?.let { id ->
                        (plan.workouts + winterA()).filter { it.id == id }.maxByOrNull(Workout::version)
                    }
                    val fromGarmin = muscleCoverage(plan, listOf(row)).actual > 0
                    val details = if (fromGarmin) row.exerciseNames.joinToString()
                        else template?.blocks?.flatMap(Block::steps)?.filter { muscle in it.primary || muscle in it.secondary }
                            ?.map(Step::name)?.distinct()?.joinToString().orEmpty()
                    TextButton(onClick = { selected = null; open(row.id) }) { Text(row.name.ifBlank { row.date.toString() }) }
                    if (details.isNotBlank()) Text((if (fromGarmin) label("Garmin exercises", "Garmin упражнения") else label("Template", "Шаблон")) + " · $details",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }, confirmButton = { TextButton(onClick = { selected = null }) { Text(label("Close", "Затвори")) } })
    }
}
