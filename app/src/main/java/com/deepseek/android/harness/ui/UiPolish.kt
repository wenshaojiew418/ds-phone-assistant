package com.deepseek.android.harness.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deepseek.android.harness.R

/** Unified quiet press feedback (<=160ms); disabled when reduce-motion is on. */
@Composable
fun Modifier.pressableClickable(
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val reduce = LocalReduceMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduce) 0.985f else 1f,
        animationSpec = tween(DsMotion.FEEDBACK_MS),
        label = "pressScale",
    )
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(
            interactionSource = interaction,
            indication = LocalIndication.current,
            enabled = enabled,
            onClick = onClick,
        )
}

/** Official brand logo without relying on AdaptiveIconDrawable painter loading. */
@Composable
fun BrandLogo(size: Dp = 56.dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(size * 0.24f))
            .clip(RoundedCornerShape(size * 0.24f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = "DS 手机助手",
            tint = Color.Unspecified,
            modifier = Modifier.size(size),
        )
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color = MaterialTheme.extraColors.hairline) {
    Box(modifier.fillMaxWidth().height(0.5.dp).background(color))
}

/** Non-interactive gradient overlays so lists never end with a hard cut line. */
@Composable
fun TopEdgeFeather(modifier: Modifier = Modifier) {
    val bg = MaterialTheme.colorScheme.background
    Box(
        modifier = modifier.fillMaxWidth().height(22.dp).background(
            Brush.verticalGradient(listOf(bg.copy(alpha = 0.96f), bg.copy(alpha = 0f))),
        ),
    )
}

@Composable
fun BottomEdgeFeather(modifier: Modifier = Modifier) {
    val bg = MaterialTheme.colorScheme.background
    Box(
        modifier = modifier.fillMaxWidth().height(22.dp).background(
            Brush.verticalGradient(listOf(bg.copy(alpha = 0f), bg.copy(alpha = 0.96f))),
        ),
    )
}

/** Quiet skeleton lines instead of a full-screen spinner or named "typing" banner. */
@Composable
fun QuietSkeleton(modifier: Modifier = Modifier, compact: Boolean = false) {
    val reduce = LocalReduceMotion.current
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(DsMotion.AMBIENT_MS / 2),
        ),
        label = "skeletonAlpha",
    )
    val barColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (reduce) 0.9f else alpha)
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Box(Modifier.fillMaxWidth(0.42f).height(12.dp).background(barColor, RoundedCornerShape(DsRadius.r6)))
        if (!compact) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(0.78f).height(12.dp).background(barColor, RoundedCornerShape(DsRadius.r6)))
        }
    }
}
