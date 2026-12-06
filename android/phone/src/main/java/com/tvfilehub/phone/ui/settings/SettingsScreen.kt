package com.tvfilehub.phone.ui.settings

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tvfilehub.core.common.Constants
import com.tvfilehub.core.models.OperatingMode
import com.tvfilehub.core.network.ApiClient
import com.tvfilehub.core.services.LocalMediaScanner
import com.tvfilehub.phone.PhoneApp
import com.tvfilehub.phone.ui.theme.*

@Composable
fun LinkPlayToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 25.dp else 3.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "thumbOffset"
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) PrimaryCyan else Color(0xFF262035),
        label = "trackColor"
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) PrimaryCyan.copy(alpha = 0.8f) else Color(0xFF4A4063),
        label = "borderColor"
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) Color(0xFF0A0E17) else Color(0xFFCBD5E1),
        label = "thumbColor"
    )

    Box(
        modifier = modifier
            .width(52.dp)
            .height(30.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(trackColor)
            .border(1.5.dp, borderColor, RoundedCornerShape(15.dp))
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onCheckedChange(!checked)
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .padding(start = thumbOffset)
                .size(24.dp)
                .shadow(elevation = if (checked) 4.dp else 2.dp, shape = CircleShape)
                .clip(CircleShape)
                .background(thumbColor)
        )
    }
}

