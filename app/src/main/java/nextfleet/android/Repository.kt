// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

interface Store {
    fun loadState(): AppState
    fun saveState(state: AppState)
    fun loadAccount(): Account?
    fun saveAccount(account: Account?)
}

/** Hält den Zustand der App und bringt Einträge zum Server. */
class Repository(
    private val store: Store,
    private val api: Api,
    /** Plant das Senden, sobald wieder Netz da ist. */
    private val scheduleRetry: () -> Unit,
) {
    private val _state = MutableStateFlow(store.loadState())
    val state: StateFlow<AppState> = _state.asStateFlow()

    private val _account = MutableStateFlow(store.loadAccount())
    val account: StateFlow<Account?> = _account.asStateFlow()

    /** App und WorkManager senden nie gleichzeitig. */
    private val sending = Mutex()

    @Synchronized
    fun update(change: (AppState) -> AppState) {
        val next = change(_state.value)
        // Erst speichern, dann zeigen: Was der Benutzer als erfasst sieht, übersteht einen Absturz.
        store.saveState(next)
        _state.value = next
    }

    /**
     * Übernimmt eine Anmeldung. Wartende Einträge gehören dem bisherigen Konto, deshalb wird ein
     * anderes erst nach dem Abmelden angenommen.
     */
    fun signIn(new: Account): Boolean {
        val old = _account.value
        if (old != null && (old.server.trimEnd('/') != new.server.trimEnd('/') || old.loginName != new.loginName)) return false
        store.saveAccount(new)
        _account.value = new
        update { it.copy(signInExpired = false) }
        if (_state.value.outbox.isNotEmpty()) scheduleRetry()
        return true
    }

    suspend fun signOut() {
        val old = _account.value
        sending.withLock {
            store.saveAccount(null)
            _account.value = null
            update { AppState() }
        }
        // Ohne Netz bleibt das App-Passwort bestehen; es lässt sich in Nextcloud widerrufen.
        if (old != null) {
            try {
                api.revoke(old)
            } catch (_: IOException) {
            } catch (_: ApiException) {
            }
        }
    }

    suspend fun refresh() {
        val account = _account.value ?: return
        val vehicles = guarded(account) { api.vehicles(account) }.filter { it.loggable }.sortedBy { it.title.lowercase() }
        if (_account.value != account) return
        update { state ->
            // Ein Fahrzeug mit laufender Fahrt bleibt, auch wenn der Server es nicht mehr nennt.
            val kept = state.vehicles.filter { old -> vehicles.none { it.uuid == old.uuid } && state.openTrips.any { it.vehicleUuid == old.uuid } }
            val all = vehicles + kept
            state.copy(
                vehicles = all,
                selected = state.selected?.takeIf { s -> all.any { it.uuid == s } } ?: all.singleOrNull()?.uuid,
            )
        }
    }

    /**
     * Legt den Eintrag in die Warteschlange; `alsoChange` gehört zum selben Speichervorgang.
     * Ein nachgetragener älterer Stand senkt den angezeigten nicht; massgebend bleibt der Server.
     */
    fun enqueue(entry: Pending, odo: Long, alsoChange: (AppState) -> AppState = { it }) {
        update { state ->
            alsoChange(state).copy(
                outbox = state.outbox + entry,
                vehicles = state.vehicles.map { if (it.uuid == entry.vehicleUuid) it.copy(odo_value = maxOf(odo, it.odo_value ?: 0)) else it },
            )
        }
        scheduleRetry()
    }

    /**
     * Sendet, was wartet, in der Reihenfolge der Erfassung. Abgelehnte Einträge bleiben mit
     * Begründung liegen; bei Verbindungsfehlern bricht es ab und meldet `false`.
     */
    suspend fun flush(): Boolean = sending.withLock {
        _account.value?.let { sendWaiting(it) } ?: true
    }

    private suspend fun sendWaiting(account: Account): Boolean {
        while (true) {
            val entry = _state.value.outbox.firstOrNull { it.refused == null } ?: return true
            try {
                guarded(account) { api.send(account, entry) }
                update { s -> s.copy(outbox = s.outbox.filter { it.id != entry.id }) }
            } catch (_: IOException) {
                return false
            } catch (e: ApiException) {
                if (e.temporary) return false
                update { s -> s.copy(outbox = s.outbox.map { if (it.id == entry.id) it.copy(refused = e.message) else it }) }
            }
        }
    }

    fun retry(id: String) {
        update { s -> s.copy(outbox = s.outbox.map { if (it.id == id) it.copy(refused = null) else it }) }
        scheduleRetry()
    }

    fun discard(id: String) = update { s -> s.copy(outbox = s.outbox.filter { it.id != id }) }

    private suspend fun <T> guarded(account: Account, call: suspend () -> T): T = try {
        call()
    } catch (e: ApiException) {
        if (e.status == 401 && _account.value == account) update { it.copy(signInExpired = true) }
        throw e
    }

    /** Vergeht von selbst oder mit einer neuen Anmeldung; der Eintrag selbst ist in Ordnung. */
    private val ApiException.temporary: Boolean
        get() = status in 300..399 || status == 401 || status == 408 || status == 423 || status == 429 ||
            status >= 500 || (status == 412 && reason == null)
}
