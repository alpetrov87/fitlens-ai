package com.fitlens.ai.winter.ui

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.fitlens.ai.data.RunnerProfileStore
import com.fitlens.ai.winter.data.*
import com.fitlens.ai.winter.domain.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun TrainingProfileEditor(profile: TrainingProfile, save: (TrainingProfile) -> Unit) {
    var draft by remember(profile) { mutableStateOf(profile) }
    var max by remember(profile) { mutableStateOf(profile.maxMinutes.toString()) }
    var returnDays by remember(profile) { mutableStateOf(profile.easyReturnDays.toString()) }
    var effect by remember(profile) { mutableStateOf(profile.hardEffect.toString()) }
    var minimumSleep by remember(profile) { mutableStateOf(profile.minimumSleep.toString()) }
    var loadRatio by remember(profile) { mutableStateOf(profile.workloadRatio.toString()) }
    var bad by remember { mutableStateOf(false) }
    Text(label("Training profile", "Тренировъчен профил"), style = MaterialTheme.typography.titleLarge)
    TextButton(onClick = {
        draft = draft.copy(mode = TrainingMode.WINTER, primary = labelOutsideComposition(), secondary = "Strength, aerobic endurance, body composition",
            preferred = setOf(Sport.SWIM, Sport.CALISTHENICS, Sport.HIKE, Sport.PARK_RUN),
            excluded = "plank, планк, breath holding, задържане на дъха, heavy core loading, силно коремно напрежение",
            weeklyTargets = mapOf(Sport.SWIM to 2, Sport.CALISTHENICS to 2, Sport.HIKE to 1, Sport.PARK_RUN to 1))
    }) { Text(label("Load example profile for review", "Зареди примерен профил за преглед")) }
    Choice(draft.mode, TrainingMode.entries, label("Mode", "Режим"), { modeName(it) }) { draft = draft.copy(mode = it) }
    Field(draft.primary, label("Primary goal", "Основна цел")) { draft = draft.copy(primary = it.take(160)) }
    Field(draft.secondary, label("Secondary goals", "Допълнителни цели")) { draft = draft.copy(secondary = it.take(160)) }
    Field(draft.excluded, label("Excluded exercises, comma-separated", "Изключени упражнения, разделени със запетая")) { draft = draft.copy(excluded = it.take(400)) }
    Field(draft.temporary, label("Temporary restriction", "Временно ограничение")) { draft = draft.copy(temporary = it.take(160)) }
    Choice(draft.frequency, (1..7).toList(), label("Training days per week", "Тренировъчни дни седмично"), { it.toString() }) { draft = draft.copy(frequency = it) }
    Field(max, label("Maximum minutes", "Максимални минути")) { max = it.take(3) }
    Field(returnDays, label("Easy return after days without running", "Леко връщане след дни без бягане")) { returnDays = it.take(2) }
    Field(effect, label("High Training Effect threshold", "Праг за висок Training Effect")) { effect = it.take(4) }
    Field(minimumSleep, label("Minimum sleep minutes", "Минимални минути сън")) { minimumSleep = it.take(3) }
    Field(loadRatio, label("Recent / usual load threshold", "Праг скорошно / обичайно натоварване")) { loadRatio = it.take(4) }
    Choice(draft.venue, Venue.entries, label("Preferred place", "Предпочитано място"), { venueName(it) }) { draft = draft.copy(venue = it) }
    var sportsOpen by remember { mutableStateOf(false) }
    TextButton(onClick = { sportsOpen = !sportsOpen }) { Text(label("Preferred sports and weekly targets", "Предпочитани спортове и седмични цели")) }
    if (sportsOpen) Sport.entries.filter { it != Sport.REST }.forEach { sport ->
        Toggle(sportName(sport), sport in draft.preferred) { checked ->
            draft = draft.copy(preferred = if (checked) draft.preferred + sport else draft.preferred - sport)
        }
        if (sport in draft.preferred) Choice(draft.weeklyTargets[sport] ?: 0, (0..7).toList(),
            label("Sessions per week", "Сесии седмично"), { it.toString() }) {
            draft = draft.copy(weeklyTargets = if (it == 0) draft.weeklyTargets - sport else draft.weeklyTargets + (sport to it))
        }
    }
    var daysOpen by remember { mutableStateOf(false) }
    var dayInputs by remember(profile) { mutableStateOf(profile.availability.mapValues { it.value.toString() }) }
    TextButton(onClick = { daysOpen = !daysOpen }) { Text(label("Minutes by weekday", "Свободни минути по дни")) }
    if (daysOpen) {
        Text(label("Blank uses the maximum. Zero is a day off.", "Празно поле използва максимума. Нула означава почивен ден."))
        DayOfWeek.entries.forEach { day ->
            Field(dayInputs[day].orEmpty(), day.getDisplayName(TextStyle.FULL, Locale.getDefault())) {
                dayInputs = dayInputs + (day to it.take(3))
            }
        }
    }
    if (bad) Text(label("Check duration and recovery thresholds.", "Провери продължителността и праговете за възстановяване."), color = MaterialTheme.colorScheme.error)
    Button(onClick = {
        val updated = runCatching { draft.copy(maxMinutes = max.toInt(), easyReturnDays = returnDays.toInt(),
            hardEffect = effect.replace(',', '.').toDouble(), minimumSleep = minimumSleep.toInt(),
            workloadRatio = loadRatio.replace(',', '.').toDouble(),
            availability = dayInputs.filterValues(String::isNotBlank).mapValues { it.value.toInt() }) }.getOrNull()
        bad = updated == null
        updated?.let(save)
    }) { Text(label("Save training profile", "Запази тренировъчен профил")) }
}

