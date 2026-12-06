package com.tvfilehub.tv.tailscale

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tvfilehub.core.common.Constants
import com.tvfilehub.core.common.QrCodeGenerator
import com.tvfilehub.tv.ui.theme.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import tsbridge.Tsbridge
import java.io.File
import java.net.NetworkInterface

object TailscaleProvider {
    private const val TAG = "TailscaleProvider"
    private const val PREF_FILE = "tvfilehub_tailscale_prefs"
    private const val KEY_ENABLED = "ts_enabled"
    private const val KEY_REMOTE_HOST = "ts_remote_host"
    private const val KEY_AUTH_KEY = "ts_auth_key"
    private const val DEFAULT_REMOTE_HOST = "newtechnify"

    const val isAvailable: Boolean = true

    private val _status = MutableStateFlow(TailscaleStatus(isSupported = true))
    val status: StateFlow<TailscaleStatus> = _status

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private var forwardersStartedForHost: String? = null
    private var receiverProxyStartedPort: Int = 0
    private var lastReceiverPort: Int = 0

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_ENABLED, false)
        val remoteHost = (prefs.getString(KEY_REMOTE_HOST, DEFAULT_REMOTE_HOST) ?: DEFAULT_REMOTE_HOST)
            .ifBlank { DEFAULT_REMOTE_HOST }
        val authKey = prefs.getString(KEY_AUTH_KEY, "") ?: ""
        _status.value = _status.value.copy(
            isSupported = true,
            enabled = enabled,
            remoteHost = remoteHost
        )
        if (enabled) {
            start(context, remoteHost, authKey)
        }
    }

    fun start(context: Context, remoteHost: String, authKey: String = "") {
        val cleanHost = remoteHost.trim().ifBlank { DEFAULT_REMOTE_HOST }
        val cleanKey = authKey.trim()
        val prefs = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_ENABLED, true)
            .putString(KEY_REMOTE_HOST, cleanHost)
            .apply {
                if (cleanKey.isNotEmpty()) putString(KEY_AUTH_KEY, cleanKey)
            }
            .apply()

        forwardersStartedForHost = null
        _status.value = _status.value.copy(
            isSupported = true,
            enabled = true,
            state = "Starting",
            remoteHost = cleanHost,
            error = ""
        )

        val stateDir = File(context.filesDir, "tailscale_state").apply { mkdirs() }.absolutePath
        val rawModel = (Build.MODEL ?: "tv").lowercase().replace(Regex("[^a-z0-9-]"), "-").trim('-')
        val hostname = "linkplay-${rawModel.ifBlank { "tv" }}".take(40)

        scope.launch {
            try {
                syncInterfacesToBridge()
                Tsbridge.start(stateDir, hostname, cleanKey)
                startPolling(cleanHost)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to start tsbridge", t)
                _status.value = _status.value.copy(
                    state = "Error",
                    error = t.message ?: "Failed to start Tailscale"
                )
            }
        }
    }

    private fun syncInterfacesToBridge() {
        runCatching {
            val arr = JSONArray()
            val en = NetworkInterface.getNetworkInterfaces() ?: return
            while (en.hasMoreElements()) {
                val nif = en.nextElement()
                val addrsArr = JSONArray()
                nif.interfaceAddresses?.forEach { ia ->
                    val hostAddr = ia.address?.hostAddress?.substringBefore('%')
                    if (!hostAddr.isNullOrBlank()) {
                        val prefix = ia.networkPrefixLength.toInt().coerceAtLeast(1)
                        addrsArr.put("$hostAddr/$prefix")
                    }
                }
                val obj = JSONObject().apply {
                    put("name", nif.name ?: "")
                    put("index", nif.index)
                    put("mtu", runCatching { nif.mtu }.getOrDefault(1500))
                    put("up", runCatching { nif.isUp }.getOrDefault(true))
                    put("loopback", runCatching { nif.isLoopback }.getOrDefault(false))
                    put("multicast", runCatching { nif.supportsMulticast() }.getOrDefault(true))
                    put("addrs", addrsArr)
                }
                arr.put(obj)
            }
            Tsbridge.setInterfacesJSON(arr.toString())
        }
    }

    private fun startPolling(remoteHost: String) {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                try {
                    val jsonStr = Tsbridge.getStatusJSON()
                    val obj = JSONObject(jsonStr)
                    val state = obj.optString("state", "Disconnected")
                    val authUrl = obj.optString("authUrl", "")
                    val selfIp = obj.optString("selfIp", "")
                    val selfDns = obj.optString("selfDns", "")
                    val err = obj.optString("error", "")

                    var httpPort = _status.value.localHttpPort
                    var streamPort = _status.value.localStreamPort
                    val targetHost = _status.value.remoteHost.ifBlank { remoteHost }.trim()

                    if (state == "Connected") {
                        if (targetHost.isNotBlank() && forwardersStartedForHost != targetHost) {
                            runCatching {
                                val pHttp = runCatching {
                                    Tsbridge.startForwarder(18080L, targetHost, Constants.DEFAULT_HTTP_PORT.toLong())
                                }.getOrElse {
                                    Tsbridge.startForwarder(0L, targetHost, Constants.DEFAULT_HTTP_PORT.toLong())
                                }.toInt()

                                val pStream = runCatching {
                                    Tsbridge.startForwarder(18890L, targetHost, Constants.DEFAULT_TORRENT_STREAM_PORT.toLong())
                                }.getOrElse {
                                    Tsbridge.startForwarder(0L, targetHost, Constants.DEFAULT_TORRENT_STREAM_PORT.toLong())
                                }.toInt()

                                httpPort = pHttp
                                streamPort = pStream
                                forwardersStartedForHost = targetHost
                                Log.d(TAG, "Started Tailscale forwarders: http=$pHttp, stream=$pStream -> $targetHost")
                            }.onFailure { e ->
                                Log.e(TAG, "Failed starting forwarders to $targetHost", e)
                            }
                        }
                        if (lastReceiverPort > 0 && receiverProxyStartedPort != lastReceiverPort) {
                            runCatching {
                                Tsbridge.startReverseProxy(8080L, lastReceiverPort.toLong())
                                receiverProxyStartedPort = lastReceiverPort
                            }
                        }
                    }

                    _status.value = _status.value.copy(
                        isSupported = true,
                        state = state,
                        authUrl = authUrl,
                        selfIp = selfIp,
                        selfDns = selfDns,
                        localHttpPort = httpPort,
                        localStreamPort = streamPort,
                        error = err
                    )
                    delay(if (state == "Connected") 5000L else 400L)
                } catch (t: Throwable) {
                    Log.w(TAG, "Poll error: ${t.message}")
                    delay(1000L)
                }
            }
        }
    }

    fun stop(context: Context) {
        pollJob?.cancel()
        pollJob = null
        forwardersStartedForHost = null
        receiverProxyStartedPort = 0
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, false).apply()

        scope.launch {
            runCatching { Tsbridge.stop() }
            _status.value = _status.value.copy(
                enabled = false,
                state = "Disconnected",
                authUrl = "",
                selfIp = "",
                selfDns = "",
                localHttpPort = 0,
                localStreamPort = 0,
                error = ""
            )
        }
    }

    fun logout(context: Context) {
        scope.launch {
            runCatching { Tsbridge.logout() }
            stop(context)
            runCatching {
                File(context.filesDir, "tailscale_state").deleteRecursively()
            }
        }
    }

    fun startReceiverProxy(localPort: Int) {
        if (localPort <= 0) return
        lastReceiverPort = localPort
        if (_status.value.state == "Connected" && receiverProxyStartedPort != localPort) {
            scope.launch {
                runCatching {
                    Tsbridge.startReverseProxy(8080L, localPort.toLong())
                    receiverProxyStartedPort = localPort
                }
            }
        }
    }

    fun getSavedRemoteHost(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        return (prefs.getString(KEY_REMOTE_HOST, DEFAULT_REMOTE_HOST) ?: DEFAULT_REMOTE_HOST)
            .ifBlank { DEFAULT_REMOTE_HOST }
    }

    fun updateRemoteHost(context: Context, remoteHost: String) {
        val clean = remoteHost.trim().ifBlank { DEFAULT_REMOTE_HOST }
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit().putString(KEY_REMOTE_HOST, clean).apply()
        if (_status.value.remoteHost != clean) {
            _status.value = _status.value.copy(remoteHost = clean)
            if (_status.value.enabled) {
                start(context, clean, "")
            }
        }
    }

    fun rewriteStreamUrl(rawUrl: String): String {
        val st = _status.value
        if (!st.enabled || st.state != "Connected") {
            return rawUrl
        }
        return try {
            val uri = android.net.Uri.parse(rawUrl)
            val port = uri.port
            when {
                port == Constants.DEFAULT_TORRENT_STREAM_PORT && st.localStreamPort > 0 ->
                    uri.buildUpon().encodedAuthority("127.0.0.1:${st.localStreamPort}").build().toString()
                port == Constants.DEFAULT_HTTP_PORT && st.localHttpPort > 0 ->
                    uri.buildUpon().encodedAuthority("127.0.0.1:${st.localHttpPort}").build().toString()
                else -> rawUrl
            }
        } catch (_: Throwable) {
            rawUrl
        }
    }

    @Composable
    fun TailscaleHeaderBadge(onClick: () -> Unit) {
        val st by status.collectAsState()
        var isFocused by remember { mutableStateOf(false) }
        val iconTint = if (st.state == "Connected") TvSuccess else TvDanger

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .clip(CircleShape)
                .background(if (isFocused) TvPrimary.copy(alpha = 0.25f) else TvSurface)
                .border(
                    width = if (isFocused) 2.dp else 1.dp,
                    color = if (isFocused) TvFocusBorder else Color.White.copy(alpha = 0.14f),
                    shape = CircleShape
                )
                .onFocusChanged { isFocused = it.isFocused }
                .clickable(onClick = onClick)
                .padding(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.VpnLock,
                contentDescription = if (st.state == "Connected") "Tailscale Connected" else "Tailscale Disconnected",
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
        }
    }

    @Composable
    fun TailscaleDialog(
        currentServerIp: String,
        onApplyServerAddress: (String) -> Unit,
        onDismiss: () -> Unit
    ) {
        val context = androidx.compose.ui.platform.LocalContext.current
        val st by status.collectAsState()

        var remoteHostText by remember {
            mutableStateOf(
                st.remoteHost.ifBlank {
                    (context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                        .getString(KEY_REMOTE_HOST, DEFAULT_REMOTE_HOST) ?: DEFAULT_REMOTE_HOST)
                        .ifBlank { DEFAULT_REMOTE_HOST }
                }
            )
        }
        var authKeyText by remember { mutableStateOf("") }

        val loginQrBitmap by produceState<Bitmap?>(initialValue = null, st.authUrl) {
            value = if (st.authUrl.isNotBlank()) {
                withContext(Dispatchers.Default) {
                    QrCodeGenerator.generateQrBitmap(st.authUrl, 260)
                }
            } else {
                null
            }
        }

        // Auto-start Tailscale when opening dialog while logged out so QR appears right away
        LaunchedEffect(Unit) {
            if (st.state == "Disconnected" || st.state == "Error") {
                start(context, remoteHostText, authKeyText)
            }
        }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        Icons.Default.VpnLock,
                        contentDescription = null,
                        tint = if (st.state == "Connected") TvSuccess else TvDanger
                    )
                    Text(
                        if (st.state == "Connected") "Tailscale Connected" else "Tailscale Login",
                        color = Color.White
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (st.error.isNotBlank()) {
                        Text(text = "Error: ${st.error}", color = TvDanger, fontSize = 12.sp)
                    }

                    if (st.state == "Connected") {
                        Text(
                            text = "Tailscale is logged in and active.",
                            color = TvSuccess,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        Column {
                            Text("Server Tailscale IP or MagicDNS:", color = Color.White, fontSize = 13.sp)
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedTextField(
                                value = remoteHostText,
                                onValueChange = { remoteHostText = it },
                                placeholder = { Text("100.x.x.x or raspberrypi.ts.net", color = TvTextSecondary, fontSize = 12.sp) },
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = TvPrimary,
                                    unfocusedBorderColor = TvTextSecondary,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                )
                            )
                        }

                        if (st.localHttpPort > 0) {
                            Text(
                                text = "Tunnel active: 127.0.0.1:${st.localHttpPort} → ${st.remoteHost}:8080",
                                color = TvPrimary,
                                fontSize = 12.sp
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { start(context, remoteHostText, "") },
                                colors = ButtonDefaults.buttonColors(containerColor = TvPrimary)
                            ) {
                                Text("Save Server", color = TvBackground)
                            }
                            Button(
                                onClick = { logout(context) },
                                colors = ButtonDefaults.buttonColors(containerColor = TvDanger)
                            ) {
                                Text("Logout", color = Color.White)
                            }
                        }
                    } else {
                        if (st.state == "Starting" || (st.state == "NeedsLogin" && st.authUrl.isBlank())) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    color = TvPrimary,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(24.dp)
                                )
                                Text(
                                    text = "Connecting to Tailscale & generating login QR...",
                                    color = Color.White,
                                    fontSize = 13.sp
                                )
                            }
                        }

                        if (st.state == "NeedsLogin" && st.authUrl.isNotBlank()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                loginQrBitmap?.let { bmp ->
                                    Box(
                                        modifier = Modifier
                                            .size(168.dp)
                                            .background(Color.White, RoundedCornerShape(10.dp))
                                            .padding(6.dp)
                                    ) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = "Tailscale Login QR",
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Scan QR with phone to sign in:", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(st.authUrl, color = TvPrimary, fontSize = 11.sp)
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            color = TvWarning,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = "Waiting for login approval...",
                                            color = TvWarning,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }

                        Column {
                            Text("Server Tailscale IP or MagicDNS:", color = Color.White, fontSize = 13.sp)
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedTextField(
                                value = remoteHostText,
                                onValueChange = { remoteHostText = it },
                                placeholder = { Text("100.x.x.x or raspberrypi.ts.net", color = TvTextSecondary, fontSize = 12.sp) },
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = TvPrimary,
                                    unfocusedBorderColor = TvTextSecondary,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                )
                            )
                        }

                        Column {
                            Text("Optional Auth Key (tskey-auth-...):", color = Color.White, fontSize = 13.sp)
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedTextField(
                                value = authKeyText,
                                onValueChange = { authKeyText = it },
                                placeholder = { Text("Leave blank for QR login", color = TvTextSecondary, fontSize = 12.sp) },
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = TvPrimary,
                                    unfocusedBorderColor = TvTextSecondary,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                )
                            )
                        }

                        if (authKeyText.isNotBlank()) {
                            Button(
                                onClick = { start(context, remoteHostText, authKeyText) },
                                colors = ButtonDefaults.buttonColors(containerColor = TvPrimary)
                            ) {
                                Text("Connect with Auth Key", color = TvBackground)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (st.localHttpPort > 0) {
                    Button(
                        onClick = {
                            onApplyServerAddress("127.0.0.1:${st.localHttpPort}")
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = TvSuccess)
                    ) {
                        Text("Use Tailscale Tunnel", color = Color.Black)
                    }
                } else {
                    TextButton(onClick = onDismiss) {
                        Text("Done", color = TvPrimary)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text("Close", color = TvTextSecondary)
                }
            },
            containerColor = TvSurface
        )
    }
}
