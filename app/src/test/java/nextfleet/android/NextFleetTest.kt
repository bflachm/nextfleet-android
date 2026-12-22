// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NextFleetTest {
    private val server = MockWebServer()
    private val golf = Vehicle("v1", display_name = "Golf", odo_value = 1000, currency = "CHF", may = listOf("view", "log"))
    private val store = MemoryStore()
    private var scheduled = 0
    private val texts = Texts { id, _ -> "text $id" }
    private val entries = Entries(texts)
    private lateinit var repository: Repository

    private class MemoryStore : Store {
        var savedState = AppState()
        var savedAccount: Account? = null
        override fun loadState() = savedState
        override fun saveState(state: AppState) { savedState = state }
        override fun loadAccount() = savedAccount
        override fun saveAccount(account: Account?) { savedAccount = account }
    }

    @Before fun start() {
        server.start()
        store.savedAccount = Account(server.url("/cloud").toString(), "anna", "geheim")
        store.savedState = AppState(vehicles = listOf(golf), selected = "v1")
        repository = Repository(store, Api(texts)) { scheduled++ }
    }

    @After fun stop() = server.close()

    private fun answer(code: Int, data: String) =
        server.enqueue(MockResponse(code = code, body = """{"ocs":{"meta":{"message":""},"data":$data}}"""))

    private fun trip() = entries.trip(
        golf, OpenTrip("v1", 1000, Moment(1_782_900_000, "Europe/Zurich")), 1042,
        Moment(1_782_903_600, "Europe/Zurich"), "business", " Bern ", "", "Kunde",
    )

    @Test fun zahlen() {
        assertEquals(45230L, Values.counter("45'230"))
        assertNull(Values.counter("45.2"))
        assertNull(Values.counter(""))
        assertEquals(42_350L, Values.thousandths("42,35"))
        assertNull(Values.thousandths("0"))
        assertEquals(7990L, Values.cents("79.90"))
        assertEquals(123450L, Values.cents("1’234.5"))
        assertNull(Values.cents("79.905"))
        assertNull(Values.cents("1.234,50"))
    }

    private fun feature(lon: Double, lat: Double, properties: String) =
        """{"properties":{$properties},"geometry":{"coordinates":[$lon,$lat]}}"""

    private fun map(vararg features: String): OpenStreetMap {
        server.enqueue(MockResponse(body = """{"features":[${features.joinToString()}]}"""))
        return OpenStreetMap(texts, server.url("/reverse"))
    }

    @Test fun `Adresse mit Hausnummer vor dem Laden ohne`() = runBlocking {
        val shop = feature(7.44438, 46.94697, """"type":"house","name":"Laden","street":"Gasse","postcode":"3011","city":"Bern"""")
        val house = feature(7.44460, 46.94697, """"type":"house","street":"Bundesplatz","housenumber":"3","postcode":"3005","city":"Bern"""")
        assertEquals("Bundesplatz 3, 3005 Bern", map(shop, house).address(46.94697, 7.44437, true))
        assertEquals("3005 Bern", map(shop, house).address(46.94697, 7.44437, false))
        assertEquals("Gasse, 3011 Bern", map(shop).address(46.94697, 7.44437, true))
        val street = feature(7.44438, 46.94697, """"type":"street","name":"Weg","city":"Bern"""")
        assertEquals("Weg, Bern", map(street).address(46.94697, 7.44437, true))
        assertNull(map().address(46.94697, 7.44437, true))
    }

    @Test fun `nur Tankstellen in Gehweite, die naechste zuerst`() = runBlocking {
        val far = feature(7.4333135, 46.9562541, """"name":"Zu weit"""")
        val second = feature(7.4332051, 46.9546702, """"name":"Migrol"""")
        val first = feature(7.4333135, 46.9542541, """"name":"Ruedi Rüssel"""")
        val unnamed = feature(7.4333135, 46.9552, """"street":"Mittelstrasse","housenumber":"5","postcode":"3012","city":"Bern"""")
        val names = map(far, unnamed, second, first).stations(46.9542, 7.4333, electric = false)
        assertEquals(listOf("Ruedi Rüssel", "Migrol", "Mittelstrasse 5, 3012 Bern"), names)
        assertEquals("amenity:fuel", server.takeRequest().url.queryParameter("osm_tag"))
    }

    @Test fun `Fahrt einer aelteren Version bleibt lesbar`() {
        val old = """{"openTrips":[{"vehicleUuid":"v1","startOdo":5,"started":{"at":1,"zone":"UTC"}}]}"""
        assertEquals("", Api.JSON.decodeFromString<AppState>(old).openTrips.single().from)
    }

    @Test fun serveradressen() {
        fun url(text: String, debug: Boolean = false) = Api.serverUrl(text, debug)?.toString()
        assertEquals("https://cloud.example.ch/", url(" cloud.example.ch "))
        assertEquals("https://example.ch/nextcloud/", url("https://example.ch/nextcloud/index.php/apps/nextfleet"))
        assertNull(url("http://cloud.example.ch"))
        assertNull(url("http://10.0.2.2:8080"))
        assertEquals("http://10.0.2.2:8080/", url("http://10.0.2.2:8080", debug = true))
        assertNull(url("nicht gültig"))
    }

    @Test fun `Fahrt entspricht der API`() = runBlocking {
        val entry = trip()
        answer(201, """{"uuid":"${entry.id}"}""")
        repository.enqueue(entry, 1042)
        assertTrue(repository.flush())

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/cloud/ocs/v2.php/apps/nextfleet/api/v1/vehicles/v1/trips", request.url.encodedPath)
        assertEquals("true", request.headers["OCS-APIRequest"])
        assertTrue(request.headers["Authorization"]!!.startsWith("Basic "))
        val body = Api.JSON.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals(1000L, body["start_odo"]!!.jsonPrimitive.long)
        assertEquals(1042L, body["end_odo"]!!.jsonPrimitive.long)
        assertEquals(120L, body["started_at_off"]!!.jsonPrimitive.long)
        assertEquals("Bern", body["from_label"]!!.jsonPrimitive.content)
        assertFalse("to_label" in body)
        assertFalse("distance" in body)
        assertTrue(store.savedState.outbox.isEmpty())
        assertEquals(1042L, store.savedState.vehicle!!.odo_value)
    }

    @Test fun `Tankstopp entspricht der API`() {
        val body = entries.fillUp(golf, 1020, "petrol", 42_350, 7990, null, true, "", Moment(1_782_900_000, "Europe/Zurich")).body
        assertEquals(42_350L, body["amount"]!!.jsonPrimitive.long)
        assertEquals(7990L, body["total"]!!.jsonPrimitive.long)
        assertEquals(1020L, body["odo"]!!.jsonPrimitive.long)
        assertEquals("l", body["units"]!!.jsonObject["volume_unit"]!!.jsonPrimitive.content)
        assertFalse("station" in body)
        assertFalse("unit_price" in body)
        val typed = entries.fillUp(golf, 1020, "petrol", 42_350, 7992, 1887, true, "", Moment(1_782_900_000, "Europe/Zurich")).body
        assertEquals(1887L, typed["unit_price"]!!.jsonPrimitive.long)
        assertEquals(7992L, typed["total"]!!.jsonPrimitive.long)
    }

    @Test fun preise() {
        assertEquals(1887L, Values.unitPrice(7990, 42_350)) // 79.90 / 42.35 = 1.88666
        assertEquals(7991L, Values.total(1887, 42_350)) // 1.887 * 42.35 = 79.914
        assertNull(Values.total(1_000_000_000_000, 1_000_000_000_000))
        assertEquals(1887L, Values.thousandths(Values.typed(1887, 3)))
        assertEquals(5L, Values.cents(Values.typed(5, 2)))
    }

    @Test fun `ohne Server bleibt der Eintrag und geht mit derselben uuid erneut`() = runBlocking {
        val entry = trip()
        answer(503, "[]")
        answer(200, """{"uuid":"${entry.id}"}""")
        repository.enqueue(entry, 1042)
        assertEquals(1, scheduled)
        assertFalse(repository.flush())
        assertNull(store.savedState.outbox.single().refused)
        assertTrue(repository.flush())
        assertEquals(server.takeRequest().body, server.takeRequest().body)
        assertTrue(store.savedState.outbox.isEmpty())
    }

    @Test fun `abgelehnter Eintrag blockiert die folgenden nicht`() = runBlocking {
        val (first, second) = trip() to trip()
        answer(400, """{"message":"end_odo is below start_odo","reason":"end_below_start"}""")
        answer(201, """{"uuid":"${second.id}"}""")
        repository.enqueue(first, 1)
        repository.enqueue(second, 2)
        assertTrue(repository.flush())
        assertEquals(1000L, store.savedState.vehicle!!.odo_value)
        assertEquals(texts(R.string.error_end_below_start), store.savedState.outbox.single().refused)
    }

    @Test fun `Umleitung und fremde Antwort gelten nicht als gespeichert`() = runBlocking {
        repository.enqueue(trip(), 1042)
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/login").build())
        assertFalse(repository.flush())
        server.enqueue(MockResponse(body = "<html>WLAN-Portal</html>"))
        assertFalse(repository.flush())
        assertEquals(1, store.savedState.outbox.size)
        assertEquals(2, server.requestCount)
    }

    @Test fun `abgelaufene Anmeldung behaelt Eintraege und nimmt nur dasselbe Konto`() = runBlocking {
        repository.enqueue(trip(), 1042)
        answer(401, "[]")
        assertFalse(repository.flush())
        assertTrue(store.savedState.signInExpired)
        assertFalse(repository.signIn(store.savedAccount!!.copy(loginName = "beat")))
        assertTrue(repository.signIn(store.savedAccount!!.copy(appPassword = "neu")))
        assertFalse(store.savedState.signInExpired)
        assertEquals(1, store.savedState.outbox.size)
    }

    @Test fun `nur Fahrzeuge mit Schreibrecht`() = runBlocking {
        answer(200, """[{"uuid":"v1","display_name":"Golf","may":["view","log"],"neu":1},
            {"uuid":"v2","may":["view"]},{"uuid":"v3","may":["log"],"lifecycle":"disposed"}]""")
        repository.refresh()
        assertEquals(listOf("v1"), store.savedState.vehicles.map { it.uuid })
    }

    @Test fun anmeldung() = runBlocking {
        val base = server.url("/cloud/")
        server.enqueue(MockResponse(body = """{"poll":{"token":"t","endpoint":"${base}login/v2/poll"},"login":"${base}login/v2/flow/x"}"""))
        server.enqueue(MockResponse(code = 404, body = "[]"))
        server.enqueue(MockResponse(body = """{"server":"https://cloud.example.ch","loginName":"anna","appPassword":"p"}"""))
        val api = Api(texts)
        val start = api.startLogin(base)
        assertEquals("/cloud/index.php/login/v2", server.takeRequest().url.encodedPath)
        assertNull(api.pollLogin(base, start.poll))
        assertNotNull(api.pollLogin(base, start.poll))
        assertEquals("token=t", server.takeRequest().body!!.utf8())
    }

    @Test
    fun stickerNamesItsVehicle() {
        val uuid = "0b9f3a52-6c1e-4d0f-9a55-1f2e3d4c5b6a"
        assertEquals(uuid, Sticker.vehicleUuid("https://cloud.example.ch/index.php/apps/nextfleet/?vehicle=$uuid&entry=new"))
        assertEquals(uuid, Sticker.vehicleUuid("https://example.ch/cloud/apps/nextfleet?entry=new&vehicle=$uuid"))
        for (other in listOf("", uuid, "https://example.ch/?vehicle=$uuid", "https://example.ch/apps/nextfleet/", "https://example.ch/apps/nextfleet/?vehicle=", "WIFI:S:x;;"))
            assertNull(other, Sticker.vehicleUuid(other))
    }

    @Test
    fun readsCodeFromPaddedCameraImage() {
        val text = "https://cloud.example.ch/index.php/apps/nextfleet/?vehicle=0b9f3a52-6c1e-4d0f-9a55-1f2e3d4c5b6a&entry=new"
        val code = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 300, 300)
        val (width, height, stride) = Triple(640, 480, 704)
        val image = ByteArray(stride * height) { i ->
            val (x, y) = (i % stride - 170) to (i / stride - 90)
            if (x in 0 until 300 && y in 0 until 300 && code[x, y]) 20 else 200.toByte()
        }
        assertEquals(text, Sticker.read(image, stride, width, height))
        assertNull(Sticker.read(ByteArray(stride * height), stride, width, height))
    }

    @Test
    fun carAsksOnlyWhatFitsTheTrip() {
        val golf = Vehicle("v1"); val polo = Vehicle("v2"); val car = "AA:BB:CC:DD:EE:FF"
        val parked = AppState(vehicles = listOf(golf, polo)).linkCar("v1", car)
        val driving = parked.copy(openTrips = listOf(OpenTrip("v1", 1, Moment(1, "UTC"))))
        assertEquals(CarEvent(golf, Prompt.START), parked.carEvent(car, true))
        assertEquals(CarEvent(golf, null), parked.carEvent(car, false))
        assertEquals(CarEvent(golf, null), driving.carEvent(car, true))
        assertEquals(CarEvent(golf, Prompt.END), driving.carEvent(car, false))
        assertNull(parked.carEvent("11:22:33:44:55:66", true))
        assertNull(parked.copy(vehicles = listOf(polo)).carEvent(car, true))
    }

    @Test
    fun carBelongsToOneVehicle() {
        val linked = AppState().linkCar("v1", "A").linkCar("v2", "B")
        assertEquals(mapOf("A" to "v2"), linked.linkCar("v2", "A").cars)
        assertEquals(mapOf("B" to "v2"), linked.linkCar("v1", null).cars)
    }
}
