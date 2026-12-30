package com.fitlens.ai.winter.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fitlens.ai.R
import com.fitlens.ai.winter.domain.RecordedActivity
import java.time.LocalDate

internal fun difference(before: Double?, after: Double?): Pair<Double, Double?>? {
    if (before == null || after == null || !before.isFinite() || !after.isFinite() || before < 0 || after < 0) return null
    val change = after - before
    return change to (if (before == 0.0) null else (change / before * 100).takeIf(Double::isFinite))
}

internal fun observedVolume(rows: List<RecordedActivity>, start: LocalDate, end: LocalDate): Double? =
    rows.filter { it.id > 0 && it.date in start..end }.distinctBy { it.id }
        .mapNotNull { it.seconds?.takeIf { seconds -> seconds.isFinite() && seconds >= 0 } }
        .takeIf { it.isNotEmpty() }?.sum()?.div(60)

@Composable
internal fun InsightBars(rows: List<Pair<String, Double?>>, unit: String) {
    val max = rows.mapNotNull { it.second }.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        rows.forEach { (name, value) ->
            val display = value?.let { "%.1f".format(it) + " " + unit } ?: stringResource(R.string.archive_unknown)
            Text("$name · $display")
            if (value != null) LinearProgressIndicator(progress = { (value / max).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun LocalActivityInsights(rows: List<RecordedActivity>, days: Int, today: LocalDate) {
    val start = today.minusDays(days - 1L)
    val min = stringResource(R.string.insight_minutes)
    val known = rows.filter { it.date in start..today && it.id > 0 }.distinctBy { it.id }
    Text(stringResource(R.string.insight_local), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.insight_days, known.map { it.date }.distinct().size, days))
    val blocks = (0 until days step 7).map { offset ->
        val from = start.plusDays(offset.toLong())
        val to = minOf(today, from.plusDays(6))
        "$from – $to" to observedVolume(known, from, to)
    }
    InsightBars(blocks, min)
    Text(stringResource(R.string.insight_limits))
    val closedEnd = today.minusDays(1)
    val closedStart = closedEnd.minusDays(days - 1L)
    val previousEnd = closedStart.minusDays(1)
    val previousStart = previousEnd.minusDays(days - 1L)
    val earlier = observedVolume(rows, previousStart, previousEnd)
    val recent = observedVolume(rows, closedStart, closedEnd)
    Text(stringResource(R.string.insight_closed))
    InsightBars(listOf("$previousStart – $previousEnd" to earlier, "$closedStart – $closedEnd" to recent), min)
    ComparisonEntry(known)
}

@Composable
internal fun ComparisonEntry(rows: List<RecordedActivity>) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.home_compare_local))
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.home_compare_local)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) { CompareActivities(rows) }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.ui_014)) } },
    )
}

@Composable
private fun CompareActivities(rows: List<RecordedActivity>) {
    val comparable = rows.filter { it.id > 0 }.distinctBy { it.id }.filter { it.sport != null && it.type.isNotBlank() }
        .groupBy { it.sport to it.type }.values.filter { it.size >= 2 }.flatten().sortedByDescending { it.date }
    if (comparable.isEmpty()) {
        Text(stringResource(R.string.insight_no_pair))
        return
    }
    var first by remember(comparable) { mutableStateOf<RecordedActivity?>(null) }
    var second by remember(comparable) { mutableStateOf<RecordedActivity?>(null) }
    ActivityPicker(stringResource(R.string.insight_first), comparable, first) { first = it; second = null }
    first?.let { a ->
        ActivityPicker(stringResource(R.string.insight_second),
            comparable.filter { it.id != a.id && it.sport == a.sport && it.type == a.type }, second) { second = it }
        second?.let { b ->
            val names = listOf(stringResource(R.string.insight_minutes), "km", "m", "bpm")
            val pairs = listOf(a.seconds?.div(60) to b.seconds?.div(60), a.distanceMeters?.div(1000) to b.distanceMeters?.div(1000),
                a.elevationMeters to b.elevationMeters, a.heartRate?.toDouble() to b.heartRate?.toDouble())
            pairs.forEachIndexed { index, (before, after) ->
                val delta = difference(before, after)
                Text(if (delta == null) "${names[index]} · " + stringResource(R.string.archive_unknown)
                else "%.1f → %.1f %s (%+.1f, %s)".format(before, after, names[index], delta.first,
                    delta.second?.let { "%+.1f%%".format(it) } ?: "—"))
            }
            Text(stringResource(R.string.insight_interpret))
        }
    }
}

@Composable
private fun ActivityPicker(label: String, choices: List<RecordedActivity>, selected: RecordedActivity?, choose: (RecordedActivity) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }) { Text(selected?.let { "${it.date} · ${it.name}" } ?: label) }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        choices.forEach { row ->
            DropdownMenuItem(text = { Text("${row.date} · ${row.name} · #${row.id}") },
                onClick = { open = false; choose(row) })
        }
    }
}
