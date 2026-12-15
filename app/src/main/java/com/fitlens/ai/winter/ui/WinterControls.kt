package com.fitlens.ai.winter.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.platform.LocalConfiguration
import com.fitlens.ai.winter.domain.*

@Composable
internal fun label(en: String, bg: String): String =
    if (LocalConfiguration.current.locales[0].language == "bg") bg else en

@Composable
internal fun <T> Choice(value: T, values: List<T>, title: String, display: @Composable (T) -> String, onChange: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        OutlinedButton(onClick = { open = true }) { Text("$title · " + display(value)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            values.forEach { item ->
                DropdownMenuItem(text = { Text(display(item)) }, onClick = { onChange(item); open = false })
            }
        }
    }
}

@Composable
internal fun Field(value: String, title: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(title) })
}

@Composable
internal fun Toggle(title: String, checked: Boolean, change: (Boolean) -> Unit) {
    TextButton(onClick = { change(!checked) }) { Text((if (checked) "✓ " else "○ ") + title) }
}

@Composable
internal fun sportName(sport: Sport): String = when (sport) {
    Sport.TRAIL -> label("Trail run", "Планинско бягане")
    Sport.WINTER_TRAIL -> label("Winter trail run", "Зимно планинско бягане")
    Sport.PARK_RUN -> label("Park run", "Бягане в парк")
    Sport.HIKE -> label("Hike", "Преход")
    Sport.WALK -> label("Brisk walk", "Бързо ходене")
    Sport.SWIM -> label("Swimming", "Плуване")
    Sport.CYCLE -> label("Cycling", "Колоездене")
    Sport.INDOOR_CYCLE -> label("Indoor cycling", "Велоергометър")
    Sport.ALPINE_SKI -> label("Alpine skiing", "Алпийски ски")
    Sport.SKI_TOUR -> label("Ski touring", "Ски туринг")
    Sport.STRENGTH -> label("Strength", "Силова тренировка")
    Sport.CALISTHENICS -> label("Bodyweight", "Със собствено тегло")
    Sport.BANDS -> label("Resistance bands", "Тренировка с ластици")
    Sport.HIIT -> "HIIT"
    Sport.MOBILITY -> label("Mobility", "Мобилност")
    Sport.RECOVERY -> label("Recovery", "Възстановяване")
    Sport.REST -> label("Rest", "Почивка")
}

@Composable
internal fun intensityName(value: Intensity): String = when (value) {
    Intensity.EASY -> label("Easy", "Лека")
    Intensity.MODERATE -> label("Moderate", "Умерена")
    Intensity.HARD -> label("Hard", "Висока")
}

@Composable
internal fun equipmentName(value: Equipment): String = when (value) {
    Equipment.SHOES -> label("Shoes", "Обувки")
    Equipment.POOL -> label("Pool", "Басейн")
    Equipment.BIKE -> label("Bike", "Велосипед")
    Equipment.TRAINER -> label("Indoor bike", "Велоергометър")
    Equipment.SKIS -> label("Skis", "Ски")
    Equipment.SUPPORT -> label("Stable high support", "Стабилна висока опора")
    Equipment.BANDS -> label("Bands", "Ластици")
}

@Composable
internal fun statusName(value: Status): String = when (value) {
    Status.PLANNED -> label("Planned", "Планирана")
    Status.COMPLETED -> label("Completed", "Изпълнена")
    Status.SKIPPED -> label("Skipped", "Пропусната")
    Status.REPLACED -> label("Replaced", "Заменена")
}
