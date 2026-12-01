package com.example.executorchllamademo.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.executorchllamademo.InputChecks
import com.example.executorchllamademo.MacroSplit
import com.example.executorchllamademo.MealCalculator
import com.example.executorchllamademo.MealCardData
import com.example.executorchllamademo.ui.theme.ColorAccent
import com.example.executorchllamademo.ui.theme.LocalAppColors
import com.example.executorchllamademo.ui.theme.MacroCarbs
import com.example.executorchllamademo.ui.theme.MacroFat
import com.example.executorchllamademo.ui.theme.MacroFibre
import com.example.executorchllamademo.ui.theme.MacroProtein

/** Colourful nutrition card: title, ring chart of where the calories come from, macro tiles, and a share button. */
@Composable
fun NutritionCard(card: MealCardData, maxWidth: Dp, onShare: (() -> Unit)?, modifier: Modifier = Modifier) {
    val appColors = LocalAppColors.current
    val split = MacroSplit.of(card.protein, card.carbs, card.fat)
    val (pP, pC, pF) = MacroSplit.percents(split)

    // Ring grows from 0 when the card first appears.
    val grow = remember(card) { Animatable(0f) }
    LaunchedEffect(card) { grow.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }

    Column(
        modifier = modifier
            .widthIn(max = maxWidth)
            .background(appColors.card, RoundedCornerShape(18.dp))
            .border(1.dp, appColors.cardBorder, RoundedCornerShape(18.dp))
    ) {
        // Header band with gradient
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(listOf(appColors.headerGradientStart, appColors.headerGradientEnd)),
                    RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
                )
                .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(card.title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                card.subtitle?.let { Text(it, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp) }
            }
            if (onShare != null) {
                IconButton(onClick = onShare) {
                    Icon(Icons.Filled.Share, contentDescription = "Share this meal", tint = Color.White)
                }
            }
        }

        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MacroRing(
                fractions = listOf(split.protein, split.carbs, split.fat),
                colors = listOf(MacroProtein, MacroCarbs, MacroFat),
                track = appColors.ringTrack,
                progress = grow.value,
                size = 108.dp,
                modifier = Modifier.semantics {
                    contentDescription = "${Math.round(card.calories)} kilocalories: $pP% from protein, $pC% from carbs, $pF% from fat"
                }
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${Math.round(card.calories * grow.value)}", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = appColors.textOnBubble)
                    Text("kcal", fontSize = 11.sp, color = appColors.mutedText)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MacroTile("Protein", card.protein, "$pP%", MacroProtein)
                MacroTile("Carbs", card.carbs, "$pC%", MacroCarbs)
                MacroTile("Fat", card.fat, "$pF%", MacroFat)
                MacroTile("Fibre", card.fiber, null, MacroFibre)
            }
        }

        // Per-food lines (portion used)
        Column(modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp)) {
            card.items.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).background(ColorAccent, CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${item.name} · ${item.portionLabel}, ${InputChecks.formatGrams(item.grams)} g · ${Math.round(item.calories)} kcal",
                        fontSize = 12.sp,
                        color = appColors.mutedText
                    )
                }
            }
        }
    }
}

@Composable
private fun MacroTile(name: String, grams: Double, percent: String?, color: Color) {
    val appColors = LocalAppColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text("$name ", fontSize = 13.sp, color = appColors.textOnBubble)
        Text("${MealCalculator.num(grams)} g", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = appColors.textOnBubble)
        percent?.let {
            Spacer(Modifier.width(6.dp))
            Text(
                it,
                fontSize = 11.sp,
                color = Color.White,
                modifier = Modifier
                    .background(color, RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            )
        }
    }
}

/** Donut chart: one arc per fraction, drawn up to [progress] (0..1) of the full circle. */
@Composable
fun MacroRing(
    fractions: List<Float>,
    colors: List<Color>,
    track: Color,
    progress: Float,
    size: Dp,
    modifier: Modifier = Modifier,
    center: @Composable () -> Unit
) {
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(size)) {
            val stroke = this.size.minDimension * 0.13f
            val inset = stroke / 2
            val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
            val topLeft = Offset(inset, inset)
            drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            val gap = if (fractions.count { it > 0f } > 1) 4f else 0f
            var start = -90f
            fractions.forEachIndexed { i, f ->
                val sweep = 360f * f * progress
                if (sweep > gap) {
                    drawArc(colors[i], start + gap / 2, sweep - gap, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                }
                start += 360f * f * progress
            }
        }
        center()
    }
}
