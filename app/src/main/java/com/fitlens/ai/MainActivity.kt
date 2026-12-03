package com.fitlens.ai

import android.os.Bundle
import android.net.Uri
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fitlens.ai.data.CsvImportSource
import com.fitlens.ai.data.DefaultHealthRepository
import com.fitlens.ai.data.EmptyActivitySource
import com.fitlens.ai.data.EmptyNutritionSource
import com.fitlens.ai.data.SharedPreferencesImportedMetricsStore
import com.fitlens.ai.data.GarminPersonalApi
import com.fitlens.ai.data.GarminPersonalKeyStore
import com.fitlens.ai.data.GarminSyncScheduler
import com.fitlens.ai.ui.DashboardScreen
import com.fitlens.ai.ui.DashboardViewModel
import com.fitlens.ai.ui.FitLensTheme
import com.fitlens.ai.winter.data.WinterStore
import com.fitlens.ai.ui.CalendarViewModel
import com.fitlens.ai.data.CalendarEventStore
import com.fitlens.ai.data.EventLinkImporter
import com.fitlens.ai.data.LegacyAiCredentialCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(com.fitlens.ai.data.AppLanguage.wrap(base))
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        java.util.Locale.setDefault(resources.configuration.locales[0])
        com.fitlens.ai.data.LocalizedText.initialize(this)
        enableEdgeToEdge()
        LegacyAiCredentialCleaner.run(applicationContext)
        GarminSyncScheduler.reconcile(applicationContext)
        val factory = DashboardViewModel.Factory(DefaultHealthRepository(
                EmptyActivitySource(), EmptyNutritionSource(), SharedPreferencesImportedMetricsStore(applicationContext),
                GarminPersonalApi(GarminPersonalKeyStore(applicationContext)),
            ), com.fitlens.ai.data.RunnerProfileStore(applicationContext),
            onGarminConnectionChanged = { connected -> GarminSyncScheduler.setEnabled(applicationContext, connected) },
            winterReport = { today, bg -> com.fitlens.ai.winter.data.winterAnalysis(applicationContext, today, bg) })
        val calendarFactory = CalendarViewModel.Factory(CalendarEventStore(applicationContext), EventLinkImporter())
        val winterStore = WinterStore(applicationContext)
        setContent {
            val winterEnabled by remember { winterStore.observeEnabled() }.collectAsStateWithLifecycle(false)
            var winterSaving by remember { mutableStateOf(false) }
            FitLensTheme(winter = winterEnabled) {
                val model: DashboardViewModel = viewModel(factory = factory)
                val calendarModel: CalendarViewModel = viewModel(factory = calendarFactory)
                LifecycleResumeEffect(model) {
                    model.refresh()
                    model.syncGarminIfNeeded()
                    onPauseOrDispose { }
                }
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                var importSource by remember { mutableStateOf(CsvImportSource.GARMIN) }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) {
                        val selectedSource = importSource
                        scope.launch {
                            try {
                                val csv = withContext(Dispatchers.IO) { readCsv(context, uri) }
                                model.importCsv(selectedSource, csv)
                            } catch (failure: Exception) {
                                model.reportImportError(failure.message ?: "CSV файлът не може да бъде прочетен.")
                            }
                        }
                    }
                }
                DashboardScreen(
                    winterEnabled = winterEnabled,
                    winterSaving = winterSaving,
                    onWinterModeChange = { enabled ->
                        if (!winterSaving) {
                            winterSaving = true
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        winterStore.update { it.copy(settings = it.settings.copy(enabled = enabled)) }
                                    }
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    model.reportImportError(context.getString(R.string.winter_mode_error))
                                } finally { winterSaving = false }
                            }
                        }
                    },
                    state = model.state.collectAsStateWithLifecycle().value,
                    importMessage = model.importMessage.collectAsStateWithLifecycle().value,
                    garminConnected = model.garminConnected.collectAsStateWithLifecycle().value,
                    garminBusy = model.garminBusy.collectAsStateWithLifecycle().value,
                    historyBusy = model.historyBusy.collectAsStateWithLifecycle().value,
                    historyCount = model.historyCount.collectAsStateWithLifecycle().value,
                    reportBusy = model.reportBusy.collectAsStateWithLifecycle().value,
                    shareReport = model.shareReport.collectAsStateWithLifecycle().value,
                    calendar = calendarModel.state.collectAsStateWithLifecycle().value,
                    catalogue = calendarModel.catalogue.collectAsStateWithLifecycle().value,
                    onLoadRaceCalendar = calendarModel::loadRaceCalendar,
                    onAddEvent = calendarModel::add,
                    onImportEventLink = calendarModel::importLink,
                    onDeleteEvent = calendarModel::delete,
                    onRetryCalendar = calendarModel::retry,
                    onConnectGarmin = model::connectGarmin,
                    onSyncGarmin = model::syncGarmin,
                    onDisconnectGarmin = model::disconnectGarmin,
                    onSyncHistory = { model.syncTrainingHistory() },
                    onSyncWinterHistory = { model.syncTrainingHistory(90) },
                    onPrepareChatGptReport = model::prepareChatGptReport,
                    onOpenChatGpt = { openChatGpt(context, it) },
                    onDismissShareReport = model::dismissShareReport,
                    onRefresh = model::refresh,
                    onImport = { source ->
                        importSource = source
                        picker.launch(arrayOf("text/csv", "text/comma-separated-values", "application/vnd.ms-excel", "text/plain", "application/octet-stream"))
                    },
                    onClearImports = model::clearImportedMetrics,
                )
            }
        }
    }

    private fun openChatGpt(context: android.content.Context, report: String) {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.share_subject))
            putExtra(Intent.EXTRA_TEXT, report)
        }
        try {
            context.startActivity(Intent(share).setPackage("com.openai.chatgpt"))
        } catch (_: ActivityNotFoundException) {
            context.startActivity(Intent.createChooser(share, context.getString(R.string.share_chooser)))
        }
    }

    private fun readCsv(context: android.content.Context, uri: Uri): String {
        val input = requireNotNull(context.contentResolver.openInputStream(uri)) { "Файлът не може да бъде отворен." }
        return input.use { stream ->
            InputStreamReader(stream, StandardCharsets.UTF_8).buffered().use { reader ->
                val contents = StringBuilder()
                val buffer = CharArray(8_192)
                while (true) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    require(contents.length + read <= 10_000_000) { "CSV файлът е прекалено голям (максимум 10 MB текст)." }
                    contents.append(buffer, 0, read)
                }
                contents.toString()
            }
        }
    }
}
