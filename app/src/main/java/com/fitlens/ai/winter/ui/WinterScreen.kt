package com.fitlens.ai.winter.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.fitlens.ai.winter.data.*
import com.fitlens.ai.winter.domain.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZonedDateTime

@Composable
internal fun WinterScreen(refreshKey: Any?, connected: Boolean, syncing: Boolean, sync: () -> Unit,
    entry: WinterRoute = WinterRoute.DASHBOARD, exit: () -> Unit = {},
) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { WinterStore(context) }
    val scope = rememberCoroutineScope()
    val plan by remember(store) { store.observePlan() }.collectAsState(initial = null)
    var signals by remember { mutableStateOf<Signals?>(null) }
    var error by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var route by rememberSaveable { mutableStateOf(entry) }
    var calendarBack by rememberSaveable { mutableStateOf<WinterRoute?>(null) }
    var activityBack by rememberSaveable { mutableStateOf(WinterRoute.BALANCE) }
    var selectedActivity by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedOption by rememberSaveable { mutableIntStateOf(0) }
    var quick by rememberSaveable { mutableStateOf(false) }
    var minutes by rememberSaveable { mutableStateOf<Int?>(null) }
    var venue by rememberSaveable { mutableStateOf(Venue.ANY) }
    var fatigue by rememberSaveable { mutableStateOf<Int?>(null) }
    var soreness by rememberSaveable { mutableStateOf<Int?>(null) }
    var weather by remember { mutableStateOf(emptyMap<Location, Weather>()) }
    var manualWeather by remember { mutableStateOf(emptyMap<Location, Weather>()) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    LifecycleResumeEffect(Unit) {
        today = LocalDate.now()
        revision++
        onPauseOrDispose { }
    }
    LaunchedEffect(today, revision, refreshKey) {
        try {
            signals = withContext(Dispatchers.IO) {
                val inputs = loadSignals(context, today)
                store.update { autoMatch(it, inputs.activities, inputs.historyWindow, today) }
                inputs
            }
            error = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = true
        }
    }
    fun refreshCache(cache: GarminMatchCache) {
        signals = (signals ?: Signals()).withGarminMatchCache(cache)
    }
    fun save(matchDate: LocalDate? = null, transform: (WinterPlan) -> WinterPlan) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                val cache = withContext(Dispatchers.IO) {
                    val date = LocalDate.now()
                    val garmin = matchDate?.let { loadGarminMatchCache(context, date) }
                    store.update { stored ->
                        val updated = transform(stored)
                        if (garmin != null && updated.sessions[matchDate] != stored.sessions[matchDate])
                            garmin.reconcile(updated, date) else updated
                    }
                    garmin
                }
                cache?.let(::refreshCache)
                error = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = true
            } finally { saving = false }
        }
    }
    fun back() {
        if (route == WinterRoute.CALENDAR && calendarBack == null && entry == WinterRoute.CALENDAR) {
            exit()
            return
        }
        route = when (route) {
            WinterRoute.ACTIVITY -> activityBack
            WinterRoute.CALENDAR -> calendarBack ?: WinterRoute.DASHBOARD
            else -> WinterRoute.DASHBOARD
        }
    }
    BackHandler(enabled = route != WinterRoute.DASHBOARD) { back() }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (route !in setOf(WinterRoute.DASHBOARD, WinterRoute.LIBRARY, WinterRoute.SETTINGS)) Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, label("Back", "Назад")) }
            Text(winterTitle(route), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        }
        if (error) {
            EmptyState(label("Could not load or save winter data.", "Зимните данни не можаха да се заредят или запазят."))
            TextButton(onClick = { revision++ }) { Text(label("Retry", "Опитай отново")) }
        }
        val current = plan
        if (current == null) {
            if (!error) CircularProgressIndicator()
            return@Column
        }
        if (saving || (signals == null && !error)) LinearProgressIndicator(Modifier.fillMaxWidth())
        val cached = remember(signals, current.bodyLogs) { (signals ?: Signals()).withBodyLogs(current.bodyLogs) }
        val now = remember(today, revision, refreshKey, weather, manualWeather) { ZonedDateTime.now() }
        val profile = current.adaptive.profile
        val available = minutes ?: profile.availability[today.dayOfWeek] ?: profile.maxMinutes
        val outcome = remember(current, cached, now, available, venue, weather, manualWeather, fatigue, soreness) {
            adapt(current, cached, now, available, venue, WeatherProvider { manualWeather[it] ?: weather[it] }, fatigue, soreness)
        }
        fun saveAdaptive(transform: (AdaptiveData) -> AdaptiveData) {
            save { it.copy(adaptive = transform(it.adaptive)) }
        }
        fun apply(option: Option, workout: Workout?) {
            save(today) { stored ->
                val original = stored.session(today)
                if (original.followUpId != null || original.activityId != null || original.status !in listOf(Status.PLANNED, Status.REPLACED)) stored
                else {
                    val changed = original.sport != option.sport
                    val next = original.copy(sport = option.sport, minutes = option.minutes, maximumMinutes = null, intensity = option.intensity,
                        mode = SessionMode.PLANNED, title = original.title.takeUnless { changed }.orEmpty(),
                        status = if (changed) Status.REPLACED else original.status,
                        replaces = original.replaces ?: original.sport.takeIf { changed },
                        workoutId = workout?.id ?: original.workoutId.takeUnless { changed || option.minutes < (original.duration?.max ?: 0) },
                        workoutVersion = workout?.version ?: original.workoutVersion.takeUnless { changed || option.minutes < (original.duration?.max ?: 0) },
                        followUp = option.followUp ?: original.followUp,
                        followUpMinutes = if (option.followUp == null) original.followUpMinutes else option.followUpMinutes)
                    stored.copy(sessions = stored.sessions + (today to next),
                        workouts = if (workout != null && stored.workouts.none { it.id == workout.id }) stored.workouts + workout else stored.workouts)
                }
            }
        }
        key(route) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (route) {
                    WinterRoute.DASHBOARD -> WinterDashboard(current, cached, now, outcome, open = { if (it == WinterRoute.CALENDAR) calendarBack = WinterRoute.DASHBOARD; route = it },
                        view = { selectedOption = 0; route = WinterRoute.TODAY_WORKOUT }, another = { quick = true })
                    WinterRoute.TODAY_WORKOUT -> {
                        val option = (listOf(outcome.advice.primary) + outcome.advice.alternatives).getOrElse(selectedOption) { outcome.advice.primary }
                        val workout = outcome.workout.takeIf { selectedOption == 0 }
                        if (workout != null) WorkoutDetails(workout, current.settings)
                        else SectionHeader(sportName(option.sport), optionText(option))
                        outcome.reasons.forEach { Text(adaptiveReason(it)) }
                        outcome.advice.reasons.forEach { Text(reasonText(it)) }
                        val session = current.session(today)
                        Button(enabled = !saving && session.activityId == null && session.status in listOf(Status.PLANNED, Status.REPLACED),
                            onClick = { apply(option, workout) }) { Text(label("Apply to today's plan", "Приложи към днешния план")) }
                    }
                    WinterRoute.BALANCE -> BalanceScreen(current, cached, now, calendar = { calendarBack = WinterRoute.BALANCE; route = WinterRoute.CALENDAR }) {
                        activityBack = WinterRoute.BALANCE; selectedActivity = it; route = WinterRoute.ACTIVITY
                    }
                    WinterRoute.ACTIVITY -> cached.activities.firstOrNull { it.id == selectedActivity }?.let {
                        ActivityPanel(current, it, ::saveAdaptive)
                    }
                    WinterRoute.CALENDAR -> WeeklyPlanScreen(store, current, cached, today, ::save, ::refreshCache)
                    WinterRoute.RECOVERY -> RecoveryScreen(cached, now, outcome.readiness, connected, syncing, sync)
                    WinterRoute.LIBRARY -> WorkoutBuilder(current, cached.activities, archive = { id, archived ->
                        saveAdaptive { it.copy(archived = if (archived) it.archived + id else it.archived - id) }
                    }, exit = ::back) { workout -> save { stored ->
                        require(stored.workouts.none { it.id == workout.id && it.version == workout.version })
                        stored.copy(workouts = stored.workouts + workout)
                    } }
                    WinterRoute.MUSCLES -> MuscleScreen(current, cached, now) { activityBack = WinterRoute.MUSCLES; selectedActivity = it; route = WinterRoute.ACTIVITY }
                    WinterRoute.BELLY -> BellyScreen(current, cached, now, ::saveAdaptive)
                    WinterRoute.REPORTS -> ReportPanel(current, cached, now, outcome)
                    WinterRoute.SETTINGS -> WinterSettings(current, now, ::saveAdaptive,
                        seasonal = { settings -> save { it.copy(settings = settings.copy(enabled = it.settings.enabled)) } },
                        expenditure = { log -> save { it.copy(bodyLogs = it.bodyLogs + (today to log)) } }, exit = ::back)
                }
            }
        }
        if (quick) QuickSelectionSheet(current.settings, minutes, maxOf(60, profile.availability[today.dayOfWeek] ?: profile.maxMinutes), venue, fatigue, soreness, weather, manualWeather, outcome,
            selectTime = { minutes = it }, selectVenue = { venue = it }, selectFatigue = { fatigue = it },
            selectSoreness = { soreness = it }, conditions = { weather = it }, manualConditions = { manualWeather = it }, close = { quick = false },
            choose = { selectedOption = it; quick = false; route = WinterRoute.TODAY_WORKOUT })
    }
}

