/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 * All rights reserved.
 *
 * This source code is licensed under the BSD-style license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.example.executorchllamademo.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Base colors (unchanged across themes): NutriLens food palette
val ColorPrimary = Color(0xFF2E9E5B)      // leafy green
val ColorPrimaryDark = Color(0xFF1B6E3E)
val ColorAccent = Color(0xFFFF8A3D)       // warm orange
val BtnEnabled = Color(0xFF2E9E5B)
val BtnDisabled = Color(0xFFA9B5AD)
val MessageBubbleSent = Color(0xFF2E9E5B)

// Macro colors used by the nutrition ring chart (same in both themes)
val MacroProtein = Color(0xFF7E57C2)      // violet
val MacroCarbs = Color(0xFFFFA726)        // orange
val MacroFat = Color(0xFFEC407A)          // pink
val MacroFibre = Color(0xFF43A047)        // green

// Theme-specific color definitions
data class AppColors(
    val navBar: Color,
    val statusBar: Color,
    val messageBubbleReceived: Color,
    val messageBubbleSystem: Color,
    val chatBackground: Color,
    val inputBackground: Color,
    val textOnNavBar: Color,
    val textOnBubble: Color,
    val textOnInput: Color,
    val settingsBackground: Color,
    val settingsRowBackground: Color,
    val settingsText: Color,
    val settingsSecondaryText: Color,
    val logsBackground: Color,
    val logsText: Color,
    val isDark: Boolean,
    // NutriLens additions
    // Green -> lime (green -> orange mixes to a muddy brown in the middle)
    val headerGradientStart: Color = ColorPrimary,
    val headerGradientEnd: Color = Color(0xFF8BC34A),
    val sentBubble: Color = MessageBubbleSent,
    val card: Color = Color.White,
    val cardBorder: Color = Color(0xFFE6DCCB),
    val warningBackground: Color = Color(0xFFFFF1CC),
    val warningText: Color = Color(0xFF7A4F00),
    val urgentBackground: Color = Color(0xFFFDE2E1),
    val urgentText: Color = Color(0xFF8E1B1B),
    val mutedText: Color = Color(0xFF7C857F),
    val ringTrack: Color = Color(0xFFEFE8DC),
)

// Dark theme colors
val DarkAppColors = AppColors(
    navBar = Color(0xFF143224),
    statusBar = Color(0xFF143224),
    messageBubbleReceived = Color(0xFF1C2B23),
    messageBubbleSystem = Color(0xFF233629),
    chatBackground = Color(0xFF0F1A15),
    inputBackground = Color(0xFF1C2B23),
    textOnNavBar = Color.White,
    textOnBubble = Color(0xFFECF3EE),
    textOnInput = Color.White,
    settingsBackground = Color(0xFF0F1A15),
    settingsRowBackground = Color(0xFF233629),
    settingsText = Color.White,
    settingsSecondaryText = Color(0xFFB0BEB4),
    logsBackground = Color(0xFF0F1A15),
    logsText = Color.White,
    isDark = true,
    headerGradientStart = Color(0xFF1B6E3E),
    headerGradientEnd = Color(0xFF4E8A2E),
    sentBubble = Color(0xFF2E7D4F),
    card = Color(0xFF1C2B23),
    cardBorder = Color(0xFF2C4235),
    warningBackground = Color(0xFF3D2E00),
    warningText = Color(0xFFFFD873),
    urgentBackground = Color(0xFF4A1414),
    urgentText = Color(0xFFFFB4AB),
    mutedText = Color(0xFF9AA8A0),
    ringTrack = Color(0xFF2C4235),
)

// Light theme colors
val LightAppColors = AppColors(
    navBar = Color(0xFF2E9E5B),
    statusBar = Color(0xFF2E9E5B),
    messageBubbleReceived = Color.White,
    messageBubbleSystem = Color(0xFFF1EADF),
    chatBackground = Color(0xFFFFF8EE),
    inputBackground = Color(0xFFF3EDE3),
    textOnNavBar = Color.White,
    textOnBubble = Color(0xFF1F2A24),
    textOnInput = Color(0xFF1F2A24),
    settingsBackground = Color(0xFFFFF8EE),
    settingsRowBackground = Color(0xFFF1EADF),
    settingsText = Color(0xFF1F2A24),
    settingsSecondaryText = Color(0xFF66706A),
    logsBackground = Color.White,
    logsText = Color.Black,
    isDark = false
)

val LocalAppColors = staticCompositionLocalOf { DarkAppColors }

// Legacy color references for backward compatibility
val NavBar: Color
    @Composable get() = LocalAppColors.current.navBar

val StatusBar: Color
    @Composable get() = LocalAppColors.current.statusBar

val MessageBubbleReceived: Color
    @Composable get() = LocalAppColors.current.messageBubbleReceived

val MessageBubbleSystem: Color
    @Composable get() = LocalAppColors.current.messageBubbleSystem

val TextOnPrimary: Color
    @Composable get() = LocalAppColors.current.textOnNavBar

// Additional helper colors
val TextPrimary = Color(0xFF000000)
val TextSecondary = Color(0xFF666666)
val Background = Color(0xFFDCD7D7)
val Surface = Color(0xFFFFFFFF)

private val LightColorScheme = lightColorScheme(
    primary = ColorPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEFD9),
    onPrimaryContainer = Color(0xFF0B3D20),
    secondary = ColorAccent,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE0CC),
    onSecondaryContainer = Color(0xFF5A2600),
    background = Color(0xFFFFF8EE),
    onBackground = Color(0xFF1F2A24),
    surface = Color.White,
    onSurface = Color(0xFF1F2A24),
    surfaceVariant = Color(0xFFF1EADF),
    onSurfaceVariant = Color(0xFF1F2A24)
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF4CC47E),
    onPrimary = Color(0xFF00391B),
    primaryContainer = Color(0xFF1B6E3E),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFFFFB07A),
    onSecondary = Color(0xFF4A1F00),
    secondaryContainer = Color(0xFF6B3410),
    onSecondaryContainer = Color(0xFFFFDCC7),
    background = Color(0xFF0F1A15),
    onBackground = Color.White,
    surface = Color(0xFF1C2B23),
    onSurface = Color.White
)

@Composable
fun LlamaDemoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val appColors = if (darkTheme) DarkAppColors else LightAppColors

    CompositionLocalProvider(LocalAppColors provides appColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
