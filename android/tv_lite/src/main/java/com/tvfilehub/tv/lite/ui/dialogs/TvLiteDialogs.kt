package com.tvfilehub.tv.lite.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.tvfilehub.core.models.DownloadItem
import com.tvfilehub.core.models.TorrentEpisode
import com.tvfilehub.tv.lite.ui.theme.*

@Composable
fun TvLiteSettingsDialog(
    currentServerIp: String,
    onSaveServerIp: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var serverIp by remember { mutableStateOf(currentServerIp) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = TvSurface,
            border = BorderStroke(1.5.dp, TvPrimary.copy(alpha = 0.5f)),
            modifier = Modifier.width(520.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "Companion Server Settings",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = "Enter your Companion Server IP or hostname (default: 192.168.0.14)",
                    fontSize = 13.sp,
                    color = TvTextMuted
                )

                OutlinedTextField(
                    value = serverIp,
                    onValueChange = { serverIp = it },
                    singleLine = true,
                    label = { Text("Server IP / Host") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = TvPrimary,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    var cancelFocused by remember { mutableStateOf(false) }
                    Surface(
                        modifier = Modifier
                            .onFocusChanged { cancelFocused = it.isFocused }
                            .clickable(onClick = onDismiss),
                        shape = RoundedCornerShape(10.dp),
                        color = if (cancelFocused) Color.White.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(if (cancelFocused) 2.dp else 1.dp, if (cancelFocused) TvPrimary else Color.White.copy(alpha = 0.2f))
                    ) {
                        Text("Cancel", color = Color.White, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    var saveFocused by remember { mutableStateOf(false) }
                    Surface(
                        modifier = Modifier
                            .onFocusChanged { saveFocused = it.isFocused }
                            .clickable {
                                val cleaned = serverIp.trim().ifBlank { "192.168.0.14" }
                                onSaveServerIp(cleaned)
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = if (saveFocused) TvPrimary else TvPrimary.copy(alpha = 0.85f),
                        border = BorderStroke(if (saveFocused) 2.5.dp else 1.dp, Color.White)
                    ) {
                        Text("Save & Connect", color = Color.Black, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun TvLiteUrlStreamDialog(
    onStreamUrl: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var inputUrl by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = TvSurface,
            border = BorderStroke(1.5.dp, TvPrimary.copy(alpha = 0.5f)),
            modifier = Modifier.width(560.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "Stream URL or Magnet on Server",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                OutlinedTextField(
                    value = inputUrl,
                    onValueChange = { inputUrl = it },
                    singleLine = true,
                    label = { Text("magnet:?xt=... or http(s)://...") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = TvPrimary,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    var cancelFocused by remember { mutableStateOf(false) }
                    Surface(
                        modifier = Modifier
                            .onFocusChanged { cancelFocused = it.isFocused }
                            .clickable(onClick = onDismiss),
                        shape = RoundedCornerShape(10.dp),
                        color = Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(if (cancelFocused) 2.dp else 1.dp, if (cancelFocused) TvPrimary else Color.White.copy(alpha = 0.2f))
                    ) {
                        Text("Cancel", color = Color.White, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    var goFocused by remember { mutableStateOf(false) }
                    Surface(
                        modifier = Modifier
                            .onFocusChanged { goFocused = it.isFocused }
                            .clickable {
                                val trimmed = inputUrl.trim()
                                if (trimmed.isNotBlank()) {
                                    onStreamUrl(trimmed, trimmed.startsWith("magnet:", ignoreCase = true) || trimmed.endsWith(".torrent", ignoreCase = true))
                                }
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = TvPrimary,
                        border = BorderStroke(if (goFocused) 2.5.dp else 1.dp, Color.White)
                    ) {
                        Text("Stream Now", color = Color.Black, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun TvLiteEpisodeSelectionDialog(
    parentItem: DownloadItem,
    episodes: List<TorrentEpisode>,
    isLoading: Boolean,
    onSelectEpisode: (TorrentEpisode) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = TvSurface,
            border = BorderStroke(1.5.dp, TvPrimary.copy(alpha = 0.5f)),
            modifier = Modifier
                .width(640.dp)
                .heightIn(max = 520.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = parentItem.cleanTitle,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (isLoading) {
                    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = TvPrimary)
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        items(episodes, key = { it.index }) { ep ->
                            var isFocused by remember { mutableStateOf(false) }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { isFocused = it.isFocused }
                                    .clickable { onSelectEpisode(ep) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isFocused) TvPrimary.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.06f),
                                border = BorderStroke(
                                    width = if (isFocused) 2.dp else 1.dp,
                                    color = if (isFocused) TvPrimary else Color.White.copy(alpha = 0.14f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                        Text(
                                            text = ep.name,
                                            color = Color.White,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = ep.sizeFormatted.ifBlank { ep.sizeStr },
                                            color = TvTextMuted,
                                            fontSize = 12.sp
                                        )
                                    }
                                    Text(
                                        text = "▶ Play",
                                        color = TvPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
