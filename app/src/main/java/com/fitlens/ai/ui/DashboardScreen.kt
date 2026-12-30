package com.fitlens.ai.ui

import androidx.lifecycle.repeatOnLifecycle

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.res.stringResource
import kotlin.random.Random
import androidx.compose.ui.res.painterResource
import com.fitlens.ai.R
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fitlens.ai.data.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun DashboardScreen(
    state: DashboardState,
    importMessage: String?,
    garminConnected: Boolean = false,
    garminBusy: Boolean = false,
    historyBusy: Boolean = false,
    historyCount: Int = 0,
    reportBusy: Boolean = false,
    shareReport: String? = null,
    calendar: CalendarState = CalendarState(loading = false),
    catalogue: RaceCatalogueState = RaceCatalogueState(),
    onLoadRaceCalendar: (String) -> Unit = {},
    onAddEvent: (EventDraft, () -> Unit) -> Unit = { _, _ -> },
    onImportEventLink: (String, String, (com.fitlens.ai.data.EventLinkImport) -> Unit) -> Unit = { _, _, _ -> },
    onDeleteEvent: (String) -> Unit = {},
    onRetryCalendar: () -> Unit = {},
    onConnectGarmin: (String) -> Unit = {},
    onSyncGarmin: () -> Unit = {},
    onDisconnectGarmin: () -> Unit = {},
    onSyncHistory: () -> Unit = {},
    onSyncWinterHistory: () -> Unit = {},
    onPrepareChatGptReport: (CalendarEvent?, Boolean) -> Unit = { _, _ -> },
    onOpenChatGpt: (String) -> Unit = {},
    onDismissShareReport: () -> Unit = {},
    onRefresh: () -> Unit,
    onImport: (CsvImportSource) -> Unit,
    onClearImports: () -> Unit,
    winterEnabled: Boolean = false,
    winterSaving: Boolean = false,
    onWinterModeChange: (Boolean) -> Unit = {},
) {
    var page by rememberSaveable { mutableStateOf("home") }
    val snackbar = remember { SnackbarHostState() }
    val pageState = rememberSaveableStateHolder()
    LaunchedEffect(importMessage) {
        importMessage?.let { snackbar.showSnackbar(it, duration = SnackbarDuration.Long) }
    }
    BackHandler(enabled = page != "home") { page = "home" }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            val iconsOnly = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f ||
                androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 350
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                listOf(Triple("home", com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_092), Icons.Default.Home),
                    Triple("calendar", com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.ui_034), Icons.Default.DateRange),
                    Triple("runner", com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.progress_nav), Icons.Default.Insights),
                    Triple("mfp", "MFP", Icons.Default.Restaurant),
                    Triple("settings", com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.ui_000), Icons.Default.Settings)).forEach { (key, title, icon) ->
                    NavigationBarItem(selected = page == key, onClick = { page = key },
                        icon = { Icon(icon, contentDescription = if (iconsOnly) title else null) },
                        label = if (iconsOnly) null else ({
                            Text(title, fontSize = 10.sp, lineHeight = 12.sp, letterSpacing = 0.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }))
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            val snow = if (winterEnabled) Modifier.headerSnow() else Modifier
            Row(Modifier.fillMaxWidth().then(snow).padding(horizontal = 24.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Image(painterResource(R.drawable.fitlens_logo), contentDescription = null,
                    modifier = Modifier.size(40.dp).clip(MaterialTheme.shapes.small))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val wordmarkInk = MaterialTheme.colorScheme.onBackground
                    val wordmarkAccent = MaterialTheme.colorScheme.secondary
                    Text(androidx.compose.ui.text.buildAnnotatedString {
                        withStyle(androidx.compose.ui.text.SpanStyle(color = wordmarkInk)) { append("b") }
                        withStyle(androidx.compose.ui.text.SpanStyle(color = wordmarkAccent)) { append("AI") }
                        withStyle(androidx.compose.ui.text.SpanStyle(color = wordmarkInk)) { append("r") }
                    }, style = MaterialTheme.typography.headlineMedium,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold)
                    Text(androidx.compose.ui.res.stringResource(R.string.brand_legacy),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val modeTitle = stringResource(R.string.winter_mode)
                val modeTint = if (winterEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                Surface(shape = MaterialTheme.shapes.small,
                    color = if (winterEnabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
                    Box(Modifier.size(48.dp)
                        .semantics { contentDescription = modeTitle }
                        .toggleable(winterEnabled, enabled = !winterSaving, role = Role.Switch, onValueChange = onWinterModeChange),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.AcUnit, contentDescription = null, tint = modeTint)
                    }
                }
                if (garminConnected) Icon(Icons.Default.CheckCircle, contentDescription = com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_093),
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            }
            if (garminBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            pageState.SaveableStateProvider(page) {
                when (page) {
                    "mfp" -> MfpScreen { (state as? DashboardState.Ready)?.dashboard?.let { NutritionBackup(it) } }
                    "progress", "goals" -> com.fitlens.ai.winter.ui.WinterScreen(listOf(state, historyBusy, winterEnabled),
                        garminConnected, historyBusy, onSyncWinterHistory,
                        entry = if (page == "progress") com.fitlens.ai.winter.ui.WinterRoute.BALANCE else com.fitlens.ai.winter.ui.WinterRoute.SETTINGS,
                        exit = { page = "home" })
                    "winter" -> com.fitlens.ai.winter.ui.WinterScreen(listOf(state, historyBusy, winterEnabled), garminConnected, historyBusy, onSyncWinterHistory)
                    "weekly_plan" -> com.fitlens.ai.winter.ui.WinterScreen(listOf(state, historyBusy, winterEnabled),
                        garminConnected, historyBusy, onSyncWinterHistory,
                        entry = com.fitlens.ai.winter.ui.WinterRoute.CALENDAR, exit = { page = "home" })
                    "runner" -> RunnerProfilesScreen()
                    "calendar" -> CalendarScreen(calendar, onAddEvent, onImportEventLink, onDeleteEvent, onRetryCalendar, catalogue, onLoadRaceCalendar)
                    "settings" -> SettingsScreen(garminConnected, garminBusy, onConnectGarmin, onSyncGarmin,
                        onDisconnectGarmin, onImport, onClearImports, historyBusy, historyCount, onSyncHistory)
                    else -> HomeDashboard(state, garminConnected, garminBusy, calendar.events, onSyncGarmin,
                        onRefresh, { page = "settings" }, { page = "calendar" }, historyBusy,
                        reportBusy, shareReport, onPrepareChatGptReport, onOpenChatGpt, onDismissShareReport, { page = "mfp" }, { page = "winter" },
                        { pageState.removeState("weekly_plan"); page = "weekly_plan" }, { page = "progress" }, { page = "goals" })
                }
            }
        }
    }
}

private val headerFlakes = Random(27).let { seed ->
    List(32) { Triple(seed.nextFloat(), seed.nextFloat(), 0.6f + seed.nextFloat() * 1.8f) }
}

@Composable
private fun Modifier.headerSnow(): Modifier {
    val ink = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.13f)
    val frost = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f)
    return drawBehind {
        for ((x, y, radius) in headerFlakes) {
            if (y < 0.2f || y > 0.77f || x in 0.42f..0.69f) {
                val point = Offset(size.width * x, size.height * y)
                drawCircle(ink, radius.dp.toPx(), point)
                drawCircle(frost, radius.dp.toPx() * 0.55f, point)
            }
        }
    }
}

@Composable
internal fun HomeDashboard(
    state: DashboardState, connected: Boolean, busy: Boolean, events: List<CalendarEvent>,
    onSync: () -> Unit, onRefresh: () -> Unit, onSettings: () -> Unit, onCalendar: () -> Unit,
    historyBusy: Boolean, reportBusy: Boolean, shareReport: String?,
    onPrepareReport: (CalendarEvent?, Boolean) -> Unit, onOpenChatGpt: (String) -> Unit, onDismissShareReport: () -> Unit, onMfp: () -> Unit, onWinter: () -> Unit, onWeeklyPlan: () -> Unit, onProgress: () -> Unit, onGoals: () -> Unit,
) {
    var reportExpanded by remember { mutableStateOf(false) }
    var eventMenu by remember { mutableStateOf(false) }
    var selectedEventId by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)
        .padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f
        val todayLabel = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.getDefault()))
        if (largeText) Text(todayLabel, style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val session = androidx.lifecycle.viewmodel.compose.viewModel<com.fitlens.ai.archive.ArchiveViewModel>().session
            val source by session.state.collectAsState()
            if (!largeText) Text(todayLabel,
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f))
            if (source.selected) Text(when (source.status) {
                com.fitlens.ai.archive.Status.VPN -> stringResource(R.string.home_vpn_off)
                com.fitlens.ai.archive.Status.OK -> "bAIr · " + androidx.compose.ui.res.stringArrayResource(R.array.archive_status)[source.status.ordinal]
                else -> androidx.compose.ui.res.stringArrayResource(R.array.archive_status)[source.status.ordinal]
            },
                Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            IconButton(onClick = if (source.selected) ({ session.refresh() }) else if (connected) onSync else onSettings, enabled = !busy && !historyBusy) {
                Icon(if (connected || source.selected) Icons.Default.Sync else Icons.Default.Link,
                    contentDescription = stringResource(if (source.selected) R.string.archive_refresh else if (connected) R.string.ui_002 else R.string.ui_016))
            }
        }
        com.fitlens.ai.winter.ui.TodayPlanCard(onWeeklyPlan)
        val data = (state as? DashboardState.Ready)?.dashboard
        val cached = rememberHomeSignals(state, busy, historyBusy)
        val latest = cached?.activities?.maxWithOrNull(compareBy({ it.date }, { it.startedAt }, { it.id }))
        val next = events.filter { it.date >= LocalDate.now().toString() }.minByOrNull { it.date }
        if (next != null) TextButton(onClick = onCalendar) {
            Text(stringResource(R.string.home_goal) + " · ${next.title} · ${homeDate(next.date)}")
        }
        TodayHealthOverview(data?.recovery, onWinter)
        val selectedSource by androidx.lifecycle.viewmodel.compose.viewModel<com.fitlens.ai.archive.ArchiveViewModel>().session.state.collectAsState()
        val archive = when {
            !selectedSource.selected -> null
            selectedSource.result == null -> ""
            else -> "archive"
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.home_progress), style = MaterialTheme.typography.titleMedium)
                com.fitlens.ai.archive.ArchivePanel(compact = true)
                if (archive == null) LocalHomeProgress(cached)
                if (largeText) {
                    TextButton(onClick = onProgress) { Text(stringResource(R.string.home_progress_detail)) }
                    if (next == null) TextButton(onClick = onGoals) { Text(stringResource(R.string.home_goal_setup)) }
                } else Row {
                    TextButton(onClick = onProgress, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.home_progress_detail)) }
                    if (next == null) TextButton(onClick = onGoals, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.home_goal_setup)) }
                }
            }
        }
        MfpHomeCard(onOpenDiary = onMfp)
        if (latest != null) {
            Surface(onClick = onProgress, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
                Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.DirectionsRun, null)
                    Column(Modifier.weight(1f)) {
                        Text(latest.name.ifBlank { latest.sport?.let { com.fitlens.ai.winter.ui.sportName(it) }.orEmpty() }
                            .ifBlank { stringResource(R.string.archive_unknown) }, style = MaterialTheme.typography.titleSmall)
                        Text(listOfNotNull(latest.date.format(DateTimeFormatter.ofPattern("d MMM")), latest.sport?.let { com.fitlens.ai.winter.ui.sportName(it) },
                            latest.seconds?.let { "%.1f %s".format(it / 60, stringResource(R.string.insight_minutes)) },
                            latest.distanceMeters?.let { "%.1f km".format(it / 1000) }).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        com.fitlens.ai.winter.ui.ComparisonEntry(cached?.activities.orEmpty())
        DailyStatistics {
            when {
                state == DashboardState.Loading -> CircularProgressIndicator()
                state == DashboardState.Error -> TextButton(onClick = onRefresh) { Text(stringResource(R.string.ui_017)) }
                data != null -> {
                    Text(stringResource(R.string.steps) + " · " + data.activity.steps)
                    Text(stringResource(R.string.home_daily_distance, "%.1f".format(data.activity.distanceKm)))
                    Text(stringResource(R.string.home_minutes) + " · " + data.activity.activeMinutes)
                    data.activityDate?.let { Text(homeDate(it)) }
                    GarminWellnessCard(includeRecovery = false)
                    data.garminActivities.forEach { ActivityCard(it) }
                }
            }
        }
        TextButton(onClick = { reportExpanded = !reportExpanded }) {
            Text(stringResource(R.string.extra_111))
        }
        if (reportExpanded) InfoCard(com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_107), Icons.Default.AutoAwesome) {
            Text(stringResource(if (archive == null) R.string.extra_108 else R.string.archive_context))
            if (!connected && archive == null) {
                Text(androidx.compose.ui.res.stringResource(com.fitlens.ai.R.string.ui_023))
                OutlinedButton(onClick = onSettings, modifier = Modifier.fillMaxWidth()) { Text(androidx.compose.ui.res.stringResource(com.fitlens.ai.R.string.ui_024)) }
            } else {
                OutlinedButton(onClick = { eventMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(events.firstOrNull { it.id == selectedEventId }?.let { com.fitlens.ai.data.LocalizedText.format(com.fitlens.ai.R.string.dynamic_012, it.title) } ?: com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_109))
                }
                DropdownMenu(expanded = eventMenu, onDismissRequest = { eventMenu = false }) {
                    DropdownMenuItem(text = { Text(androidx.compose.ui.res.stringResource(com.fitlens.ai.R.string.ui_025)) }, onClick = { selectedEventId = ""; eventMenu = false })
                    events.filter { it.date >= LocalDate.now().toString() }.forEach { event ->
                        DropdownMenuItem(text = { Text("${event.title} · ${event.date}") },
                            onClick = { selectedEventId = event.id; eventMenu = false })
                    }
                }
                Button(onClick = {
                    val event = events.firstOrNull { it.id == selectedEventId && it.date >= LocalDate.now().toString() }
                    onPrepareReport(event, archive != null)
                }, enabled = !historyBusy && !reportBusy && archive != "",
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary,
                        contentColor = MaterialTheme.colorScheme.onSecondary), modifier = Modifier.fillMaxWidth()) {
                    if (reportBusy || historyBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSecondary)
                    else Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp)); Text(if (reportBusy || historyBusy) com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_110) else com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_111))
                }
                Text(com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_112),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (shareReport != null) {
        val preview = com.fitlens.ai.archive.archivePrefix() + shareReport
        val projectContext = androidx.compose.ui.platform.LocalContext.current
        val projectUrl = ChatGptProjectStore(projectContext).load()
        var projectError by remember(shareReport) { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = onDismissShareReport,
            title = { Text(androidx.compose.ui.res.stringResource(com.fitlens.ai.R.string.ui_026)) },
            text = { Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                Text(com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_113),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (projectUrl.isNotBlank()) {
                    FilledTonalButton(onClick = {
                        try {
                            val clipboard = projectContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_114), preview))
                            projectContext.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(projectUrl)))
                            android.widget.Toast.makeText(projectContext, com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_115), android.widget.Toast.LENGTH_LONG).show()
                            onDismissShareReport()
                        } catch (_: Exception) { projectError = com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_116) }
                    }, modifier = Modifier.fillMaxWidth()) { Text(androidx.compose.ui.res.stringResource(com.fitlens.ai.R.string.ui_027)) }
                    Text(androidx.compose.ui.res.stringResource(com.fitlens.ai.R.string.ui_028), style = MaterialTheme.typography.bodySmall)
                }
                projectError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.height(12.dp)); Text(preview, style = MaterialTheme.typography.bodySmall)
            } },
            confirmButton = { TextButton(onClick = { onOpenChatGpt(preview); onDismissShareReport() }) {
                Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text(androidx.compose.ui.res.stringResource(com.fitlens.ai.R.string.ui_029))
            } },
            dismissButton = { TextButton(onClick = onDismissShareReport) { Text(androidx.compose.ui.res.stringResource(com.fitlens.ai.R.string.ui_014)) } })
    }
}

