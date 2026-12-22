// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.core.content.edit
import java.util.Locale

/** Übersetzte Texte für Code ohne Oberfläche. */
fun interface Texts {
    operator fun invoke(@StringRes id: Int, vararg args: Any): String
}

/**
 * Die im Menü gewählte Sprache. Ohne Wahl gilt die des Geräts: Deutsch, wo es passt, sonst Englisch
 * (`res/values`). Liegt getrennt von den Kontodaten und bleibt deshalb beim Abmelden.
 */
object Language {
    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Sprachkürzel oder `null` für die Sprache des Geräts. */
    fun chosen(context: Context): String? = prefs(context).getString("language", null)

    fun choose(context: Context, tag: String?) = prefs(context).edit(commit = true) { putString("language", tag) }

    /** Nur die Sprache: Alles andere, etwa Dunkelmodus und Schriftgrösse, folgt weiter dem Gerät. */
    fun override(context: Context): Configuration? {
        val tag = chosen(context) ?: return null
        // Die Region bleibt, damit Datum und Wochenbeginn zum Land passen.
        val region = context.resources.configuration.locales[0].country
        return Configuration().apply {
            fontScale = 0f
            setLocale(Locale.Builder().setLanguage(tag).setRegion(region).build())
        }
    }

    fun wrap(context: Context): Context = override(context)?.let(context::createConfigurationContext) ?: context
}
