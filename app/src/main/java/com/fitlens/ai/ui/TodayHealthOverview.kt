package com.fitlens.ai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import com.fitlens.ai.R
import com.fitlens.ai.data.GarminRecoveryDay

@Composable
internal fun TodayHealthOverview(day: GarminRecoveryDay?, openTraining: () -> Unit) {
    val unknown = stringResource(R.string.archive_unknown)
    val measurements = listOf(
        day?.sleepMinutes?.let { stringResource(R.string.pair_sleep, it / 60, it % 60) } ?: unknown,
        day?.hrvLastNightMs?.let { "$it ms" } ?: unknown,
        day?.wellness?.get("restingHr")?.let { "%.0f bpm".format(it) } ?: unknown,
    )
    val labels = androidx.compose.ui.res.stringArrayResource(R.array.archive_labels)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.insight_health), style = MaterialTheme.typography.titleSmall)
            day?.date?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val fontScale = LocalDensity.current.fontScale
                if (maxWidth < (260 * fontScale).dp) {
                    Column { measurements.forEachIndexed { index, value -> Text("${labels[index + 3]} · $value") } }
                } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    measurements.forEachIndexed { index, value ->
                        Column(Modifier.weight(1f)) {
                            Text(value, style = MaterialTheme.typography.titleMedium)
                            Text(labels[index + 3], style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            TextButton(onClick = openTraining) { Text(stringResource(R.string.winter_nav)) }
        }
    }
}
