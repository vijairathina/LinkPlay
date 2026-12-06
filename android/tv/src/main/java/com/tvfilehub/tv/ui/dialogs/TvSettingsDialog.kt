package com.tvfilehub.tv.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tvfilehub.core.common.Constants
import com.tvfilehub.core.services.UsbDriveInfo
import com.tvfilehub.tv.ui.theme.*

@Composable
fun TvSettingsDialog(
    currentServerIp: String,
    currentStorageMode: String,
    currentManualOffline: Boolean = false,
    currentAutoAddToQueue: Boolean = false,
    currentUseTailscaleVpn: Boolean = true,
    availableUsbDrives: List<UsbDriveInfo> = emptyList(),
    currentSelectedUsbPath: String? = null,
    onSaveServerIp: (String) -> Unit,
    onSaveStorageMode: (String) -> Unit,
    onSaveSelectedUsbPath: (String?) -> Unit = {},
    onSaveManualOffline: (Boolean) -> Unit = {},
    onSaveAutoAddToQueue: (Boolean) -> Unit = {},
    onSaveUseTailscaleVpn: (Boolean) -> Unit = {},
    onOpenTailscaleDialog: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var ipText by remember { mutableStateOf(currentServerIp) }
    var useTailscaleVpn by remember { mutableStateOf(currentUseTailscaleVpn) }
    var tailscaleHostText by remember {
        mutableStateOf(com.tvfilehub.tv.tailscale.TailscaleProvider.getSavedRemoteHost(context))
    }
    val tailscaleState by com.tvfilehub.tv.tailscale.TailscaleProvider.status.collectAsState()
    var storageMode by remember { mutableStateOf(currentStorageMode) }
    var selectedUsbPath by remember {
        mutableStateOf(
            currentSelectedUsbPath
                ?: availableUsbDrives.firstOrNull()?.rootPath
        )
    }
    var isManualOffline by remember { mutableStateOf(currentManualOffline) }
    var autoAddToQueue by remember { mutableStateOf(currentAutoAddToQueue) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("LinkPlay TV Settings", color = Color.White)
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (!com.tvfilehub.tv.tailscale.TailscaleProvider.isAvailable) {
                    // Offline Mode Standalone Toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Offline Mode (Standalone)", color = Color.White, fontSize = 14.sp)
                            Text(
                                "Operate independently with local storage and direct TV receiver without Companion Server",
                                color = TvTextSecondary,
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = isManualOffline,
                            onCheckedChange = { offline ->
                                isManualOffline = offline
                                if (offline && storageMode != Constants.STORAGE_MODE_USB) {
                                    storageMode = if (availableUsbDrives.isNotEmpty()) {
                                        Constants.STORAGE_MODE_USB
                                    } else {
                                        Constants.STORAGE_MODE_LOCAL
                                    }
                                } else if (!offline && storageMode == Constants.STORAGE_MODE_LOCAL) {
                                    storageMode = Constants.STORAGE_MODE_SERVER
                                }
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = TvPrimary)
                        )
                    }
                }

                // Auto-add received file to queue Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-add received file to queue", color = Color.White, fontSize = 14.sp)
                        Text(
                            "Automatically add incoming received files to the download queue",
                            color = TvTextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = autoAddToQueue,
                        onCheckedChange = { autoAddToQueue = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = TvPrimary)
                    )
                }

                Divider(color = Color.White.copy(alpha = 0.1f))

                if (com.tvfilehub.tv.tailscale.TailscaleProvider.isAvailable) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Connection Mode:", color = Color.White, fontSize = 14.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = useTailscaleVpn,
                                onClick = { useTailscaleVpn = true },
                                label = { Text("Tailscale VPN") }
                            )
                            FilterChip(
                                selected = !useTailscaleVpn,
                                onClick = { useTailscaleVpn = false },
                                label = { Text("Local Server") }
                            )
                        }
                        if (useTailscaleVpn) {
                            Text("Tailscale Server Host / IP:", color = Color.White, fontSize = 13.sp)
                            OutlinedTextField(
                                value = tailscaleHostText,
                                onValueChange = { tailscaleHostText = it },
                                placeholder = { Text("newtechnify", color = TvTextSecondary) },
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = TvPrimary,
                                    unfocusedBorderColor = TvTextSecondary,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                )
                            )
                        }
                        OutlinedButton(onClick = {
                            onDismiss()
                            onOpenTailscaleDialog()
                        }) {
                            Text(
                                text = if (tailscaleState.state == "Connected") "Tailscale: Connected (Manage / Logout)" else "Tailscale: Login with QR",
                                color = if (tailscaleState.state == "Connected") TvSuccess else TvPrimary
                            )
                        }
                    }
                    Divider(color = Color.White.copy(alpha = 0.1f))
                }

                Column {
                    Text(
                        if (com.tvfilehub.tv.tailscale.TailscaleProvider.isAvailable) "Local Server IP:" else "Companion Server IP:",
                        color = Color.White,
                        fontSize = 14.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = ipText,
                        onValueChange = { ipText = it },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = TvPrimary,
                            unfocusedBorderColor = TvTextSecondary,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                }

                if (!com.tvfilehub.tv.tailscale.TailscaleProvider.isAvailable) {
                    Column {
                        Text("Target Storage Destination:", color = Color.White, fontSize = 14.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = storageMode == Constants.STORAGE_MODE_USB,
                                onClick = { storageMode = Constants.STORAGE_MODE_USB },
                                label = { Text("USB Drive") }
                            )
                            FilterChip(
                                selected = storageMode == Constants.STORAGE_MODE_LOCAL,
                                onClick = { storageMode = Constants.STORAGE_MODE_LOCAL },
                                label = { Text("TV Flash") }
                            )
                            FilterChip(
                                selected = storageMode == Constants.STORAGE_MODE_SERVER,
                                onClick = { storageMode = Constants.STORAGE_MODE_SERVER },
                                label = { Text("Server") }
                            )
                        }

                        if (storageMode == Constants.STORAGE_MODE_USB) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text("Available USB Drives:", color = Color.White, fontSize = 13.sp)
                            Spacer(modifier = Modifier.height(6.dp))
                            if (availableUsbDrives.isEmpty()) {
                                Text(
                                    "No USB drive detected. Insert a USB drive and try again.",
                                    color = TvTextSecondary,
                                    fontSize = 12.sp
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    availableUsbDrives.forEach { drive ->
                                        val isSelected = selectedUsbPath == drive.rootPath ||
                                            (selectedUsbPath == null && drive == availableUsbDrives.first())
                                        OutlinedCard(
                                            onClick = { selectedUsbPath = drive.rootPath },
                                            modifier = Modifier.fillMaxWidth(),
                                            border = BorderStroke(
                                                width = if (isSelected) 2.dp else 1.dp,
                                                color = if (isSelected) TvPrimary else Color.White.copy(alpha = 0.15f)
                                            ),
                                            colors = CardDefaults.outlinedCardColors(
                                                containerColor = if (isSelected) TvPrimary.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.04f)
                                            )
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "💾 ${drive.label}",
                                                        color = Color.White,
                                                        fontSize = 13.sp
                                                    )
                                                    Text(
                                                        text = "${drive.freeFormatted} free / ${drive.totalFormatted} • ${drive.rootPath}",
                                                        color = TvTextSecondary,
                                                        fontSize = 11.sp
                                                    )
                                                }
                                                if (isSelected) {
                                                    Text("✓", color = TvPrimary, fontSize = 15.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSaveServerIp(ipText.trim())
                    onSaveStorageMode(storageMode)
                    onSaveSelectedUsbPath(selectedUsbPath)
                    onSaveManualOffline(isManualOffline)
                    onSaveAutoAddToQueue(autoAddToQueue)
                    onSaveUseTailscaleVpn(useTailscaleVpn)
                    if (com.tvfilehub.tv.tailscale.TailscaleProvider.isAvailable) {
                        com.tvfilehub.tv.tailscale.TailscaleProvider.updateRemoteHost(context, tailscaleHostText)
                    }
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = TvPrimary)
            ) {
                Text("Save", color = TvBackground)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TvTextSecondary)
            }
        },
        containerColor = TvSurface
    )
}
