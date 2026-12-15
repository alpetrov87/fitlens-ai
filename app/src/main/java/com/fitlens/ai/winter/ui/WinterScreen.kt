package com.fitlens.ai.winter.ui

import androidx.compose.foundation.layout.*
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
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import java.util.Locale

@Composable
internal fun WinterScreen(refreshKey: Any?, connected: Boolean, syncing: Boolean, sync: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { WinterStore(context) }
    val scope = rememberCoroutineScope()
    var plan by remember { mutableStateOf<WinterPlan?>(null) }
    var signals by remember { mutableStateOf<Signals?>(null) }
    var error by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var lastAdvice by remember(plan, signals) { mutableStateOf<AdaptiveAdvice?>(null) }
    var week by rememberSaveable { mutableIntStateOf(0) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    LifecycleResumeEffect(Unit) {
        today = LocalDate.now()
        revision++
        onPauseOrDispose { }
    }
    LaunchedEffect(today, revision, refreshKey) {
        try {
            val loaded = withContext(Dispatchers.IO) { store.load() }
            plan = loaded
            val inputs = withContext(Dispatchers.IO) { loadSignals(context, today) }
            signals = inputs
            error = false
            if (loaded.settings.enabled && autoMatch(loaded, inputs.activities) != loaded) {
                plan = withContext(Dispatchers.IO) { store.update { autoMatch(it, inputs.activities) } }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = true
        }
    }
    fun save(transform: (WinterPlan) -> WinterPlan) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                plan = withContext(Dispatchers.IO) {
                    store.update { autoMatch(transform(it), signals?.activities.orEmpty()) }
                }
                error = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = true
            } finally { saving = false }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label("Winter training", "Зимна подготовка"), style = MaterialTheme.typography.headlineSmall)
        ScrollableTabRow(tab, edgePadding = 0.dp) {
            listOf(label("Today", "Днес"), label("Plan", "План"), label("Workouts", "Тренировки"), label("Settings", "Настройки"), label("Balance", "Баланс"), label("Project Belly", "Project Belly"), label("Reports", "Отчети"))
                .forEachIndexed { index, text -> Tab(selected = index == tab, onClick = { tab = index }, text = { Text(text) }) }
        }
        if (error) {
            Text(label("Could not load or save winter data.", "Зимните данни не можаха да се заредят или запазят."), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { revision++ }) { Text(label("Retry", "Опитай отново")) }
        }
        val current = plan
        if (current == null) {
            if (!error) CircularProgressIndicator()
            return@Column
        }
        if (saving || signals == null && !error) LinearProgressIndicator(Modifier.fillMaxWidth())
        val cached = (signals ?: Signals()).withBodyLogs(current.bodyLogs)
        val now = ZonedDateTime.now()
        fun saveAdaptive(transform: (AdaptiveData) -> AdaptiveData) {
            save { it.copy(adaptive = transform(it.adaptive)) }
        }
        key(tab) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (tab) {
                    0 -> TodayPanel(current, today, cached, connected, syncing, sync,
                        onAdvice = { lastAdvice = it },
                        saveLog = { log -> save { it.copy(bodyLogs = it.bodyLogs + (today to log)) } },
                        apply = { option, workout ->
                            save { stored ->
                                val original = stored.session(today)
                                if (original.activityId != null || original.status !in listOf(Status.PLANNED, Status.REPLACED)) {
                                    stored
                                } else {
                                    val changed = original.sport != option.sport
                                    val next = original.copy(
                                        sport = option.sport, minutes = option.minutes, intensity = option.intensity,
                                        status = if (changed) Status.REPLACED else original.status,
                                        replaces = original.replaces ?: original.sport.takeIf { changed },
                                        workoutId = workout?.id ?: original.workoutId.takeUnless { changed || option.minutes < original.minutes },
                                        workoutVersion = workout?.version ?: original.workoutVersion.takeUnless { changed || option.minutes < original.minutes },
                                        followUp = option.followUp, followUpMinutes = option.followUpMinutes,
                                    )
                                    stored.copy(sessions = stored.sessions + (today to next), workouts =
                                        if (workout != null && stored.workouts.none { it.id == workout.id }) stored.workouts + workout else stored.workouts)
                                }
                            }
                        })
                    1 -> {
                        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(week.toLong())
                        Row {
                            TextButton(onClick = { week-- }) { Text(label("Previous", "Предишна")) }
                            TextButton(onClick = { week = 0 }) { Text(monday.toString()) }
                            TextButton(onClick = { week++ }) { Text(label("Next", "Следваща")) }
                        }
                        (0L..6L).forEach { offset ->
                            val date = monday.plusDays(offset)
                            key(date) {
                                SessionEditor(current, current.session(date), signals?.activities.orEmpty(),
                                    save = { session ->
                                        save { it.copy(sessions = it.sessions + (date to session)) }
                                    }, link = { id ->
                                        save { linkActivity(it, date, id, signals?.activities.orEmpty()) }
                                    })
                            }
                        }
                    }
                    2 -> WorkoutBuilder(current, cached.activities, archive = { id, archived ->
                        saveAdaptive { it.copy(archived = if (archived) it.archived + id else it.archived - id) }
                    }) { workout -> save { it.copy(workouts = it.workouts + workout) } }
                    3 -> {
                        TrainingProfileEditor(current.adaptive.profile) { profile -> saveAdaptive { it.copy(profile = profile) } }
                        SettingsEditor(current.settings) { settings -> save { it.copy(settings = settings.copy(enabled = it.settings.enabled)) } }
                    }
                    4 -> TrainingBalancePanel(current, cached, now, ::saveAdaptive)
                    5 -> BodyCompositionPanel(current, cached, now, ::saveAdaptive)
                    6 -> ReportPanel(current, cached, now, lastAdvice)
                }
            }
        }
    }
}

