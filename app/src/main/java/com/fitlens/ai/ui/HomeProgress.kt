package com.fitlens.ai.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.fitlens.ai.R
import com.fitlens.ai.winter.data.Signals
import com.fitlens.ai.winter.data.loadSignals
import com.fitlens.ai.winter.ui.PeriodSelector
import com.fitlens.ai.winter.ui.sportName
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun rememberHomeSignals(vararg refresh: Any?): Signals? {
    val context = LocalContext.current.applicationContext
    var signals by remember { mutableStateOf<Signals?>(null) }
    LaunchedEffect(context, *refresh) {
        try {
            signals = withContext(Dispatchers.IO) { loadSignals(context, LocalDate.now()) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Unreadable local snapshots are unavailable. Other Home sections remain usable.
            signals = Signals()
        }
    }
    return signals
}

@Composable
internal fun DailyStatistics(content: @Composable () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val state = stringResource(if (expanded) R.string.home_expanded else R.string.home_collapsed)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp)) {
            TextButton(onClick = { expanded = !expanded },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { stateDescription = state }) {
                Text(stringResource(R.string.home_daily_stats), Modifier.weight(1f))
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
            }
            if (expanded) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
        }
    }
}

internal fun sportShares(values: List<Double?>): List<Double?> {
    val valid = values.map { it?.takeIf { seconds -> seconds.isFinite() && seconds >= 0 } }
    val sum = valid.filterNotNull().sum()
    return valid.map { value -> if (sum > 0 && sum.isFinite()) value?.div(sum) else null }
}

@Composable
internal fun TrainingTotals(seconds: Double?, count: Int?, meters: Double?) {
    val labels = androidx.compose.ui.res.stringArrayResource(R.array.archive_labels)
    val values = listOf(
        labels[0] to (seconds?.toLong()?.let { stringResource(R.string.pair_sleep, it / 3600, it / 60 % 60) } ?: "—"),
        labels[6] to (count?.toString() ?: "—"),
        labels[1] to (meters?.let { "%.1f km".format(it / 1000) } ?: "—"),
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < (270 * LocalDensity.current.fontScale).dp) {
            Column { values.forEach { (label, value) -> Text("$label · $value") } }
        } else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            values.forEach { (label, value) ->
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.labelSmall)
                    Text(value, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

internal data class SportPill(val index: Int, val left: Float, val width: Float, val height: Float)

internal fun sportPills(shares: List<Double?>, width: Float, height: Float, gap: Float): List<SportPill> {
    val positive = shares.indices.filter { (shares[it] ?: 0.0) > 0.0 }
    val count = positive.size
    if (count == 0 || width <= 0f || height <= 0f) return emptyList()

    // On crowded tracks shrink both gaps and dots, leaving room for larger sports.
    val spacing = minOf(gap, width / (6 * count))
    val usable = width - spacing * (count - 1)
    val diameter = minOf(height, usable / (count + 1))
    val widths = FloatArray(shares.size)
    var remaining = usable.toDouble()
    var weight = positive.sumOf { shares[it]!! }
    // Reserve the minimum only where necessary. Other widths keep their exact ratio.
    for (index in positive.sortedBy { shares[it] }) {
        val share = shares[index]!!
        val length = maxOf(diameter.toDouble(), remaining * share / weight)
        widths[index] = length.toFloat()
        remaining -= length
        weight -= share
    }
    var left = 0f
    return positive.map { index ->
        val length = minOf(widths[index], width - left)
        SportPill(index, left, length, diameter).also { left += length + spacing }
    }
}

@Composable
internal fun SportDistribution(rows: List<Pair<String, Double?>>) {
    if (rows.isEmpty()) return
    val shares = sportShares(rows.map { it.second })
    val colors = MaterialTheme.colorScheme.run { listOf(primary, tertiary, secondary, outline, onSurfaceVariant) }
    val unit = stringResource(R.string.insight_minutes)
    val unknown = stringResource(R.string.archive_unknown)
    if (shares.any { it != null }) Canvas(Modifier.fillMaxWidth().height(18.dp)) {
        for (pill in sportPills(shares, size.width, size.height, 3.dp.toPx())) {
            val radius = minOf(pill.width, pill.height) / 2f
            drawRoundRect(
                color = colors[pill.index % colors.size],
                topLeft = Offset(pill.left, (size.height - pill.height) / 2f),
                size = Size(pill.width, pill.height),
                cornerRadius = CornerRadius(radius, radius),
            )
        }
    }
    rows.forEachIndexed { index, (sport, duration) ->
        val value = duration?.let { "%.1f %s".format(it, unit) } ?: unknown
        val percent = shares[index]?.let { " · %.1f%%".format(it * 100) }.orEmpty()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.padding(top = 6.dp).size(10.dp).background(colors[index % colors.size], CircleShape))
            Text("$sport · $value$percent", Modifier.weight(1f))
        }
    }
    val lead = shares.indices.maxByOrNull { shares[it] ?: 0.0 }
    if (lead != null && shares[lead] != null) {
        Text(stringResource(R.string.home_leading_sport, rows[lead].first), style = MaterialTheme.typography.bodySmall)
    } else Text(stringResource(R.string.home_missing_time), style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun LocalHomeProgress(signals: Signals?) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    PeriodSelector(listOf(7, 28, 90), days, { stringResource(R.string.archive_days, it) }) { days = it }
    if (signals == null) {
        CircularProgressIndicator()
        return
    }
    val today = LocalDate.now()
    val start = today.minusDays(days - 1L)
    val rows = signals.activities.filter { it.id > 0 && it.date in start..today }.distinctBy { it.id }
    val grouped = rows.groupBy { it.sport }.entries.sortedBy { it.key?.name }
    val unknown = stringResource(R.string.archive_unknown)
    val duration = rows.mapNotNull { it.seconds?.takeIf { v -> v.isFinite() && v >= 0 } }
    TrainingTotals(duration.takeIf { it.isNotEmpty() }?.sum(), rows.size.takeIf { rows.isNotEmpty() },
        rows.mapNotNull { it.distanceMeters?.takeIf { v -> v.isFinite() && v >= 0 } }.takeIf { it.isNotEmpty() }?.sum())
    Text(stringResource(R.string.home_local_period, homeDate(start.toString()), homeDate(today.toString())),
        style = MaterialTheme.typography.labelSmall)
    signals.lastSync?.let {
        val time = it.atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM · HH:mm"))
        Text(stringResource(R.string.home_last_sync, time), style = MaterialTheme.typography.labelSmall)
    }
    Text(stringResource(R.string.insight_days, rows.map { it.date }.distinct().size, days),
        style = MaterialTheme.typography.labelSmall)
    if (rows.isEmpty()) Text(stringResource(R.string.home_no_activity))
    SportDistribution(grouped.map { (sport, items) ->
        (sport?.let { sportName(it) } ?: unknown) to items.mapNotNull { it.seconds?.takeIf { v -> v.isFinite() && v >= 0 } }
            .takeIf { it.isNotEmpty() }?.let { it.sum() / 60 }
    })
}

internal fun homeDate(raw: String): String = try {
    LocalDate.parse(raw).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy"))
} catch (_: java.time.format.DateTimeParseException) { "—" }
