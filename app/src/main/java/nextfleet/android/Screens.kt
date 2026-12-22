// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScreen(model: AppViewModel, openBrowser: (String) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val account by model.account.collectAsStateWithLifecycle()
    val signingIn by model.signingIn.collectAsStateWithLifecycle()
    val refreshing by model.refreshing.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model) { model.messages.collect { snackbar.showSnackbar(it) } }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    val signedIn = account != null

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("NextFleet") },
                actions = { if (signedIn) Menu(state, model) },
            )
        },
        bottomBar = {
            if (signedIn) NavigationBar {
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(painterResource(R.drawable.ic_car), null) }, label = { Text("Fahrt") })
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(painterResource(R.drawable.ic_fuel), null) }, label = { Text("Tanken") })
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding(), Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                Arrangement.spacedBy(16.dp),
            ) {
                val current = account
                if (current == null) {
                    SignIn(signingIn, { model.signIn(it, openBrowser) }, model::cancelSignIn)
                    return@Column
                }
                if (state.signInExpired) Expired(signingIn, { model.signIn(current.server, openBrowser) }, model::cancelSignIn)
                VehiclePicker(state, refreshing, model::select)
                state.vehicle?.let { vehicle ->
                    val open = state.openTrip
                    // Pro Fahrzeug und Fahrt ein eigenes Formular, damit keine Eingabe beim falschen landet.
                    key(vehicle.uuid, tab, open) {
                        when {
                            tab == 1 -> FillUpForm(vehicle, open, model)
                            open == null -> StartForm(vehicle, state.lastCategory, model)
                            else -> EndForm(vehicle, open, state.lastCategory, model)
                        }
                    }
                }
                if (state.outbox.isNotEmpty()) Outbox(state.outbox, model)
            }
        }
    }
}

@Composable
private fun Menu(state: AppState, model: AppViewModel) {
    var open by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), "Menü") }
    DropdownMenu(open, { open = false }) {
        DropdownMenuItem({ Text("Aktualisieren") }, { open = false; model.sync() })
        DropdownMenuItem({ Text("Abmelden") }, { open = false; confirm = true })
        DropdownMenuItem({ Text("Version ${BuildConfig.VERSION_NAME}") }, {}, enabled = false)
    }
    if (confirm) {
        val lost = listOfNotNull(
            state.outbox.size.takeIf { it > 0 }?.let { "$it nicht gesendete Einträge" },
            state.openTrips.size.takeIf { it > 0 }?.let { "$it laufende Fahrten" },
        ).joinToString(" und ")
        Confirm(
            "Abmelden?",
            if (lost.isEmpty()) "Die App wird von Deinem Nextcloud-Konto getrennt." else "Dabei gehen verloren: $lost.",
            "Abmelden", { confirm = false }, model::signOut,
        )
    }
}

@Composable
private fun Confirm(title: String, text: String, action: String, onClose: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton({ onClose(); onConfirm() }) { Text(action) } },
        dismissButton = { TextButton(onClose) { Text("Abbrechen") } },
    )
}

@Composable
private fun SignIn(waiting: Boolean, onSignIn: (String) -> Unit, onCancel: () -> Unit) {
    var address by rememberSaveable { mutableStateOf("") }
    Text("Mit Nextcloud verbinden", style = MaterialTheme.typography.headlineSmall)
    Text("Die Anmeldung läuft im Browser. Die App erhält ein eigenes App-Passwort und sieht Dein Passwort nicht.")
    OutlinedTextField(
        address, { address = it }, Modifier.fillMaxWidth(), enabled = !waiting, singleLine = true,
        label = { Text("Adresse Deiner Nextcloud") }, placeholder = { Text("cloud.example.ch") },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
    )
    if (waiting) Waiting(onCancel)
    else Button({ onSignIn(address) }, Modifier.fillMaxWidth(), enabled = address.isNotBlank()) { Text("Anmelden") }
}

