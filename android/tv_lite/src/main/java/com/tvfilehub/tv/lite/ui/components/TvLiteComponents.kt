package com.tvfilehub.tv.lite.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tvfilehub.tv.lite.ui.theme.*
import kotlin.math.absoluteValue

enum class TvLiteTab(val title: String, val icon: ImageVector) {
    HOME("Home", Icons.Default.Home),
    PLAYER("Video Player", Icons.Default.PlayCircle)
}

@Composable
fun TvLiteFocusableCard(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    cornerRadius: Int = 14,
    content: @Composable BoxScope.(isFocused: Boolean) -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(targetValue = if (isFocused) 1.04f else 1f, label = "cardScale")

    Surface(
        modifier = modifier
            .scale(scale)
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(cornerRadius.dp),
        color = if (isFocused) Color(0xFF232742) else TvSurfaceCard,
        border = BorderStroke(
            width = if (isFocused) 2.5.dp else 1.dp,
            color = if (isFocused) TvPrimary else Color.White.copy(alpha = 0.12f)
        ),
        shadowElevation = if (isFocused) 14.dp else 2.dp
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            content(isFocused)
        }
    }
}

@Composable
fun TvLiteHeaderBar(
    selectedTab: TvLiteTab,
    isServerOnline: Boolean,
    serverHost: String,
    homeTabFocusRequester: FocusRequester,
    playerTabFocusRequester: FocusRequester,
    onSelectTab: (TvLiteTab) -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0E101B))
            .padding(horizontal = 36.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Brand + Tabs
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = TvSecondary.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, TvPrimary.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "⚡ LinkPlay Lite",
                        color = TvPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvLiteTab.entries.forEach { tab ->
                    val isSelected = tab == selectedTab
                    var isFocused by remember { mutableStateOf(false) }
                    val requester = if (tab == TvLiteTab.HOME) homeTabFocusRequester else playerTabFocusRequester

                    Surface(
                        modifier = Modifier
                            .focusRequester(requester)
                            .onFocusChanged { isFocused = it.isFocused }
                            .clickable { onSelectTab(tab) },
                        shape = RoundedCornerShape(10.dp),
                        color = when {
                            isFocused -> TvPrimary.copy(alpha = 0.28f)
                            isSelected -> TvPrimary.copy(alpha = 0.16f)
                            else -> Color.White.copy(alpha = 0.05f)
                        },
                        border = BorderStroke(
                            width = if (isFocused) 2.dp else 1.dp,
                            color = when {
                                isFocused -> TvPrimary
                                isSelected -> TvPrimary.copy(alpha = 0.6f)
                                else -> Color.White.copy(alpha = 0.12f)
                            }
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.title,
                                tint = if (isSelected || isFocused) TvPrimary else TvTextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = tab.title,
                                color = if (isSelected || isFocused) Color.White else TvTextMuted,
                                fontSize = 14.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }

        // Server Status Dot + Settings
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.White.copy(alpha = 0.06f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .background(
                                color = if (isServerOnline) TvAccentGreen else TvAccentRed,
                                shape = CircleShape
                            )
                    )
                    Text(
                        text = serverHost,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            var isSettingsFocused by remember { mutableStateOf(false) }
            Surface(
                modifier = Modifier
                    .onFocusChanged { isSettingsFocused = it.isFocused }
                    .clickable(onClick = onOpenSettings),
                shape = RoundedCornerShape(10.dp),
                color = if (isSettingsFocused) TvPrimary.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.08f),
                border = BorderStroke(
                    width = if (isSettingsFocused) 2.dp else 1.dp,
                    color = if (isSettingsFocused) TvPrimary else Color.White.copy(alpha = 0.18f)
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "Server Settings",
                        tint = if (isSettingsFocused) TvPrimary else Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Server",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

private val cinemaPalettes = listOf(
    listOf(Color(0xFF0F2027), Color(0xFF203A43), Color(0xFF2C5364)),
    listOf(Color(0xFF1A1033), Color(0xFF2E1A47), Color(0xFF12182B)),
    listOf(Color(0xFF0D1B2A), Color(0xFF1B263B), Color(0xFF415A77)),
    listOf(Color(0xFF1F1124), Color(0xFF3A1C42), Color(0xFF161B2E)),
    listOf(Color(0xFF0B2528), Color(0xFF134E5E), Color(0xFF141E30))
)

@Composable
fun TvLitePosterArtwork(
    title: String,
    modifier: Modifier = Modifier
) {
    val palette = remember(title) {
        cinemaPalettes[(title.hashCode().absoluteValue) % cinemaPalettes.size]
    }
    Box(
        modifier = modifier.background(Brush.linearGradient(colors = palette)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Movie,
            contentDescription = title,
            tint = Color.White.copy(alpha = 0.16f),
            modifier = Modifier.size(56.dp)
        )
    }
}

@Composable
fun TvLiteSortPill(
    label: String,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = when {
            isFocused -> TvPrimary.copy(alpha = 0.28f)
            isSelected -> TvPrimary.copy(alpha = 0.16f)
            else -> Color.White.copy(alpha = 0.06f)
        },
        border = BorderStroke(
            width = if (isFocused) 2.dp else 1.dp,
            color = if (isFocused || isSelected) TvPrimary else Color.White.copy(alpha = 0.15f)
        )
    ) {
        Text(
            text = label,
            color = if (isSelected || isFocused) Color.White else TvTextMuted,
            fontSize = 13.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}