private fun labelOutsideComposition() = if (Locale.getDefault().language == "bg") "Поддържане на планинска форма" else "Maintain mountain fitness"

@Composable
internal fun BodyCompositionPanel(plan: WinterPlan, signals: Signals, now: ZonedDateTime, save: ((AdaptiveData) -> AdaptiveData) -> Unit) {
    val history = measurementHistory(plan)
    val today = now.toLocalDate()
    val latestWeight = history.lastOrNull { it.weight != null }
    val latestWaist = history.lastOrNull { it.waist != null }
    val height = history.lastOrNull { it.height != null }?.height
    val currentWeight = latestWeight?.weight
    val currentWaist = latestWaist?.waist
    val unknown = label("Unknown", "Неизвестно")
    fun f(v: Double?) = v?.let(::displayNumber) ?: unknown
    Text("Project Belly", style = MaterialTheme.typography.titleLarge)
    Text(label("Weight / waist / navel", "Тегло / талия / пъп") + " · ${f(currentWeight)} kg / ${f(currentWaist)} cm / ${f(history.lastOrNull { it.navel != null }?.navel)} cm")
    val first = history.firstOrNull { it.weight != null }
    val firstWaist = history.firstOrNull { it.waist != null }
    Text(label("7-day average / change from baseline", "Средно за 7 дни / промяна от начало") +
        " · ${f(weightAverage(history, today))} kg / ${f(first?.weight?.let { currentWeight?.minus(it) })} kg / ${f(firstWaist?.waist?.let { currentWaist?.minus(it) })} cm")
    Text("BMI / WHtR · ${f(height?.let { h -> currentWeight?.div(h * h / 10000) })} / " +
        (height?.let { h -> currentWaist?.div(h)?.let { String.format(Locale.getDefault(), "%.2f", it) } } ?: unknown))
    Text(label("Waist trend uses tape measurements. BMI and WHtR are reference estimates.",
        "Тенденцията за талия използва измервания с шивашки метър. BMI и WHtR са ориентировъчни."))
    fun series(field: (Measurement) -> Double?): List<Pair<LocalDateTime,Double>> =
        history.takeLast(28).mapNotNull { item -> field(item)?.let { item.at to it } }
    TrendChart(label("Weight · kg", "Тегло · kg"), series { it.weight })
    TrendChart(label("Waist · cm", "Талия · cm"), series { it.waist })
    TrendChart(label("7-day mean · kg", "Средно за 7 дни · kg"),
        history.map { it.at.toLocalDate() }.distinct().takeLast(28).mapNotNull { day -> weightAverage(history, day)?.let { day.atStartOfDay() to it } })
    var timestamp by remember { mutableStateOf(now.toLocalDateTime().withSecond(0).withNano(0).toString()) }
    var weight by remember { mutableStateOf("") }
    var waist by remember { mutableStateOf("") }
    var navel by remember { mutableStateOf("") }
    var heightText by remember { mutableStateOf("") }
    var conditions by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var targetWeight by remember(plan.adaptive.bodyTarget) { mutableStateOf(plan.adaptive.bodyTarget.weight?.toString().orEmpty()) }
    var targetWaist by remember(plan.adaptive.bodyTarget) { mutableStateOf(plan.adaptive.bodyTarget.waist?.toString().orEmpty()) }
    var until by remember(plan.adaptive.bodyTarget) { mutableStateOf(plan.adaptive.bodyTarget.until?.toString().orEmpty()) }
    var error by remember { mutableStateOf(false) }
    if (history.isEmpty()) TextButton(onClick = {
        timestamp = "2026-12-09T08:00"; weight = "103"; waist = "110"; heightText = "180"
        targetWeight = "95"; until = "2027-01-08"
    }) { Text(label("Prefill example values for review", "Попълни примерните стойности за преглед")) }
    Field(timestamp, label("Measurement date and time (YYYY-MM-DDTHH:MM)", "Дата и час (ГГГГ-ММ-ДДTЧЧ:ММ)")) { timestamp = it.take(30) }
    Field(weight, label("Weight (kg)", "Тегло (kg)")) { weight = it.take(8) }
    Field(waist, label("Waist (cm)", "Талия (cm)")) { waist = it.take(8) }
    Field(navel, label("Navel circumference (cm)", "Обиколка при пъпа (cm)")) { navel = it.take(8) }
    Field(heightText, label("Height (cm)", "Ръст (cm)")) { heightText = it.take(8) }
    Field(conditions, label("Measurement conditions", "Условия на измерване")) { conditions = it.take(200) }
    Field(notes, label("Notes", "Бележки")) { notes = it.take(400) }
    Button(onClick = {
        val entry = runCatching { Measurement(LocalDateTime.parse(timestamp), weight.number(), waist.number(),
            navel.number(), heightText.number(), conditions.trim(), notes.trim()).also { require(it.at <= now.toLocalDateTime()) } }.getOrNull()
        error = entry == null
        if (entry != null) save { it.copy(measurements = (it.measurements.filterNot { old -> old.at == entry.at } + entry).sortedBy(Measurement::at)) }
    }) { Text(label("Save measurement", "Запази измерването")) }
    Field(targetWeight, label("Weight goal", "Целево тегло")) { targetWeight = it.take(8) }
    Field(targetWaist, label("Waist goal", "Целева талия")) { targetWaist = it.take(8) }
    Field(until, label("Observation until (YYYY-MM-DD)", "Наблюдение до (ГГГГ-ММ-ДД)")) { until = it.take(10) }
    OutlinedButton(onClick = {
        val target = runCatching { BodyTarget(targetWeight.number(), targetWaist.number(), until.ifBlank { null }?.let(LocalDate::parse)) }.getOrNull()
        error = target == null
        target?.let { value -> save { it.copy(bodyTarget = value) } }
    }) { Text(label("Save targets", "Запази целите")) }
    if (error) Text(label("Check dates and measurement ranges.", "Провери датите и диапазоните на измерванията."), color = MaterialTheme.colorScheme.error)
    Text(label("History", "История"), style = MaterialTheme.typography.titleMedium)
    history.asReversed().take(30).forEach {
        Text("${it.at} · ${f(it.weight)} kg · ${f(it.waist)} cm · ${f(it.navel)} cm")
        if (it.conditions.isNotBlank()) Text(it.conditions)
        if (it.notes.isNotBlank()) Text(it.notes)
    }
    for (days in listOf(7, 28)) {
        val n = foodSummary(signals, plan.adaptive.confirmedDiary, today, days)
        Text("$days d · " + label("logged / confirmed / partial / missing", "записани / потвърдени / непълни / липсващи") +
            " · ${n.logged} / ${n.complete} / ${n.partial} / ${n.missing}")
        Text(label("kcal / protein / carbs / fat / alcohol kcal / sugar / fiber / unexplained kcal",
            "kcal / протеин / въглехидрати / мазнини / алкохол kcal / захари / фибри / необяснени kcal") +
            " · " + n.totals.joinToString(" / ", transform = ::f))
    }
    signals.nutrition.filter(NutritionDay::hasDiary).sortedByDescending(NutritionDay::date).take(14).forEach { day ->
        Toggle(day.date.toString() + " · " + label("Confirm full diary", "Потвърди пълен дневник"), day.date in plan.adaptive.confirmedDiary) { on ->
            save { it.copy(confirmedDiary = if (on) it.confirmedDiary + day.date else it.confirmedDiary - day.date) }
        }
    }
}
private fun String.number(): Double? = trim().ifBlank { null }?.replace(',', '.')?.toDouble()

