package com.fitlens.ai.archive

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import com.fitlens.ai.R
import kotlinx.coroutines.*

@Composable
internal fun PairDevice(session: ArchiveSession) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text(stringResource(R.string.pair_device)) }
    if (open) PairDeviceDialog(session) { open = false }
}

@Composable
private fun PairDeviceDialog(session: ArchiveSession, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var origin by remember { mutableStateOf("") }
    var zone by remember { mutableStateOf("Europe/Sofia") }
    var account by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<ReaderPairing?>(null) }
    var cipher by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<Status?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(pending) {
        if (pending != null) {
            delay(300_000)
            pending = null
            cipher = null
            status = Status.INVALID
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val request = pending?.request
        if (uri != null && request != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(request.toByteArray()) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = Status.INVALID }
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && pending != null) scope.launch {
            cipher = null
            try {
                cipher = withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        val buffer = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(1024)
                        while (true) {
                            val count = input.read(chunk)
                            if (count < 0) break
                            require(buffer.size() + count <= 16000)
                            buffer.write(chunk, 0, count)
                        }
                        buffer.toString("UTF-8").trim().also {
                            require(it.matches(Regex("[A-Za-z0-9_.-]+")))
                        }
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = Status.INVALID }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(stringResource(R.string.pair_device)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                status?.let { Text(stringArrayResource(R.array.archive_status)[it.ordinal]) }
                if (busy) LinearProgressIndicator()
                val request = pending
                if (request == null) {
                    Text(stringResource(R.string.archive_vpn))
                    OutlinedTextField(origin, { if (it.length <= 512) origin = it }, label = { Text(stringResource(R.string.archive_origin)) })
                    OutlinedTextField(zone, { if (it.length <= 80) zone = it }, label = { Text(stringResource(R.string.archive_zone)) })
                    OutlinedTextField(account, { if (it.length <= 80) account = it }, label = { Text(stringResource(R.string.pair_account)) })
                } else {
                    Text(stringResource(R.string.pair_verify))
                    Text(request.fingerprint)
                    TextButton(onClick = { export.launch("bair-pair-request.json") }, enabled = !busy) {
                        Text(stringResource(R.string.pair_export))
                    }
                    TextButton(onClick = { import.launch(arrayOf("application/octet-stream", "text/plain")) }, enabled = !busy) {
                        Text(stringResource(R.string.pair_import))
                    }
                    cipher?.let { Text(pairingFingerprint(it.toByteArray())) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && (pending == null || cipher != null), onClick = {
                val request = pending
                val response = cipher
                busy = true
                status = null
                scope.launch {
                    try {
                        if (request == null) {
                            pending = withContext(Dispatchers.Default) { ReaderPairing(origin.trim(), zone.trim(), account.trim()) }
                        } else if (response != null) {
                            status = session.validatePairing(request::active) { request.open(response) }
                            if (status == Status.OK) {
                                request.consume()
                                close()
                            }
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { status = Status.INVALID }
                    finally { busy = false }
                }
            }) { Text(stringResource(if (pending == null) R.string.pair_generate else R.string.pair_confirm)) }
        },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text(stringResource(R.string.ui_014)) } },
    )
}
