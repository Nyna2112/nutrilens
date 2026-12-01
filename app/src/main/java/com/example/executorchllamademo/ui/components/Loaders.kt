package com.example.executorchllamademo.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.executorchllamademo.ui.theme.ColorAccent
import com.example.executorchllamademo.ui.theme.ColorPrimary
import com.example.executorchllamademo.ui.theme.MacroProtein
import kotlinx.coroutines.delay

/** Status lines shown while the food tip is being written (changes every ~2.5 s). */
val TIP_LOADER_STEPS = listOf("Checking nutrition…", "Writing a tip…", "Almost done…")

/** Status lines shown while a normal chat reply is being written. */
val CHAT_LOADER_STEPS = listOf("Thinking…", "Writing a reply…")

/** Three bouncing coloured dots plus a status line that steps through [steps]. */
@Composable
fun TypingIndicator(steps: List<String>, textColor: Color, modifier: Modifier = Modifier) {
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(steps) {
        while (true) {
            delay(2500)
            if (step < steps.lastIndex) step++
        }
    }
    val transition = rememberInfiniteTransition(label = "typing")
    val colors = listOf(ColorPrimary, ColorAccent, MacroProtein)
    Row(
        modifier = modifier.semantics { contentDescription = steps.getOrElse(step) { "" } },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            colors.forEachIndexed { i, c ->
                val y by transition.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 900, delayMillis = i * 150, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "dot$i"
                )
                // Up-and-down bounce during the first half of each cycle
                val lift = if (y < 0.5f) kotlin.math.sin(y * 2 * Math.PI).toFloat() else 0f
                Box(
                    modifier = Modifier
                        .offset(y = (-6 * lift).dp)
                        .size(8.dp)
                        .background(c, CircleShape)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        AnimatedContent(
            targetState = steps.getOrElse(step) { "" },
            transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(300)) },
            label = "loaderText"
        ) { text ->
            Text(text = text, fontSize = 14.sp, fontStyle = FontStyle.Italic, color = textColor.copy(alpha = 0.75f))
        }
    }
}

/** A moving light band over a photo that is being analysed. Place it on top of the photo in a Box. */
@Composable
fun ShimmerOverlay(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val x by transition.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)),
        label = "shimmerX"
    )
    Box(
        modifier = modifier.drawWithContent {
            val w = size.width
            drawRect(Color.Black.copy(alpha = 0.25f))
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.55f), Color.Transparent),
                    start = Offset(w * x - w * 0.5f, 0f),
                    end = Offset(w * x + w * 0.5f, size.height)
                )
            )
        }
    )
}