@Composable
private fun TrendChart(title: String, data: List<Pair<LocalDateTime, Double>>) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    if (data.isEmpty()) { Text(label("Unknown", "Неизвестно")); return }
    val color = MaterialTheme.colorScheme.primary
    val low = data.minOf { it.second }
    val high = data.maxOf { it.second }
    val range = (high - low).coerceAtLeast(0.1)
    val first = data.first().first
    val minutes = java.time.Duration.between(first, data.last().first).toMinutes().coerceAtLeast(1)
    Canvas(Modifier.fillMaxWidth().padding(8.dp).height(84.dp)) {
        val points = data.map { (at, amount) ->
            Offset(size.width * java.time.Duration.between(first, at).toMinutes() / minutes,
                if (high == low) size.height / 2 else size.height * (1 - ((amount - low) / range)).toFloat())
        }
        points.zipWithNext().forEach { (start, end) -> drawLine(color, start, end, strokeWidth = 2.dp.toPx()) }
        points.forEach { drawCircle(color, radius = 3.dp.toPx(), center = it) }
    }
    Text("${data.first().first.toLocalDate()} – ${data.last().first.toLocalDate()} · ${displayNumber(low)}–${displayNumber(high)}")
}

@Composable
internal fun ReportPanel(plan: WinterPlan, signals: Signals, now: ZonedDateTime, advice: AdaptiveAdvice?) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val bg = Locale.getDefault().language == "bg"
    var format by remember { mutableStateOf(ReportFormat.COMPACT) }
    var markdown by remember { mutableStateOf(true) }
    var report by remember(plan, signals, format, markdown) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var preparing by remember { mutableStateOf(false) }
    val share = label("Share report", "Сподели отчета")
    Text(label("ChatGPT reports", "Отчети за ChatGPT"), style = MaterialTheme.typography.titleLarge)
    Choice(format, ReportFormat.entries, label("Detail", "Подробност"), {
        if (it == ReportFormat.FULL) label("Full", "Подробен") else label("Compact", "Кратък")
    }) { format = it }
    Toggle("Markdown", markdown) { markdown = it }
    Button(enabled = !preparing, onClick = {
        preparing = true
        scope.launch {
            try {
                report = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val scores = RunnerProfileStore(context).all().filter { it.score.isNotBlank() }.associate { it.provider to it.score }
                    trainingReport(plan, signals, now, format, bg, markdown, scores, advice)
                }
            } finally { preparing = false }
        }
    }) { Text(label("Generate from local data", "Генерирай от локалните данни")) }
    if (report.isNotBlank()) {
        Row {
            TextButton(onClick = { clipboard.setText(AnnotatedString(report)) }) { Text(label("Copy", "Копирай")) }
            TextButton(onClick = {
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report), share))
            }) { Text(share) }
        }
        Text(report)
    }
}

