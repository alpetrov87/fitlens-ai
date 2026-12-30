package com.fitlens.ai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.fitlens.ai.R
import com.fitlens.ai.archive.Status
import com.fitlens.ai.data.GarminRecoveryDay
import com.fitlens.ai.winter.ui.PeriodSelector

@Preview(widthDp = 320, locale = "bg", fontScale = 1f)
@Composable
private fun PopulatedHomePreview() = HomeLayoutPreview(Status.OK, populated = true)

@Preview(widthDp = 360, locale = "bg", fontScale = 1.3f)
@Composable
private fun PartialHomePreview() = HomeLayoutPreview(Status.OK, populated = false)

@Preview(widthDp = 412, locale = "bg", fontScale = 2f, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun OfflineHomePreview() = HomeLayoutPreview(Status.VPN, populated = true, winter = true)

@Preview(widthDp = 640, heightDp = 320, locale = "bg", fontScale = 2f)
@Composable
private fun LoadingHomePreview() = HomeLayoutPreview(Status.BUSY, populated = false)

@Preview(widthDp = 320, locale = "bg", fontScale = 2f)
@Composable
private fun UnauthorizedHomePreview() = HomeLayoutPreview(Status.AUTH, populated = false)

@Composable
private fun HomeLayoutPreview(status: Status, populated: Boolean, winter: Boolean = false) {
    FitLensTheme(winter = winter) {
        Surface {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TodayHealthOverview(if (populated) GarminRecoveryDay("2026-01-15", 450, 52) else null) {}
                Text(stringResource(R.string.home_progress), style = MaterialTheme.typography.titleLarge)
                PeriodSelector(listOf(7, 28, 90), 28, { stringResource(R.string.archive_days, it) }) {}
                Text(androidx.compose.ui.res.stringArrayResource(R.array.archive_status)[status.ordinal])
                if (status == Status.BUSY) LinearProgressIndicator()
                if (status != Status.AUTH && status != Status.BUSY) {
                    Text(stringResource(R.string.archive_coverage, 7, 3, 28))
                    SportDistribution(listOf("Бягане" to 45.0, "Планинско колоездене" to 90.0, "Плуване" to null))
                }
                DailyStatistics { Text(stringResource(R.string.home_daily_distance, "2.0")) }
            }
        }
    }
}