@Composable
private fun Waiting(onCancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(24.dp))
        Text("Bitte im Browser bestätigen …", Modifier.weight(1f))
        TextButton(onCancel) { Text("Abbrechen") }
    }
}

@Composable
private fun Expired(waiting: Boolean, onSignIn: () -> Unit, onCancel: () -> Unit) {
    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Text("Die Anmeldung ist nicht mehr gültig. Erfasste Einträge bleiben gespeichert.")
            if (waiting) Waiting(onCancel) else Button(onSignIn) { Text("Neu anmelden") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VehiclePicker(state: AppState, refreshing: Boolean, onSelect: (Vehicle) -> Unit) {
    if (state.vehicles.isEmpty()) {
        if (refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
        else Text("Keine Fahrzeuge gefunden, für die Du Einträge erfassen darfst. Lege sie in NextFleet an und wähle im Menü «Aktualisieren».")
        return
    }
    var open by remember { mutableStateOf(false) }
    val vehicle = state.vehicle
    ExposedDropdownMenuBox(open, { open = it }) {
        OutlinedTextField(
            vehicle?.let(::vehicleLabel) ?: "Bitte wählen", {}, readOnly = true, singleLine = true,
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            label = { Text("Fahrzeug") },
            supportingText = vehicle?.odo_value?.let { { Text("Letzter Stand: " + Values.showCounter(it, vehicle.odo_unit)) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
        )
        ExposedDropdownMenu(open, { open = false }) {
            state.vehicles.forEach { item ->
                val driving = state.openTrips.any { it.vehicleUuid == item.uuid }
                DropdownMenuItem(
                    { Text(vehicleLabel(item) + if (driving) " · unterwegs" else "") },
                    { open = false; onSelect(item) },
                )
            }
        }
    }
}

private fun vehicleLabel(vehicle: Vehicle) =
    listOfNotNull(vehicle.title, vehicle.plate?.takeIf { it.isNotBlank() && it != vehicle.title }).joinToString(" · ")

@Composable
private fun StartForm(vehicle: Vehicle, lastCategory: String?, model: AppViewModel) = FormCard("Fahrt antreten") {
    var odo by rememberSaveable { mutableStateOf(vehicle.odo_value?.toString().orEmpty()) }
    var at by rememberSaveable { mutableStateOf<Long?>(null) }
    var from by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf(lastCategory) }
    var purpose by rememberSaveable { mutableStateOf("") }
    var locating by remember { mutableStateOf(false) }
    val value = Values.counter(odo)
    CounterField("Kilometerstand bei Antritt", odo, { odo = it }, vehicle, vehicle.odo_value)
    AddressField("Von (optional)", from, true, model, locating, { locating = it }) { from = it }
    MomentField("Antritt", at) { at = it }
    Choice(Values.CATEGORIES, category) { category = it }
    PlainField("Zweck (optional)", purpose) { purpose = it }
    Button(
        { model.startTrip(vehicle, OpenTrip(vehicle.uuid, value!!, moment(at), from, category, purpose)) },
        Modifier.fillMaxWidth(), enabled = value != null && !inFuture(at) && !locating,
    ) {
        Text(if (locating) "Startort wird ermittelt …" else "Fahrt starten")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EndForm(vehicle: Vehicle, trip: OpenTrip, lastCategory: String?, model: AppViewModel) = FormCard("Fahrt beenden") {
    var odo by rememberSaveable { mutableStateOf("") }
    var at by rememberSaveable { mutableStateOf<Long?>(null) }
    var category by rememberSaveable { mutableStateOf(trip.category ?: lastCategory) }
    var from by rememberSaveable { mutableStateOf(trip.from) }
    var locating by remember { mutableStateOf(false) }
    var to by rememberSaveable { mutableStateOf("") }
    var purpose by rememberSaveable { mutableStateOf(trip.purpose) }
    var discard by remember { mutableStateOf(false) }
    val value = Values.counter(odo)
    val tooLow = value != null && value < trip.startOdo
    val tooEarly = at?.let { it < trip.started.at } == true

    Text("Unterwegs seit ${showTime(trip.started.at, trip.started.zone)}, Antritt bei ${Values.showCounter(trip.startOdo, vehicle.odo_unit)}.")
    CounterField(
        "Kilometerstand am Ende", odo, { odo = it }, vehicle, null,
        error = if (tooLow) "Liegt unter dem Stand bei Antritt" else null,
        hint = value?.takeIf { !tooLow }?.let { "Strecke: " + Values.showCounter(it - trip.startOdo, vehicle.odo_unit) },
    )
    MomentField("Ende", at, if (tooEarly) "Liegt vor dem Antritt" else null) { at = it }
    Choice(Values.CATEGORIES, category) { category = it }
    PlainField("Von (optional)", from) { from = it }
    // Erst mit dem Endstand ist man am Ziel; vorher wäre es noch der Startort.
    AddressField("Nach (optional)", to, value != null, model, locating, { locating = it }) { to = it }
    PlainField("Zweck (optional)", purpose) { purpose = it }
    Button(
        { model.endTrip(vehicle, trip, value!!, moment(at), category!!, from, to, purpose) },
        Modifier.fillMaxWidth(),
        enabled = value != null && !tooLow && !tooEarly && !inFuture(at) && category != null && !locating,
    ) { Text(if (locating) "Ziel wird ermittelt …" else "Fahrt beenden und senden") }
    TextButton({ discard = true }, Modifier.fillMaxWidth()) { Text("Fahrt verwerfen") }
    if (discard) Confirm("Fahrt verwerfen?", "Der Antritt wird gelöscht und nichts gesendet.", "Verwerfen", { discard = false }) { model.discardTrip(trip) }
}

@Composable
private fun FillUpForm(vehicle: Vehicle, trip: OpenTrip?, model: AppViewModel) = FormCard("Tankstopp") {
    // Nach dem Speichern beginnt ein leeres Formular.
    var round by rememberSaveable { mutableIntStateOf(0) }
    key(round) {
        val energies = vehicle.energy_types?.takeIf { it.isNotEmpty() } ?: Values.ENERGIES
        var energy by rememberSaveable { mutableStateOf(energies.singleOrNull()) }
        var odo by rememberSaveable { mutableStateOf("") }
        var amount by rememberSaveable { mutableStateOf("") }
        // Der eine eingetippte Preis; der andere folgt aus ihm und der Menge.
        var price by rememberSaveable { mutableStateOf("") }
        var perUnit by rememberSaveable { mutableStateOf(false) }
        var full by rememberSaveable { mutableStateOf(true) }
        var station by rememberSaveable { mutableStateOf("") }
        var locating by remember { mutableStateOf(false) }
        var at by rememberSaveable { mutableStateOf<Long?>(null) }
        val odoValue = Values.counter(odo)
        val amountValue = Values.thousandths(amount)
        val unitPriceValue = if (perUnit) Values.thousandths(price)
        else Values.cents(price)?.let { cents -> amountValue?.let { Values.unitPrice(cents, it) } }
        val totalValue = if (perUnit) unitPriceValue?.let { each -> amountValue?.let { Values.total(each, it) } }
        else Values.cents(price)
        val unit = energy?.let { Values.amountUnit(vehicle, it) }

        CounterField("Kilometerstand", odo, { odo = it }, vehicle, listOfNotNull(vehicle.odo_value, trip?.startOdo).maxOrNull())
        if (energies.size > 1) Choice(energies.map { it to Values.energyName(it) }, energy) { energy = it }
        DecimalField(if (energy == "electric") "Geladene Menge" else "Getankte Menge", amount, unit, amount.isNotBlank() && amountValue == null) { amount = it }
        val hint = if (price.isBlank()) null else if (amountValue == null) "Wird mit der Menge berechnet" else "Berechnet"
        DecimalField(
            "Gesamtpreis", if (perUnit) totalValue?.let { Values.typed(it, 2) }.orEmpty() else price, vehicle.currency,
            !perUnit && price.isNotBlank() && totalValue == null, hint.takeIf { perUnit },
        ) { price = it; perUnit = false }
        DecimalField(
            "Preis pro " + Values.unitName(unit), if (perUnit) price else unitPriceValue?.let { Values.typed(it, 3) }.orEmpty(), vehicle.currency,
            perUnit && price.isNotBlank() && unitPriceValue == null, hint.takeIf { !perUnit },
        ) { price = it; perUnit = true }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (energy == "electric") "Vollgeladen" else "Vollgetankt", Modifier.weight(1f))
            Switch(full, { full = it })
        }
        val electric = energy == "electric"
        // Wie beim Ziel: Der Kilometerstand sagt, dass man jetzt dort steht.
        PlaceField(
            if (electric) "Ladestation (optional)" else "Tankstelle (optional)", station,
            odoValue != null && energy != null, locating, { locating = it }, electric,
            { Places.stations(it, model.map, electric) },
        ) { station = it }
        MomentField("Zeitpunkt", at) { at = it }
        Button(
            {
                model.fillUp(vehicle, odoValue!!, energy!!, amountValue!!, totalValue!!, unitPriceValue.takeIf { perUnit }, full, station, moment(at))
                round++
            },
            Modifier.fillMaxWidth(),
            enabled = odoValue != null && energy != null && amountValue != null && totalValue != null && !inFuture(at) && !locating,
        ) { Text(if (locating) "Ort wird ermittelt …" else "Tankstopp senden") }
    }
}

@Composable
private fun Outbox(entries: List<Pending>, model: AppViewModel) {
    var discard by remember { mutableStateOf<Pending?>(null) }
    FormCard("Noch nicht gesendet") {
        entries.forEach { entry ->
            Column {
                Text(entry.summary)
                Text(
                    entry.refused?.let { "Abgelehnt: $it" } ?: "Wird gesendet, sobald der Server erreichbar ist.",
                    color = if (entry.refused != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Row {
                    TextButton({ model.retry(entry) }) { Text("Erneut senden") }
                    if (entry.refused != null) TextButton({ discard = entry }) { Text("Löschen") }
                }
            }
        }
    }
    discard?.let { entry ->
        Confirm("Eintrag löschen?", "${entry.summary}\n\nDer Eintrag wurde nicht in NextFleet gespeichert.", "Löschen", { discard = null }) { model.discard(entry) }
    }
}

@Composable
private fun FormCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            content()
        }
    }
}

/** Ein tieferer Stand als der letzte ist erlaubt (Zähler getauscht, Nachtrag), aber meist ein Tippfehler. */
@Composable
private fun CounterField(
    label: String, value: String, onChange: (String) -> Unit, vehicle: Vehicle, last: Long?,
    error: String? = null, hint: String? = null,
) {
    val parsed = Values.counter(value)
    val note = when {
        value.isNotBlank() && parsed == null -> "Bitte eine ganze Zahl eingeben"
        error != null -> error
        parsed != null && last != null && parsed < last -> "Tiefer als der letzte Stand (${Values.showCounter(last, vehicle.odo_unit)})"
        else -> null
    }
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), singleLine = true, isError = note != null,
        label = { Text(if (vehicle.odo_unit == "h") label.replace("Kilometerstand", "Stundenzähler") else label) },
        suffix = { Text(Values.counterUnit(vehicle.odo_unit)) },
        supportingText = (note ?: hint)?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
    )
}

@Composable
private fun DecimalField(label: String, value: String, unit: String?, invalid: Boolean, hint: String? = null, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), singleLine = true, isError = invalid,
        label = { Text(label) },
        suffix = unit?.let { { Text(it) } },
        supportingText = (if (invalid) "Bitte eine gültige Zahl eingeben" else hint)?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
    )
}

