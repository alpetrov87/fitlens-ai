package com.fitlens.ai.winter.domain

import java.time.LocalDate

internal enum class WeekChange { ADD, IDENTICAL, KEEP, REPLACE_ALLOWED }

internal data class WeekReview(
    val import: WeeklyImport,
    val existing: Map<LocalDate, Session>,
    val existingInfo: WeekInfo?,
    val homeLimit: Int,
    val changes: Map<LocalDate, WeekChange>,
)

private fun Session.publicFields(): List<Any?> =
    listOf(sport, title, duration, intensity, mode, notes, templateHint, alternative, timezone)

internal fun reviewWeek(plan: WinterPlan, incoming: WeeklyImport, today: LocalDate): WeekReview {
    val rows = plan.sessions.filterKeys { it in incoming.monday..incoming.monday.plusDays(6) }
    val differences = incoming.days.associate { day ->
        val old = rows[day.date]
        day.date to when {
            old == null -> WeekChange.ADD
            old.publicFields() == day.publicFields() -> WeekChange.IDENTICAL
            day.date > today && old.activityId == null && old.status in setOf(Status.PLANNED, Status.REPLACED) -> WeekChange.REPLACE_ALLOWED
            else -> WeekChange.KEEP
        }
    }
    return WeekReview(incoming, rows, plan.weeks[incoming.monday], plan.settings.maxMinutes, differences)
}

internal class WeekChanged : IllegalStateException("Plan changed since preview")

internal fun confirmWeek(plan: WinterPlan, preview: WeekReview, today: LocalDate, replace: Set<LocalDate>): WinterPlan {
    if (reviewWeek(plan, preview.import, today) != preview) throw WeekChanged()
    require(preview.import.days.all { it.withinHomeLimit(plan.settings) })
    require(replace.all { preview.changes[it] == WeekChange.REPLACE_ALLOWED })
    val updated = preview.import.days.filter { preview.changes[it.date] == WeekChange.ADD || it.date in replace }
    return plan.copy(sessions = plan.sessions + updated.associate { day ->
        day.date to day.copy(ignoredActivityIds = preview.existing[day.date]?.ignoredActivityIds.orEmpty())
    },
        weeks = plan.weeks + (preview.import.monday to preview.import.info))
}
