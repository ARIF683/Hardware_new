package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AstryxTokens
import com.example.ui.theme.LocalExtendedColors

enum class AstryxButtonVariant {
    Primary,
    Secondary,
    Ghost,
    Destructive
}

enum class AstryxButtonSize {
    Sm,
    Md,
    Lg
}

enum class AstryxBadgeTone {
    Accent,
    Positive,
    Warning,
    Danger,
    Info,
    Neutral
}

/**
 * Astryx-inspired Button supporting Primary, Secondary, Ghost, and Destructive variants,
 * Sm/Md/Lg density presets, tactile spring press-scale animation, loading indicator,
 * leadingIcon, and trailingBadge (endContent) slots with >=48dp interactive target sizing.
 */
@Composable
fun AstryxButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: AstryxButtonVariant = AstryxButtonVariant.Primary,
    size: AstryxButtonSize = AstryxButtonSize.Md,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingIcon: ImageVector? = null,
    trailingBadge: String? = null,
    showGhostBorder: Boolean = false,
    destructiveSoft: Boolean = false,
    shape: Shape = RoundedCornerShape(
        when (size) {
            AstryxButtonSize.Sm -> AstryxTokens.RadiusInner + 2.dp
            AstryxButtonSize.Md -> AstryxTokens.RadiusElement
            AstryxButtonSize.Lg -> AstryxTokens.RadiusElement + 2.dp
        }
    )
) {
    val ext = LocalExtendedColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val interactive = enabled && !loading

    val pressScale by animateFloatAsState(
        targetValue = if (isPressed && interactive) 0.97f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "AstryxButtonPressScale"
    )

    val targetContainer = when (variant) {
        AstryxButtonVariant.Primary -> MaterialTheme.colorScheme.primary
        AstryxButtonVariant.Secondary -> ext.secondaryTintBg
        AstryxButtonVariant.Ghost -> if (isPressed && interactive) ext.ghostPressedBg else Color.Transparent
        AstryxButtonVariant.Destructive -> if (destructiveSoft) ext.dangerContainer else MaterialTheme.colorScheme.error
    }
    val containerColor by animateColorAsState(targetValue = targetContainer, label = "AstryxBtnBg")

    val contentColor = when (variant) {
        AstryxButtonVariant.Primary -> MaterialTheme.colorScheme.onPrimary
        AstryxButtonVariant.Secondary -> MaterialTheme.colorScheme.onSurface
        AstryxButtonVariant.Ghost -> MaterialTheme.colorScheme.primary
        AstryxButtonVariant.Destructive -> if (destructiveSoft) ext.danger else MaterialTheme.colorScheme.onError
    }

    val borderStroke: BorderStroke? = when (variant) {
        AstryxButtonVariant.Primary -> BorderStroke(AstryxTokens.BorderWidth, MaterialTheme.colorScheme.primary)
        AstryxButtonVariant.Secondary -> BorderStroke(AstryxTokens.BorderWidth, ext.borderEmphasized)
        AstryxButtonVariant.Ghost -> if (showGhostBorder) BorderStroke(AstryxTokens.BorderWidth, ext.borderSubtle) else null
        AstryxButtonVariant.Destructive -> BorderStroke(
            AstryxTokens.BorderWidth,
            if (destructiveSoft) ext.danger.copy(alpha = 0.35f) else MaterialTheme.colorScheme.error
        )
    }

    val visualMinHeight = when (size) {
        AstryxButtonSize.Sm -> 36.dp
        AstryxButtonSize.Md -> 44.dp
        AstryxButtonSize.Lg -> 50.dp
    }
    val contentPadding = when (size) {
        AstryxButtonSize.Sm -> PaddingValues(horizontal = 12.dp, vertical = 6.dp)
        AstryxButtonSize.Md -> PaddingValues(horizontal = 16.dp, vertical = 10.dp)
        AstryxButtonSize.Lg -> PaddingValues(horizontal = 20.dp, vertical = 12.dp)
    }
    val fontSize = when (size) {
        AstryxButtonSize.Sm -> 12.5.sp
        AstryxButtonSize.Md -> 13.5.sp
        AstryxButtonSize.Lg -> 15.sp
    }
    val iconSize = when (size) {
        AstryxButtonSize.Sm -> 15.dp
        AstryxButtonSize.Md -> 18.dp
        AstryxButtonSize.Lg -> 20.dp
    }

    Surface(
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        border = borderStroke,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minHeight = visualMinHeight)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .alpha(if (enabled) 1f else 0.48f)
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                enabled = interactive,
                role = Role.Button,
                onClick = onClick
            )
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Row(
                modifier = Modifier.padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(iconSize),
                        color = contentColor,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                } else if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        modifier = Modifier.size(iconSize)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }

                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = fontSize,
                        fontWeight = FontWeight.SemiBold
                    ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )

                if (!trailingBadge.isNullOrBlank()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    val pillBg = when (variant) {
                        AstryxButtonVariant.Primary, AstryxButtonVariant.Destructive ->
                            if (destructiveSoft) ext.danger.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.22f)
                        AstryxButtonVariant.Secondary, AstryxButtonVariant.Ghost ->
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    }
                    val pillFg = when (variant) {
                        AstryxButtonVariant.Primary, AstryxButtonVariant.Destructive ->
                            if (destructiveSoft) ext.danger else contentColor
                        AstryxButtonVariant.Secondary, AstryxButtonVariant.Ghost ->
                            MaterialTheme.colorScheme.primary
                    }
                    Surface(
                        shape = RoundedCornerShape(AstryxTokens.RadiusInner),
                        color = pillBg
                    ) {
                        Text(
                            text = trailingBadge,
                            color = pillFg,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Astryx hairline-bordered surface container with crisp 1.dp outline and zero noisy drop shadow.
 */
@Composable
fun AstryxCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(AstryxTokens.RadiusContainer),
    containerColor: Color = LocalExtendedColors.current.surfaceElevated,
    borderColor: Color = LocalExtendedColors.current.borderSubtle,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (onClick != null && isPressed) 0.985f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "AstryxCardScale"
    )

    val cardModifier = modifier
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clip(shape)
        .let { base ->
            if (onClick != null) {
                base.clickable(
                    interactionSource = interactionSource,
                    indication = androidx.compose.material3.ripple(),
                    role = Role.Button,
                    onClick = onClick
                )
            } else {
                base
            }
        }

    Surface(
        shape = shape,
        color = containerColor,
        border = BorderStroke(AstryxTokens.BorderWidth, borderColor),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = cardModifier
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

/**
 * Astryx semantic pill badge with 1.dp tinted border, translucent surface, and single-line text.
 */
@Composable
fun AstryxBadge(
    text: String,
    modifier: Modifier = Modifier,
    tone: AstryxBadgeTone = AstryxBadgeTone.Neutral,
    icon: ImageVector? = null,
    pillShape: Boolean = false
) {
    val ext = LocalExtendedColors.current
    val (bgColor, fgColor, borderColor) = when (tone) {
        AstryxBadgeTone.Accent -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
        )
        AstryxBadgeTone.Positive -> Triple(
            ext.positiveContainer,
            ext.positive,
            ext.positive.copy(alpha = 0.30f)
        )
        AstryxBadgeTone.Warning -> Triple(
            ext.warningContainer,
            ext.warning,
            ext.warning.copy(alpha = 0.32f)
        )
        AstryxBadgeTone.Danger -> Triple(
            ext.dangerContainer,
            ext.danger,
            ext.danger.copy(alpha = 0.32f)
        )
        AstryxBadgeTone.Info -> Triple(
            ext.infoContainer,
            ext.info,
            ext.info.copy(alpha = 0.30f)
        )
        AstryxBadgeTone.Neutral -> Triple(
            ext.surfaceMuted,
            MaterialTheme.colorScheme.onSurfaceVariant,
            ext.borderSubtle
        )
    }

    val shape = if (pillShape) CircleShape else RoundedCornerShape(AstryxTokens.RadiusInner)

    Surface(
        shape = shape,
        color = bgColor,
        border = BorderStroke(AstryxTokens.BorderWidth, borderColor),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fgColor,
                    modifier = Modifier.size(12.dp)
                )
            }
            Text(
                text = text,
                color = fgColor,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Crisp hairline-bordered 48dp touch-target icon button matching Astryx control surfaces.
 */
@Composable
fun AstryxIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    containerColor: Color = LocalExtendedColors.current.surfaceElevated,
    borderColor: Color = LocalExtendedColors.current.borderSubtle,
    shape: Shape = RoundedCornerShape(AstryxTokens.RadiusElement),
    enabled: Boolean = true,
    badgeCount: Int = 0
) {
    val ext = LocalExtendedColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.94f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "AstryxIconBtnScale"
    )

    Box(
        modifier = modifier
            .size(48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = shape,
            color = containerColor,
            border = BorderStroke(AstryxTokens.BorderWidth, borderColor),
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = tint.copy(alpha = if (enabled) 1f else 0.45f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        if (badgeCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 2.dp, end = 2.dp)
                    .heightIn(min = 17.dp)
                    .defaultMinSize(minWidth = 17.dp)
                    .clip(CircleShape)
                    .background(ext.danger)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (badgeCount > 99) "99+" else "$badgeCount",
                    color = Color.White,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

/**
 * Astryx-styled section header pairing an icon accent box, geometric title, and optional trailing action.
 */
@Composable
fun AstryxSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(AstryxTokens.RadiusInner + 2.dp))
                        .background(iconTint.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
    }
}
