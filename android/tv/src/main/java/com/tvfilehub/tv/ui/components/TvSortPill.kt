package com.tvfilehub.tv.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tvfilehub.tv.ui.theme.TvBackground
import com.tvfilehub.tv.ui.theme.TvFocusBorder
import com.tvfilehub.tv.ui.theme.TvPrimary
import com.tvfilehub.tv.ui.theme.TvSurface
import com.tvfilehub.tv.ui.theme.TvTextSecondary

enum class TvSortOrder {
    RECENT,
    ALPHA
}

/**
 * 10-Foot TV DPAD Focusable Sort Pill for toggling between "Recent" and "A-Z"
 * Designed with high-contrast scaling and vivid focus states for remote control navigation.
 */
@Composable
fun TvSortPill(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.08f else 1.0f,
        animationSpec = tween(durationMillis = 150),
        label = "sortPillScale"
    )
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .scale(scale)
            .onFocusChanged { isFocused = it.isFocused }
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .background(
                color = when {
                    isFocused -> TvPrimary
                    isSelected -> TvPrimary.copy(alpha = 0.22f)
                    else -> TvSurface
                },
                shape = RoundedCornerShape(8.dp)
            )
            .border(
                width = if (isFocused) 3.dp else if (isSelected) 1.5.dp else 1.dp,
                color = when {
                    isFocused -> Color.White
                    isSelected -> TvPrimary
                    else -> Color.White.copy(alpha = 0.15f)
                },
                shape = RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            color = when {
                isFocused -> TvBackground
                isSelected -> TvPrimary
                else -> Color.White
            },
            fontSize = 13.sp,
            fontWeight = if (isFocused || isSelected) FontWeight.Bold else FontWeight.Medium
        )
    }
}
