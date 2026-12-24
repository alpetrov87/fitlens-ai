package com.fitlens.ai.winter.ui

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.fitlens.ai.data.ChatGptShareReport
import com.fitlens.ai.data.MfpHistoryStore
import com.fitlens.ai.data.SharedPreferencesImportedMetricsStore
import com.fitlens.ai.data.RunnerProfileStore
import com.fitlens.ai.winter.data.*
import com.fitlens.ai.winter.domain.*
import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.launch

internal enum class ProfileSection { MODE, GOALS, SPORTS, TIME, RESTRICTIONS, ADVANCED }

@Composable
internal fun TrainingProfileEditor(profile: TrainingProfile, section: ProfileSection, save: (TrainingProfile) -> Unit) {
    var draft by remember(profile) { mutableStateOf(profile) }
    var max by remember(profile) { mutableStateOf(profile.maxMinutes.toString()) }
    var returnDays by remember(profile) { mutableStateOf(profile.easyReturnDays.toString()) }
    var effect by remember(profile) { mutableStateOf(profile.hardEffect.toString()) }
    var minimumSleep by remember(profile) { mutableStateOf(profile.minimumSleep.toString()) }
    var loadRatio by remember(profile) { mutableStateOf(profile.workloadRatio.toString()) }
    var bad by remember { mutableStateOf(false) }
    if (section == ProfileSection.MODE) {
        TextButton(onClick = {
            draft = draft.copy(mode = TrainingMode.WINTER, primary = labelOutsideComposition(), secondary = "Strength, aerobic endurance, body composition",
                preferred = setOf(Sport.SWIM, Sport.CALISTHENICS, Sport.HIKE, Sport.PARK_RUN),
                excluded = "plank, планк, breath holding, задържане на дъха, heavy core loading, силно коремно напрежение",
                weeklyTargets = mapOf(Sport.SWIM to 2, Sport.CALISTHENICS to 2, Sport.HIKE to 1, Sport.PARK_RUN to 1))
        }) { Text(label("Load example profile for review", "Зареди примерен профил за преглед")) }
        Choice(draft.mode, TrainingMode.entries, label("Mode", "Режим"), { modeName(it) }) { draft = draft.copy(mode = it) }
    }
    if (section == ProfileSection.GOALS) {
        Field(draft.primary, label("Primary goal", "Основна цел")) { draft = draft.copy(primary = it.take(160)) }
        Field(draft.secondary, label("Secondary goals", "Допълнителни цели")) { draft = draft.copy(secondary = it.take(160)) }
    }
    if (section == ProfileSection.RESTRICTIONS) {
        Field(draft.excluded, label("Excluded exercises, comma-separated", "Изключени упражнения, разделени със запетая")) { draft = draft.copy(excluded = it.take(400)) }
        Field(draft.temporary, label("Temporary restriction", "Временно ограничение")) { draft = draft.copy(temporary = it.take(160)) }
    }
    if (section == ProfileSection.TIME) {
        Choice(draft.frequency, (1..7).toList(), label("Training days per week", "Тренировъчни дни седмично"), { it.toString() }) { draft = draft.copy(frequency = it) }
        Field(max, label("Maximum minutes", "Максимални минути")) { max = it.take(3) }
    }
    if (section == ProfileSection.ADVANCED) {
        Field(returnDays, label("Easy return after days without running", "Леко връщане след дни без бягане")) { returnDays = it.take(2) }
        Field(effect, label("High Training Effect threshold", "Праг за висок Training Effect")) { effect = it.take(4) }
        Field(minimumSleep, label("Minimum sleep minutes", "Минимални минути сън")) { minimumSleep = it.take(3) }
        Field(loadRatio, label("Recent / usual load threshold", "Праг скорошно / обичайно натоварване")) { loadRatio = it.take(4) }
    }
    if (section == ProfileSection.SPORTS) {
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
    }
    var daysOpen by remember { mutableStateOf(false) }
    var dayInputs by remember(profile) { mutableStateOf(profile.availability.mapValues { it.value.toString() }) }
    if (section == ProfileSection.TIME) {
        TextButton(onClick = { daysOpen = !daysOpen }) { Text(label("Minutes by weekday", "Свободни минути по дни")) }
        if (daysOpen) {
            Text(label("Blank uses the maximum. Zero is a day off.", "Празно поле използва максимума. Нула означава почивен ден."))
            DayOfWeek.entries.forEach { day ->
                Field(dayInputs[day].orEmpty(), day.getDisplayName(TextStyle.FULL, Locale.getDefault())) {
                    dayInputs = dayInputs + (day to it.take(3))
                }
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
internal fun ReportPanel(plan: WinterPlan, signals: Signals, now: ZonedDateTime, advice: AdaptiveAdvice?) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val language = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language
    val bg = language == "bg"
    var format by remember { mutableStateOf(ReportFormat.COMPACT) }
    var markdown by remember { mutableStateOf(true) }
    var report by remember(plan, signals, format, markdown) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var preparing by remember { mutableStateOf(false) }
    val share = label("Share report", "Сподели отчета")
    PeriodSelector(ReportFormat.entries, format, {
        if (it == ReportFormat.FULL) label("Full", "Подробен") else label("Compact", "Кратък")
    }) { format = it }
    Text(syncLabel(signals, now), style = MaterialTheme.typography.bodySmall)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label("Included data", "Включени данни"), style = MaterialTheme.typography.titleSmall)
            Text(label("Garmin activities / MFP days / measurements", "Garmin активности / MFP дни / измервания") +
                " · ${signals.activities.distinctBy { it.id }.size} / ${signals.nutrition.count { it.hasDiary }} / ${measurementHistory(plan).size}")
        }
    }
    var options by remember { mutableStateOf(false) }
    TextButton(onClick = { options = !options }) { Text(label("Export options", "Формат за споделяне")) }
    if (options) PeriodSelector(listOf(true, false), markdown, { if (it) "Markdown" else label("Plain text", "Чист текст") }) { markdown = it }
    Button(enabled = !preparing, onClick = {
        preparing = true
        scope.launch {
            try {
                report = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val scores = RunnerProfileStore(context).all().filter { it.score.isNotBlank() }.associate { it.provider to it.score }
                    val reportText = trainingReport(plan, signals, now, format, bg, markdown, scores, advice)
                    if (format == ReportFormat.COMPACT) reportText else {
                        val store = SharedPreferencesImportedMetricsStore(context)
                        val today = now.toLocalDate()
                        val since = today.minusDays(29).toString()
                        val through = today.toString()
                        reportText + "\n" + ChatGptShareReport.build(store.activitiesBetween(since, through),
                            store.recoveryBetween(since, through), event = null, language = language) +
                            "\n" + MfpHistoryStore(context).report(today, language)
                    }
                }
            } finally { preparing = false }
        }
    }) { Text(label("Generate report", "Генерирай отчет")) }
    if (report.isNotBlank()) {
        Row {
            TextButton(onClick = { clipboard.setText(AnnotatedString(report)) }) { Text(label("Copy", "Копирай")) }
            TextButton(onClick = {
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report), share))
            }) { Text(share) }
        }
        SectionHeader(label("Preview", "Преглед"))
        report.lineSequence().forEach { line ->
            when {
                line.startsWith("## ") -> Text(line.removePrefix("## "), style = MaterialTheme.typography.titleSmall)
                line.isNotBlank() -> Text(line, style = MaterialTheme.typography.bodyMedium)
            }
        }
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
internal fun ActivityPanel(plan: WinterPlan, activity: RecordedActivity, save: ((AdaptiveData) -> AdaptiveData) -> Unit) {
    val unknown = label("Unknown", "Неизвестно")
    SectionHeader(activity.name.ifBlank { activity.type }, "${activity.date} · " + categoryName(classify(activity, plan).category))
    MetricCard(label("Duration", "Продължителност"), metric(activity.seconds?.div(60), label("min", "мин")))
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
        var comparison by remember(old) { mutableStateOf(old?.comparison.orEmpty()) }
        var changes by remember(old) { mutableStateOf(old?.changes.orEmpty()) }
        val linked = plan.sessions.values.firstOrNull { it.activityId == activity.id }
        val scales = listOf(null) + (0..10).toList()
        Choice(rpe, (1..10).toList(), "RPE", { it.toString() }) { rpe = it }
        Choice(fatigue, scales, label("Fatigue", "Умора"), { it?.toString() ?: unknown }) { fatigue = it }
        Choice(soreness, scales, label("Muscle strain", "Мускулно натоварване"), { it?.toString() ?: unknown }) { soreness = it }
        Choice(pleasure, scales, label("Enjoyment", "Удоволствие"), { it?.toString() ?: unknown }) { pleasure = it }
        Toggle(label("Discomfort", "Дискомфорт"), discomfort) { discomfort = it }
        Field(comparison, label("Compared with the previous same workout", "Спрямо предишната същата тренировка")) { comparison = it.take(200) }
        Field(changes, label("Exercise, tempo or rest changes", "Промени в упражнения, темпо или почивки")) { changes = it.take(300) }
        Field(notes, label("Notes", "Бележки")) { notes = it.take(400) }
        Button(onClick = { save { it.copy(feedback = it.feedback + (activity.id to Feedback(rpe, fatigue, soreness, pleasure, discomfort, notes,
            comparison, changes, old?.templateId ?: linked?.workoutId ?: initial.templateId,
            old?.version ?: linked?.workoutVersion ?: topics.firstOrNull { it.id == initial.templateId }?.version))) } }) {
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
