package com.fitlens.ai.archive

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Instant
import java.time.LocalDate

internal data class Retrieved(val data: Archive, val at: Instant)
internal data class ArchiveState(
    val configured: Boolean = false,
    val requireVpn: Boolean = false,
    val selected: Boolean = false,
    val days: Int = 7,
    val status: Status = Status.OFF,
    val result: Retrieved? = null,
    val last: Instant? = null,
    val until: Instant? = null,
)

// Main-thread ownership. Replacing the session discards the entire generation of cache keys.
internal class ArchiveSession(
    private val scope: CoroutineScope,
    private val store: Credentials,
    private val load: suspend (Connection, Window, Boolean) -> Archive,
) {
    val state = MutableStateFlow(ArchiveState(status = Status.BUSY))
    var pairingDiagnostic: Diagnostic? = null
        private set
    private var connection: Connection? = null
    private var request: Job? = null
    private var generation = 0L
    private val cache = mutableMapOf<Window, Retrieved>()
    private var live: LiveCapabilities? = null
    private var writing = true

    init {
        scope.launch {
            try {
                connection = withContext(Dispatchers.IO) { store.read() }
                state.value = connection?.let { saved ->
                    val expired = saved.deadline?.let { it <= Instant.now() } == true
                    ArchiveState(true, requireVpn = saved.requireVpn, status = if (expired) Status.EXPIRED else Status.READY)
                } ?: ArchiveState()
            } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) {
                state.value = ArchiveState(status = Status.STORAGE)
            } finally { writing = false }
        }
    }

    fun configure(next: Connection?, status: Status = Status.OFF) {
        if (writing) return
        writing = true
        generation++
        request?.cancel()
        connection = null
        cache.clear()
        live = null
        val until = state.value.until
        val keepSelection = status == Status.AUTH && state.value.selected
        state.value = ArchiveState(selected = keepSelection, status = Status.BUSY, until = until)
        scope.launch {
            try {
                withContext(Dispatchers.IO) { store.write(next) }
                connection = next
                state.value = ArchiveState(next != null, requireVpn = next?.requireVpn == true, selected = keepSelection,
                    status = if (next == null) status else Status.READY, until = until)
            } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) {
                state.value = ArchiveState(status = Status.STORAGE, until = until)
            } finally { writing = false }
            if (connection != null) refresh(test = true)
        }
    }

    suspend fun validatePairing(active: () -> Boolean, decode: suspend () -> Connection): Status {
        if (writing) return Status.BUSY
        pairingDiagnostic = null
        if (state.value.until?.isAfter(Instant.now()) == true) return Status.LIMITED
        writing = true
        generation++
        request?.cancel()
        if (state.value.status == Status.BUSY) state.value = state.value.copy(status = Status.READY)
        var stage = Stage.INPUT
        try {
            val next = withContext(Dispatchers.IO) { decode() }
            next.checkCommit()
            stage = Stage.CAPABILITIES
            val window = Window(state.value.days, LocalDate.now(next.zone).minusDays(1), next.zone)
            val result = withContext(Dispatchers.IO) { load(next, window, true) }
            currentCoroutineContext().ensureActive()
            if (result.live == null) throw Problem(Status.UNAVAILABLE)
            if (!active()) return Status.INVALID
            stage = Stage.STORAGE
            withContext(NonCancellable) {
                withContext(Dispatchers.IO) {
                    require(active())
                    next.checkCommit()
                    try {
                        store.write(next)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (failure: Problem) {
                        throw failure
                    } catch (_: Exception) {
                        throw Problem(Status.STORAGE)
                    }
                }
                connection = next
                cache.clear()
                val fetched = Retrieved(result, Instant.now())
                cache[window] = fetched
                live = result.live
                state.value = ArchiveState(configured = true, selected = true, days = window.days, requireVpn = next.requireVpn, status = Status.OK, result = fetched, last = fetched.at)
            }
            return Status.OK
        } catch (e: CancellationException) {
            throw e
        } catch (e: Problem) {
            pairingDiagnostic = e.diagnostic ?: Diagnostic(if (e.status == Status.VPN) Stage.VPN else stage)
            // A candidate server's rate limit must not block reads from the saved server.
            if (e.until != null && connection == null) state.value = state.value.copy(until = e.until)
            return e.status
        } catch (_: Exception) {
            pairingDiagnostic = Diagnostic(stage)
            return Status.INVALID
        } finally {
            writing = false
        }
    }

    val origin get() = connection?.url?.toString().orEmpty()

    fun select(enabled: Boolean) {
        if (enabled && connection == null) return
        state.value = state.value.copy(selected = enabled)
        if (enabled && state.value.result == null && state.value.status != Status.BUSY) refresh()
    }

    fun refresh(days: Int = state.value.days, test: Boolean = false) {
        if (writing) return
        val c = connection ?: return
        val old = state.value
        if (old.until?.isAfter(Instant.now()) == true) {
            state.value = old.copy(status = Status.LIMITED)
            return
        }
        if (old.status == Status.BUSY && old.days == days) return
        request?.cancel()
        val ticket = ++generation
        val window = Window(days, LocalDate.now(c.zone).minusDays(1), c.zone)
        // Check live state on initial selection or a refresh of the current window.
        val checkLive = test || days == old.days && live !is LiveCapabilities.Available
        state.value = old.copy(days = days, status = Status.BUSY, last = cache[window]?.at, result = cache[window], until = null)
        request = scope.launch {
            try {
                val data = withContext(Dispatchers.IO) { load(c, window, checkLive) }
                if (ticket != generation) return@launch
                if (checkLive) live = data.live
                val result = Retrieved(data.copy(live = live), Instant.now())
                cache.keys.removeAll { it.end != window.end }
                cache[window] = result
                state.value = state.value.copy(status = Status.OK, result = result, last = result.at)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ticket != generation) return@launch
                val status = when (e) {
                    is Problem -> e.status
                    is java.io.IOException -> Status.NETWORK
                    else -> Status.INVALID
                }
                state.value = state.value.copy(status = status, until = (e as? Problem)?.until,
                    result = cache[window])
            }
        }
    }
}

internal class ArchiveViewModel(application: Application) : AndroidViewModel(application) {
    val session = ArchiveSession(viewModelScope, ArchiveStore(application), ArchiveClient(currentVpn = OwnerVpn(application)::current)::load)
}
