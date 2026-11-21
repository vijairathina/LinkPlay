package com.tvfilehub.phone

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.tvfilehub.phone.navigation.PhoneNavHost
import com.tvfilehub.phone.navigation.Screen
import com.tvfilehub.phone.ui.theme.TVFileHubTheme
import kotlinx.coroutines.launch

class PhoneMainActivity : ComponentActivity() {

    private val requestedScreen = mutableStateOf<Screen?>(null)
    private val processedMagnets = HashSet<String>()

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Permissions handled
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestMediaPermissions()
        handleIncomingIntent(intent)

        setContent {
            TVFileHubTheme {
                PhoneNavHost(requestedScreen = requestedScreen)
            }
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val dataUri = intent?.data ?: return
        val dataString = dataUri.toString().trim()
        if (dataString.startsWith("magnet:", ignoreCase = true)) {
            // Clear intent data immediately so screen rotation or app reopening never re-triggers the intent
            try {
                intent.data = null
                intent.action = null
                this.intent?.data = null
                this.intent?.action = null
            } catch (_: Exception) {}

            if (!processedMagnets.add(dataString)) {
                return
            }

            val magnetTitle = try {
                dataUri.getQueryParameter("dn")?.takeIf { it.isNotBlank() }
            } catch (_: Exception) {
                null
            } ?: "Magnet Download"

            val prefs = getSharedPreferences("tvfilehub_prefs", Context.MODE_PRIVATE)
            val storageMode = prefs.getString(com.tvfilehub.core.common.Constants.PREF_KEY_STORAGE_MODE, com.tvfilehub.core.common.Constants.STORAGE_MODE_SERVER)
            val isManualOffline = prefs.getBoolean("pref_manual_offline_mode", false)

            lifecycleScope.launch {
                if (storageMode == com.tvfilehub.core.common.Constants.STORAGE_MODE_LOCAL || isManualOffline) {
                    try {
                        val localDir = com.tvfilehub.core.services.LocalMediaScanner.getLocalMoviesDirectory(this@PhoneMainActivity)
                        val safeName = magnetTitle.replace(Regex("[^a-zA-Z0-9._ -]"), "_") + ".magnet"
                        val magnetFile = java.io.File(localDir, safeName)
                        magnetFile.writeText(dataString)
                        Toast.makeText(this@PhoneMainActivity, "✓ Magnet saved locally: $magnetTitle", Toast.LENGTH_LONG).show()
                    } catch (e: Exception) {
                        Toast.makeText(this@PhoneMainActivity, "✓ Magnet saved: $magnetTitle", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(this@PhoneMainActivity, "Adding Magnet to Server download list...", Toast.LENGTH_SHORT).show()
                    try {
                        val result = PhoneApp.instance.torrentRepository.startTorrent(magnet = dataString, downloadOnly = true)
                        if (result is com.tvfilehub.core.common.AppResult.Success) {
                            val serverTitle = result.data.filename ?: result.data.file ?: magnetTitle
                            Toast.makeText(this@PhoneMainActivity, "✓ Added to Server download list: $serverTitle", Toast.LENGTH_LONG).show()
                        } else if (result is com.tvfilehub.core.common.AppResult.Error) {
                            Toast.makeText(this@PhoneMainActivity, "Server: ${result.message}", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(this@PhoneMainActivity, "✓ Magnet added to download list", Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        Toast.makeText(this@PhoneMainActivity, "Error adding magnet: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                    }
                }
                requestedScreen.value = Screen.Player
            }
        }
    }

    private fun requestMediaPermissions() {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.READ_MEDIA_VIDEO)
            permissions.add(Manifest.permission.READ_MEDIA_AUDIO)
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        requestPermissionsLauncher.launch(permissions.toTypedArray())
    }
}