@Composable
private fun StatValue(value: String, label: String) {
    Column {
        Text(value, style = MaterialTheme.typography.titleLarge)
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ActivityCard(activity: GarminActivity) {
    var expanded by rememberSaveable(activity.activityId) { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SportBadge(activity.activityTypeKey)
                Column(Modifier.weight(1f)) {
                    Text(activity.name, style = MaterialTheme.typography.titleMedium)
                    Text("${sportLabel(activity.activityTypeKey)} · ${activity.startTimeLocal.substringAfter(' ', activity.startTimeLocal)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(buildList {
                activity.durationSeconds?.let { add(com.fitlens.ai.data.LocalizedText.format(com.fitlens.ai.R.string.dynamic_021, (it / 60).toInt())) }
                activity.distanceMeters?.let { add("%.2f km".format(it / 1000)) }
                activity.calories?.let { add("$it kcal") }
            }.joinToString("  •  "))
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_117) else com.fitlens.ai.data.LocalizedText.get(com.fitlens.ai.R.string.extra_118)) }
            if (expanded) {
                activity.steps?.let { Text(com.fitlens.ai.data.LocalizedText.format(com.fitlens.ai.R.string.dynamic_013, it)) }
                activity.averageHeartRate?.let { Text(com.fitlens.ai.data.LocalizedText.format(com.fitlens.ai.R.string.dynamic_014, it)) }
                activity.maxHeartRate?.let { Text(com.fitlens.ai.data.LocalizedText.format(com.fitlens.ai.R.string.dynamic_015, it)) }
                activity.elevationGainMeters?.let { Text(com.fitlens.ai.data.LocalizedText.format(com.fitlens.ai.R.string.dynamic_016, it.toInt())) }
                if (activity.wellness.isNotEmpty()) Text(com.fitlens.ai.data.wellnessText(activity.wellness, java.util.Locale.getDefault().language == "bg"), style = MaterialTheme.typography.bodySmall)
                Text("Garmin ID: ${activity.activityId}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Preview(name = "Начало · светла тема", showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_NO)
@Preview(name = "Начало · тъмна тема", showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun DashboardPreview() {
    FitLensTheme { DashboardScreen(DashboardState.Ready(Dashboard(ActivitySummary(0, 0, 0.0),
        NutritionSummary(0, 0, 0, 0, 0))), null, onRefresh = {}, onImport = {}, onClearImports = {}) }
}
