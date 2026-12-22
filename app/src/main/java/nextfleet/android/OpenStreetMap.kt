// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.coroutines.executeAsync
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Adressen und Tankstellen aus OpenStreetMap, über den öffentlichen Suchdienst Photon von Komoot
 * (https://photon.komoot.io, ohne Schlüssel, für massvolle Nutzung frei).
 */
class OpenStreetMap(
    private val texts: Texts,
    private val endpoint: HttpUrl = "https://photon.komoot.io/reverse".toHttpUrl(),
    client: OkHttpClient = OkHttpClient(),
) {
    private val http = client.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()

    @Serializable
    private data class Answer(val features: List<Feature>)

    @Serializable
    private data class Feature(val properties: Properties, val geometry: Geometry)

    /** GeoJSON: Länge vor Breite. */
    @Serializable
    private data class Geometry(val coordinates: List<Double>)

    @Serializable
    private data class Properties(
        val type: String? = null,
        val name: String? = null,
        val street: String? = null,
        val housenumber: String? = null,
        val postcode: String? = null,
        val city: String? = null,
    ) {
        val road: String? get() = street ?: name.takeIf { type == "street" }

        fun address(precise: Boolean = true): String? {
            val line = if (precise && road != null) listOfNotNull(road, housenumber).joinToString(" ") else ""
            val town = listOfNotNull(postcode, city).joinToString(" ")
            return listOf(line, town).filter { it.isNotBlank() }.joinToString(", ").ifEmpty { null }
        }
    }

    /** Nächste Adresse; bei ungenauer Position (`precise` falsch) nur der Ort. */
    suspend fun address(lat: Double, lon: Double, precise: Boolean): String? {
        val found = query(lat, lon) {
            addQueryParameter("layer", "house")
            addQueryParameter("layer", "street")
            addQueryParameter("limit", "10")
        }
        // Läden haben oft keine Hausnummer; eine Adresse gleich daneben ist genauer als keine.
        val best = found.firstOrNull { (it, metres) -> it.road != null && it.housenumber != null && metres <= HOUSE_METRES }
            ?: found.firstOrNull { (it, _) -> it.road != null }
            ?: found.firstOrNull()
            ?: return null
        return best.first.address(precise)
    }

    /** Tankstellen oder Ladestationen in Gehweite, die nächste zuerst; eine ohne Namen mit ihrer Adresse. */
    suspend fun stations(lat: Double, lon: Double, electric: Boolean): List<String> =
        query(lat, lon) {
            addQueryParameter("osm_tag", if (electric) "amenity:charging_station" else "amenity:fuel")
            addQueryParameter("radius", "1")
            addQueryParameter("limit", "10")
        }
            .filter { (_, metres) -> metres <= STATION_METRES }
            .mapNotNull { (it, _) -> it.name?.takeIf(String::isNotBlank) ?: it.address() }
            .distinct()
            .take(4)

    private suspend fun query(lat: Double, lon: Double, parameters: HttpUrl.Builder.() -> Unit): List<Pair<Properties, Double>> {
        val url = endpoint.newBuilder()
            .addQueryParameter("lat", String.format(Locale.ROOT, "%.5f", lat))
            .addQueryParameter("lon", String.format(Locale.ROOT, "%.5f", lon))
            .addQueryParameter("lang", texts(R.string.map_language))
            .apply(parameters)
            .build()
        val request = Request.Builder().url(url).header("User-Agent", "NextFleet (Android)").build()
        val body = http.newCall(request).executeAsync().use { response ->
            if (!response.isSuccessful) throw IOException("Photon antwortet ${response.code}")
            withContext(Dispatchers.IO) { response.body.string() }
        }
        val answer = try {
            Api.JSON.decodeFromString<Answer>(body)
        } catch (e: SerializationException) {
            throw IOException("Unerwartete Antwort von Photon", e)
        }
        return answer.features
            .filter { it.geometry.coordinates.size >= 2 }
            .map { it.properties to metres(lat, lon, it.geometry.coordinates[1], it.geometry.coordinates[0]) }
            .sortedBy { it.second }
    }

    private companion object {
        const val HOUSE_METRES = 50.0
        const val STATION_METRES = 200.0

        /** Auf diese kurzen Strecken genügt die Ebene. */
        fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
            hypot(lat2 - lat1, (lon2 - lon1) * cos(Math.toRadians(lat1))) * 111_320
    }
}
