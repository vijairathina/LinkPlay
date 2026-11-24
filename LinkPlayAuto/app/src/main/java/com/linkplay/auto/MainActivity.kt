package com.linkplay.auto

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.linkplay.auto.car.LinkPlayAutoSessionService
import com.linkplay.auto.server.LocalMediaServer

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var etServerAddress: EditText
    private lateinit var tvCarStatus: TextView
    private lateinit var phoneWebView: WebView
    private lateinit var btnPermissions: Button
    private var localServer: LocalMediaServer? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants.values.any { it }
        if (granted) {
            Toast.makeText(this, "Permissions granted! Scanning videos...", Toast.LENGTH_SHORT).show()
            btnPermissions.visibility = Button.GONE
            localServer?.refreshVideos()
            phoneWebView.reload()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences("LinkPlayAutoPrefs", Context.MODE_PRIVATE)

        etServerAddress = findViewById(R.id.etServerAddress)
        tvCarStatus = findViewById(R.id.tvCarStatus)
        phoneWebView = findViewById(R.id.phoneWebView)
        btnPermissions = findViewById(R.id.btnPermissions)

        val savedAddress = prefs.getString("companion_server", "http://192.168.0.14:8080") ?: "http://192.168.0.14:8080"
        etServerAddress.setText(savedAddress)

        // Start Local Media Server
        localServer = LinkPlayAutoSessionService.ensureServerStarted(applicationContext)
        localServer?.companionServerAddress = savedAddress

        setupWebView()
        setupListeners()
        checkPermissions()
    }

    private fun setupWebView() {
        phoneWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            allowContentAccess = true
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }

        phoneWebView.webViewClient = WebViewClient()
        phoneWebView.webChromeClient = WebChromeClient()

        val url = localServer?.playerUrl ?: "http://127.0.0.1:8899/car_player.html"
        phoneWebView.loadUrl(url)
    }

    private fun setupListeners() {
        findViewById<Button>(R.id.btnConnect).setOnClickListener {
            val addr = etServerAddress.text.toString().trim()
            if (addr.isNotEmpty()) {
                val fullUrl = if (!addr.startsWith("http://") && !addr.startsWith("https://")) "http://$addr" else addr
                prefs.edit().putString("companion_server", fullUrl).apply()
                localServer?.companionServerAddress = fullUrl
                phoneWebView.evaluateJavascript("window.LinkPlay && window.LinkPlay.setServerUrl('$fullUrl')", null)
                Toast.makeText(this, "Companion Server set: $fullUrl", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnChipLan).setOnClickListener {
            etServerAddress.setText("http://192.168.0.14:8080")
            findViewById<Button>(R.id.btnConnect).performClick()
        }

        findViewById<Button>(R.id.btnChipTailscale).setOnClickListener {
            etServerAddress.setText("http://100.68.187.96:8080")
            findViewById<Button>(R.id.btnConnect).performClick()
        }

        findViewById<Button>(R.id.btnPlayPause).setOnClickListener {
            phoneWebView.evaluateJavascript("window.LinkPlay && window.LinkPlay.togglePlay()", null)
        }

        findViewById<Button>(R.id.btnPrev).setOnClickListener {
            phoneWebView.evaluateJavascript("window.LinkPlay && window.LinkPlay.prevVideo()", null)
        }

        findViewById<Button>(R.id.btnNext).setOnClickListener {
            phoneWebView.evaluateJavascript("window.LinkPlay && window.LinkPlay.nextVideo()", null)
        }

        findViewById<Button>(R.id.btnReload).setOnClickListener {
            localServer?.refreshVideos()
            phoneWebView.reload()
        }

        btnPermissions.setOnClickListener {
            requestStoragePermissions()
        }
    }

    private fun checkPermissions() {
        val hasStorage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }

        val hasLocation = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

        if (!hasStorage || !hasLocation) {
            btnPermissions.visibility = Button.VISIBLE
            requestStoragePermissions()
        } else {
            btnPermissions.visibility = Button.GONE
        }
    }

    private fun requestStoragePermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            perms.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        perms.add(Manifest.permission.ACCESS_FINE_LOCATION)
        perms.add(Manifest.permission.ACCESS_COARSE_LOCATION)

        permissionLauncher.launch(perms.toTypedArray())
    }

    override fun onDestroy() {
        super.onDestroy()
        phoneWebView.destroy()
    }
}
