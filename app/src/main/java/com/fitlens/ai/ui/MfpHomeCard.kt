package com.fitlens.ai.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle
import androidx.work.*
import com.fitlens.ai.R
import com.fitlens.ai.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@Composable
internal fun MfpHomeCard(onOpenDiary: () -> Unit) {
    val context = LocalContext.current
    val store = remember { MfpHistoryStore(context) }
    val manager = remember { WorkManager.getInstance(context) }
    var account by remember { mutableStateOf("") }
    var day by remember { mutableStateOf<MfpDiaryPreview?>(null) }
    var history by remember { mutableStateOf<List<MfpDiaryPreview>>(emptyList()) }
    var showHistory by remember { mutableStateOf(false) }
    var work by remember { mutableStateOf<WorkInfo?>(null) }
    var today by remember { mutableStateOf(LocalDate.now().toString()) }
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    ObserveDiary(store, manager) { current, result, _ ->
                today = current.toString()
                account = result.first
                day = mfpHomeDay(result.second, today)
                val start = LocalDate.parse(today).minusDays(6).toString()
                history = result.second.filter { it.date in start..today }.distinctBy { it.date }.sortedByDescending { it.date }
                work = result.third
    }
    val busy = work?.state?.isFinished == false
    val login = work?.state == WorkInfo.State.FAILED && work?.outputData?.getString("error") == "login"
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Restaurant, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.mh_title), style = MaterialTheme.typography.titleMedium)
                    Text("MyFitnessPal · ${homeDate(today)}", style = MaterialTheme.typography.labelSmall)
                }
                IconButton(enabled = !busy, onClick = {
                    if (!account.matches(Regex("[A-Za-z0-9_.-]{1,100}")) || login)
                        context.startActivity(Intent(context, com.fitlens.ai.MfpExperimentActivity::class.java))
                    else confirm = true
                }) { Icon(Icons.Default.Sync, stringResource(R.string.mfp_update_diary)) }
            }
            val snapshot = day
            if (snapshot == null) Text(stringResource(R.string.mh_missing), style = MaterialTheme.typography.bodySmall)
            else {
                val calories = mfpHomeNutrient(snapshot, "calories")
                val goal = snapshot.goals["calories"]?.takeIf { it > 0 }
                Text((calories?.let { formatMfpNumber(it) } ?: "—") + " kcal" + (goal?.let { " / ${formatMfpNumber(it)} kcal" } ?: ""),
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                if (calories != null && goal != null) LinearProgressIndicator(progress = { (calories / goal).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("protein" to R.string.extra_100, "carbs" to R.string.extra_101, "fat" to R.string.extra_102).forEach { (key, label) ->
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
                            Text((mfpHomeNutrient(snapshot, key)?.let { formatMfpNumber(it) } ?: "—") + " g", style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.mfp_sync_progress, work?.progress?.getInt("done", 0) ?: 0,
                    work?.progress?.getInt("total", 30) ?: 30, stringResource(R.string.mfp_state_running)), style = MaterialTheme.typography.labelSmall)
            }
            if (failed || work?.state == WorkInfo.State.FAILED) Text(stringResource(when {
                login -> R.string.mfp_session_required
                work?.outputData?.getString("error") == "date_mismatch" -> R.string.mfp_date_sync_mismatch
                else -> R.string.mh_failed
            }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { showHistory = !showHistory }) {
                Text(stringResource(R.string.pair_nutrition_history, history.size))
            }
            if (showHistory) {
                val week = diaryWeek(LocalDate.parse(today), history)
                Text("kcal · ${week.count { it.second != null }}/7")
                val peak = week.mapNotNull { it.second }.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    week.forEach { (date, kcal) ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (kcal == null) Text("—")
                            else if (kcal == 0.0) Text("0")
                            else Surface(Modifier.width(14.dp).height((72 * kcal / peak).toFloat().dp), color = MaterialTheme.colorScheme.primary) {}
                            Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            if (showHistory) history.forEach { entry ->
                Text(homeDate(entry.date) + " · " + (mfpHomeNutrient(entry, "calories")?.let { formatMfpNumber(it) + " kcal" }
                    ?: stringResource(R.string.archive_unknown)))
            }
            TextButton(onClick = onOpenDiary, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.mh_diary)) }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.mfp_update_diary)) },
        text = { Text(stringResource(R.string.mfp_incremental_consent)) },
        confirmButton = { TextButton(onClick = {
            confirm = false
            scope.launch { failed = !enqueueDiary(context, account, store, manager) }
        }) { Text(stringResource(R.string.mfp_update_diary)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.mfp_close)) } })
}
private fun formatMfpNumber(value: Double): String = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(value)

