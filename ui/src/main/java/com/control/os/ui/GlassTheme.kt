package com.control.os.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object GlassPalette {
    val Obsidian = Color(0xFF050608)
    val Charcoal = Color(0xFF0D1016)
    val DeepSlate = Color(0xFF151A24)
    val GlassFillDark = Color(0x28FFFFFF)
    val GlassFillSubtle = Color(0x16FFFFFF)
    val GlassBorderTop = Color(0x40FFFFFF)
    val GlassBorderBottom = Color(0x14FFFFFF)
    val SilverPrimary = Color(0xFFF3F6FA)
    val SilverSecondary = Color(0xFFA5B0C2)
    val SilverMuted = Color(0xFF6B7689)
    val LuminousIce = Color(0xFFDCE8FF)
    val AccentSuccess = Color(0xFF6CE5B1)
    val AccentWarning = Color(0xFFF6C667)
    val AccentDanger = Color(0xFFFF6B7A)
}

private val ControlDarkScheme = darkColorScheme(
    primary = GlassPalette.LuminousIce,
    onPrimary = GlassPalette.Obsidian,
    secondary = GlassPalette.SilverSecondary,
    background = GlassPalette.Obsidian,
    surface = GlassPalette.Charcoal,
    onBackground = GlassPalette.SilverPrimary,
    onSurface = GlassPalette.SilverPrimary
)

private val ControlLightScheme = lightColorScheme(
    primary = Color(0xFF1A2233),
    onPrimary = Color.White,
    background = Color(0xFFEFF2F7),
    surface = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0F141E),
    onSurface = Color(0xFF0F141E)
)

@Composable
fun ControlGlassTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) ControlDarkScheme else ControlLightScheme,
        content = content
    )
}

/**
 * Core Frosted Glass Surface:
 * Translucent layered glass panel with directional specular top-to-bottom reflection
 * and luminous hairline rim border.
 */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    elevated: Boolean = false,
    contentPadding: Dp = 16.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val shape: Shape = RoundedCornerShape(cornerRadius)
    val fillBrush = Brush.verticalGradient(
        colors = if (elevated) {
            listOf(Color(0x30FFFFFF), Color(0x14FFFFFF))
        } else {
            listOf(Color(0x1EFFFFFF), Color(0x0DFFFFFF))
        }
    )
    val borderBrush = Brush.verticalGradient(
        colors = listOf(GlassPalette.GlassBorderTop, GlassPalette.GlassBorderBottom)
    )

    Box(
        modifier = modifier
            .clip(shape)
            .background(fillBrush)
            .border(BorderStroke(1.dp, borderBrush), shape)
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun GlassChip(
    label: String,
    selected: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(50)
    Surface(
        modifier = modifier.clip(shape).clickable(onClick = onClick),
        shape = shape,
        color = if (selected) Color(0x38DCE8FF) else Color(0x18FFFFFF),
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) Color(0x70DCE8FF) else Color(0x28FFFFFF)
        )
    ) {
        Text(
            text = label,
            color = if (selected) GlassPalette.SilverPrimary else GlassPalette.SilverSecondary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}
