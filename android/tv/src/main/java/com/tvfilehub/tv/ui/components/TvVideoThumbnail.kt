package com.tvfilehub.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tvfilehub.tv.ui.theme.TvPrimary
import com.tvfilehub.tv.ui.theme.TvSecondary
import kotlin.math.absoluteValue

object TvVideoThumbnailCache {
    @Volatile
    var isPaused: Boolean = false
}

private val cinemaPalettes = listOf(
    listOf(Color(0xFF0F2027), Color(0xFF203A43), Color(0xFF2C5364)),
    listOf(Color(0xFF1A1033), Color(0xFF2E1A47), Color(0xFF12182B)),
    listOf(Color(0xFF0D1B2A), Color(0xFF1B263B), Color(0xFF415A77)),
    listOf(Color(0xFF1F1124), Color(0xFF3A1C42), Color(0xFF161B2E)),
    listOf(Color(0xFF0B2528), Color(0xFF134E5E), Color(0xFF141E30)),
    listOf(Color(0xFF1D1B26), Color(0xFF2C2640), Color(0xFF121520))
)

@Composable
fun TvVideoThumbnail(
    mediaSource: String,
    contentDescription: String?,
    modifier: Modifier = Modifier
) {
    val title = contentDescription.orEmpty()
    val palette = remember(title) {
        cinemaPalettes[(title.hashCode().absoluteValue) % cinemaPalettes.size]
    }
    val tags = remember(title) {
        buildList {
            val upper = title.uppercase()
            when {
                "2160P" in upper || "4K" in upper -> add("4K UHD")
                "1080P" in upper -> add("1080p HD")
                "720P" in upper -> add("720p")
            }
            when {
                "HEVC" in upper || "X265" in upper -> add("HEVC")
                "X264" in upper || "AVC" in upper -> add("AVC")
            }
            when {
                "ATMOS" in upper -> add("ATMOS")
                "DD+5.1" in upper || "DDP5.1" in upper -> add("DD+ 5.1")
            }
        }.take(2)
    }

    Box(
        modifier = modifier.background(Brush.linearGradient(colors = palette)),
        contentAlignment = Alignment.Center
    ) {
        // Subtle radial glow
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            TvPrimary.copy(alpha = 0.16f),
                            TvSecondary.copy(alpha = 0.08f),
                            Color.Transparent
                        )
                    )
                )
        )

        Icon(
            imageVector = Icons.Default.Movie,
            contentDescription = contentDescription,
            tint = Color.White.copy(alpha = 0.16f),
            modifier = Modifier.size(64.dp)
        )

        if (tags.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                tags.forEach { tag ->
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color.Black.copy(alpha = 0.55f)
                    ) {
                        Text(
                            text = tag,
                            color = TvPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}
