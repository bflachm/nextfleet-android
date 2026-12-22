// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.Locale

/** Vorschläge für ein Ortsfeld, der beste zuerst, und was darunter steht. */
data class Lookup(val options: List<String>, val note: String)

/** Ermittelt, wo das Gerät gerade steht, und schlägt nach, was dort ist. */
object Places {
    val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** Ab hier wäre eine Strasse geraten; dann steht nur der Ort da. */
    private const val STREET_ACCURACY_METRES = 100f

    private const val FRESH_NANOS = 5_000_000_000L

    fun allowed(context: Context) = PERMISSIONS.any { granted(context, it) }

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /** Adresse der jetzigen Position; ist der Adressdienst nicht erreichbar, ihre Koordinaten. */
    suspend fun address(context: Context, map: OpenStreetMap): Lookup {
        val location = locate(context) ?: return notLocated(context)
        val address = try {
            map.address(location.latitude, location.longitude, location.accuracy <= STREET_ACCURACY_METRES)
        } catch (_: IOException) {
            null
        }
        if (address != null) return Lookup(listOf(address), context.getString(R.string.map_credit))
        val coordinates = String.format(Locale.ROOT, "%.5f, %.5f", location.latitude, location.longitude)
        return Lookup(listOf(coordinates), context.getString(R.string.address_not_found))
    }

    /** Tankstellen in der Nähe. Ohne Treffer die Adresse, an der das Gerät steht. */
    suspend fun stations(context: Context, map: OpenStreetMap, electric: Boolean): Lookup {
        val location = locate(context) ?: return notLocated(context)
        return try {
            val names = map.stations(location.latitude, location.longitude, electric)
            if (names.isNotEmpty()) return Lookup(names, context.getString(R.string.map_credit))
            val address = map.address(location.latitude, location.longitude, location.accuracy <= STREET_ACCURACY_METRES)
            val note = when {
                address != null -> if (electric) R.string.no_charger_address else R.string.no_station_address
                else -> if (electric) R.string.no_charger else R.string.no_station
            }
            Lookup(listOfNotNull(address), context.getString(note))
        } catch (_: IOException) {
            Lookup(emptyList(), context.getString(R.string.station_search_failed))
        }
    }

    private fun notLocated(context: Context) = Lookup(emptyList(), context.getString(R.string.location_not_found))

    /**
     * Misst, bis eine Position genau genug ist, höchstens zehn Sekunden; dann gilt die genaueste.
     * Zwischengespeicherte zählen nicht: Kurz nach dem Anhalten wären sie Hunderte Meter daneben.
     */
    private suspend fun locate(context: Context): Location? {
        val fine = granted(context, Manifest.permission.ACCESS_FINE_LOCATION)
        var best: Location? = null
        withTimeoutOrNull(10_000) {
            fixes(context, fine).filter { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos <= FRESH_NANOS }
                .first { fix ->
                    if (fix.accuracy <= (best?.accuracy ?: Float.MAX_VALUE)) best = fix
                    !fine || fix.accuracy <= STREET_ACCURACY_METRES
                }
        }
        return best
    }

    @SuppressLint("MissingPermission") // locate() wird nur mit Berechtigung aufgerufen
    private fun fixes(context: Context, fine: Boolean): Flow<Location> = callbackFlow {
        val manager = context.getSystemService(LocationManager::class.java)
        val listener = LocationListenerCompat { trySend(it) }
        val request = LocationRequestCompat.Builder(1_000).setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY).build()
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            if (fine) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { it in manager.allProviders }.forEach {
            LocationManagerCompat.requestLocationUpdates(manager, it, request, ContextCompat.getMainExecutor(context), listener)
        }
        awaitClose { LocationManagerCompat.removeUpdates(manager, listener) }
    }
}
