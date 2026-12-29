package com.fitlens.ai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.dp
import com.fitlens.ai.R
import com.fitlens.ai.data.Dashboard

@Composable
internal fun NutritionBackup(data: Dashboard) {
    var showGarminNutrition by rememberSaveable { mutableStateOf(false) }
                TextButton(onClick = { showGarminNutrition = !showGarminNutrition }, contentPadding = PaddingValues(0.dp)) {
                    Text(androidx.compose.ui.res.stringResource(R.string.mh_garmin_backup))
                    Icon(if (showGarminNutrition) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                }
                if (showGarminNutrition) InfoCard("Garmin · " + com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_099), Icons.Default.Restaurant) {
                    if (data.garminNutrition != null) {
                        if (data.garminNutritionStatus == "unavailable") Text(androidx.compose.ui.res.stringResource(R.string.nutrition_cached), style = MaterialTheme.typography.bodySmall)
                        GarminNutritionContent(data.garminNutrition)
                    } else {
                        Text(androidx.compose.ui.res.stringResource(R.string.nutrition_unavailable), style = MaterialTheme.typography.bodySmall)
                        data.garminCaloriesConsumed?.let {
                            Text(com.fitlens.ai.data.LocalizedText.format(R.string.dynamic_011, it))
                        }
                    }
                }
}
