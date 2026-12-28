package com.kotaksempit.laras.health

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.ui.Hint
import com.kotaksempit.laras.ui.Ink
import com.kotaksempit.laras.ui.ModuleScaffold
import com.kotaksempit.laras.ui.LarasTheme

/** What we do with health data. Android opens this from its own permission screens. */
class HealthInfoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val bars = SystemBarStyle.dark(Color.TRANSPARENT) // the app is dark whatever the phone is
        enableEdgeToEdge(bars, bars)
        super.onCreate(savedInstanceState)
        setContent {
            val gray by remember { Watch.gray }.collectAsState(initial = false)
            LarasTheme(gray) {
                ModuleScaffold("health data", onBack = ::finish) {
                    Hint(
                        "steps and runs go from your watch to health connect on this phone, and nowhere else. a run takes the " +
                            "path along if this phone recorded one. " +
                            "this app never reads your health data.",
                        Ink.Secondary,
                    )
                }
            }
        }
    }
}
