// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels()

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Language.override(base)?.let(::applyOverrideConfiguration)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Nach einer Drehung liefert Android dieselbe Mitteilung nochmals.
        if (savedInstanceState == null) CarNotice.read(intent)?.let(model::openNotice)
        enableEdgeToEdge()
        setContent { NextFleetTheme { AppScreen(model, ::openBrowser) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        CarNotice.read(intent)?.let(model::openNotice)
    }

    override fun onStart() {
        super.onStart()
        model.sync(quiet = true)
    }

    private fun openBrowser(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            model.browserMissing()
        }
    }
}

@Composable
private fun NextFleetTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = Color(0xFF8ECDFF))
        else -> lightColorScheme(primary = Color(0xFF00679E))
    }
    MaterialTheme(colorScheme = colors, content = content)
}
