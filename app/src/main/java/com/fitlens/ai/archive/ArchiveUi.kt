package com.fitlens.ai.archive

import kotlinx.coroutines.launch
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fitlens.ai.R
import com.fitlens.ai.winter.ui.PeriodSelector
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun Instant.display() = runCatching {
    DateTimeFormatter.ofPattern("d MMM HH:mm").withZone(ZoneId.systemDefault()).format(this)
}.getOrDefault(toString())

@Composable
private fun StatusLine(state: ArchiveState) {
    if (state.configured) {
        Text(stringResource(if (state.requireVpn) R.string.archive_vpn else R.string.archive_https))
    }
    Text(if (state.status == Status.OK && state.result?.data?.live == LiveCapabilities.Unavailable)
        stringResource(R.string.archive_live_unavailable)
    else stringArrayResource(R.array.archive_status)[state.status.ordinal])
    if (state.status == Status.VPN || state.requireVpn && state.status == Status.NETWORK) {
        val context = LocalContext.current
        TextButton(onClick = {
            try {
                context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
            } catch (_: android.content.ActivityNotFoundException) {
                context.startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }) { Text(stringResource(R.string.archive_vpn_settings)) }
    }
    state.last?.let { Text(stringResource(R.string.archive_last, it.display())) }
    state.until?.takeIf { it > Instant.now() }?.let { Text(stringResource(R.string.archive_retry, it.display())) }
    if (state.status == Status.BUSY) LinearProgressIndicator(Modifier.fillMaxWidth())
}

@Composable
internal fun ArchiveSettings() {
    val session = viewModel<ArchiveViewModel>().session
    val state by session.state.collectAsStateWithLifecycle()
    var requireVpn by remember { mutableStateOf(true) }
    var origin by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var zone by remember { mutableStateOf("Europe/Sofia") }
    var invalid by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.archive_name), style = MaterialTheme.typography.titleMedium)
            StatusLine(state)
            val context = LocalContext.current.applicationContext
            val scope = rememberCoroutineScope()
            var advanced by remember { mutableStateOf(false) }
            var code by remember { mutableStateOf("") }
            var server by remember(state.configured) { mutableStateOf(session.origin) }
            var outcome by remember { mutableStateOf<Status?>(null) }
            var diagnostic by remember { mutableStateOf<Diagnostic?>(null) }
            var sending by remember { mutableStateOf(false) }
            if (!advanced) {
                Text("Свържи сървър", style = MaterialTheme.typography.titleLarge)
                Text("Включете VPN и изпълнете bair-pair issue на сървъра.")
                OutlinedTextField(server, { if (it.length <= 512) server = it }, singleLine = true,
                    enabled = !sending, label = { Text(stringResource(R.string.archive_origin)) })
                ReaderField("Код · XXXX-XXXX-XXXX", code) { code = if (it.length <= 14) it else "" }
                Button(enabled = !sending && state.status != Status.BUSY && code.isNotEmpty(), onClick = {
                    val address = server.trim()
                    val secret = code
                    code = ""
                    sending = true
                    outcome = null
                    diagnostic = null
                    scope.launch {
                        try {
                            outcome = session.validatePairing({ true }) {
                                ArchiveClient(currentVpn = OwnerVpn(context)::current).redeem(address, secret)
                            }
                            diagnostic = session.pairingDiagnostic
                        } finally { sending = false }
                    }
                }) { Text(if (sending) "Свързване…" else "Свържи") }
            }
            outcome?.let {
                Text(stringArrayResource(R.array.archive_status)[it.ordinal])
                diagnostic?.let { detail ->
                    val label = stringArrayResource(R.array.pair_stages)[detail.stage.ordinal]
                    Text(label + (detail.http?.let { code -> " · HTTP $code" } ?: ""),
                        style = MaterialTheme.typography.bodySmall)
                }
                if (!advanced && it !in listOf(Status.OK, Status.UNSUPPORTED, Status.BUSY))
                    Text(stringResource(R.string.pair_retry_new))
            }
            TextButton(enabled = !sending, onClick = { code = ""; diagnostic = null; outcome = null; advanced = !advanced }) {
                Text(if (advanced) "Назад" else "Разширени")
            }
            if (advanced) {
                PairDevice(session)
                if (state.configured) {
                    Text(stringResource(R.string.archive_change))
                    TextButton(onClick = { session.refresh(test = true) }, enabled = state.status != Status.BUSY) {
                        Text(stringResource(R.string.archive_test))
                    }
                } else if (state.status != Status.BUSY) {
                    PeriodSelector(listOf(true, false), requireVpn, {
                        stringResource(if (it) R.string.archive_vpn else R.string.archive_https)
                    }) { requireVpn = it }
                    Text(stringResource(if (requireVpn) R.string.archive_vpn_hint else R.string.archive_hint))
                    OutlinedTextField(origin, { if (it.length <= 512) origin = it }, singleLine = true,
                        label = { Text(stringResource(R.string.archive_origin)) })
                    ReaderField(stringResource(R.string.archive_token), token) { token = it }
                    OutlinedTextField(zone, { if (it.length <= 80) zone = it }, singleLine = true,
                        label = { Text(stringResource(R.string.archive_zone)) })
                    if (invalid) Text(stringResource(R.string.archive_bad), color = MaterialTheme.colorScheme.error)
                    Button(onClick = {
                        val next = runCatching { Connection(origin.trim(), token.trim(), zone.trim(), requireVpn) }.getOrNull()
                        invalid = next == null
                        if (next != null) {
                            origin = ""
                            token = ""
                            scope.launch { outcome = session.validatePairing({ true }) { next } }
                        }
                    }) { Text(stringResource(R.string.archive_connect)) }
                }
            }
            if (state.configured || state.status == Status.STORAGE) {
                TextButton(onClick = { session.configure(null) }) { Text(stringResource(R.string.archive_disconnect)) }
            }
        }
    }
}