@Composable
internal fun modeName(mode: TrainingMode): String = when (mode) {
    TrainingMode.WINTER -> label("Winter preparation", "Зимна подготовка")
    TrainingMode.MAINTENANCE -> label("Maintenance", "Поддържане")
    TrainingMode.PERFORMANCE -> label("Performance", "Подобряване на резултатите")
    TrainingMode.RACE -> label("Race preparation", "Подготовка за състезание")
    TrainingMode.RECOVERY -> label("Recovery", "Възстановяване")
}
@Composable
internal fun venueName(venue: Venue): String = when (venue) {
    Venue.ANY -> label("Flexible", "Гъвкаво")
    Venue.HOME -> label("Home", "Вкъщи")
    Venue.POOL -> label("Pool", "Басейн")
    Venue.OUTDOORS -> label("Outdoors", "Навън")
    Venue.REST -> label("Rest", "Почивка")
}

@Composable
internal fun TrainingBalancePanel(plan: WinterPlan, signals: Signals, now: ZonedDateTime, save: ((AdaptiveData) -> AdaptiveData) -> Unit) {
    val today = now.toLocalDate()
    val unknown = label("Unknown", "Неизвестно")
    fun f(v: Double?) = v?.let(::displayNumber) ?: unknown
    Text(label("Training balance", "Тренировъчен баланс"), style = MaterialTheme.typography.titleLarge)
    for (days in listOf(7, 28)) {
        val b = trainingBalance(plan, signals, today, days)
        Text("$days d · " + label("total / aerobic min / climbing m / HR coverage", "общо / аеробно мин / изкачване м / покритие на пулс") +
            " · ${f(b.total)} / ${f(b.aerobic)} / ${f(b.elevation)} / ${f(b.zoneCoverage?.times(100))}% · " + qualityName(b.quality))
        for (category in Category.entries) {
            if (category in b.minutes || category in setOf(Category.STRENGTH, Category.HIIT, Category.SWIMMING,
                    Category.EASY_RUNNING, Category.TRAIL_RUNNING, Category.HIKING)) {
                Text(categoryName(category) + " · ${f(b.minutes[category])} min")
            }
        }
        Text(label("Recorded rest days", "Записани дни за почивка") + " · ${b.recordedRest ?: unknown}")
    }
    Text(label("Muscle profile", "Мускулен профил"), style = MaterialTheme.typography.titleLarge)
    val choices = listOf(48, 7, 28)
    var selected by remember { mutableIntStateOf(48) }
    Choice(selected, choices, label("Window", "Период"), { if (it == 48) "48 h" else "$it d" }) { selected = it }
    val rows = if (selected == 48) signals.recent(now) else signals.activities.filter { it.date in today.minusDays(selected - 1L)..today }
    val coverage = muscleCoverage(plan, rows)
    Text(label("Exercise details / templates / unknown", "Известни упражнения / шаблони / неизвестни") +
        " · ${coverage.actual} / ${coverage.estimated} / ${coverage.unknown}")
    Text(label("Inferred coverage by session. Muscle fatigue is unavailable.", "Оценка на покритието по сесии. Измерена мускулна умора липсва."))
    for (muscle in Muscle.entries) {
        Text(muscleName(muscle) + " · " + label("primary / secondary", "основно / вторично") +
            " · ${coverage.primary[muscle] ?: unknown} / ${coverage.secondary[muscle] ?: unknown}")
    }
    HorizontalDivider()
    Text(label("Activity labels and feedback", "Активности и обратна връзка"), style = MaterialTheme.typography.titleLarge)
    val history = signals.activities.distinctBy(RecordedActivity::id).sortedByDescending(RecordedActivity::date)
    var activityId by remember { mutableStateOf<Long?>(null) }
    val activity = history.firstOrNull { it.id == activityId } ?: history.firstOrNull()
    if (activity == null) {
        Text(label("No cached activity", "Няма кеширани активности"))
        return
    }
    Choice(activity, history, label("Activity", "Активност"), { "${it.date} · ${it.name.ifBlank { it.type }}" }) {
        activityId = it.id
    }
    key(activity.id) {
        val initial = classify(activity, plan)
        var category by remember(initial) { mutableStateOf(initial.category) }
        val topics = (plan.workouts + winterA()).groupBy(Workout::id).values.map { it.maxBy(Workout::version) }
        var template by remember(initial) { mutableStateOf(topics.firstOrNull { it.id == initial.templateId }) }
        var future by remember { mutableStateOf(true) }
        Choice(category, Category.entries, label("Category", "Категория"), { categoryName(it) }) { category = it }
        Choice(template, listOf(null) + topics, label("Workout", "Тренировка"), { it?.name ?: unknown }) { template = it }
        Toggle(label("Apply to future activities with this name or workout ID", "Прилагай за бъдещи активности със същото име или ID на тренировка"), future) { future = it }
        OutlinedButton(onClick = {
            val value = ActivityLabel(category, template?.id)
            val name = aliasKey(activity.workoutName.orEmpty().ifBlank { activity.name })
            val alias = activity.workoutId?.let { "workout:$it" } ?: name.takeIf(String::isNotBlank)?.let { "name:$it" }
            save { data ->
                val updated = data.aliases + ("activity:${activity.id}" to value)
                data.copy(aliases = if (future && alias != null) updated + (alias to value) else updated)
            }
        }) { Text(label("Save classification", "Запази класификацията")) }
        val old = plan.adaptive.feedback[activity.id]
        var rpe by remember(old) { mutableIntStateOf(old?.rpe ?: 6) }
        var fatigue by remember(old) { mutableStateOf(old?.fatigue) }
        var soreness by remember(old) { mutableStateOf(old?.soreness) }
        var pleasure by remember(old) { mutableStateOf(old?.enjoyment) }
        var discomfort by remember(old) { mutableStateOf(old?.discomfort ?: false) }
        var notes by remember(old) { mutableStateOf(old?.notes.orEmpty()) }
        val scales = listOf(null) + (0..10).toList()
        Choice(rpe, (1..10).toList(), "RPE", { it.toString() }) { rpe = it }
        Choice(fatigue, scales, label("Fatigue", "Умора"), { it?.toString() ?: unknown }) { fatigue = it }
        Choice(soreness, scales, label("Muscle strain", "Мускулно натоварване"), { it?.toString() ?: unknown }) { soreness = it }
        Choice(pleasure, scales, label("Enjoyment", "Удоволствие"), { it?.toString() ?: unknown }) { pleasure = it }
        Toggle(label("Discomfort", "Дискомфорт"), discomfort) { discomfort = it }
        Field(notes, label("Notes", "Бележки")) { notes = it.take(400) }
        Button(onClick = { save { it.copy(feedback = it.feedback + (activity.id to Feedback(rpe, fatigue, soreness, pleasure, discomfort, notes))) } }) {
            Text(label("Save feedback", "Запази обратната връзка"))
        }
    }
}

