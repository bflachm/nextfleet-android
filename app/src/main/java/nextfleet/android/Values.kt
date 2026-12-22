package nextfleet.android

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat

/** Umrechnung zwischen dem, was man tippt, und den Ganzzahlen der API. */
object Values {
    private const val MAX_COUNTER = 1_000_000_000L
    private val MAX_DECIMAL = BigDecimal("1000000000")
    private val GROUPING = Regex("[\\s'’\u00A0\u202F]")

    /** Zählerstand als ganze Zahl; `null`, wenn es keine ist. */
    fun counter(text: String): Long? =
        text.replace(GROUPING, "")
            .takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }
            ?.toLongOrNull()?.takeIf { it <= MAX_COUNTER }

    /** Tausendstel der Einheit (Liter, Gallone, kg) bzw. Wattstunden; grösser als null. */
    fun thousandths(text: String): Long? = scaled(text, 3)?.takeIf { it > 0 }

    /** Betrag in Hundertsteln der Währung. */
    fun cents(text: String): Long? = scaled(text, 2)

    /** Komma und Punkt sind beide Dezimaltrennzeichen. Zu viele Stellen werden nicht gerundet, sondern abgelehnt. */
    private fun scaled(text: String, digits: Int): Long? {
        val plain = text.replace(GROUPING, "").replace(',', '.')
        if (!plain.matches(Regex("[0-9]+(\\.[0-9]{0,$digits})?"))) return null
        val value = BigDecimal(plain.trimEnd('.').ifEmpty { return null })
        if (value > MAX_DECIMAL) return null
        return value.movePointRight(digits).longValueExact()
    }

    fun showCounter(value: Long, unit: String): String =
        NumberFormat.getIntegerInstance().format(value) + " " + counterUnit(unit)

    fun showCents(cents: Long, currency: String?): String =
        listOfNotNull(decimal(BigDecimal.valueOf(cents, 2), 2), currency).joinToString(" ")

    fun showAmount(thousandths: Long, unit: String): String =
        decimal(BigDecimal.valueOf(thousandths, 3), 2, 3) + " " + unit

    /** Preis pro Einheit, nur zur Kontrolle; gespeichert wird, was der Server ableitet. */
    fun unitPrice(cents: Long, thousandths: Long, currency: String?, unit: String): String {
        val price = BigDecimal(cents).multiply(BigDecimal.TEN).divide(BigDecimal(thousandths), 3, RoundingMode.HALF_UP)
        return listOfNotNull(decimal(price, 3), currency).joinToString(" ") + "/" + unit
    }

    private fun decimal(value: BigDecimal, min: Int, max: Int = min): String =
        NumberFormat.getNumberInstance().apply {
            minimumFractionDigits = min
            maximumFractionDigits = max
        }.format(value)

    fun counterUnit(unit: String) = when (unit) {
        "mi" -> "mi"
        "h" -> "h"
        else -> "km"
    }

    fun amountUnit(vehicle: Vehicle, energy: String) = when (energy) {
        "electric" -> "kWh"
        "cng" -> when (vehicle.gas_unit) {
            "m3" -> "m³"
            "kg" -> "kg"
            else -> vehicle.gas_unit.uppercase()
        }
        else -> if (vehicle.volume_unit == "l") "l" else "gal"
    }

    fun energyName(energy: String) = when (energy) {
        "petrol" -> "Benzin"
        "diesel" -> "Diesel"
        "lpg" -> "Autogas (LPG)"
        "cng" -> "Erdgas (CNG)"
        "electric" -> "Strom"
        else -> energy
    }

    val ENERGIES = listOf("petrol", "diesel", "lpg", "cng", "electric")
    val CATEGORIES = listOf("business" to "Geschäftlich", "private" to "Privat", "commute" to "Arbeitsweg")
}