internal enum class WinterRoute { DASHBOARD, BALANCE, RECOVERY, LIBRARY, MUSCLES, BELLY, REPORTS, SETTINGS, CALENDAR, ACTIVITY, TODAY_WORKOUT }

@Composable
internal fun winterTitle(route: WinterRoute): String = when (route) {
    WinterRoute.DASHBOARD -> label("Winter training", "Зимна подготовка")
    WinterRoute.BALANCE -> label("Training balance", "Тренировъчен баланс")
    WinterRoute.RECOVERY -> label("Recovery", "Възстановяване")
    WinterRoute.LIBRARY -> label("Workout library", "Библиотека")
    WinterRoute.MUSCLES -> label("Muscle profile", "Мускулен профил")
    WinterRoute.BELLY -> label("Project Belly", "Операция Шкембе")
    WinterRoute.REPORTS -> label("AI reports", "AI отчети")
    WinterRoute.SETTINGS -> label("Training settings", "Настройки")
    WinterRoute.CALENDAR -> label("Weekly plan", "Седмичен план")
    WinterRoute.ACTIVITY -> label("Activity", "Активност")
    WinterRoute.TODAY_WORKOUT -> label("Today's workout", "Днешната тренировка")
}

@Composable
internal fun optionText(option: Option): String {
    val equipment = option.sport.equipment?.let { equipmentName(it) }
    val followUp = option.followUp?.let { " + " + sportName(it) + " · ${option.followUpMinutes} min" }.orEmpty()
    return sportName(option.sport) + " · ${option.minutes} min · " + intensityName(option.intensity) +
        equipment?.let { " · $it" }.orEmpty() + followUp
}

