package fr.floran.vraisbonsplans

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.floran.vraisbonsplans.scan.ScanScheduler
import fr.floran.vraisbonsplans.scan.ScanSettingsStore
import fr.floran.vraisbonsplans.ui.BackgroundSetup
import fr.floran.vraisbonsplans.ui.MainScreen
import fr.floran.vraisbonsplans.ui.VraisBonsPlansTheme

class MainActivity : ComponentActivity() {

    /** Refreshed in onResume: the user comes back from the battery settings screen. */
    private var isBatteryUnrestricted by mutableStateOf(false)

    /** Text shared from another app (the idealo app's "Partager"); null once dismissed. */
    private var sharedText by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        ScanScheduler.apply(this, ScanSettingsStore.read(this))
        // "autorun" extra lets a scan be started through adb without touching the screen.
        // Debug builds only: in release any app could otherwise start scans through this intent.
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable && intent.getBooleanExtra(EXTRA_AUTORUN, false)) ScanScheduler.scanNow(this)
        // On recreation (theme change, process death) the launch intent is delivered again:
        // the saved value is used instead, so a dismissed shared product does not come back.
        if (savedInstanceState == null) readSharedText(intent)
        else sharedText = savedInstanceState.getString(STATE_SHARED_TEXT)
        setContent {
            VraisBonsPlansTheme {
                // Surface gives every Text the theme's content color (black text on dark background otherwise).
                Surface(color = MaterialTheme.colorScheme.background) {
                    MainScreen(isBatteryUnrestricted, sharedText, onSharedDismiss = { sharedText = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readSharedText(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_SHARED_TEXT, sharedText)
    }

    private fun readSharedText(intent: Intent) {
        // Some apps share styled text (a CharSequence, not a String): getStringExtra would return null.
        // Capped: a huge shared text would only slow the link search down.
        if (intent.action == Intent.ACTION_SEND) {
            sharedText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.take(MAXIMUM_SHARED_TEXT_LENGTH)
        }
    }

    override fun onResume() {
        super.onResume()
        isBatteryUnrestricted = BackgroundSetup.isBatteryUnrestricted(this)
    }

    companion object {
        const val EXTRA_AUTORUN = "autorun"
        private const val STATE_SHARED_TEXT = "shared_text"
        private const val MAXIMUM_SHARED_TEXT_LENGTH = 10_000
    }
}
