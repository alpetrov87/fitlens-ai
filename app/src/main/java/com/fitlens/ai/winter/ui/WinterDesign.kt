package com.fitlens.ai.winter.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fitlens.ai.winter.data.displayNumber
import com.fitlens.ai.winter.domain.Sport

@Composable
internal fun SectionHeader(title: String, subtitle: String? = null) {
    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun EmptyState(message: String) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Text(message, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun metric(value: Double?, unit: String = "") = value?.let { displayNumber(it) + if (unit.isEmpty()) "" else " $unit" }
    ?: label("Unknown", "Неизвестно")

@Composable
internal fun MetricCard(title: String, value: String, context: String? = null, modifier: Modifier = Modifier) {
    Card(modifier, shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (context != null) Text(context, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun DashboardCard(title: String, value: String, context: String, icon: ImageVector, tint: Color,
    modifier: Modifier = Modifier, samples: List<Double?> = emptyList(), onClick: () -> Unit) {
    Card(onClick = onClick, modifier = modifier.heightIn(min = 132.dp), shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, contentDescription = null, tint = tint)
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(context, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (samples.count { it != null } >= 2) TrendChart(samples, Modifier.fillMaxWidth().height(22.dp), tint)
        }
    }
}

@Composable
internal fun TrendChart(samples: List<Double?>, modifier: Modifier = Modifier.fillMaxWidth().height(88.dp),
    ink: Color = MaterialTheme.colorScheme.primary, xPositions: List<Float>? = null) {
    val observed = samples.filterNotNull()
    if (observed.isEmpty()) return
    val low = observed.min()
    val high = observed.max()
    val span = high - low
    Canvas(modifier.padding(3.dp)) {
        val points = samples.mapIndexed { i, value ->
            value?.let {
                Offset(if (samples.size == 1) size.width / 2 else size.width * (xPositions?.getOrNull(i) ?: i.toFloat() / (samples.size - 1)),
                    if (span == 0.0) size.height / 2 else (size.height * (1 - (it - low) / span)).toFloat())
            }
        }
        points.zipWithNext().forEach { (a, b) -> if (a != null && b != null) drawLine(ink, a, b, strokeWidth = 2.dp.toPx()) }
        points.filterNotNull().forEach { drawCircle(ink, radius = 2.5.dp.toPx(), center = it) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> PeriodSelector(values: List<T>, selected: T, title: @Composable (T) -> String, onChange: (T) -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        if (maxWidth < (values.size * 90 * density.fontScale).dp) {
            Column {
                values.forEach { value ->
                    FilterChip(selected = selected == value, onClick = { onChange(value) },
                        label = { Text(title(value)) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        } else SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            values.forEachIndexed { index, value ->
                SegmentedButton(selected = selected == value, onClick = { onChange(value) },
                    shape = SegmentedButtonDefaults.itemShape(index, values.size),
                    modifier = Modifier.heightIn(min = 48.dp), icon = {}) { Text(title(value)) }
            }
        }
    }
}

internal fun sportIcon(sport: Sport?): ImageVector = when (sport) {
    Sport.SWIM -> Icons.Default.Pool
    Sport.TRAIL, Sport.WINTER_TRAIL, Sport.HIKE -> Icons.Default.Terrain
    Sport.PARK_RUN -> Icons.Default.DirectionsRun
    Sport.WALK -> Icons.Default.DirectionsWalk
    Sport.CYCLE, Sport.INDOOR_CYCLE -> Icons.Default.DirectionsBike
    Sport.SKI_TOUR, Sport.ALPINE_SKI -> Icons.Default.DownhillSkiing
    Sport.STRENGTH, Sport.BANDS, Sport.CALISTHENICS, Sport.HIIT -> Icons.Default.FitnessCenter
    Sport.REST, Sport.RECOVERY, Sport.MOBILITY -> Icons.Default.SelfImprovement
    null -> Icons.Default.Timeline
}

@Composable
internal fun CardGrid(content: List<@Composable (Modifier) -> Unit>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth < 306.dp) 1 else if (maxWidth >= 700.dp) 3 else 2
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            content.chunked(columns).forEach { group ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    group.forEach { it(Modifier.weight(1f)) }
                    repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

internal data class WinterAccents(val aerobic: Color, val strength: Color, val body: Color, val secondaryMuscle: Color)

@Composable
internal fun winterAccents(): WinterAccents = if (MaterialTheme.colorScheme.surface.luminance() < 0.35f)
    WinterAccents(Color(0xFF9BCBFA), Color(0xFFD4BBFF), Color(0xFF82DDCB), Color(0xFF54451F))
else WinterAccents(Color(0xFF255B8C), Color(0xFF64418F), Color(0xFF14685D), Color(0xFFFFEDB1))
