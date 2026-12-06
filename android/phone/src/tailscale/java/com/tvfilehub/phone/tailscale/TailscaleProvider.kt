package com.tvfilehub.phone.tailscale

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tvfilehub.core.common.Constants
import com.tvfilehub.core.common.QrCodeGenerator
import com.tvfilehub.phone.ui.theme.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import tsbridge.Tsbridge
import java.io.File
import java.net.NetworkInterface

object TailscaleProvider {
    private const val TAG = "PhoneTailscaleProvider"
    private const val PREF_FILE = "tvfilehub_phone_tailscale_prefs"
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
        val rawModel = (Build.MODEL ?: "phone").lowercase().replace(Regex("[^a-z0-9-]"), "-").trim('-')
        val hostname = "linkplay-phone-${rawModel.ifBlank { "mobile" }}".take(40)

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

                    if (state == "Connected" && targetHost.isNotBlank() && forwardersStartedForHost != targetHost) {
                        runCatching {
                            val pHttp = runCatching {
                                Tsbridge.startForwarder(18081L, targetHost, Constants.DEFAULT_HTTP_PORT.toLong())
                            }.getOrElse {
                                Tsbridge.startForwarder(0L, targetHost, Constants.DEFAULT_HTTP_PORT.toLong())
                            }.toInt()

                            val pStream = runCatching {
                                Tsbridge.startForwarder(18891L, targetHost, Constants.DEFAULT_TORRENT_STREAM_PORT.toLong())
                            }.getOrElse {
                                Tsbridge.startForwarder(0L, targetHost, Constants.DEFAULT_TORRENT_STREAM_PORT.toLong())
                            }.toInt()

                            httpPort = pHttp
                            streamPort = pStream
                            forwardersStartedForHost = targetHost
                            Log.d(TAG, "Started Phone Tailscale forwarders: http=$pHttp, stream=$pStream -> $targetHost")
                        }.onFailure { e ->
                            Log.e(TAG, "Failed starting forwarders to $targetHost", e)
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

    fun rewriteStreamUrl(rawUrl: String): String {
        val st = _status.value
        if (!st.enabled || st.state != "Connected") {
            return rawUrl
        }
        return try {
            val uri = Uri.parse(rawUrl)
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
        val iconTint = if (st.state == "Connected") SuccessGreen else DangerRed

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(DarkSurface)
                .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                .clickable(onClick = onClick)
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
    fun TailscaleDialog(onDismiss: () -> Unit) {
        val context = LocalContext.current
        val st by status.collectAsState()

        var remoteHostText by remember {
            mutableStateOf(
                st.remoteHost.ifBlank { getSavedRemoteHost(context) }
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
                        tint = if (st.state == "Connected") SuccessGreen else DangerRed
                    )
                    Text(
                        if (st.state == "Connected") "Tailscale Connected" else "Tailscale Login",
                        color = TextPrimary
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (st.error.isNotBlank()) {
                        Text(text = "Error: ${st.error}", color = DangerRed, fontSize = 12.sp)
                    }

                    if (st.state == "Connected") {
                        Text(
                            text = "Tailscale is logged in and active.",
                            color = SuccessGreen,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        OutlinedTextField(
                            value = remoteHostText,
                            onValueChange = { remoteHostText = it },
                            label = { Text("Tailscale Server Host / IP") },
                            placeholder = { Text("newtechnify") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { updateRemoteHost(context, remoteHostText) },
                                colors = ButtonDefaults.buttonColors(containerColor = PrimaryCyan)
                            ) {
                                Text("Save Server", color = DarkBackground)
                            }
                            Button(
                                onClick = { logout(context) },
                                colors = ButtonDefaults.buttonColors(containerColor = DangerRed)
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
                                    color = PrimaryCyan,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(22.dp)
                                )
                                Text(
                                    text = "Connecting to Tailscale & generating login...",
                                    color = TextPrimary,
                                    fontSize = 13.sp
                                )
                            }
                        }

                        if (st.state == "NeedsLogin" && st.authUrl.isNotBlank()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
                                    .padding(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                loginQrBitmap?.let { bmp ->
                                    Box(
                                        modifier = Modifier
                                            .size(160.dp)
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
                                Button(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(st.authUrl)))
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryCyan),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Open Tailscale Login in Browser", color = DarkBackground)
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CircularProgressIndicator(
                                        color = Color(0xFFF59E0B),
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text("Waiting for login approval...", color = Color(0xFFF59E0B), fontSize = 12.sp)
                                }
                            }
                        }

                        OutlinedTextField(
                            value = remoteHostText,
                            onValueChange = { remoteHostText = it },
                            label = { Text("Tailscale Server Host / IP") },
                            placeholder = { Text("newtechnify") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = authKeyText,
                            onValueChange = { authKeyText = it },
                            label = { Text("Optional Auth Key (tskey-auth-...)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (authKeyText.isNotBlank()) {
                            Button(
                                onClick = { start(context, remoteHostText, authKeyText) },
                                colors = ButtonDefaults.buttonColors(containerColor = PrimaryCyan)
                            ) {
                                Text("Connect with Auth Key", color = DarkBackground)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text("Close", color = PrimaryCyan)
                }
            },
            containerColor = DarkSurface
        )
    }
}
