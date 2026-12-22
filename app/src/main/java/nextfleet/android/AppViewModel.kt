// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import android.app.Application
import androidx.annotation.StringRes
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
    private val texts = (app as NextFleetApp).texts
    private val entries = Entries(texts)

    val map = (app as NextFleetApp).map
    val state = repository.state
    val account = repository.account

    private val _notice = MutableStateFlow<Notice?>(null)
    val notice = _notice.asStateFlow()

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
            _messages.trySend(texts(R.string.address_invalid))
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
                    account == null -> _messages.send(texts(R.string.sign_in_timeout))
                    !repository.signIn(account) -> _messages.send(texts(R.string.same_account))
                    else -> sync()
                }
            } catch (e: ApiException) {
                _messages.send(if (e.status == 404) texts(R.string.no_nextcloud) else e.message.orEmpty())
            } catch (_: IOException) {
                _messages.send(texts(R.string.server_unreachable))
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
        _messages.trySend(texts(R.string.browser_missing))
    }

    fun signOut() {
        _notice.value = null
        CarNotice.cancelAll(getApplication())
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
                if (!quiet) _messages.send(texts(R.string.server_unreachable))
            } finally {
                _refreshing.value = false
            }
        }
    }

    fun select(vehicle: Vehicle) = repository.update { it.copy(selected = vehicle.uuid) }

    /** Wählt das Fahrzeug eines gescannten Aufklebers. Ein unbekanntes kann neu sein, darum fragt die App erst nach. */
    fun selectScanned(uuid: String) {
        viewModelScope.launch {
            fun find() = state.value.vehicles.find { it.uuid.equals(uuid, ignoreCase = true) }
            try {
                if (find() == null) repository.refresh()
                val vehicle = find()
                vehicle?.let(::select)
                _messages.send(if (vehicle != null) texts(R.string.vehicle_selected, vehicle.title) else texts(R.string.scan_unknown))
            } catch (e: ApiException) {
                _messages.send(e.message.orEmpty())
            } catch (_: IOException) {
                _messages.send(texts(R.string.scan_unverified))
            }
        }
    }

    fun cameraDenied() {
        _messages.trySend(texts(R.string.camera_denied))
    }

    fun cameraFailed() {
        _messages.trySend(texts(R.string.camera_failed))
    }

    /** Öffnet das Formular zur Mitteilung, falls sie noch zum Stand der Fahrt passt. */
    fun openNotice(notice: Notice) {
        val state = state.value
        val vehicle = state.vehicles.find { it.uuid == notice.vehicleUuid } ?: return
        select(vehicle)
        val driving = state.openTrips.any { it.vehicleUuid == vehicle.uuid }
        _notice.value = notice.takeIf { driving == (it.prompt == Prompt.END) }
    }

    /** Die Frage der Mitteilung ist beantwortet, auch wenn sie nicht angetippt wurde. */
    private fun answered(vehicleUuid: String) {
        _notice.value = null
        CarNotice.cancel(getApplication(), vehicleUuid)
    }

    fun linkCar(vehicle: Vehicle, address: String?) = repository.update { it.linkCar(vehicle.uuid, address) }

    fun carDenied() {
        _messages.trySend(texts(R.string.car_denied))
    }

    fun startTrip(vehicle: Vehicle, trip: OpenTrip) {
        repository.update { state ->
            if (state.openTrips.any { it.vehicleUuid == vehicle.uuid }) state
            else state.copy(openTrips = state.openTrips + trip)
        }
        answered(vehicle.uuid)
    }

    fun discardTrip(trip: OpenTrip) {
        repository.update { it.copy(openTrips = it.openTrips - trip) }
        answered(trip.vehicleUuid)
    }

    fun endTrip(vehicle: Vehicle, trip: OpenTrip, odo: Long, ended: Moment, category: String, from: String, to: String, purpose: String) {
        // Ein zweites Tippen, bevor die Anzeige wechselt, darf keine zweite Fahrt erfassen.
        if (trip !in state.value.openTrips) return
        val entry = entries.trip(vehicle, trip, odo, ended, category, from, to, purpose)
        repository.enqueue(entry, odo) { it.copy(openTrips = it.openTrips - trip, lastCategory = category) }
        answered(vehicle.uuid)
        send(entry, R.string.item_trip)
    }

    fun fillUp(vehicle: Vehicle, odo: Long, energy: String, amount: Long, totalCents: Long, unitPrice: Long?, fullTank: Boolean, station: String, filled: Moment) {
        val entry = entries.fillUp(vehicle, odo, energy, amount, totalCents, unitPrice, fullTank, station, filled)
        repository.enqueue(entry, odo)
        send(entry, R.string.item_fill_up)
    }

    fun retry(entry: Pending) {
        repository.retry(entry.id)
        send(entry, R.string.item_entry)
    }

    fun discard(entry: Pending) = repository.discard(entry.id)

    private fun send(entry: Pending, @StringRes what: Int) {
        viewModelScope.launch {
            repository.flush()
            val left = state.value.outbox.find { it.id == entry.id }
            _messages.send(
                when {
                    left == null -> texts(R.string.sent, texts(what))
                    left.refused != null -> texts(R.string.refused, texts(what), left.refused)
                    else -> texts(R.string.saved, texts(what))
                },
            )
        }
    }
}
