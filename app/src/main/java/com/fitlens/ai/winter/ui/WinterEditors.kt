package com.fitlens.ai.winter.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.fitlens.ai.winter.domain.*
import java.time.format.TextStyle
import java.util.Locale

internal enum class SeasonSection { MODE, WEEK, EQUIPMENT, RESTRICTIONS, TIME, WEATHER }

@Composable
internal fun SettingsEditor(initial: Settings, section: SeasonSection, save: (Settings) -> Unit) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var target by remember(initial) { mutableStateOf(initial.targetMinutes.toString()) }
    var max by remember(initial) { mutableStateOf(initial.maxMinutes.toString()) }
    if (section == SeasonSection.MODE) Choice(draft.goal, Goal.entries, label("Seasonal profile", "Сезонен профил"), {
        when (it) {
            Goal.MAINTENANCE -> label("Maintenance", "Поддържане")
            Goal.BASE -> label("Base Building", "Аеробна основа")
            Goal.STRENGTH -> label("Strength Focus", "Силов фокус")
            Goal.WEIGHT -> label("Weight Management", "Управление на теглото")
            Goal.RECOVERY -> label("Recovery", "Възстановяване")
        }
    }) { draft = draft.copy(goal = it) }
    if (section == SeasonSection.WEEK) {
    Text(label("Weekly defaults", "Седмичен график по подразбиране"), style = MaterialTheme.typography.titleMedium)
    draft.weekly.forEach { (day, sport) ->
        Choice(sport, Sport.entries, day.getDisplayName(TextStyle.FULL, Locale.getDefault()), { sportName(it) }) {
            draft = draft.copy(weekly = draft.weekly + (day to it))
        }
    }
    }
    if (section == SeasonSection.EQUIPMENT) {
    Text(label("Available equipment and facilities", "Налично оборудване и съоръжения"), style = MaterialTheme.typography.titleMedium)
    Equipment.entries.forEach { item ->
        Toggle(equipmentName(item), item in draft.equipment) { enabled ->
            draft = draft.copy(equipment = if (enabled) draft.equipment + item else draft.equipment - item)
        }
    }
    }
    if (section == SeasonSection.RESTRICTIONS) {
    Toggle(label("Exclude plank", "Изключи планк"), draft.avoidPlank) { draft = draft.copy(avoidPlank = it) }
    Toggle(label("Exclude heavy core loading", "Изключи силно натоварване на торса"), draft.avoidHeavyCore) { draft = draft.copy(avoidHeavyCore = it) }
    }
    if (section == SeasonSection.TIME) {
    Field(target, label("Home workout target (min)", "Цел за домашна тренировка (мин)")) { target = it }
    Field(max, label("Home limit (5–20 min)", "Домашен лимит (5–20 мин)")) { max = it }
    }
    if (section == SeasonSection.WEATHER) {
    Field(draft.city, label("City latitude, longitude", "Градска ширина, дължина")) { draft = draft.copy(city = it.take(80)) }
    Field(draft.mountain, label("Mountain latitude, longitude", "Планинска ширина, дължина")) { draft = draft.copy(mountain = it.take(80)) }
    }
    val next = runCatching { draft.copy(targetMinutes = target.toInt(), maxMinutes = max.toInt()) }.getOrNull()
    Button(enabled = next != null, onClick = { next?.let(save) }) { Text(label("Save settings", "Запази настройките")) }
}

@Composable
internal fun BodyLogEditor(log: BodyLog?, save: (BodyLog) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) { Text(label("Log weight or total expenditure", "Въведи тегло или общ енергиен разход")) }
    if (!expanded) return
    var weight by remember(log) { mutableStateOf(log?.weight?.toString().orEmpty()) }
    var expenditure by remember(log) { mutableStateOf(log?.totalExpenditure?.toString().orEmpty()) }
    Field(weight, label("Weight (kg)", "Тегло (kg)")) { weight = it.take(10) }
    Field(expenditure, label("Total daily expenditure (kcal)", "Общ дневен енергиен разход (kcal)")) { expenditure = it.take(10) }
    Text(label("Include exercise in the total only once. Garmin's daily total takes precedence when available.",
        "Включи тренировките в общия разход само веднъж. При налични данни се използва дневната сума от Garmin."))
    val draft = runCatching {
        BodyLog(weight.takeUnless(String::isBlank)?.replace(',', '.')?.toDouble(),
            expenditure.takeUnless(String::isBlank)?.replace(',', '.')?.toDouble())
    }.getOrNull()
    Button(enabled = draft != null, onClick = { draft?.let(save) }) { Text(label("Save daily values", "Запази дневните стойности")) }
}
