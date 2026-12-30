package com.fitlens.ai.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import com.fitlens.ai.R
import com.fitlens.ai.archive.*
import com.fitlens.ai.data.*
import java.io.File
import java.time.*
import java.util.Locale
import org.junit.Rule
import org.junit.Test

class HomeRenderTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun productionHome() {
        ui.runOnUiThread { androidx.core.view.WindowCompat.setDecorFitsSystemWindows(ui.activity.window, false) }
        val today = LocalDate.now()
        val activity = ui.activity
        val context = activity.createConfigurationContext(android.content.res.Configuration(activity.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("bg"))
        })
        Locale.setDefault(Locale.forLanguageTag("bg"))
        LocalizedText.initialize(activity)
        val store = MfpHistoryStore(activity)
        val session = ui.runOnUiThread { ViewModelProvider(activity)[ArchiveViewModel::class.java].session }
        val empty = mutableStateOf(true)
        val dark = mutableStateOf(true)
        val scale = mutableFloatStateOf(1f)
        ui.setContent {
            CompositionLocalProvider(LocalContext provides context,
                androidx.compose.ui.platform.LocalConfiguration provides context.resources.configuration,
                LocalDensity provides Density(LocalDensity.current.density, scale.floatValue)) {
                FitLensTheme(darkTheme = dark.value) {
                    DashboardScreen(DashboardState.Ready(Dashboard(ActivitySummary(4520, 32, 3.2),
                        NutritionSummary(0, 0, 0, 0, 0), recovery = if (empty.value) null else
                            GarminRecoveryDay(today.toString(), 458, 51, wellness = mapOf("restingHr" to 54.0)))),
                        null, onRefresh = {}, onImport = {}, onClearImports = {})
                }
            }
        }
        fun capture(name: String) {
            val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
            File(activity.filesDir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        ui.waitUntil(10000) { session.state.value.status != Status.BUSY }
        ui.onNodeWithText(context.getString(R.string.home_progress)).assertExists()
        capture("empty")
        for (i in listOf(0, 1, 3, 5, 6)) {
            store.save("fixture", MfpDiaryPreview(today.minusDays(i.toLong()).toString(), emptyList(),
                mapOf("calories" to 1430.0 + i * 95, "protein" to 86.0, "carbs" to 170.0, "fat" to 45.0),
                mapOf("calories" to 2200.0)))
        }
        val missing = Measure(null, 0, 0)
        fun totals(n: Int, seconds: Double, meters: Double) =
            Totals(n, Measure(seconds, n, 0), Measure(meters, n, 0), missing)
        val now = Instant.now()
        val archive = Archive(Window(7, today.minusDays(1), ZoneId.of("UTC")), 7, 6, now,
            totals(7, 12000.0, 25100.0), mapOf(
                "run" to totals(3, 8100.0, 22700.0),
                "strength" to totals(1, 1800.0, 0.0),
                "swim" to totals(1, 1200.0, 600.0),
                "trail_run" to totals(1, 870.0, 1700.0),
                "walk" to totals(1, 30.0, 100.0),
            ), missing, missing, missing)
        ui.runOnIdle {
            empty.value = false
            session.state.value = ArchiveState(true, true, true, status = Status.OK, result = Retrieved(archive, now), last = now)
        }
        capture("connected")
        dark.value = false
        capture("light")
        dark.value = true
        session.state.value = session.state.value.copy(status = Status.VPN)
        capture("offline")
        for (font in listOf(1.3f, 2f, 1f)) {
            scale.floatValue = font
            capture("font-$font")
        }
        val firstSport = context.resources.getStringArray(R.array.archive_sports).first()
        for (font in listOf(2f, 1.3f, 1f)) {
            scale.floatValue = font
            ui.onNodeWithText("$firstSport · ", substring = true).performScrollTo()
            capture("pills-$font")
        }
        dark.value = false
        capture("pills-light")
        dark.value = true
        ui.onNodeWithText(context.getString(R.string.home_progress_detail)).performScrollTo()
        capture("progress")
        val label = context.getString(R.string.pair_nutrition_history, 5)
        ui.waitUntil(12000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(label).performScrollTo().performClick()
        ui.onNodeWithText("kcal · 5/7").assertExists()
        ui.onNodeWithText(context.getString(R.string.mh_diary)).performScrollTo()
        capture("nutrition")
        ui.onNodeWithText(context.getString(R.string.home_daily_stats)).performScrollTo().performClick()
        ui.onNodeWithText(context.getString(R.string.home_minutes) + " · 32").assertExists()
        ui.onNodeWithText(context.getString(R.string.extra_111)).performScrollTo()
        capture("stats")
    }
}