/** Höchstens 255 Zeichen, wie der Server sie annimmt. */
@Composable
private fun PlainField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, { onChange(it.take(255)) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) },
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
    )
}

/**
 * Ein Ort, den die App auf Knopfdruck einträgt, und von selbst, sobald `active` gilt, solange
 * niemand etwas getippt hat. Bei jeder Rückkehr in die App wird er neu ermittelt, damit kein alter
 * Standort stehen bleibt.
 * `subject` benennt, was gesucht wird: Ändert es sich, sucht die App neu.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaceField(
    label: String, value: String, active: Boolean, locating: Boolean, onLocating: (Boolean) -> Unit,
    subject: Any?, find: suspend (Context) -> Lookup, onChange: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val change by rememberUpdatedState(onChange)
    val search by rememberUpdatedState(find)
    var typed by rememberSaveable { mutableStateOf(false) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }
    var options by remember { mutableStateOf(emptyList<String>()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answer ->
        if (answer.values.any { it }) attempt++
        else note = "Kein Zugriff auf den Standort. Erlauben unter Einstellungen → Apps → NextFleet."
    }
    LaunchedEffect(lifecycle, active, requested, typed, attempt, subject) {
        if (!(active || requested) || typed) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!Places.allowed(context)) return@repeatOnLifecycle
            onLocating(true)
            note = null
            options = emptyList()
            change("")
            try {
                val found = search(context)
                options = found.options.map { it.take(255) }
                note = found.note
                options.firstOrNull()?.let { change(it) }
            } finally {
                onLocating(false)
            }
        }
    }
    Column {
        OutlinedTextField(
            value, { typed = true; note = null; onChange(it.take(255)) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(label) },
            supportingText = (if (locating) "Standort wird ermittelt …" else note)?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        )
        if (options.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { FilterChip(it == value, { typed = true; onChange(it) }, { Text(it) }) }
        }
        if (!locating) TextButton({
            typed = false
            requested = true
            if (Places.allowed(context)) attempt++ else ask.launch(Places.PERMISSIONS)
        }) { Text("Aktuellen Standort einsetzen") }
    }
}

/** Von oder Nach: die Adresse, an der das Gerät steht. */
@Composable
private fun AddressField(
    label: String, value: String, active: Boolean, model: AppViewModel,
    locating: Boolean, onLocating: (Boolean) -> Unit, onChange: (String) -> Unit,
) = PlaceField(
    label, value, active, locating, onLocating, null,
    { Places.address(it, model.map) }, onChange,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choice(options: List<Pair<String, String>>, selected: String?, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (id, name) -> FilterChip(id == selected, { onSelect(id) }, { Text(name) }) }
    }
}