@Composable
internal fun reasonText(reason: Reason): String = when (reason) {
    Reason.SCHEDULE -> label("Based on the scheduled sport; alternatives may train different skills.", "От планирания спорт. Алтернативите могат да развиват различни умения.")
    Reason.RECOVERY -> label("Reduce strain based on the recovery inputs or recovery profile.", "По-ниско натоварване според данните или профила за възстановяване.")
    Reason.WEATHER -> label("Local conditions limit the planned outdoor session.", "Местните условия ограничават планираната тренировка навън.")
    Reason.EQUIPMENT -> label("Required equipment or facility is unavailable.", "Нужно оборудване или съоръжение липсва.")
    Reason.TIME -> label("Adjusted to the time available.", "Съобразено с наличното време.")
    Reason.EVENT -> label("Keep intensity low before the upcoming event.", "Поддържай ниска интензивност преди предстоящото събитие.")
    Reason.WINTER -> label("Manual mountain observation supports a winter sport option.", "Ръчното наблюдение в планината допуска зимен спорт.")
    Reason.DISABLED -> label("Winter mode is off.", "Зимният режим е изключен.")
    Reason.UNKNOWN_RECOVERY -> label("Recovery inputs are missing.", "Липсват данни за възстановяването.")
    Reason.UNKNOWN_WEATHER -> label("Recent local weather is unavailable.", "Липсва скорошно местно наблюдение за времето.")
}
