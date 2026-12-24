package com.fitlens.ai.winter.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fitlens.ai.winter.data.*
import com.fitlens.ai.winter.domain.*
import java.time.ZonedDateTime
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun syncLabel(signals: Signals, now: ZonedDateTime): String {
    val sync = signals.lastSync ?: return label("No Garmin sync recorded", "Няма записана Garmin синхронизация")
    return label("Garmin sync", "Garmin синхронизация") + " · " +
        sync.atZone(now.zone).format(DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.getDefault()))
}

@Composable
internal fun WinterDashboard(plan: WinterPlan, signals: Signals, now: ZonedDateTime, outcome: AdaptiveAdvice,
    open: (WinterRoute) -> Unit, view: () -> Unit, another: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val accents = winterAccents()
    val season = when (now.monthValue) {
        12, 1, 2 -> label("Winter", "Зима")
        3, 4, 5 -> label("Spring", "Пролет")
        6, 7, 8 -> label("Summer", "Лято")
        else -> label("Autumn", "Есен")
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(winterTitle(WinterRoute.DASHBOARD), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("$season · " + modeName(plan.adaptive.profile.mode), style = MaterialTheme.typography.bodyMedium)
            Text(syncLabel(signals, now), style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
        }
        IconButton(onClick = { open(WinterRoute.SETTINGS) }) { Icon(Icons.Default.Settings, winterTitle(WinterRoute.SETTINGS)) }
    }
    OutlinedButton(onClick = { open(WinterRoute.CALENDAR) }) { Text(winterTitle(WinterRoute.CALENDAR)) }
    WorkoutHeroCard(outcome, view, another)
    val today = now.toLocalDate()
    val balance = trainingBalance(plan, signals, today, 7)
    val coverage = muscleCoverage(plan, signals.recent(now))
    val measurements = measurementHistory(plan)
    val active = (plan.workouts.map { it.id } + WINTER_A).distinct().count { it !in plan.adaptive.archived }
    val chart = (6 downTo 0).map { day ->
        signals.activities.distinctBy(RecordedActivity::id).filter { it.date == today.minusDays(day.toLong()) }
            .mapNotNull(RecordedActivity::seconds).takeIf { it.isNotEmpty() }?.sum()?.div(60)
    }
    CardGrid(listOf(
        { modifier ->
            DashboardCard(winterTitle(WinterRoute.BALANCE), metric(balance.aerobic, label("min", "мин")),
                label("Aerobic · last 7 days", "Аеробно · последни 7 дни"), Icons.Default.Timeline, accents.aerobic, modifier, chart) { open(WinterRoute.BALANCE) }
        }, { modifier ->
            DashboardCard(winterTitle(WinterRoute.RECOVERY), readinessName(outcome.readiness.state), qualityName(outcome.readiness.quality),
                Icons.Default.FavoriteBorder, c.secondary, modifier,
                signals.recoveryDays.sortedBy { it.date }.takeLast(7).map { it.hrvLastNightMs?.toDouble() }) { open(WinterRoute.RECOVERY) }
        }, { modifier ->
            DashboardCard(winterTitle(WinterRoute.LIBRARY), "$active", label("Available workouts", "Достъпни тренировки"),
                Icons.Default.FitnessCenter, accents.strength, modifier) { open(WinterRoute.LIBRARY) }
        }, { modifier ->
            val count = (coverage.primary.keys + coverage.secondary.keys).size.takeIf { coverage.actual + coverage.estimated > 0 }
            DashboardCard(winterTitle(WinterRoute.MUSCLES), count?.toString() ?: label("Unknown", "Неизвестно"),
                label("Muscle groups · 48 h", "Мускулни групи · 48 ч"), Icons.Default.AccessibilityNew, c.secondary, modifier) { open(WinterRoute.MUSCLES) }
        }, { modifier ->
            DashboardCard(winterTitle(WinterRoute.BELLY), metric(measurements.lastOrNull { it.weight != null }?.weight, "kg"),
                label("Latest weight", "Последно тегло"), Icons.Default.MonitorWeight, accents.body, modifier,
                measurements.takeLast(7).map { it.weight }) { open(WinterRoute.BELLY) }
        }, { modifier ->
            DashboardCard(winterTitle(WinterRoute.REPORTS), label("Compact / Full", "Кратък / Подробен"), label("From local data", "От локални данни"),
                Icons.Default.Description, c.primary, modifier) { open(WinterRoute.REPORTS) }
        }
    ))
}

@Composable
internal fun WorkoutHeroCard(outcome: AdaptiveAdvice, view: () -> Unit, another: () -> Unit) {
    val option = outcome.advice.primary
    val workout = outcome.workout
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(sportIcon(option.sport), null)
                Text(label("Today's recommendation", "Днешната препоръка"), style = MaterialTheme.typography.labelLarge)
            }
            if (outcome.state == DailyState.DAILY_PLAN_COMPLETED) {
                Text(label("Daily plan completed", "Дневният план е изпълнен"), style = MaterialTheme.typography.titleLarge)
                outcome.actual.forEach {
                    Text("${it.name} · ${metric(it.seconds?.div(60), "min")} · ${metric(it.distanceMeters, "m")} · ${it.heartRate ?: "—"} bpm")
                }
                Text(label("Rest, eat and hydrate. No additional workout needed.", "Почини си, хапни и пий вода. Не е нужна още една тренировка."))
                outcome.next?.let { Text(label("Next", "Следва") + " · ${it.date} · " + sportName(it.sport)) }
                return@Column
            }
            Text(workout?.name ?: sportName(option.sport), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            val rounds = workout?.blocks?.filter { block -> block.steps.any { it.kind in setOf(StepKind.TIMED, StepKind.REPS) } }
                ?.sumOf(Block::rounds)?.takeIf { it > 1 }
            Text(optionText(option) + if (rounds == null) "" else " · $rounds " + label("rounds", "кръга"), style = MaterialTheme.typography.titleSmall)
            val reason = outcome.reasons.firstOrNull()
            val fallback = outcome.advice.reasons.firstOrNull { it != Reason.SCHEDULE } ?: Reason.SCHEDULE
            Text(if (reason == null) reasonText(fallback) else adaptiveReason(reason), style = MaterialTheme.typography.bodyMedium)
            if (outcome.readiness.quality in setOf(Quality.MISSING, Quality.PARTIAL, Quality.STALE, Quality.UNKNOWN)) {
                Text(label("Recovery data", "Данни за възстановяването") + " · " + qualityName(outcome.readiness.quality),
                    style = MaterialTheme.typography.labelMedium)
            }
            Button(onClick = view, modifier = Modifier.fillMaxWidth()) { Text(label("View workout", "Виж тренировката")) }
            OutlinedButton(onClick = another, modifier = Modifier.fillMaxWidth()) { Text(label("Another workout", "Друга тренировка")) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun QuickSelectionSheet(settings: Settings, minutes: Int?, longSlot: Int, venue: Venue, fatigue: Int?, soreness: Int?,
    weather: Map<Location, Weather>, manual: Map<Location, Weather>, outcome: AdaptiveAdvice, selectTime: (Int?) -> Unit,
    selectVenue: (Venue) -> Unit, selectFatigue: (Int?) -> Unit, selectSoreness: (Int?) -> Unit,
    conditions: (Map<Location, Weather>) -> Unit, manualConditions: (Map<Location, Weather>) -> Unit, close: () -> Unit, choose: (Int) -> Unit) {
    var custom by remember { mutableStateOf(false) }
    var raw by remember { mutableStateOf(minutes?.toString().orEmpty()) }
    var advanced by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .imePadding().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(label("Another workout", "Друга тренировка"))
            Text(label("Available time", "Свободно време"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(null, 15, 20, 40, 60).forEach {
                    FilterChip(selected = !custom && (minutes == it || it == 60 && (minutes ?: 0) >= 60),
                        onClick = { custom = false; selectTime(if (it == 60) longSlot else it) },
                        label = { Text(if (it == null) label("Profile", "Профил") else if (it == 60) "60+" else "$it min") })
                }
                FilterChip(selected = custom, onClick = { custom = !custom }, label = { Text(label("Custom", "Друго")) })
            }
            if (custom) Field(raw, label("Minutes (0–600)", "Минути (0–600)")) {
                raw = it.take(3)
                raw.toIntOrNull()?.takeIf { value -> value in 0..600 }?.let(selectTime)
            }
            Text(label("Place", "Място"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Venue.entries.forEach { place ->
                    FilterChip(selected = venue == place, onClick = { selectVenue(place) }, label = { Text(venueName(place)) })
                }
            }
            Text(label("How do you feel?", "Как се чувстваш?"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(null to label("Profile", "Профил"), 0 to label("Good", "Добре"), 1 to label("Normal", "Нормално"),
                    3 to label("Tired", "Уморен")).forEach { (score, title) ->
                    FilterChip(selected = fatigue == score, onClick = { selectFatigue(score) }, label = { Text(title) })
                }
            }
            TextButton(onClick = { advanced = !advanced }) { Text(label("Weather and detailed inputs", "Време и подробни настройки")) }
            if (advanced) {
                val scores = listOf(null, 0, 1, 2, 3, 4)
                val unknown = label("Unspecified", "Без стойност")
                Choice(fatigue, scores, label("Fatigue", "Умора"), { it?.toString() ?: unknown }, selectFatigue)
                Choice(soreness, scores, label("Soreness", "Мускулна болезненост"), { it?.toString() ?: unknown }, selectSoreness)
                WeatherControls(settings, weather, manual, conditions, manualConditions)
            }
            (listOf(outcome.advice.primary) + outcome.advice.alternatives).forEachIndexed { index, option ->
                if (index == 0) Button(onClick = { choose(index) }, modifier = Modifier.fillMaxWidth()) {
                    Text(outcome.workout?.name ?: optionText(option))
                } else OutlinedButton(onClick = { choose(index) }, modifier = Modifier.fillMaxWidth()) { Text(optionText(option)) }
            }
        }
    }
}

@Composable
private fun WeatherControls(settings: Settings, weather: Map<Location, Weather>, manual: Map<Location, Weather>,
    conditions: (Map<Location, Weather>) -> Unit, manualConditions: (Map<Location, Weather>) -> Unit) {
    var location by remember { mutableStateOf(Location.CITY) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val name = if (location == Location.CITY) settings.city else settings.mountain
    val unknown = label("Unknown", "Неизвестно")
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
                conditions(weather + (selected to reading))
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
        manualConditions(if (condition == null) manual - location else manual + (location to Weather(Instant.now(), condition)))
    }
    val observation = manual[location] ?: weather[location]
    if (observation != null) {
        Text("${observation.observedAt} · ${observation.temperature ?: unknown} °C")
        Text(label("Feels like / wind / precipitation / snow / ice / daylight", "Усеща се / вятър / валеж / сняг / лед / дневна светлина") +
            " · ${observation.feelsLike ?: unknown} °C / ${observation.wind ?: unknown} km/h / ${observation.precipitation ?: unknown} mm / ${observation.snow ?: unknown} cm / ${observation.iceRisk ?: unknown} / ${observation.daylight ?: unknown}")
    }
    Text(label("Verify terrain and current conditions locally before going out.", "Провери терена и актуалните местни условия преди излизане."))
}
