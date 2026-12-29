package com.fitlens.ai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fitlens.ai.R
import com.fitlens.ai.data.GarminRecoveryDay

@Composable
internal fun TodayHealthOverview(day: GarminRecoveryDay?, openTraining: () -> Unit) {
    val unknown = stringResource(R.string.archive_unknown)
    val measurements = listOf(
        day?.sleepMinutes?.let { "$it " + stringResource(R.string.insight_minutes) } ?: unknown,
        day?.hrvLastNightMs?.let { "$it ms" } ?: unknown,
        day?.wellness?.get("restingHr")?.let { "%.0f bpm".format(it) } ?: unknown,
    )
    val labels = androidx.compose.ui.res.stringArrayResource(R.array.archive_labels)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.insight_health), style = MaterialTheme.typography.titleMedium)
            if (day != null) Text(day.date, style = MaterialTheme.typography.labelMedium)
            measurements.forEachIndexed { index, value -> Text("${labels[index + 3]} · $value") }
            Text(stringResource(if (measurements.any { it == unknown }) R.string.insight_health_missing else R.string.insight_health_context))
            TextButton(onClick = openTraining) { Text(stringResource(R.string.winter_nav)) }
        }
    }
}
