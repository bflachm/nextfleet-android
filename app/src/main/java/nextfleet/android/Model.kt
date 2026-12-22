// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.ZoneId

/** Ein Fahrzeug, wie `GET /vehicles` es liefert, beschränkt auf die hier benötigten Felder. */
@Serializable
data class Vehicle(
    val uuid: String,
    val plate: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val display_name: String? = null,
    val energy_types: List<String>? = null,
    val odo_value: Long? = null,
    val odo_unit: String = "km",
    val volume_unit: String = "l",
    val gas_unit: String = "kg",
    val currency: String? = null,
    val logbook_mode: Boolean? = null,
    val lifecycle: String = "active",
    val deleted_at: Long? = null,
    val may: List<String> = emptyList(),
) {
    val title: String
        get() = display_name?.takeIf { it.isNotBlank() }
            ?: listOfNotNull(manufacturer, model).joinToString(" ").takeIf { it.isNotBlank() }
            ?: plate?.takeIf { it.isNotBlank() }
            ?: "#${uuid.take(8)}"

    /** Nur Fahrzeuge, für die der Benutzer Einträge erfassen darf. */
    val loggable: Boolean
        get() = "log" in may && lifecycle != "disposed" && deleted_at == null
}

/** Ein Zeitpunkt mit der Zone, in der er erfasst wurde: Der Server speichert beides. */
@Serializable
data class Moment(val at: Long, val zone: String) {
    val offsetMinutes: Int
        get() = ZoneId.of(zone).rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds / 60

    companion object {
        fun now() = Moment(Instant.now().epochSecond, ZoneId.systemDefault().id)
    }
}

/** Eine angetretene Fahrt. Die API kennt nur beendete, deshalb bleibt sie bis zum Ende lokal. */
@Serializable
data class OpenTrip(
    val vehicleUuid: String,
    val startOdo: Long,
    val started: Moment,
    val from: String = "",
    val category: String? = null,
    val purpose: String = "",
)

/** Ein Eintrag, den der Server noch nicht bestätigt hat. */
@Serializable
data class Pending(
    /** Zugleich die `client_uuid`: Erneutes Senden legt keinen zweiten Eintrag an. */
    val id: String,
    /** Letzter Teil des Pfads: `trips` oder `energy`. */
    val route: String,
    val vehicleUuid: String,
    val summary: String,
    val body: JsonObject,
    /** Gesetzt, wenn der Server den Eintrag abgelehnt hat; dann wird er nicht automatisch wiederholt. */
    val refused: String? = null,
)

@Serializable
data class Account(val server: String, val loginName: String, val appPassword: String)

@Serializable
data class AppState(
    val vehicles: List<Vehicle> = emptyList(),
    val selected: String? = null,
    val openTrips: List<OpenTrip> = emptyList(),
    val outbox: List<Pending> = emptyList(),
    val lastCategory: String? = null,
    /** Bluetooth-Adresse des Autos → `uuid` des Fahrzeugs. */
    val cars: Map<String, String> = emptyMap(),
    /** Der Server hat das App-Passwort abgewiesen: neu anmelden, Daten bleiben. */
    val signInExpired: Boolean = false,
) {
    val vehicle: Vehicle? get() = vehicles.find { it.uuid == selected }
    val openTrip: OpenTrip? get() = openTrips.find { it.vehicleUuid == selected }

    /** Ein Gerät gehört zu höchstens einem Fahrzeug und umgekehrt; `null` löst die Verknüpfung. */
    fun linkCar(vehicleUuid: String, address: String?): AppState {
        val others = cars.filter { (key, value) -> key != address && value != vehicleUuid }
        return copy(cars = if (address == null) others else others + (address to vehicleUuid))
    }

    /** Was zu tun ist, wenn sich ein Gerät verbindet oder trennt; `null`, wenn es zu keinem Fahrzeug gehört. */
    fun carEvent(address: String, connected: Boolean): CarEvent? {
        val vehicle = vehicles.find { it.uuid == cars[address] } ?: return null
        val driving = openTrips.any { it.vehicleUuid == vehicle.uuid }
        return CarEvent(vehicle, if (connected == driving) null else if (connected) Prompt.START else Prompt.END)
    }
}

enum class Prompt { START, END }

/** Ohne `prompt` ist nichts zu fragen und eine frühere Mitteilung überholt, etwa nach einem Tankstopp. */
data class CarEvent(val vehicle: Vehicle, val prompt: Prompt?)

/** Eine angetippte Mitteilung: `at` ist der Zeitpunkt, an dem sich das Auto verbunden oder getrennt hat. */
data class Notice(val vehicleUuid: String, val prompt: Prompt, val at: Long)