@Composable
private fun TodayPanel(
    plan: WinterPlan, today: LocalDate, signals: Signals, connected: Boolean, syncing: Boolean,
    sync: () -> Unit, onAdvice: (AdaptiveAdvice) -> Unit, saveLog: (BodyLog) -> Unit, apply: (Option, Workout?) -> Unit,
) {
    val profile = plan.adaptive.profile
    var time by rememberSaveable { mutableStateOf((profile.availability[today.dayOfWeek] ?: profile.maxMinutes).toString()) }
    var venue by rememberSaveable { mutableStateOf(Venue.ANY) }
    var fatigue by rememberSaveable { mutableStateOf<Int?>(null) }
    var soreness by rememberSaveable { mutableStateOf<Int?>(null) }
    var weather by remember { mutableStateOf(mapOf<Location, Weather>()) }
    var manual by remember { mutableStateOf(mapOf<Location, Weather>()) }
    var location by rememberSaveable { mutableStateOf(Location.CITY) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val name = if (location == Location.CITY) plan.settings.city else plan.settings.mountain
    val unknown = label("Unknown", "Неизвестно")
    val recovery = signals.recovery(today)
    val now = ZonedDateTime.now()
    val outcome = adapt(plan, signals, now, time.toIntOrNull() ?: 0, venue, WeatherProvider { manual[it] ?: weather[it] }, fatigue, soreness)
    LaunchedEffect(outcome) { onAdvice(outcome) }
    Text(label("Last Garmin activity sync", "Последна синхронизация на Garmin активности") +
        " · ${signals.lastSync?.atZone(now.zone)?.toLocalDateTime() ?: unknown}")
    Choice(venue, Venue.entries, label("Available today", "Налично днес"), { venueName(it) }) { venue = it }
    Field(time, label("Available minutes", "Налични минути")) { time = it.take(3) }
    val scores = listOf(null, 0, 1, 2, 3, 4)
    Choice(fatigue, scores, label("Fatigue (0–4)", "Умора (0–4)"), { it?.toString() ?: unknown }) { fatigue = it }
    Choice(soreness, scores, label("Soreness (0–4)", "Мускулна болезненост (0–4)"), { it?.toString() ?: unknown }) { soreness = it }
    Text(label("Weather", "Време"), style = MaterialTheme.typography.titleMedium)
    Choice(location, Location.entries, label("Location", "Място"), {
        if (it == Location.CITY) label("City", "Град") else label("Mountain", "Планина")
    }) { location = it }
    OutlinedButton(enabled = name.isNotBlank() && !busy, onClick = {
        val selected = location
        busy = true
        scope.launch {
            try {
                val reading = withContext(Dispatchers.IO) { OpenMeteo.read(name) }
                weather = weather + (selected to reading)
                failed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally { busy = false }
        }
    }) { Text(label("Fetch Open-Meteo weather", "Обнови времето от Open-Meteo")) }
    if (busy) LinearProgressIndicator()
    if (failed) Text(label("Weather lookup failed. Check coordinates or enter local conditions.", "Грешка при зареждане. Провери координатите или въведи местните условия."))
    Choice(manual[location]?.conditions, listOf(null) + Conditions.entries, label("Manual observation", "Ръчно наблюдение"), {
        when (it) {
            null -> label("Use provider", "Използвай доставчик")
            Conditions.SUITABLE -> label("Suitable", "Подходящо")
            Conditions.WINTER_SUITABLE -> label("Winter sport suitable", "Подходящо за зимен спорт")
            Conditions.UNSUITABLE -> label("Unsuitable", "Неподходящо")
        }
    }) { condition ->
        manual = if (condition == null) manual - location else manual + (location to Weather(Instant.now(), condition))
    }
    val observation = manual[location] ?: weather[location]
    if (observation != null) {
        Text("${observation.observedAt} · ${observation.temperature ?: unknown} °C")
        Text(label("Feels like / wind / precipitation / snow / ice / daylight", "Усеща се / вятър / валеж / сняг / лед / дневна светлина") +
            " · ${observation.feelsLike ?: unknown} °C / ${observation.wind ?: unknown} km/h / ${observation.precipitation ?: unknown} mm / ${observation.snow ?: unknown} cm / ${observation.iceRisk ?: unknown} / ${observation.daylight ?: unknown}")
    }
    Text(label("Verify terrain and current conditions locally before going out.", "Провери терена и актуалните местни условия преди излизане."))
    run {
        val advice = outcome.advice
        Text(label("Recovery", "Възстановяване") + " · " + readinessName(outcome.readiness.state) + " · " + qualityName(outcome.readiness.quality))
        outcome.readiness.reasons.forEach { Text(recoveryReason(it)) }
        Text("HRV 7 / 28 d · ${outcome.readiness.hrv7?.let(::displayNumber) ?: unknown} / ${outcome.readiness.hrv28?.let(::displayNumber) ?: unknown} · ${outcome.readiness.status ?: unknown}")
        Text(label("Sleep score / stress", "Оценка на сън / стрес") + " · ${outcome.readiness.sleepScore ?: unknown} / ${outcome.readiness.stress ?: unknown}")
        outcome.reasons.forEach { Text(adaptiveReason(it)) }
        outcome.workout?.let { Text(it.name + if (it.trial) label(" · Trial", " · Тестова") else "") }
        Text(label("Recommendation", "Препоръка"), style = MaterialTheme.typography.titleMedium)
        Text(optionText(advice.primary), style = MaterialTheme.typography.titleMedium)
        Text(label("Data confidence", "Увереност според данните") + " · " + when (advice.confidence) {
            Confidence.LOW -> label("Low", "Ниска")
            Confidence.MEDIUM -> label("Medium", "Средна")
            Confidence.HIGH -> label("High", "Висока")
        })
        advice.reasons.forEach { Text(reasonText(it)) }
        val session = plan.session(today)
        val editable = session.status in listOf(Status.PLANNED, Status.REPLACED) && session.activityId == null
        Button(enabled = editable, onClick = { apply(advice.primary, outcome.workout) }) { Text(label("Apply to today's plan", "Приложи към днешния план")) }
        advice.alternatives.forEach { option ->
            OutlinedButton(enabled = editable, onClick = { apply(option, null) }) { Text(optionText(option)) }
        }
    }
    HorizontalDivider()
    Text(label("Recovery", "Възстановяване"), style = MaterialTheme.typography.titleMedium)
    if (connected) OutlinedButton(enabled = !syncing, onClick = sync) { Text(label("Sync 90 days from Garmin", "Синхронизирай 90 дни от Garmin")) }
    if (syncing) LinearProgressIndicator()
    Text(label("Sleep / HRV / resting HR / Body Battery / recent activity load", "Сън / HRV / пулс в покой / Body Battery / скорошно натоварване") +
        " · ${recovery.sleepMinutes ?: unknown} min / ${recovery.hrv ?: unknown} ms / ${recovery.restingHr ?: unknown} bpm / ${recovery.bodyBattery ?: unknown} / ${recovery.recentLoad ?: unknown}")
    Text(label("Nutrition today", "Хранене днес"), style = MaterialTheme.typography.titleMedium)
    val food = signals.nutrition.firstOrNull { it.date == today }
    val confirmedBalance = if (today in plan.adaptive.confirmedDiary) food?.expenditure?.let { total -> food.calories?.minus(total) } else null
    Text(label("Intake / protein / carbs / fat / weight / energy balance", "Прием / протеин / въглехидрати / мазнини / тегло / енергиен баланс") +
        " · ${food?.calories ?: unknown} kcal / ${food?.protein ?: unknown} g / ${food?.carbs ?: unknown} g / ${food?.fat ?: unknown} g / ${food?.weight ?: unknown} kg / ${confirmedBalance ?: unknown} kcal")
    if (today !in plan.adaptive.confirmedDiary) Text(label("Diary coverage is incomplete or unconfirmed.", "Дневникът е непълен или покритието му не е потвърдено."))
    BodyLogEditor(plan.bodyLogs[today], saveLog)
    for (days in listOf(7, 28, 90)) TrendSummary(days, signals.trend(today, days))
}

@Composable
private fun TrendSummary(days: Int, trend: Trend) {
    val unknown = label("Unknown", "Неизвестно")
    fun value(number: Double?) = number?.let { String.format(Locale.getDefault(), "%.1f", it) } ?: unknown
    HorizontalDivider()
    Text(if (days == 7) label("Last 7 days", "Последните 7 дни") else "$days " + label("days", "дни"), style = MaterialTheme.typography.titleMedium)
    Text(label("Active days / aerobic / running / elevation", "Активни дни / аеробно / бягане / изкачване") +
        " · ${trend.activeDays ?: unknown} / ${value(trend.aerobicMinutes)} min / ${value(trend.runningKm)} km / ${value(trend.elevation)} m")
    Text(label("Strength / swimming / HR zones", "Силова / плуване / пулсови зони") +
        " · ${value(trend.strengthMinutes)} min / ${value(trend.swimMinutes)} min / ${trend.zonesMinutes.mapIndexed { i, minutes -> "Z${i + 1} ${value(minutes)}" }.joinToString(" · ")} min")
    Text(label("Mean HRV / resting HR / sleep", "Средно HRV / пулс в покой / сън") +
        " · ${value(trend.hrv)} ms / ${value(trend.restingHr)} bpm / ${value(trend.sleepMinutes)} min")
    Text(label("Mean intake / diary days / weight", "Среден прием / дни с дневник / тегло") +
        " · ${value(trend.calories)} kcal / ${trend.foodDays}/$days / ${value(trend.weight)} kg")
    Text(label("Mean protein / carbs / fat for covered days", "Средно протеин / въглехидрати / мазнини за покрити дни") +
        " · ${value(trend.protein)} g / ${value(trend.carbs)} g / ${value(trend.fat)} g")
}

@Composable
private fun optionText(option: Option): String {
    val equipment = option.sport.equipment?.let { equipmentName(it) }
    val followUp = option.followUp?.let { " + " + sportName(it) + " · ${option.followUpMinutes} min" }.orEmpty()
    return sportName(option.sport) + " · ${option.minutes} min · " + intensityName(option.intensity) +
        equipment?.let { " · $it" }.orEmpty() + followUp
}

@Composable
private fun reasonText(reason: Reason): String = when (reason) {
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
