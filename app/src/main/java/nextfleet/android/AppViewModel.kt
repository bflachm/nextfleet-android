// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.io.IOException

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val api = (app as NextFleetApp).api
    private val repository = (app as NextFleetApp).repository

    val map = (app as NextFleetApp).map
    val state = repository.state
    val account = repository.account

    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()

    /** Die Anmeldung wartet auf die Bestätigung im Browser. */
    private val _signingIn = MutableStateFlow(false)
    val signingIn = _signingIn.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    private var signInJob: Job? = null

    fun signIn(address: String, openBrowser: (String) -> Unit) {
        val server = Api.serverUrl(address, BuildConfig.DEBUG)
        if (server == null) {
            _messages.trySend("Bitte eine gültige https-Adresse eingeben.")
            return
        }
        signInJob?.cancel()
        signInJob = viewModelScope.launch {
            _signingIn.value = true
            try {
                val start = api.startLogin(server)
                openBrowser(start.login)
                val account = awaitLogin { api.pollLogin(server, start.poll) }
                when {
                    account == null -> _messages.send("Die Anmeldung wurde nicht rechtzeitig bestätigt.")
                    !repository.signIn(account) -> _messages.send("Bitte mit demselben Konto anmelden oder zuerst abmelden.")
                    else -> sync()
                }
            } catch (e: ApiException) {
                _messages.send(if (e.status == 404) "Unter dieser Adresse wurde kein Nextcloud gefunden." else e.message.orEmpty())
            } catch (_: IOException) {
                _messages.send("Der Server ist nicht erreichbar.")
            } finally {
                _signingIn.value = false
            }
        }
    }

    /** Fragt bis zum Ablauf des Tokens (20 Minuten); kurze Netzunterbrüche beim App-Wechsel zählen nicht. */
    private suspend fun awaitLogin(poll: suspend () -> Account?): Account? {
        repeat(20 * 60 / 2) {
            delay(2_000)
            try {
                poll()?.let { return it }
            } catch (_: IOException) {
            }
        }
        return null
    }

    fun cancelSignIn() {
        signInJob?.cancel()
        _signingIn.value = false
    }

    fun browserMissing() {
        cancelSignIn()
        _messages.trySend("Zum Anmelden wird ein Browser benötigt.")
    }

    fun signOut() {
        viewModelScope.launch { repository.signOut() }
    }

    /** Sendet Wartendes und liest danach die Fahrzeuge neu. */
    fun sync(quiet: Boolean = false) {
        if (account.value == null || _refreshing.value) return
        viewModelScope.launch {
            _refreshing.value = true
            try {
                repository.flush()
                repository.refresh()
            } catch (e: ApiException) {
                if (!quiet) _messages.send(e.message.orEmpty())
            } catch (_: IOException) {
                if (!quiet) _messages.send("Der Server ist nicht erreichbar.")
            } finally {
                _refreshing.value = false
            }
        }
    }

    fun select(vehicle: Vehicle) = repository.update { it.copy(selected = vehicle.uuid) }

    fun startTrip(vehicle: Vehicle, trip: OpenTrip) = repository.update { state ->
        if (state.openTrips.any { it.vehicleUuid == vehicle.uuid }) state
        else state.copy(openTrips = state.openTrips + trip)
    }

    fun discardTrip(trip: OpenTrip) = repository.update { it.copy(openTrips = it.openTrips - trip) }

    fun endTrip(vehicle: Vehicle, trip: OpenTrip, odo: Long, ended: Moment, category: String, from: String, to: String, purpose: String) {
        // Ein zweites Tippen, bevor die Anzeige wechselt, darf keine zweite Fahrt erfassen.
        if (trip !in state.value.openTrips) return
        val entry = Entries.trip(vehicle, trip, odo, ended, category, from, to, purpose)
        repository.enqueue(entry, odo) { it.copy(openTrips = it.openTrips - trip, lastCategory = category) }
        send(entry, "Fahrt")
    }

    fun fillUp(vehicle: Vehicle, odo: Long, energy: String, amount: Long, totalCents: Long, unitPrice: Long?, fullTank: Boolean, station: String, filled: Moment) {
        val entry = Entries.fillUp(vehicle, odo, energy, amount, totalCents, unitPrice, fullTank, station, filled)
        repository.enqueue(entry, odo)
        send(entry, "Tankstopp")
    }

    fun retry(entry: Pending) {
        repository.retry(entry.id)
        send(entry, "Eintrag")
    }

    fun discard(entry: Pending) = repository.discard(entry.id)

    private fun send(entry: Pending, what: String) {
        viewModelScope.launch {
            repository.flush()
            val left = state.value.outbox.find { it.id == entry.id }
            _messages.send(
                when {
                    left == null -> "$what an NextFleet gesendet."
                    left.refused != null -> "$what abgelehnt: ${left.refused}"
                    else -> "$what gespeichert. Wird gesendet, sobald der Server erreichbar ist."
                },
            )
        }
    }
}
