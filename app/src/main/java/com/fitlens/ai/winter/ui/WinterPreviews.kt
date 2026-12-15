package com.fitlens.ai.winter.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.fitlens.ai.data.GarminRecoveryDay
import com.fitlens.ai.ui.FitLensTheme
import com.fitlens.ai.winter.data.*
import com.fitlens.ai.winter.domain.*
import java.time.ZonedDateTime

private val previewNow = ZonedDateTime.parse("2026-12-15T10:00:00+02:00[Europe/Sofia]")
private val previewDate = previewNow.toLocalDate()
private val previewPlan = WinterPlan(settings = Settings(enabled = true),
    workouts = listOf(winterA().copy(name = "bAIr 2.0 Winter A · Controlled strength and stability")),
    adaptive = AdaptiveData(measurements = listOf(Measurement(previewNow.toLocalDateTime(), 102.0, null, null, 180.0)),
        bodyTarget = BodyTarget(weight = 95.0)))
private val previewSignals = Signals(
    activities = (1..5).map { day ->
        RecordedActivity(id = day.toLong(), date = previewDate.minusDays(day.toLong()), sport = if (day % 2 == 0) Sport.HIKE else Sport.SWIM,
            seconds = (1600 + day * 300).toDouble(), distanceMeters = null, elevationMeters = null, heartRate = null,
            aerobicEffect = null, load = null, name = if (day % 2 == 0) "Mountain hike" else "Pool training")
    },
    recoveryDays = (0..6).map { GarminRecoveryDay(previewDate.minusDays(it.toLong()).toString(), 460 + it,
        54 + it, if (it == 0) "balanced" else null, mapOf("restingHr" to 54.0 + it, "batteryLast" to 68.0 - it)) },
    lastSync = previewNow.toInstant(),
)

@Composable
private fun PreviewFrame(dark: Boolean = false, draw: @Composable ColumnScope.() -> Unit) {
    FitLensTheme(darkTheme = dark, winter = true) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), content = draw)
        }
    }
}

@Preview(name = "Dashboard · English · 360 dp", widthDp = 360, heightDp = 780, locale = "en")
@Composable private fun DashboardEnglishPreview() = PreviewFrame {
    val workout = previewPlan.workouts.first()
    val outcome = adapt(previewPlan, previewSignals, previewNow, 18, Venue.HOME, WeatherProvider { null })
    WinterDashboard(previewPlan, previewSignals, previewNow,
        outcome.copy(workout = workout, advice = outcome.advice.copy(primary = Option(Sport.STRENGTH, 18, Intensity.MODERATE))),
        {}, {}, {})
}
@Preview(name = "Dashboard · Български · dark · large font · no data", widthDp = 360, heightDp = 820, locale = "bg", fontScale = 1.3f)
@Composable private fun DashboardMissingPreview() = PreviewFrame(dark = true) {
    val empty = Signals()
    WinterDashboard(WinterPlan(), empty, previewNow, adapt(WinterPlan(), empty, previewNow, 20, Venue.ANY, WeatherProvider { null }), {}, {}, {})
}
@Preview(name = "Recovery · Български", widthDp = 390, heightDp = 800, locale = "bg")
@Composable private fun RecoveryPreview() = PreviewFrame {
    RecoveryScreen(previewSignals, previewNow, assessRecovery(previewPlan, previewSignals, previewNow), true, false, {})
}
@Preview(name = "Training balance", widthDp = 360, heightDp = 800)
@Composable private fun BalancePreview() = PreviewFrame {
    BalanceScreen(previewPlan, previewSignals, previewNow, {}, {})
}
@Preview(name = "Library · long workout name", widthDp = 360, heightDp = 800, fontScale = 1.3f)
@Composable private fun LibraryPreview() = PreviewFrame {
    WorkoutLibraryCards(previewPlan, previewSignals.activities, open = {})
}
@Preview(name = "Workout details · wide phone", widthDp = 440, heightDp = 850)
@Composable private fun WorkoutDetailsPreview() = PreviewFrame {
    WorkoutDetails(previewPlan.workouts.first(), previewPlan.settings)
}
@Preview(name = "Muscles · no mapped data", widthDp = 360, heightDp = 800, locale = "bg")
@Composable private fun MusclesPreview() = PreviewFrame(dark = true) {
    MuscleScreen(previewPlan, previewSignals, previewNow, {})
}
@Preview(name = "Project Belly · one measurement", widthDp = 390, heightDp = 800, locale = "bg")
@Composable private fun BellyPreview() = PreviewFrame {
    BellyScreen(previewPlan, previewSignals, previewNow, {})
}
@Preview(name = "Measurement sheet", widthDp = 360, heightDp = 460, locale = "bg", fontScale = 1.25f)
@Composable private fun MeasurementPreview() = PreviewFrame {
    MeasurementSheet(previewNow.toLocalDateTime(), {})
}
@Preview(name = "AI reports", widthDp = 390, heightDp = 800)
@Composable private fun ReportsPreview() = PreviewFrame(dark = true) {
    ReportPanel(previewPlan, previewSignals, previewNow, null)
}
@Preview(name = "Settings · Български", widthDp = 360, heightDp = 800, locale = "bg")
@Composable private fun SettingsPreview() = PreviewFrame {
    WinterSettings(previewPlan, previewNow, {}, {}, {})
}