private fun diaryChanges(context: Context) = callbackFlow<Unit> {
    val preferences = listOf("mfp_experiment", "mfp_history").map {
        context.getSharedPreferences(it, Context.MODE_PRIVATE)
    }
    val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
    preferences.forEach { it.registerOnSharedPreferenceChangeListener(listener) }
    trySend(Unit)
    awaitClose { preferences.forEach { it.unregisterOnSharedPreferenceChangeListener(listener) } }
}.conflate()

private fun calendarDay() = flow {
    while (true) {
        val now = java.time.ZonedDateTime.now()
        emit(now.toLocalDate())
        val tomorrow = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        delay(java.time.Duration.between(now, tomorrow).toMillis().coerceAtLeast(1000L))
    }
}

@Composable
internal fun ObserveDiary(store: MfpHistoryStore, manager: WorkManager,
    update: (LocalDate, Triple<String, List<MfpDiaryPreview>, WorkInfo?>, Boolean) -> Unit) {
    val context = LocalContext.current
    val receive by rememberUpdatedState(update)
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, context) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            combine(calendarDay(), diaryChanges(context),
                manager.getWorkInfosForUniqueWorkFlow(MfpSyncWorker.NAME)) { current, _, jobs ->
                val user = context.getSharedPreferences("mfp_experiment", Context.MODE_PRIVATE)
                    .getString("username", store.account()).orEmpty().trim()
                val recent = jobs.maxByOrNull {
                    it.tags.firstOrNull { tag -> tag.startsWith("mfp-start:") }?.substringAfter(':')?.toLongOrNull() ?: 0L
                }
                Triple(current, Triple(user, store.days(user), recent), store.needsReimport(user))
            }.flowOn(Dispatchers.IO).retryWhen { error, _ ->
                if (error !is Exception || error is kotlinx.coroutines.CancellationException) false
                else { delay(5000); true }
            }.collect { (day, rows, reimport) -> receive(day, rows, reimport) }
        }
    }
}

internal suspend fun enqueueDiary(context: Context, account: String, store: MfpHistoryStore, manager: WorkManager): Boolean {
    return try {
        val agent = android.webkit.WebSettings.getDefaultUserAgent(context)
        withContext(Dispatchers.IO) {
            val generation = store.generation()
            val active = context.getSharedPreferences("mfp_experiment", Context.MODE_PRIVATE)
                .getString("username", store.account()).orEmpty().trim()
            if (account != active) return@withContext false
            val request = OneTimeWorkRequestBuilder<MfpSyncWorker>().addTag("mfp-start:${System.currentTimeMillis()}")
                .setInputData(workDataOf("account" to account, "end" to LocalDate.now().toString(), "incremental" to true,
                    "agent" to agent, "generation" to generation))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
            manager.enqueueUniqueWork(MfpSyncWorker.NAME, ExistingWorkPolicy.KEEP, request).result.get()
            true
        }
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (_: Exception) { false }
}

internal fun diaryWeek(today: LocalDate, history: List<MfpDiaryPreview>) =
    (6L downTo 0L).map { offset ->
        val date = today.minusDays(offset)
        date to history.firstOrNull { it.date == date.toString() }?.let { mfpHomeNutrient(it, "calories") }
    }