@Composable
internal fun categoryName(value: Category): String = when (value) {
    Category.STRENGTH -> label("Functional strength", "Функционална сила")
    Category.HIIT -> "HIIT"
    Category.SWIMMING -> label("Swimming", "Плуване")
    Category.EASY_RUNNING -> label("Easy running", "Леко бягане")
    Category.TRAIL_RUNNING -> label("Trail running", "Планинско бягане")
    Category.HIKING -> label("Hiking", "Планински преход")
    Category.WALKING -> label("Walking", "Ходене")
    Category.CYCLING -> label("Cycling", "Колоездене")
    Category.SKIING -> label("Skiing", "Ски")
    Category.MOBILITY -> label("Mobility", "Мобилност")
    Category.RECOVERY -> label("Recovery", "Възстановяване")
    Category.OTHER -> label("Other", "Друго")
    Category.UNKNOWN -> label("Unknown", "Неизвестно")
}

@Composable
internal fun muscleName(value: Muscle): String = when (value) {
    Muscle.CHEST -> label("Chest", "Гърди")
    Muscle.SHOULDERS -> label("Shoulders", "Рамене")
    Muscle.UPPER_BACK -> label("Upper back", "Горна част на гърба")
    Muscle.LOWER_BACK -> label("Lower back", "Кръст")
    Muscle.TRICEPS -> label("Triceps", "Трицепс")
    Muscle.BICEPS -> label("Biceps", "Бицепс")
    Muscle.FOREARMS -> label("Forearms", "Предмишници")
    Muscle.ABDOMINALS -> label("Abdominals", "Корем")
    Muscle.OBLIQUES -> label("Obliques", "Коси коремни мускули")
    Muscle.GLUTES -> label("Glutes", "Седалище")
    Muscle.QUADRICEPS -> label("Quadriceps", "Предна част на бедрата")
    Muscle.HAMSTRINGS -> label("Hamstrings", "Задна част на бедрата")
    Muscle.CALVES -> label("Calves", "Прасци")
    Muscle.HIP_FLEXORS -> label("Hip flexors", "Сгъвачи на таза")
    Muscle.HIP_ADDUCTORS -> label("Hip adductors", "Вътрешна част на бедрата")
    Muscle.HIP_ABDUCTORS -> label("Hip abductors", "Странична част на бедрата")
}
@Composable
internal fun qualityName(value: Quality): String = when (value) {
    Quality.ZERO -> label("Confirmed zero", "Потвърдена нула")
    Quality.UNKNOWN -> label("Unknown", "Неизвестно")
    Quality.MISSING -> label("Missing", "Липсва")
    Quality.PARTIAL -> label("Partial", "Непълно")
    Quality.STALE -> label("Stale", "Остаряло")
    Quality.ESTIMATED -> label("Estimated", "Оценка")
    Quality.KNOWN -> label("Known", "Налично")
}
@Composable
internal fun readinessName(value: Readiness): String = when (value) {
    Readiness.GOOD -> label("Good", "Добро")
    Readiness.MODERATE -> label("Moderate", "Умерено")
    Readiness.REDUCED -> label("Reduced", "Понижено")
    Readiness.UNKNOWN -> label("Unknown", "Неизвестно")
}

