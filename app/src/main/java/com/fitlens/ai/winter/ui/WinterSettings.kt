package com.fitlens.ai.winter.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.Alignment
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fitlens.ai.winter.domain.*
import java.time.ZonedDateTime

private enum class SettingsGroup { MODE, GOALS, SPORTS, TIME, EQUIPMENT, RESTRICTIONS, BODY, ADVANCED, WEEK, WEATHER }

@Composable
internal fun WinterSettings(plan: WinterPlan, now: ZonedDateTime, save: ((AdaptiveData) -> AdaptiveData) -> Unit,
    seasonal: (Settings) -> Unit, expenditure: (BodyLog) -> Unit, exit: () -> Unit = {}) {
    var selected by rememberSaveable { mutableStateOf<SettingsGroup?>(null) }
    BackHandler(enabled = selected != null) { selected = null }
    val p = plan.adaptive.profile
    val fallback = label("Not set", "Няма настройка")
    val profileSave: (TrainingProfile) -> Unit = { updated -> save { it.copy(profile = updated) } }
    val active = selected
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { if (active == null) exit() else selected = null }) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, label("Back", "Назад"))
        }
        Text(if (active == null) winterTitle(WinterRoute.SETTINGS) else settingsTitle(active), style = MaterialTheme.typography.titleLarge)
    }
    if (active == null) {
        SettingsGroup.entries.forEach { group ->
            val summary = when (group) {
                SettingsGroup.MODE -> modeName(p.mode)
                SettingsGroup.GOALS -> p.primary.ifBlank { fallback }
                SettingsGroup.SPORTS -> p.preferred.size.toString()
                SettingsGroup.TIME -> "${p.maxMinutes} min · ${p.frequency}/7"
                SettingsGroup.EQUIPMENT -> plan.settings.equipment.size.toString()
                SettingsGroup.RESTRICTIONS -> p.excluded.ifBlank { p.temporary.ifBlank { fallback } }
                SettingsGroup.BODY -> plan.adaptive.bodyTarget.weight?.let { "$it kg" } ?: fallback
                SettingsGroup.ADVANCED -> "TE ${p.hardEffect} · ${p.minimumSleep} min"
                SettingsGroup.WEEK -> "${plan.settings.weekly.size}/7"
                SettingsGroup.WEATHER -> plan.settings.city.ifBlank { fallback }
            }
            ListItem(headlineContent = { Text(settingsTitle(group)) }, supportingContent = { Text(summary) },
                trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { selected = group })
            HorizontalDivider()
        }
        return
    }
    when (active) {
        SettingsGroup.MODE -> {
            TrainingProfileEditor(p, ProfileSection.MODE, profileSave)
            SettingsEditor(plan.settings, SeasonSection.MODE, seasonal)
        }
        SettingsGroup.GOALS -> TrainingProfileEditor(p, ProfileSection.GOALS, profileSave)
        SettingsGroup.SPORTS -> TrainingProfileEditor(p, ProfileSection.SPORTS, profileSave)
        SettingsGroup.TIME -> {
            TrainingProfileEditor(p, ProfileSection.TIME, profileSave)
            SettingsEditor(plan.settings, SeasonSection.TIME, seasonal)
        }
        SettingsGroup.EQUIPMENT -> SettingsEditor(plan.settings, SeasonSection.EQUIPMENT, seasonal)
        SettingsGroup.RESTRICTIONS -> {
            TrainingProfileEditor(p, ProfileSection.RESTRICTIONS, profileSave)
            SettingsEditor(plan.settings, SeasonSection.RESTRICTIONS, seasonal)
        }
        SettingsGroup.BODY -> {
            BodySettings(plan, save)
            BodyLogEditor(plan.bodyLogs[now.toLocalDate()], expenditure)
        }
        SettingsGroup.ADVANCED -> TrainingProfileEditor(p, ProfileSection.ADVANCED, profileSave)
        SettingsGroup.WEEK -> SettingsEditor(plan.settings, SeasonSection.WEEK, seasonal)
        SettingsGroup.WEATHER -> SettingsEditor(plan.settings, SeasonSection.WEATHER, seasonal)
    }
}

@Composable
private fun settingsTitle(group: SettingsGroup): String = when (group) {
    SettingsGroup.MODE -> label("Training mode", "Тренировъчен режим")
    SettingsGroup.GOALS -> label("Goals", "Цели")
    SettingsGroup.SPORTS -> label("Preferred sports", "Предпочитани спортове")
    SettingsGroup.TIME -> label("Available time", "Свободно време")
    SettingsGroup.EQUIPMENT -> label("Equipment", "Оборудване")
    SettingsGroup.RESTRICTIONS -> label("Restrictions", "Ограничения")
    SettingsGroup.BODY -> label("Body measurements and goals", "Телесни измервания и цели")
    SettingsGroup.ADVANCED -> label("Advanced algorithm settings", "Разширени настройки")
    SettingsGroup.WEEK -> label("Weekly defaults", "Седмични настройки")
    SettingsGroup.WEATHER -> label("Weather locations", "Метеорологични локации")
}