@Composable
private fun summaryText(result: Retrieved, offline: Boolean): String {
    val a = result.data
    val w = a.window
    val names = stringArrayResource(R.array.archive_sports)
    val unknown = stringResource(R.string.archive_unknown)
    val units = stringArrayResource(R.array.archive_units)
    val labels = stringArrayResource(R.array.archive_labels)
    val header = stringResource(R.string.archive_header, w.start, w.end, w.zone.id)
    val coverage = stringResource(R.string.archive_coverage, a.activities, a.wellness, w.days)
    val quality = stringResource(when {
        a.activities == 0 && a.wellness == 0 -> R.string.archive_empty
        a.activities < w.days || a.wellness < w.days -> R.string.archive_partial
        else -> R.string.archive_complete
    })
    val evidence = stringResource(R.string.archive_evidence, a.latest?.toString() ?: unknown, result.at.display())
    val warning = if (offline) stringResource(R.string.archive_offline) else ""
    val samples = stringResource(R.string.archive_samples)
    val unsupportedKeys = (a.live as? LiveCapabilities.Available)?.unsupported.orEmpty()
    val unsupported = listOf("sleep_seconds", "hrv_ms", "rhr_bpm").mapIndexedNotNull { i, key ->
        if (key in unsupportedKeys) labels[i + 3] else null
    }
    val notice = stringResource(R.string.archive_unsupported, unsupported.joinToString())
    fun format(m: Measure, index: Int, divisor: Double = 1.0): String {
        val value = m.value?.let { "%.2f".format(it / divisor) + " " + units[index] } ?: unknown
        return "${labels[index]} $value (${m.valid}/${m.valid + m.missing})"
    }
    fun totals(name: String, t: Totals) = "$name · ${labels[6]} ${t.count ?: unknown}\n" +
        listOf(format(t.timer, 0, 60.0), format(t.distance, 1, 1000.0), format(t.ascent, 2)).joinToString(" · ")
    return buildString {
        appendLine(header)
        if (offline) appendLine(warning)
        appendLine("$quality · $coverage")
        appendLine(evidence)
        appendLine(samples)
        if (unsupported.isNotEmpty()) appendLine(notice)
        appendLine(totals(labels[7], a.overall))
        a.groups.forEach { (key, row) -> appendLine(totals(names[sports.indexOf(key)], row)) }
        append(listOf(format(a.sleep, 3, 3600.0), format(a.hrv, 4), format(a.rhr, 5)).joinToString(" · "))
    }
}

// Both entry points share the activity-scoped selection, request and cache.
@Composable
internal fun ArchivePanel(compact: Boolean = false): String? {
    val session = viewModel<ArchiveViewModel>().session
    val state by session.state.collectAsStateWithLifecycle()
    if (!state.configured) {
        if (state.status == Status.AUTH || state.selected) {
            StatusLine(state)
            if (state.selected) {
                TextButton(onClick = { session.select(false) }) { Text(stringResource(R.string.archive_local)) }
                return ""
            }
        }
        return null
    }
    PeriodSelector(listOf(false, true), state.selected, {
        stringResource(if (it) R.string.archive_name else R.string.archive_local)
    }) { session.select(it) }
    if (!state.selected) return null
    PeriodSelector(listOf(7, 28, 90), state.days, { stringResource(R.string.archive_days, it) }) {
        session.refresh(it)
    }
    if (!compact) StatusLine(state)
    if (!compact) OutlinedButton(onClick = { session.refresh() }, enabled = state.status != Status.BUSY) {
        Text(stringResource(R.string.archive_refresh))
    }
    val result = state.result ?: return ""
    val text = summaryText(result, state.status != Status.OK)
    val names = stringArrayResource(R.array.archive_sports)
    val a = result.data
    if (compact) com.fitlens.ai.ui.TrainingTotals(a.overall.timer.value, a.overall.count, a.overall.distance.value)
    com.fitlens.ai.ui.SportDistribution(result.data.groups.toSortedMap().map { (sport, totals) ->
        names[sports.indexOf(sport)] to totals.timer.value?.div(60)
    })
    if (compact) {
        if (state.status == Status.OK && a.live == LiveCapabilities.Unavailable)
            Text(stringResource(R.string.archive_live_unavailable), style = MaterialTheme.typography.labelSmall)
        val period = DateTimeFormatter.ofPattern("d MMM")
        Text("bAIr · ${a.window.start.format(period)} – ${a.window.end.format(period)}", style = MaterialTheme.typography.labelSmall)
        Text(stringResource(R.string.archive_last, result.at.display()), style = MaterialTheme.typography.labelSmall)
        Text(stringResource(R.string.archive_coverage, a.activities, a.wellness, a.window.days),
            style = MaterialTheme.typography.labelSmall)
    } else Text(text, style = MaterialTheme.typography.bodyMedium)
    return text
}

@Composable
internal fun archivePrefix(): String {
    val state by viewModel<ArchiveViewModel>().session.state.collectAsStateWithLifecycle()
    val result = state.result ?: return ""
    if (!state.selected) return ""
    return summaryText(result, state.status != Status.OK) + "\n\n" + stringResource(R.string.archive_context) + "\n"
}