@Composable
internal fun recoveryReason(value: RecoveryReason): String = when (value) {
    RecoveryReason.SLEEP -> label("Short sleep or low sleep score", "Кратък сън или ниска оценка")
    RecoveryReason.HRV -> label("HRV below personal reference or unusual Garmin status", "HRV под личната граница или необичаен Garmin статус")
    RecoveryReason.RESTING_HR -> label("Resting pulse above personal reference", "Пулс в покой над личната норма")
    RecoveryReason.BATTERY -> label("Low Body Battery", "Нисък Body Battery")
    RecoveryReason.STRESS -> label("Elevated stress", "Повишен стрес")
    RecoveryReason.LOAD -> label("Recent load above usual", "Скорошно натоварване над обичайното")
    RecoveryReason.INTENSE -> label("Recent intense activity", "Скорошна интензивна активност")
    RecoveryReason.FEEDBACK -> label("Reported fatigue, strain or discomfort", "Отчетена умора, натоварване или дискомфорт")
    RecoveryReason.RESTRICTION -> label("Recovery mode or temporary restriction", "Режим възстановяване или временно ограничение")
    RecoveryReason.INSUFFICIENT -> label("Insufficient recovery data", "Недостатъчно данни за възстановяване")
}
@Composable
internal fun adaptiveReason(value: AdaptiveReason): String = when (value) {
    AdaptiveReason.RECOVERY -> label("Reduce strain to support recovery", "По-леко натоварване за възстановяване")
    AdaptiveReason.STRENGTH_BALANCE -> label("Strength is underrepresented in cached activity", "Силовата подготовка е слабо представена в наличните записи")
    AdaptiveReason.WEEKLY_BALANCE -> label("Supports a weekly sport target", "Подкрепя седмична спортна цел")
    AdaptiveReason.RETURN_TO_RUNNING -> label("Short and easy return to running", "Кратко и леко връщане към бягане")
    AdaptiveReason.FREQUENCY -> label("Training-day target already reached", "Целта за дни с активност е достигната")
    AdaptiveReason.AVAILABILITY -> label("Based on available time", "Съобразено със свободното време")
    AdaptiveReason.PREFERENCE -> label("Based on preferred sport and venue", "Съобразено с предпочитания спорт и място")
    AdaptiveReason.NO_COMPATIBLE_TEMPLATE -> label("No saved workout fits the equipment and exclusions",
        "Няма записана тренировка, която отговаря на оборудването и изключенията")
}
