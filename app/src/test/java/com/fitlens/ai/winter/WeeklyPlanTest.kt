package com.fitlens.ai.winter

import android.content.ContextWrapper
import android.content.SharedPreferences
import com.fitlens.ai.data.CalendarEventStore
import com.fitlens.ai.data.ChatGptShareReport
import com.fitlens.ai.data.EventDraft
import com.fitlens.ai.data.GarminActivity
import com.fitlens.ai.winter.data.*
import com.fitlens.ai.winter.domain.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class WeeklyPlanTest {
    private val source = checkNotNull(javaClass.getResource("/weekly-plan-2026-12-21.json")).readText()
    private val week = parseWeek(source, Settings())
    private val monday = week.monday
    private val sunday = monday.plusDays(6)
    private val beforeWeek = monday.minusDays(1)

    @Test fun fixtureRoundTripsWithRestRangeAlternativeAndConditionalUnknowns() {
        assertEquals(LocalDate.parse("2026-12-21"), monday)
        assertEquals(LocalDate.parse("2026-12-27"), sunday)
        assertEquals("Europe/Sofia", week.info.timezone)
        assertEquals(MinuteRange(40, 50), week.days.first().duration)
        val rest = week.days[5]
        assertEquals(MinuteRange(0, 0), rest.duration)
        assertEquals(MinuteRange(30, 40), rest.alternative?.duration)
        assertNull(rest.followUp)
        val ski = week.days.last()
        assertEquals(SessionMode.CONDITIONAL, ski.mode)
        assertNull(ski.duration)
        assertNull(ski.intensity)
        assertEquals(week, parseWeek(writeWeek(week).toString(), Settings()))
        val saved = confirmWeek(WinterPlan(), reviewWeek(WinterPlan(), week, beforeWeek), beforeWeek, emptySet())
        assertEquals(saved, readPlan(writePlan(saved).toString()))
        assertEquals(week, parseWeek(writeWeek(exportWeek(saved, monday, "unused", Sport::name, ZoneId.of("UTC"))).toString(), Settings()))
    }

    @Test fun parserRejectsInvalidSchemaDatesFieldsRangesAndText() {
        val changes = listOf(
            "bair.weekly-plan" to "bair.garmin-workout",
            "\"version\": 1" to "\"version\": 2",
            "\"version\": 1" to "\"version\": 1.0",
            "Europe/Sofia" to "+02:00",
            "\"weekStart\": \"2026-12-21\"" to "\"weekStart\": \"2026-12-22\"",
            "\"2026-12-27\"" to "\"2026-12-28\"",
            "2026-12-27" to "2026-12-26",
            "2026-12-27" to "2026-02-29",
            "\"min\": 40" to "\"min\": 40.1",
            "\"max\": 50" to "\"max\": 601",
            "\"max\": 50" to "\"max\": -1",
            "\"max\": 50" to "\"max\": 39",
            "\"sport\": \"SWIM\"" to "\"sport\": \"STRENGTH\", \"activityId\": 5",
            "\"mode\": \"CONDITIONAL\"" to "\"mode\": \"MAYBE\"",
            "\"EASY\"" to "\"UNKNOWN\"",
            "\"min\": 0" to "\"min\": 1",
            "\"templateHint\": \"bair-winter-a\"" to "\"password\": \"example\"",
            "\"PLANNED\"" to "\"PLANNED\", \"status\": \"COMPLETED\"",
            "Коледна тренировъчна седмица" to "https://example.com/plan",
            "Плуване" to "x".repeat(121),
            "Без плуване." to "y".repeat(40_000),
            "\"mode\": \"PLANNED\"" to "\"mode\": \"PLANNED\", \"mode\": \"PLANNED\"",
        )
        changes.forEach { (from, to) ->
            assertThrows(from, WeeklyPlanError::class.java) { parseWeek(source.replaceFirst(from, to), Settings()) }
        }
        listOf("", "[]", source + " {}", source.dropLast(5), source.replaceFirst("\"schema\"", "schema"),
            source.replaceFirst("\"schema\"", "// comment\n\"schema\""), " ".repeat(WEEK_JSON_LIMIT + 1),
            """{"a":${"[".repeat(15)}0${"]".repeat(15)}}""").forEach { invalid ->
            assertThrows(WeeklyPlanError::class.java) { parseWeek(invalid, Settings()) }
        }
        assertThrows(WeeklyPlanError::class.java) { parseWeek(source, Settings(targetMinutes = 15, maxMinutes = 19)) }
        val invalidAlternative = source.replace("\"PARK_RUN\"", "\"HIIT\"")
        assertThrows(WeeklyPlanError::class.java) { parseWeek(invalidAlternative, Settings()) }
    }

    @Test fun reviewKeepsProtectedSessionsAndRevalidatesChangesUnderTheStoreLock() {
        val prefs = memoryContext()
        val store = WinterStore(prefs.first)
        val past = week.days.first().copy(title = "Existing", status = Status.COMPLETED)
        val planned = week.days[1].copy(title = "Prior HIIT")
        val linked = week.days[2].copy(title = "Linked", activityId = 99)
        store.update { it.copy(sessions = listOf(past, planned, linked).associateBy(Session::date)) }
        val old = store.load()
        val review = reviewWeek(old, week, beforeWeek)
        assertEquals(old, store.load())
        assertEquals(WeekChange.KEEP, review.changes[past.date])
        assertEquals(WeekChange.KEEP, review.changes[linked.date])
        assertEquals(WeekChange.REPLACE_ALLOWED, review.changes[planned.date])
        val keep = confirmWeek(old, review, beforeWeek, emptySet())
        assertEquals(planned, keep.sessions[planned.date])
        val changed = planned.copy(notes = "Edited after preview")
        store.update { it.copy(sessions = it.sessions + (planned.date to changed)) }
        assertThrows(WeekChanged::class.java) { store.update { confirmWeek(it, review, beforeWeek, setOf(planned.date)) } }
        assertEquals(changed, store.load().sessions[planned.date])
        val again = reviewWeek(store.load(), week, beforeWeek)
        val imported = store.update { confirmWeek(it, again, beforeWeek, setOf(planned.date)) }
        assertEquals(past, imported.sessions[past.date])
        assertEquals(linked, imported.sessions[linked.date])
        assertEquals(week.days[1], imported.sessions[planned.date])
        assertEquals(imported, store.update { confirmWeek(it, reviewWeek(it, week, beforeWeek), beforeWeek, emptySet()) })
    }

    @Test fun bulkSelectionIncludesTodayAndFutureButKeepsProtectedSessions() {
        val today = monday.plusDays(1)
        val past = week.days[0].copy(title = "Earlier")
        val todaySession = week.days[1].copy(title = "Earlier HIIT")
        val linked = week.days[2].copy(title = "Linked swim", activityId = 32)
        val completed = week.days[3].copy(title = "Completed strength", status = Status.COMPLETED)
        val skipped = week.days[4].copy(title = "Skipped walk", status = Status.SKIPPED)
        val future = week.days[5].copy(title = "Prior rest", status = Status.REPLACED)
        val store = WinterStore(memoryContext().first)
        val plan = store.update {
            it.copy(sessions = listOf(past, todaySession, linked, completed, skipped, future).associateBy(Session::date))
        }
        val review = reviewWeek(plan, week, today)
        assertEquals(setOf(today, future.date), review.eligibleDates)
        assertEquals(mapOf(past.date to WeekProtection.PAST, linked.date to WeekProtection.LINKED,
            completed.date to WeekProtection.COMPLETED, skipped.date to WeekProtection.SKIPPED), review.protected)
        assertEquals(WeekImportCounts(1, 2, 4), review.counts(review.eligibleDates))
        assertEquals(WeekImportCounts(1, 0, 6), review.counts(emptySet()))
        assertEquals(plan, store.load())
        val clear = confirmWeek(plan, review, today, emptySet())
        assertEquals(plan.sessions, clear.sessions - sunday)
        assertThrows(WeekChanged::class.java) {
            store.update { confirmWeek(it, review, today.plusDays(1), review.eligibleDates) }
        }
        val applied = store.update { confirmWeek(it, review, today, review.eligibleDates) }
        assertEquals(week.days[1], applied.sessions[today])
        assertEquals(week.days[5], applied.sessions[future.date])
        for (protected in listOf(past, linked, completed, skipped)) assertEquals(protected, applied.sessions[protected.date])
    }

    @Test fun previewSkipsInvalidDayWithoutInventingRest() {
        val json = writeWeek(week)
        json.getJSONArray("days").getJSONObject(1).put("sport", "INVALID")
        val incoming = parseWeek(json.toString(), Settings(), allowPartial = true)
        assertTrue(incoming.invalid.keys.single().contains(monday.plusDays(1).toString()))
        val plan = WinterPlan()
        val saved = confirmWeek(plan, reviewWeek(plan, incoming, monday), monday, emptySet())
        assertEquals(6, saved.sessions.size)
        assertNull(saved.sessions[monday.plusDays(1)])
    }

    @Test fun dailySyncReconcilesManualAndJsonSwimsWithoutOpeningCalendar() {
        val date = LocalDate.now().minusDays(1)
        val json = parseWeek(source.replaceFirst("SWIM", "SWIMMING").replaceFirst("\"min\": 40", "\"min\": 35")
            .replaceFirst("\"max\": 50", "\"max\": 45"), Settings())
        for (day in listOf(Session(date, Sport.SWIM, 35, maximumMinutes = 45), json.days.first().copy(date = date))) {
            val context = memoryContext().first
            val store = WinterStore(context)
            val metrics = com.fitlens.ai.data.SharedPreferencesImportedMetricsStore(context)
            store.update { it.copy(sessions = mapOf(date to day)) }
            val row = GarminActivity(activityId = 741, name = "Pool Swim", activityTypeKey = "SWIMMING",
                startTimeLocal = "$date 10:00:00", durationSeconds = 36.7 * 60, distanceMeters = 1500.0,
                calories = null, steps = null, averageHeartRate = 135, maxHeartRate = null, elevationGainMeters = null)
            repeat(2) { metrics.replaceGarminActivities(date.toString(), listOf(row, row)) }
            assertEquals(741L, store.load().session(date).activityId)
            val cache = loadGarminMatchCache(context, date)
            assertEquals(1, cache.activities.size)
            store.update { unlinkActivity(it, it.session(date)) }
            metrics.replaceGarminActivities(date.toString(), listOf(row))
            assertNull(store.load().session(date).activityId)
        }
    }

    @Test fun importImmediatelyLinksAnAlreadyCachedSameDayPoolSwimExactlyOnce() {
        val cached = GarminActivity(activityId = 741, name = "Pool swim", activityTypeKey = "lap_swimming",
            startTimeLocal = "${monday} 10:00:00", durationSeconds = 46.0 * 60, distanceMeters = 1500.0,
            calories = null, steps = null, averageHeartRate = 135, maxHeartRate = null, elevationGainMeters = null,
            startTimeGmt = "${monday} 08:00:00")
        val swim = checkNotNull(cached.asWinterActivity())
        val cache = GarminMatchCache(listOf(swim, swim), monday.minusDays(30) to monday, null)
        val store = WinterStore(memoryContext().first)
        val old = week.days.first().copy(title = "Old swim", minutes = 20, maximumMinutes = null)
        val plan = store.update { it.copy(sessions = mapOf(monday to old)) }
        val review = reviewWeek(plan, week, monday)
        assertEquals(setOf(monday), review.eligibleDates)
        assertEquals(old, store.load().sessions[monday])
        val applied = store.update { cache.confirmImport(it, review, monday, review.eligibleDates) }
        assertEquals(741L, applied.sessions[monday]?.activityId)
        assertEquals(week.days.first().title, applied.sessions[monday]?.title)
        assertEquals(Status.COMPLETED, applied.sessions[monday]?.status)
        repeat(2) { assertEquals(applied, store.update { cache.reconcile(it, monday) }) }
        val withoutCoverage = cache.copy(historyWindow = null).confirmImport(plan, review, monday, review.eligibleDates)
        assertNull(withoutCoverage.sessions[monday]?.activityId)
        assertEquals(GarminMatch.Unmatched.HISTORY_UNAVAILABLE,
            reviewGarminMatches(withoutCoverage, cache.activities, null, monday)[monday])
    }

    @Test fun unmatchedReasonComesFromTheSameRulesThatPreventAutoLink() {
        val plan = WinterPlan(sessions = mapOf(monday to week.days.first()))
        val history = monday to monday
        val scenarios = listOf(
            emptyList<RecordedActivity>() to GarminMatch.Unmatched.NO_CANDIDATE,
            listOf(swim(), swim(id = 2)) to GarminMatch.Unmatched.MULTIPLE_CANDIDATES,
            listOf(swim(minutes = 60.0)) to GarminMatch.Unmatched.DURATION_OUTSIDE_TOLERANCE,
            listOf(swim(sport = Sport.WALK)) to GarminMatch.Unmatched.SPORT_MISMATCH,
            listOf(swim(sport = null)) to GarminMatch.Unmatched.SPORT_UNKNOWN,
            listOf(swim(minutes = null)) to GarminMatch.Unmatched.DURATION_UNKNOWN,
        )
        for ((activities, reason) in scenarios) {
            assertEquals(reason, reviewGarminMatches(plan, activities, history, monday)[monday])
            assertEquals(plan, autoMatch(plan, activities, history, monday))
        }
    }

    @Test fun failedCommitRestoresOldPlanAndFailedTransformNeverWrites() {
        val (context, prefs) = memoryContext()
        val store = WinterStore(context)
        val old = store.update { it.copy(settings = it.settings.copy(enabled = true)) }
        val before = prefs.getValue("winter_training").snapshot()
        val review = reviewWeek(old, week, beforeWeek)
        assertThrows(IllegalArgumentException::class.java) {
            store.update { confirmWeek(it, review, beforeWeek, setOf(monday)) }
        }
        assertEquals(before, prefs.getValue("winter_training").snapshot())
        prefs.getValue("winter_training").failNextCommit = true
        assertThrows(IllegalStateException::class.java) { store.update { confirmWeek(it, review, beforeWeek, emptySet()) } }
        assertEquals(old, store.load())
        assertEquals(before, prefs.getValue("winter_training").snapshot())
    }

    @Test fun legacyPlansRetainAllDataAndFixedAmounts() {
        val workout = winterA()
        val scheduled = Session(monday, Sport.STRENGTH, 20, status = Status.REPLACED, activityId = 42,
            replaces = Sport.HIIT, workoutId = workout.id, workoutVersion = workout.version, followUp = Sport.WALK, followUpMinutes = 10)
        val rest = Session(sunday, Sport.REST, 0)
        val old = WinterPlan(Settings(enabled = true), mapOf(monday to scheduled, sunday to rest), listOf(workout),
            mapOf(monday to BodyLog(75.0, 2222.0)), AdaptiveData(archived = setOf("historic")))
        for (schema in 0..2) {
            val encoded = writePlan(old).apply { if (schema == 0) remove("schema") else put("schema", schema) }
            val decoded = readPlan(encoded.toString())
            assertEquals(old, decoded)
            assertEquals(MinuteRange(20, 20), decoded.sessions[monday]?.duration)
            assertEquals(MinuteRange(0, 0), decoded.sessions[sunday]?.duration)
            assertEquals(decoded, readPlan(writePlan(decoded).toString()))
        }
        listOf("4", "\"3\"", "null", "-1").forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) { readPlan("""{"schema":$invalid}""") }
        }
    }

    @Test fun templateAssignmentRequiresExplicitCompatibleRevisionAndRetainsArchivedHistory() {
        val base = winterA()
        val revised = base.copy(version = base.version + 1, name = "My Winter A")
        val imported = week.days[3]
        val plan = WinterPlan(settings = Settings(equipment = setOf(Equipment.SUPPORT)), workouts = listOf(revised), sessions = mapOf(imported.date to imported))
        assertNull(imported.workoutId)
        assertFalse(plan.templateChoices().any { it.id == WINTER_B })
        assertTrue(revised in plan.templateChoices())
        val assigned = imported.copy(workoutId = revised.id, workoutVersion = revised.version)
        val updated = plan.editSession(imported, assigned, imported, false)
        assertEquals(revised, updated.assignedTemplate(assigned))
        val archived = updated.copy(adaptive = updated.adaptive.copy(archived = setOf(revised.id)))
        assertFalse(archived.templateChoices().any { it.id == revised.id })
        assertEquals(revised, archived.assignedTemplate(assigned))
        assertThrows(IllegalArgumentException::class.java) {
            plan.copy(adaptive = archived.adaptive).editSession(imported, assigned, imported, false)
        }
    }

    private fun swim(id: Long = 1, minutes: Double? = 45.0, date: LocalDate = monday, sport: Sport? = Sport.SWIM) =
        RecordedActivity(id, date, sport, minutes?.times(60), null, null, null, null, null)

    @Test fun matchingUsesCoverageRangeUniqueIdsAndSelectedTimezone() {
        val session = week.days.first()
        val plan = WinterPlan(sessions = mapOf(monday to session))
        val history = monday to sunday
        fun matched(vararg rows: RecordedActivity) = autoMatch(plan, rows.toList(), history, sunday).sessions[monday]?.activityId
        assertEquals(1L, matched(swim(), swim()))
        assertEquals(1L, matched(swim(minutes = 35.0)))
        assertEquals(1L, matched(swim(minutes = 55.0)))
        assertNull(matched(swim(minutes = 55.01)))
        assertNull(matched(swim(minutes = 0.0)))
        assertNull(matched(swim(minutes = null)))
        assertNull(matched(swim(), swim(id = 2)))
        assertNull(matched(swim(), swim(id = 2, minutes = null)))
        assertEquals(1L, matched(swim(), swim(id = 2, sport = null)))
        assertNull(matched(swim(sport = Sport.WALK)))
        assertNull(matched(swim(date = beforeWeek)))
        assertEquals(1L, matched(swim(date = beforeWeek).copy(instant = Instant.parse("2026-12-20T22:15:00Z"))))
        assertEquals(plan, autoMatch(plan, listOf(swim()), null, sunday))
        assertEquals(plan, autoMatch(plan, listOf(swim()), history, beforeWeek))
        assertEquals(1L, autoMatch(plan, listOf(swim()), monday.plusDays(1) to sunday, sunday).sessions[monday]?.activityId)
    }

    @Test fun unknownConditionalOptionalRestAndManualStatusRemainDistinct() {
        val sessions = week.days.associateBy(Session::date)
        val plan = WinterPlan(sessions = sessions)
        val history = monday to sunday
        val ski = swim(date = sunday, sport = Sport.ALPINE_SKI)
        val restAlternative = swim(id = 2, date = sunday.minusDays(1), sport = Sport.PARK_RUN)
        assertEquals(plan, autoMatch(plan, listOf(ski, restAlternative), history, sunday))
        assertFalse(compatibleSport(Sport.SKI_TOUR, Sport.ALPINE_SKI))
        assertFalse(compatibleSport(Sport.STRENGTH, Sport.HIIT))
        val skipped = plan.copy(sessions = sessions + (monday to sessions.getValue(monday).copy(status = Status.SKIPPED)))
        assertEquals(skipped, autoMatch(skipped, listOf(swim()), history, sunday))
        val manual = plan.copy(sessions = sessions + (monday to sessions.getValue(monday).copy(status = Status.COMPLETED)))
        assertEquals(manual, autoMatch(manual, listOf(swim()), history, sunday))
        val different = swim(sport = Sport.WALK)
        assertThrows(IllegalArgumentException::class.java) { linkActivity(plan, monday, different.id, listOf(different)) }
        val linked = linkActivity(plan, monday, different.id, listOf(different), allowDifferentSport = true)
        assertEquals(linked, autoMatch(linked, emptyList(), history, sunday))
        val unlinked = unlinkActivity(linked, linked.sessions.getValue(monday))
        val reloaded = readPlan(writePlan(unlinked).toString())
        assertEquals(setOf(different.id), reloaded.sessions[monday]?.ignoredActivityIds)
        assertEquals(reloaded, autoMatch(reloaded, listOf(swim()), history, sunday))
    }

    @Test fun actualRaceStoreSelectionNextRaceAndReportSurvivePlanImportEditMoveDelete() {
        val (context, prefs) = memoryContext()
        val races = CalendarEventStore(context)
        val store = WinterStore(context)
        races.add(EventDraft("First race", monday.toString(), distanceKm = 21.1))
        races.add(EventDraft("Selected race", sunday.toString(), sourceUrl = "https://example.com/race"))
        val before = races.all()
        val selected = before.last().id
        val originalBytes = prefs.getValue("fitlens_calendar").snapshot()
        fun selection() = races.all().firstOrNull { it.id == selected && it.date >= monday.toString() }
        fun next() = races.all().firstOrNull { it.date >= monday.toString() }
        fun report() = ChatGptShareReport.build(emptyList(), emptyList(), selection())
        val expectedReport = report()
        fun assertRaceState() {
            assertEquals(before, races.all())
            assertEquals(before[0], next())
            assertEquals(before[1], selection())
            assertEquals(expectedReport, report())
            assertEquals(originalBytes, prefs.getValue("fitlens_calendar").snapshot())
        }
        val review = reviewWeek(store.load(), week, beforeWeek)
        assertRaceState()
        store.update { confirmWeek(it, review, beforeWeek, emptySet()) }
        assertRaceState()
        val original = store.load().sessions.getValue(monday)
        val moved = original.copy(date = beforeWeek, title = "Moved")
        store.update { it.editSession(original, moved, null, false) }
        assertRaceState()
        store.update { it.deleteSession(moved) }
        assertRaceState()
    }

    @Test fun weeklyReportSeparatesRacesAdherenceAndUnavailableGarminData() {
        val saved = confirmWeek(WinterPlan(), reviewWeek(WinterPlan(), week, beforeWeek), beforeWeek, emptySet())
        val linked = linkActivity(saved, monday, 1, listOf(swim()))
        val report = trainingReport(linked, Signals(activities = listOf(swim())),
            ZonedDateTime.parse("2026-12-27T18:00:00+02:00[Europe/Sofia]"), ReportFormat.COMPACT, bg = false)
        assertTrue(report.contains("Required sessions completed · 1/5"))
        assertTrue(report.contains("Actual · 45.0 min"))
        assertTrue(report.contains("Depending on conditions"))
        assertTrue(report.contains("Optional alternative"))
        assertTrue(report.indexOf("Upcoming races") < report.indexOf("Weekly training plan and adherence"))
        val noCache = trainingReport(linked, Signals(), ZonedDateTime.parse("2026-12-27T18:00:00+02:00[Europe/Sofia]"),
            ReportFormat.COMPACT, bg = false)
        assertTrue(noCache.contains("Garmin activity absent from current import"))
    }

    private class PreferencesContext : ContextWrapper(null) {
        lateinit var stores: MutableMap<String, MemoryPreferences>
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            stores.getOrPut(name, ::MemoryPreferences).preferences
    }

    private fun memoryContext(): Pair<PreferencesContext, MutableMap<String, MemoryPreferences>> {
        // The JVM Android stub throws in ContextWrapper's constructor. No framework methods are used.
        val factoryType = Class.forName("sun.reflect.ReflectionFactory")
        val factory = factoryType.getMethod("getReflectionFactory").invoke(null)
        val constructor = factoryType.getMethod("newConstructorForSerialization", Class::class.java,
            java.lang.reflect.Constructor::class.java).invoke(factory, PreferencesContext::class.java,
            Any::class.java.getDeclaredConstructor()) as java.lang.reflect.Constructor<*>
        val context = constructor.newInstance() as PreferencesContext
        context.stores = mutableMapOf()
        return context to context.stores
    }

    private class MemoryPreferences {
        private val values = mutableMapOf<String, String>()
        var failNextCommit = false
        fun snapshot(): Map<String, String> = values.toMap()
        val preferences: SharedPreferences = proxy(SharedPreferences::class.java) { _, method, args ->
            when (method.name) {
                "contains" -> values.containsKey(args[0])
                "getLong" -> values[args[0]]?.toLong() ?: args[1]
                "getString" -> values[args[0]] ?: args[1]
                "edit" -> editor()
                else -> error("Unexpected call ${method.name}")
            }
        }

        private fun editor(): SharedPreferences.Editor {
            val pending = mutableMapOf<String, String?>()
            return proxy(SharedPreferences.Editor::class.java) { self, method, args ->
                when (method.name) {
                    "putLong" -> { pending[args[0] as String] = args[1].toString(); self }
                    "putString" -> { pending[args[0] as String] = args[1] as String?; self }
                    "commit" -> {
                        pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                        (!failNextCommit).also { failNextCommit = false }
                    }
                    else -> error("Unexpected call ${method.name}")
                }
            }
        }

        private fun <T> proxy(type: Class<T>, call: java.lang.reflect.InvocationHandler): T =
            checkNotNull(type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type), call)))
    }
}
