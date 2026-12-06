package com.tvfilehub.tv.ui.components

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tvfilehub.tv.navigation.TvDestination
import com.tvfilehub.tv.tailscale.TailscaleProvider
import com.tvfilehub.tv.ui.theme.*

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvHeaderBar(
    currentDestination: TvDestination,
    onSelectDestination: (TvDestination) -> Unit,
    isServerOnline: Boolean = true,
    homeTabFocusRequester: FocusRequester? = null,
    heroFocusRequester: FocusRequester? = null,
    onOpenTailscaleDialog: () -> Unit = {},
    onOpenSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    var isWifiConnected by remember {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val net = cm?.activeNetwork
        val caps = cm?.getNetworkCapabilities(net)
        mutableStateOf(
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        )
    }

    DisposableEffect(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            private fun update() {
                val net = cm?.activeNetwork
                val caps = cm?.getNetworkCapabilities(net)
                isWifiConnected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                    (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            }
            override fun onAvailable(network: Network) = update()
            override fun onLost(network: Network) = update()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = update()
        }
        runCatching {
            cm?.registerNetworkCallback(NetworkRequest.Builder().build(), callback)
        }
        onDispose {
            runCatching { cm?.unregisterNetworkCallback(callback) }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .background(TvBackground)
            .padding(horizontal = 32.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Brand Section
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Tv,
                contentDescription = null,
                tint = TvPrimary,
                modifier = Modifier.size(32.dp)
            )
            Column {
                Text(
                    text = "LINKPLAY",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                    ),
                    color = TvPrimary
                )
                Text(
                    text = "Unified Multi-Screen Hub",
                    style = MaterialTheme.typography.bodySmall,
                    color = TvTextSecondary
                )
            }
        }

        // Navigation Tabs (10-foot D-pad accessible)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val tabs = if (TailscaleProvider.isAvailable) {
                listOf(
                    TvDestination.Home to "🏠 Home",
                    TvDestination.Player to "🎬 Video Player",
                    TvDestination.Receiver to "📡 File Receiver"
                )
            } else {
                listOf(
                    TvDestination.Home to "🏠 Home",
                    TvDestination.Player to "🎬 Video Player",
                    TvDestination.Receiver to "📡 File Receiver",
                    TvDestination.FileManager to "📁 File Manager"
                )
            }

            tabs.forEach { (dest, label) ->
                val tabModifier = if (dest == TvDestination.Home) {
                    Modifier
                        .then(if (homeTabFocusRequester != null) Modifier.focusRequester(homeTabFocusRequester) else Modifier)
                        .then(
                            if (heroFocusRequester != null && currentDestination == TvDestination.Home) {
                                Modifier.focusProperties { down = heroFocusRequester }
                            } else Modifier
                        )
                } else {
                    Modifier
                }

                TvTabButton(
                    label = label,
                    isSelected = currentDestination == dest,
                    onClick = { onSelectDestination(dest) },
                    modifier = tabModifier
                )
            }
        }

        // Right Status Indicators: Tailscale badge (in tailscale flavor) + Wi-Fi icon + Server Online/Offline Dot
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TailscaleProvider.TailscaleHeaderBadge(onClick = onOpenTailscaleDialog)
            var settingsFocused by remember { mutableStateOf(false) }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (settingsFocused) TvPrimary.copy(alpha = 0.25f) else TvSurface)
                    .border(
                        width = if (settingsFocused) 2.dp else 1.dp,
                        color = if (settingsFocused) TvFocusBorder else Color.White.copy(alpha = 0.14f),
                        shape = CircleShape
                    )
                    .onFocusChanged { settingsFocused = it.isFocused }
                    .clickable(onClick = onOpenSettings)
                    .padding(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "Settings",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .background(TvSurface, RoundedCornerShape(20.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Icon(
                    imageVector = if (isWifiConnected) Icons.Default.Wifi else Icons.Default.WifiOff,
                    contentDescription = if (isWifiConnected) "Wi-Fi Connected" else "Wi-Fi Disconnected",
                    tint = if (isWifiConnected) TvSuccess else TvDanger,
                    modifier = Modifier.size(18.dp)
                )
                Box(
                    modifier = Modifier
                        .size(11.dp)
                        .background(if (isServerOnline) TvSuccess else TvDanger, CircleShape)
                )
            }
        }
    }
}

@Composable
fun TvTabButton(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = onClick)
            .background(
                color = when {
                    isFocused -> TvPrimary.copy(alpha = 0.25f)
                    isSelected -> TvSurface
                    else -> Color.Transparent
                },
                shape = RoundedCornerShape(8.dp)
            )
            .border(
                width = if (isFocused) 2.dp else if (isSelected) 1.dp else 0.dp,
                color = if (isFocused) TvFocusBorder else if (isSelected) Color.White.copy(alpha = 0.2f) else Color.Transparent,
                shape = RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (isFocused || isSelected) TvPrimary else TvTextSecondary,
            fontSize = 15.sp
        )
    }
}

@Composable
fun TvHeaderActionButton(
    label: String,
    onClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = onClick)
            .background(
                color = if (isFocused) TvPrimary.copy(alpha = 0.3f) else TvPrimary.copy(alpha = 0.12f),
                shape = RoundedCornerShape(8.dp)
            )
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) TvFocusBorder else TvPrimary.copy(alpha = 0.3f),
                shape = RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Text(text = label, color = TvPrimary, fontSize = 13.sp)
    }
}

@Composable
fun SurfaceBadge(label: String, color: Color) {
    Row(
        modifier = Modifier
            .background(color.copy(alpha = 0.15f), shape = RoundedCornerShape(8.dp))
            .border(1.dp, color.copy(alpha = 0.3f), shape = RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color, shape = RoundedCornerShape(4.dp))
        )
        Text(
            text = label,
            color = color,
            fontSize = 13.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}
