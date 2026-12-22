// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.UUID

/** Baut die Einträge genau so, wie `POST /vehicles/{uuid}/trips` und `…/energy` sie erwarten. */
class Entries(private val texts: Texts) {
    fun trip(
        vehicle: Vehicle, open: OpenTrip, endOdo: Long, ended: Moment, category: String,
        from: String, to: String, purpose: String,
    ): Pending = pending(
        "trips", vehicle,
        texts(
            R.string.summary_trip, vehicle.title,
            Values.showCounter(open.startOdo, vehicle.odo_unit), Values.showCounter(endOdo, vehicle.odo_unit),
        ),
    ) {
        moment("started_at", open.started)
        moment("ended_at", ended)
        put("start_odo", open.startOdo)
        put("end_odo", endOdo)
        put("category", category)
        text("from_label", from)
        text("to_label", to)
        text("purpose", purpose)
        putJsonObject("units") { put("odo_unit", vehicle.odo_unit) }
    }

    fun fillUp(
        vehicle: Vehicle, odo: Long, energy: String, amount: Long, totalCents: Long, unitPrice: Long?,
        fullTank: Boolean, station: String, filled: Moment,
    ): Pending = pending(
        "energy", vehicle,
        texts(
            R.string.summary_fill_up, vehicle.title, Values.energyLabel(energy)?.let { texts(it) } ?: energy,
            Values.showAmount(amount, Values.amountUnit(vehicle, energy)), Values.showCents(totalCents, vehicle.currency),
            Values.showCounter(odo, vehicle.odo_unit),
        ),
    ) {
        moment("filled_at", filled)
        put("energy", energy)
        put("amount", amount)
        put("total", totalCents)
        // Nur ein eingetippter; sonst leitet der Server ihn aus dem Gesamtpreis ab.
        unitPrice?.let { put("unit_price", it) }
        put("odo", odo)
        put("full_tank", fullTank)
        text("station", station)
        putJsonObject("units") {
            put("odo_unit", vehicle.odo_unit)
            when (energy) {
                "electric" -> Unit
                "cng" -> put("gas_unit", vehicle.gas_unit)
                else -> put("volume_unit", vehicle.volume_unit)
            }
        }
    }

    private fun pending(route: String, vehicle: Vehicle, summary: String, fields: JsonObjectBuilder.() -> Unit): Pending {
        val id = UUID.randomUUID().toString()
        val body: JsonObject = buildJsonObject {
            put("client_uuid", id)
            fields()
        }
        return Pending(id, route, vehicle.uuid, summary, body)
    }

    private fun JsonObjectBuilder.moment(name: String, moment: Moment) {
        put(name, moment.at)
        put("${name}_off", moment.offsetMinutes)
        put("${name}_tz", moment.zone)
    }

    private fun JsonObjectBuilder.text(name: String, value: String) {
        value.trim().takeIf { it.isNotEmpty() }?.let { put(name, it) }
    }
}