@Composable
fun SettingsScreen(
    useTailscaleVpn: Boolean = true,
    onUseTailscaleVpnChange: (Boolean) -> Unit = {},
    onOpenTailscaleDialog: () -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("tvfilehub_prefs", Context.MODE_PRIVATE) }

    val operatingMode by PhoneApp.instance.serverHealthTracker.operatingMode.collectAsState()
    var isManualOffline by remember {
        mutableStateOf(prefs.getBoolean("pref_manual_offline_mode", false))
    }
    var showLocalFiles by remember {
        mutableStateOf(prefs.getBoolean(Constants.PREF_KEY_SHOW_LOCAL_FILES, false))
    }

    var serverIp by remember {
        mutableStateOf(prefs.getString(Constants.PREF_KEY_SERVER_IP, Constants.DEFAULT_SERVER_HOST) ?: Constants.DEFAULT_SERVER_HOST)
    }
    var storageMode by remember {
        mutableStateOf(prefs.getString(Constants.PREF_KEY_STORAGE_MODE, Constants.STORAGE_MODE_USB) ?: Constants.STORAGE_MODE_USB)
    }
    var autoTorrent by remember {
        mutableStateOf(prefs.getBoolean(Constants.PREF_KEY_AUTO_TORRENT, true))
    }
    var isSavedToastVisible by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text(
                text = "Settings & Preferences",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary
            )
        }

        if (com.tvfilehub.phone.tailscale.TailscaleProvider.isAvailable) {
            item {
                val tsStatus by com.tvfilehub.phone.tailscale.TailscaleProvider.status.collectAsState()
                var tsHost by remember {
                    mutableStateOf(com.tvfilehub.phone.tailscale.TailscaleProvider.getSavedRemoteHost(context))
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Tailscale & Connection Mode", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = useTailscaleVpn,
                                onClick = { onUseTailscaleVpnChange(true) },
                                label = { Text("Tailscale VPN") }
                            )
                            FilterChip(
                                selected = !useTailscaleVpn,
                                onClick = { onUseTailscaleVpnChange(false) },
                                label = { Text("Local Server") }
                            )
                        }
                        if (useTailscaleVpn) {
                            OutlinedTextField(
                                value = tsHost,
                                onValueChange = { tsHost = it },
                                label = { Text("Tailscale Server Host / IP") },
                                placeholder = { Text("newtechnify") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = PrimaryCyan,
                                    unfocusedBorderColor = TextSecondary,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                )
                            )
                            Button(
                                onClick = {
                                    com.tvfilehub.phone.tailscale.TailscaleProvider.updateRemoteHost(context, tsHost)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = PrimaryCyan),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("Save Tailscale Server", color = DarkBackground)
                            }
                        }
                        OutlinedButton(onClick = onOpenTailscaleDialog) {
                            Text(
                                text = if (tsStatus.state == "Connected") "Tailscale: Connected (Manage / Logout)" else "Tailscale: Login with QR / Browser",
                                color = if (tsStatus.state == "Connected") SuccessGreen else PrimaryCyan
                            )
                        }
                    }
                }
            }
        }

        // Offline Mode Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Offline Mode (Standalone)",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Operate purely offline using local device storage without connecting to Companion Server",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                        }
                        LinkPlayToggle(
                            checked = isManualOffline,
                            onCheckedChange = { enabled ->
                                isManualOffline = enabled
                                prefs.edit().putBoolean("pref_manual_offline_mode", enabled).apply()
                                PhoneApp.instance.serverHealthTracker.setManualOffline(enabled)
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = DarkBackground)
                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "Current State:", fontSize = 12.sp, color = TextSecondary)
                        val (statusText, statusColor) = when (operatingMode) {
                            OperatingMode.ONLINE_BRIDGE -> Pair("Connected to Server", SuccessGreen)
                            OperatingMode.OFFLINE_MANUAL -> Pair("Manual Offline Mode", Color(0xFFF59E0B))
                            OperatingMode.OFFLINE_FALLBACK -> Pair("Server Unreachable (Offline)", DangerRed)
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = statusColor.copy(alpha = 0.2f)
                        ) {
                            Text(
                                text = statusText,
                                color = statusColor,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Local Storage Directory:",
                        fontSize = 11.sp,
                        color = TextSecondary
                    )
                    Text(
                        text = LocalMediaScanner.getLocalMoviesDirectory(context).absolutePath,
                        fontSize = 11.sp,
                        color = PrimaryCyan
                    )
                }
            }
        }

        // Show Local Storage Files Setting Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Show Local Storage Files",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Display videos and media found on device storage in player and media lists (Default: OFF)",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    }
                    LinkPlayToggle(
                        checked = showLocalFiles,
                        onCheckedChange = { enabled ->
                            showLocalFiles = enabled
                            prefs.edit().putBoolean(Constants.PREF_KEY_SHOW_LOCAL_FILES, enabled).apply()
                        }
                    )
                }
            }
        }

        // Server IP Settings Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Companion Server Address",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                    Text(
                        text = "Enter IP (LAN: 192.168.0.14 / Tailscale: 100.68.187.96) or Hostname (newtechnify). Optional port :8080",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = serverIp,
                        onValueChange = {
                            serverIp = it
                            isSavedToastVisible = false
                        },
                        label = { Text("Server IP or Hostname") },
                        placeholder = { Text("newtechnify or 192.168.0.14") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PrimaryCyan,
                            unfocusedBorderColor = TextSecondary,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        )
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SuggestionChip(
                            onClick = {
                                serverIp = "newtechnify"
                                isSavedToastVisible = false
                            },
                            label = { Text("newtechnify", fontSize = 11.sp) }
                        )
                        SuggestionChip(
                            onClick = {
                                serverIp = "192.168.0.14"
                                isSavedToastVisible = false
                            },
                            label = { Text("192.168.0.14", fontSize = 11.sp) }
                        )
                        SuggestionChip(
                            onClick = {
                                serverIp = "100.68.187.96"
                                isSavedToastVisible = false
                            },
                            label = { Text("100.68.187.96", fontSize = 11.sp) }
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            val trimmed = serverIp.trim()
                            prefs.edit().putString(Constants.PREF_KEY_SERVER_IP, trimmed).apply()
                            ApiClient.updateServerAddress(trimmed)
                            isSavedToastVisible = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryCyan),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Save Server Address", color = DarkBackground)
                    }
                    if (isSavedToastVisible) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(text = "✓ Active Address: ${ApiClient.getBaseUrl()}", color = SuccessGreen, fontSize = 12.sp)
                    }
                }
            }
        }

        // Storage Destination Setting
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Target Storage Mode",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                    Text(
                        text = "Select where uploads and downloads are saved",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = storageMode == Constants.STORAGE_MODE_USB,
                            onClick = {
                                storageMode = Constants.STORAGE_MODE_USB
                                prefs.edit().putString(Constants.PREF_KEY_STORAGE_MODE, storageMode).apply()
                            },
                            label = { Text("USB Drive") }
                        )
                        FilterChip(
                            selected = storageMode == Constants.STORAGE_MODE_LOCAL,
                            onClick = {
                                storageMode = Constants.STORAGE_MODE_LOCAL
                                prefs.edit().putString(Constants.PREF_KEY_STORAGE_MODE, storageMode).apply()
                            },
                            label = { Text("Local Flash") }
                        )
                        FilterChip(
                            selected = storageMode == Constants.STORAGE_MODE_SERVER,
                            onClick = {
                                storageMode = Constants.STORAGE_MODE_SERVER
                                prefs.edit().putString(Constants.PREF_KEY_STORAGE_MODE, storageMode).apply()
                            },
                            label = { Text("Server") }
                        )
                    }
                }
            }
        }

        // Auto Download Setting
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Auto-Download Torrents",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Automatically begin sequential download when a .torrent file is received",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    }
                    LinkPlayToggle(
                        checked = autoTorrent,
                        onCheckedChange = {
                            autoTorrent = it
                            prefs.edit().putBoolean(Constants.PREF_KEY_AUTO_TORRENT, it).apply()
                        }
                    )
                }
            }
        }

        // App Information Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "About LinkPlay",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = "Multi-Platform Version: 1.1.6", fontSize = 12.sp, color = TextSecondary)
                    Text(text = "Platforms: Tizen OS • Android TV • Android Phone • Android Auto", fontSize = 12.sp, color = TextSecondary)
                    Text(text = "Architecture: Clean Multi-Module Kotlin & Compose", fontSize = 12.sp, color = TextSecondary)
                }
            }
        }
    }
}