/** `null` heisst «jetzt» und wird erst beim Absenden zur Uhrzeit. */
@Composable
private fun MomentField(label: String, at: Long?, error: String? = null, onChange: (Long) -> Unit) {
    val context = LocalContext.current
    val note = error ?: if (inFuture(at)) "Liegt in der Zukunft" else null
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$label: ${at?.let { showTime(it) } ?: "jetzt"}", Modifier.weight(1f))
            TextButton({ pickMoment(context, at, onChange) }) { Text("Ändern") }
        }
        if (note != null) Text(note, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}

private fun pickMoment(context: Context, at: Long?, onPicked: (Long) -> Unit) {
    val zone = ZoneId.systemDefault()
    val start = LocalDateTime.ofInstant(at?.let(Instant::ofEpochSecond) ?: Instant.now(), zone)
    DatePickerDialog(context, { _, year, month, day ->
        TimePickerDialog(context, { _, hour, minute ->
            onPicked(LocalDateTime.of(year, month + 1, day, hour, minute).atZone(zone).toEpochSecond())
        }, start.hour, start.minute, DateFormat.is24HourFormat(context)).show()
    }, start.year, start.monthValue - 1, start.dayOfMonth).show()
}

private fun moment(at: Long?) = Moment.now().let { if (at == null) it else it.copy(at = at) }

private fun inFuture(at: Long?) = at != null && at > Instant.now().epochSecond

private fun showTime(at: Long, zone: String = ZoneId.systemDefault().id): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).format(Instant.ofEpochSecond(at).atZone(ZoneId.of(zone)))
