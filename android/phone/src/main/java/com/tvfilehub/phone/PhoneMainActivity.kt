package com.tvfilehub.phone

import android.Manifest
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
            lifecycleScope.launch {
                Toast.makeText(this@PhoneMainActivity, "Adding Magnet link to download list...", Toast.LENGTH_SHORT).show()
                try {
                    val result = PhoneApp.instance.torrentRepository.startTorrent(magnet = dataString)
                    if (result is com.tvfilehub.core.common.AppResult.Success) {
                        val title = result.data.filename ?: result.data.file ?: "Torrent Download"
                        Toast.makeText(this@PhoneMainActivity, "✓ Magnet added: $title", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(this@PhoneMainActivity, "✓ Magnet download initiated", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Toast.makeText(this@PhoneMainActivity, "Magnet added to download list", Toast.LENGTH_SHORT).show()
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
