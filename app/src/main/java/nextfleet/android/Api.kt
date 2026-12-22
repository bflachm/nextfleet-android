// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Der Server hat geantwortet, aber nicht mit Erfolg. */
class ApiException(val status: Int, val reason: String?, message: String) : Exception(message)

@Serializable
data class LoginPoll(val token: String, val endpoint: String)

@Serializable
data class LoginStart(val poll: LoginPoll, val login: String)

/** Login Flow v2 und die öffentliche OCS-API v1 von NextFleet. */
class Api(client: OkHttpClient = OkHttpClient()) {
    // Ohne Weiterleitungen: OkHttp macht aus einem umgeleiteten POST ein GET, und der Eintrag
    // gälte als gespeichert, obwohl ihn niemand geschrieben hat.
    private val http = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun startLogin(server: HttpUrl): LoginStart {
        val request = Request.Builder().url(server.path("index.php/login/v2")).post(FormBody.Builder().build())
        val start = decode { JSON.decodeFromString<LoginStart>(call(request)) }
        return LoginStart(
            LoginPoll(start.poll.token, sameScheme(server, start.poll.endpoint)),
            sameScheme(server, start.login),
        )
    }

    /** Das Konto, oder `null`, solange die Anmeldung im Browser noch nicht bestätigt ist. */
    suspend fun pollLogin(server: HttpUrl, poll: LoginPoll): Account? {
        val form = FormBody.Builder().add("token", poll.token).build()
        val body = try {
            call(Request.Builder().url(poll.endpoint).post(form))
        } catch (e: ApiException) {
            if (e.status == 404) return null
            throw e
        }
        return decode {
            JSON.decodeFromString<Account>(body).let { it.copy(server = sameScheme(server, it.server)) }
        }
    }

    suspend fun vehicles(account: Account): List<Vehicle> =
        decode { JSON.decodeFromJsonElement(ocs(account, "apps/nextfleet/api/v1/vehicles")) }

    suspend fun send(account: Account, entry: Pending) {
        val answer = ocs(
            account, "apps/nextfleet/api/v1/vehicles/${entry.vehicleUuid}/${entry.route}",
        ) { post(entry.body.toString().toRequestBody("application/json".toMediaType())) }
        val uuid = ((answer as? JsonObject)?.get("uuid") as? JsonPrimitive)?.contentOrNull
        if (!uuid.equals(entry.id, ignoreCase = true)) throw IOException("Unerwartete Antwort vom Server")
    }

    /** Widerruft das App-Passwort, mit dem die App angemeldet ist. */
    suspend fun revoke(account: Account) {
        ocs(account, "core/apppassword") { delete() }
    }

    private suspend fun ocs(account: Account, path: String, build: Request.Builder.() -> Unit = {}): JsonElement {
        val request = Request.Builder()
            .url(account.server.toHttpUrl().path("ocs/v2.php/$path"))
            .header("Authorization", Credentials.basic(account.loginName, account.appPassword, Charsets.UTF_8))
            .header("OCS-APIRequest", "true")
            .apply(build)
        val body = call(request)
        return decode { JSON.parseToJsonElement(body).jsonObject.getValue("ocs").jsonObject.getValue("data") }
    }

    private suspend fun call(request: Request.Builder): String = withContext(Dispatchers.IO) {
        // Nextcloud zeigt den User-Agent als Gerätenamen in den Sicherheitseinstellungen.
        val built = request.header("Accept", "application/json").header("User-Agent", "NextFleet (Android)").build()
        http.newCall(built).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) throw refusal(response, body)
            body
        }
    }

    private fun refusal(response: Response, body: String): ApiException {
        val ocs = runCatching { JSON.parseToJsonElement(body).jsonObject["ocs"]?.jsonObject }.getOrNull()
        val data = ocs?.get("data") as? JsonObject
        fun JsonObject?.text(key: String) = (this?.get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        val reason = data.text("reason")
        val message = data.text("message") ?: (ocs?.get("meta") as? JsonObject).text("message")
        return ApiException(response.code, reason, explain(response, reason, message))
    }

    private fun explain(response: Response, reason: String?, message: String?): String = when {
        response.isRedirect ->
            "Der Server leitet um nach ${response.header("Location")?.let { response.request.url.resolve(it)?.host } ?: "?"}. Bitte die endgültige Adresse verwenden."
        reason == "units_changed" -> "Die Einheiten des Fahrzeugs wurden geändert. Bitte die Werte prüfen und neu erfassen."
        reason == "end_below_start" -> "Der Endstand liegt unter dem Anfangsstand."
        reason == "ends_in_future" -> "Das Fahrtende liegt in der Zukunft."
        response.code == 401 -> "Die Anmeldung ist nicht mehr gültig."
        response.code == 403 -> "Keine Berechtigung für dieses Fahrzeug."
        response.code == 404 -> "Nicht gefunden. Ist NextFleet installiert und das Fahrzeug noch vorhanden?"
        response.code == 429 -> "Zu viele Anfragen, bitte kurz warten."
        response.code >= 500 -> "Der Server ist gerade nicht verfügbar (${response.code})."
        else -> message ?: "Fehler ${response.code}"
    }

    /** Eine Antwort, die nicht nach API aussieht (etwa ein WLAN-Portal), zählt als Verbindungsfehler. */
    private inline fun <T> decode(block: () -> T): T = try {
        block()
    } catch (e: SerializationException) {
        throw IOException("Unerwartete Antwort vom Server", e)
    } catch (e: IllegalArgumentException) {
        throw IOException("Unerwartete Antwort vom Server", e)
    } catch (e: NoSuchElementException) {
        throw IOException("Unerwartete Antwort vom Server", e)
    }

    companion object {
        val JSON = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        private fun HttpUrl.path(path: String) = newBuilder().addPathSegments(path).build()

        /**
         * Macht aus einer eingetippten Adresse die Basis der Instanz. Nur https; `http://10.0.2.2`
         * (der Rechner hinter dem Emulator) geht im Debug-Build.
         */
        fun serverUrl(input: String, debug: Boolean = false): HttpUrl? {
            val text = input.trim()
            val url = (if ("://" in text) text else "https://$text").toHttpUrlOrNull() ?: return null
            if (!url.isHttps && !(debug && url.host == "10.0.2.2")) return null
            val path = url.encodedPath.substringBefore("/index.php").substringBefore("/apps/").substringBefore("/login").trimEnd('/')
            return url.newBuilder().encodedPath("$path/").query(null).fragment(null).username("").password("").build()
        }

        /** Hinter einem Proxy nennt Nextcloud sich manchmal http, obwohl es über https erreicht wurde. */
        private fun sameScheme(server: HttpUrl, url: String): String {
            val parsed = url.toHttpUrl()
            if (!server.isHttps || parsed.isHttps) return url
            if (parsed.host != server.host) throw IOException("Der Server verweist auf eine unverschlüsselte Adresse")
            return parsed.newBuilder().scheme("https").port(server.port).build().toString()
        }
    }
}
