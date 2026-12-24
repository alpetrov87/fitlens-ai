package com.fitlens.ai.winter.domain

import java.time.LocalDate

internal enum class WeekChange { ADD, IDENTICAL, KEEP, REPLACE_ALLOWED }

internal enum class WeekProtection { PAST, LINKED, COMPLETED, SKIPPED }

internal data class WeekImportCounts(val added: Int, val replaced: Int, val kept: Int)

internal data class WeekReview(
    val import: WeeklyImport,
    val existing: Map<LocalDate, Session>,
    val existingInfo: WeekInfo?,
    val homeLimit: Int,
    val changes: Map<LocalDate, WeekChange>,
    val protected: Map<LocalDate, WeekProtection>,
) {
    val eligibleDates: Set<LocalDate> get() = changes.filterValues { it == WeekChange.REPLACE_ALLOWED }.keys

    fun counts(replacements: Set<LocalDate>): WeekImportCounts {
        val added = changes.count { it.value == WeekChange.ADD }
        val replaced = replacements.count { it in eligibleDates }
        return WeekImportCounts(added, replaced, changes.size - added - replaced)
    }

    fun changedDates(replacements: Set<LocalDate>): Set<LocalDate> =
        changes.filterValues { it == WeekChange.ADD }.keys + eligibleDates.intersect(replacements)
}

private fun Session.publicFields(): List<Any?> =
    listOf(sport, title, duration, intensity, mode, notes, templateHint, alternative, timezone)

internal fun reviewWeek(plan: WinterPlan, incoming: WeeklyImport, today: LocalDate): WeekReview {
    val rows = plan.sessions.filterKeys { it in incoming.monday..incoming.monday.plusDays(6) }
    val protected = rows.mapNotNull { (date, session) ->
        val reason = when {
            session.activityId != null || session.followUpId != null -> WeekProtection.LINKED
            session.status == Status.COMPLETED -> WeekProtection.COMPLETED
            session.status == Status.SKIPPED -> WeekProtection.SKIPPED
            date < today -> WeekProtection.PAST
            else -> null
        }
        reason?.let { date to it }
    }.toMap()
    val differences = incoming.days.associate { day ->
        val old = rows[day.date]
        day.date to when {
            old == null -> WeekChange.ADD
            old.publicFields() == day.publicFields() -> WeekChange.IDENTICAL
            day.date !in protected -> WeekChange.REPLACE_ALLOWED
            else -> WeekChange.KEEP
        }
    }
    return WeekReview(incoming, rows, plan.weeks[incoming.monday], plan.settings.maxMinutes, differences, protected)
}

internal class WeekChanged : IllegalStateException("Plan changed since preview")

internal fun confirmWeek(plan: WinterPlan, preview: WeekReview, today: LocalDate, replace: Set<LocalDate>): WinterPlan {
    if (reviewWeek(plan, preview.import, today) != preview) throw WeekChanged()
    require(preview.import.days.all { it.withinHomeLimit(plan.settings) })
    require(preview.eligibleDates.containsAll(replace))
    val changed = preview.changedDates(replace)
    val updated = preview.import.days.filter { it.date in changed }
    return plan.copy(sessions = plan.sessions + updated.associate { day ->
        day.date to day.copy(ignoredActivityIds = preview.existing[day.date]?.ignoredActivityIds.orEmpty())
    },
        weeks = plan.weeks + (preview.import.monday to preview.import.info))
}
