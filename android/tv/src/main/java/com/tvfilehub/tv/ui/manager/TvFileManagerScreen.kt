package com.tvfilehub.tv.ui.manager

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tvfilehub.core.common.cleanMediaTitle
import com.tvfilehub.core.models.FileNode
import com.tvfilehub.tv.ui.components.TvFocusableCard
import com.tvfilehub.tv.ui.components.TvSortOrder
import com.tvfilehub.tv.ui.components.TvSortPill
import com.tvfilehub.tv.ui.theme.*

@Composable
fun TvFileManagerScreen(
    files: List<FileNode>,
    onPlayMedia: (streamUrl: String, title: String) -> Unit,
    onDeleteFile: (FileNode) -> Unit = {},
    onRefresh: () -> Unit,
    storageSummary: String = "Target: /TVFileHub/Received/ • USB & Server Storage"
) {
    var fileSortOrder by remember { mutableStateOf(TvSortOrder.RECENT) }

    val sortedFiles = remember(files, fileSortOrder) {
        when (fileSortOrder) {
            TvSortOrder.RECENT -> files.sortedByDescending { it.lastModified }
            TvSortOrder.ALPHA -> files.sortedBy { it.name.lowercase().trim() }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 16.dp)
    ) {
        // Toolbar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(text = "📁 Storage Explorer", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Text(text = storageSummary, fontSize = 12.sp, color = TvTextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                TvSortPill(
                    label = "⏱ Recent",
                    isSelected = fileSortOrder == TvSortOrder.RECENT,
                    onClick = { fileSortOrder = TvSortOrder.RECENT }
                )
                TvSortPill(
                    label = "🔤 A-Z",
                    isSelected = fileSortOrder == TvSortOrder.ALPHA,
                    onClick = { fileSortOrder = TvSortOrder.ALPHA }
                )
                var refreshFocused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .onFocusChanged { refreshFocused = it.isFocused }
                        .clickable(onClick = onRefresh)
                        .background(
                            color = if (refreshFocused) TvPrimary.copy(alpha = 0.3f) else TvSurface,
                            shape = RoundedCornerShape(8.dp)
                        )
                        .border(
                            width = if (refreshFocused) 2.dp else 1.dp,
                            color = if (refreshFocused) TvFocusBorder else Color.White.copy(alpha = 0.1f),
                            shape = RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text("🔄 Refresh", color = if (refreshFocused) TvPrimary else Color.White, fontSize = 13.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        if (sortedFiles.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = TvTextSecondary, modifier = Modifier.size(56.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("No media files found in active storage", color = Color.White, fontSize = 16.sp)
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(sortedFiles) { file ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = TvCard,
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (file.isDirectory) Icons.Default.Folder else Icons.Default.VideoFile,
                                    contentDescription = null,
                                    tint = if (file.isDirectory) TvWarning else TvPrimary,
                                    modifier = Modifier.size(32.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = file.name,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${file.sizeFormatted} • ${file.extension.uppercase()}",
                                        fontSize = 11.sp,
                                        color = TvTextSecondary
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                var playFocused by remember { mutableStateOf(false) }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .onFocusChanged { playFocused = it.isFocused }
                                        .clickable {
                                            if (!file.isDirectory && file.path.isNotBlank()) {
                                                onPlayMedia(file.path, file.name.cleanMediaTitle())
                                            }
                                        }
                                        .background(
                                            color = if (playFocused) TvPrimary.copy(alpha = 0.28f) else TvSurface,
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .border(
                                            width = if (playFocused) 2.dp else 1.dp,
                                            color = if (playFocused) TvFocusBorder else Color.White.copy(alpha = 0.1f),
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .padding(vertical = 7.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "▶ Play",
                                        color = if (playFocused) TvPrimary else Color.White,
                                        fontSize = 12.sp
                                    )
                                }

                                var deleteFocused by remember { mutableStateOf(false) }
                                Box(
                                    modifier = Modifier
                                        .onFocusChanged { deleteFocused = it.isFocused }
                                        .clickable { onDeleteFile(file) }
                                        .background(
                                            color = if (deleteFocused) TvDanger.copy(alpha = 0.28f) else TvSurface,
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .border(
                                            width = if (deleteFocused) 2.dp else 1.dp,
                                            color = if (deleteFocused) TvDanger else Color.White.copy(alpha = 0.1f),
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Delete ${file.name}",
                                            tint = TvDanger,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "Delete",
                                            color = if (deleteFocused) TvDanger else Color.White,
                                            fontSize = 12.sp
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
}
