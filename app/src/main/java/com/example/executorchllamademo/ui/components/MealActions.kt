package com.example.executorchllamademo.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.executorchllamademo.PortionAnalyser
import com.example.executorchllamademo.ui.theme.ColorPrimary
import com.example.executorchllamademo.ui.theme.LocalAppColors

/** Short button text for each size. */
private fun PortionAnalyser.Size.chipLabel(): String = when (this) {
    PortionAnalyser.Size.SMALL -> "Small"
    PortionAnalyser.Size.MEDIUM -> "Medium"
    PortionAnalyser.Size.LARGE -> "Large"
    PortionAnalyser.Size.QUARTER_PLATE -> "¼ plate"
    PortionAnalyser.Size.HALF_PLATE -> "½ plate"
    PortionAnalyser.Size.FULL_PLATE -> "Full plate"
    PortionAnalyser.Size.HALF -> "Half"
    PortionAnalyser.Size.DOUBLE -> "Double"
}

/**
 * Portion analyser + share row shown under the latest meal answer.
 * [selected] is the size currently shown (null = typical portion or exact grams).
 */
@Composable
fun MealActions(
    visible: Boolean,
    selected: PortionAnalyser.Size?,
    enabled: Boolean,
    onSizeClick: (PortionAnalyser.Size) -> Unit,
    onShareClick: () -> Unit
) {
    val appColors = LocalAppColors.current
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(appColors.navBar)
                .padding(start = 8.dp, end = 8.dp, top = 6.dp)
        ) {
            Text(
                text = "How much did you eat?",
                fontSize = 12.sp,
                color = appColors.textOnNavBar.copy(alpha = 0.8f)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PortionAnalyser.BUTTON_SIZES.forEach { size ->
                    FilterChip(
                        selected = size == selected,
                        enabled = enabled,
                        onClick = { onSizeClick(size) },
                        label = { Text(size.chipLabel(), fontSize = 13.sp) },
                        modifier = Modifier.semantics { contentDescription = "Portion ${size.label}" },
                        colors = FilterChipDefaults.filterChipColors(
                            labelColor = appColors.textOnNavBar,
                            selectedContainerColor = ColorPrimary,
                            selectedLabelColor = appColors.textOnNavBar
                        )
                    )
                }
                AssistChip(
                    onClick = onShareClick,
                    enabled = enabled,
                    label = { Text("Share", fontSize = 13.sp) },
                    leadingIcon = {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    colors = AssistChipDefaults.assistChipColors(
                        labelColor = appColors.textOnNavBar,
                        leadingIconContentColor = appColors.textOnNavBar
                    )
                )
            }
        }
    }
}
