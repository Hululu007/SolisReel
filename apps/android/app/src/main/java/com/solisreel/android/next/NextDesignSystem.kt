package com.solisreel.android.next

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.solisreel.android.SolisMotionPrefs

/**
 * SolisReel Next 液态玻璃现代视觉系统
 * 独立于旧版 UI，仅在 mobileNext 风味 (BuildConfig.IS_NEXT_UI = true) 启用。
 */
object NextPalette {
    val AccentCyan = Color(0xFF38BDF8)
    val AccentIndigo = Color(0xFF818CF8)
    val AccentMint = Color(0xFF2DD4BF)
    val AccentAmber = Color(0xFFFBBF24)
    val AccentRose = Color(0xFFFB7185)

    val DeepVoid = Color(0xFF060912)
    val DeepSurface = Color(0xFF0E1424)
    val DeepSheet = Color(0xFF0B101E)

    val GradientPrimary = Brush.horizontalGradient(listOf(AccentCyan, AccentIndigo))
    val GradientPlayCta = Brush.horizontalGradient(listOf(Color(0xFF0EA5E9), Color(0xFF6366F1)))
    val GradientGlassRimDark = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = 0.24f),
            Color.White.copy(alpha = 0.06f),
            Color.White.copy(alpha = 0.02f)
        )
    )
    val GradientGlassRimLight = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = 0.85f),
            Color(0xFFCBD5E1).copy(alpha = 0.35f)
        )
    )
}

@Composable
fun isNextDarkSurface(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.45f

/**
 * 现代液态玻璃容器：带顶部受光高光折射边 + 柔和通透底色
 */
@Composable
fun NextGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    alpha: Float = 0.68f,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val isDark = isNextDarkSurface()
    val shape = RoundedCornerShape(cornerRadius)
    val bgColor = if (isDark) {
        Color(0xFF10172A).copy(alpha = alpha)
    } else {
        Color.White.copy(alpha = (alpha + 0.14f).coerceAtMost(0.92f))
    }
    val rimBrush = if (isDark) NextPalette.GradientGlassRimDark else NextPalette.GradientGlassRimLight

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 0.975f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "next_glass_scale"
    )

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bgColor)
            .border(width = 1.dp, brush = rimBrush, shape = shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            ),
        content = content
    )
}

/**
 * 现代纯文字媒体规格微徽章（自动识别 4K / HDR / 杜比 / 原画 / 1080P 等）
 */
fun extractMediaSpecTags(vararg sources: String?): List<String> {
    val joined = sources.filterNotNull().joinToString(" ").uppercase()
    if (joined.isBlank()) return emptyList()
    val tags = mutableListOf<String>()
    if (joined.contains("4K") || joined.contains("2160P") || joined.contains("UHD")) tags.add("4K")
    else if (joined.contains("1080P") || joined.contains("FHD")) tags.add("1080P")
    if (joined.contains("杜比") || joined.contains("DOLBY") || joined.contains("DV")) tags.add("DOLBY")
    if (joined.contains("HDR10") || joined.contains("HDR")) tags.add("HDR")
    if (joined.contains("原画") || joined.contains("臻彩") || joined.contains("蓝光")) tags.add("原画")
    if (joined.contains("60FPS") || joined.contains("高帧")) tags.add("60FPS")
    return tags.distinct().take(3)
}

@Composable
fun NextSpecBadge(
    text: String,
    highlighted: Boolean = false,
    modifier: Modifier = Modifier
) {
    val bg = if (highlighted) {
        NextPalette.AccentCyan.copy(alpha = 0.22f)
    } else {
        Color.White.copy(alpha = 0.12f)
    }
    val borderColor = if (highlighted) {
        NextPalette.AccentCyan.copy(alpha = 0.55f)
    } else {
        Color.White.copy(alpha = 0.24f)
    }
    val textColor = if (highlighted) Color(0xFFBAE6FD) else Color.White.copy(alpha = 0.92f)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(0.7.dp, borderColor, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.4.sp,
            maxLines = 1
        )
    }
}

/**
 * 现代液态玻璃胶囊按钮
 */
@Composable
fun NextGlassPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    height: Dp = 36.dp
) {
    val isDark = isNextDarkSurface()
    val shape = CircleShape
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "next_pill_btn_scale"
    )
    val bgMod = if (primary) {
        Modifier
            .background(NextPalette.GradientPlayCta, shape)
            .border(1.dp, Color.White.copy(alpha = 0.28f), shape)
    } else {
        Modifier
            .background(
                if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f),
                shape
            )
            .border(
                1.dp,
                if (isDark) Color.White.copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.10f),
                shape
            )
    }
    val fgColor = if (primary) Color.White else MaterialTheme.colorScheme.onSurface

    Row(
        modifier = modifier
            .height(height)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .then(bgMod)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
        }
        Text(
            text = text,
            color = fgColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Next 现代通透无框顶栏
 */
@Composable
fun NextTopGlassHeader(
    selectedTab: Int,
    onOpenMusic: () -> Unit,
    onOpenQuickSub: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = isNextDarkSurface()
    val titleText = when (selectedTab) {
        0 -> "曜影"
        1 -> "发现与搜索"
        2 -> "电视直播"
        3 -> "片库与足迹"
        else -> "设置"
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selectedTab == 0) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(NextPalette.GradientPrimary)
                        .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
            }
            Text(
                text = titleText,
                fontSize = if (selectedTab == 0) 20.sp else 22.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground,
                letterSpacing = (-0.3).sp
            )
            if (selectedTab == 0) {
                Spacer(modifier = Modifier.width(7.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(NextPalette.AccentCyan.copy(alpha = if (isDark) 0.18f else 0.14f))
                        .border(0.7.dp, NextPalette.AccentCyan.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "NEXT",
                        color = if (isDark) Color(0xFF7DD3FC) else Color(0xFF0284C7),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.8.sp
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NextGlassPillButton(
                text = "音乐",
                icon = Icons.Rounded.MusicNote,
                onClick = onOpenMusic,
                height = 34.dp
            )
            if (selectedTab == 0) {
                NextGlassPillButton(
                    text = "订阅",
                    icon = Icons.Rounded.Add,
                    primary = true,
                    onClick = onOpenQuickSub,
                    height = 34.dp
                )
            }
        }
    }
}

/**
 * Next 现代悬浮液态玻璃底部 Dock
 */
@Composable
fun NextFloatingGlassDock(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = isNextDarkSurface()
    val navItems = remember {
        listOf(
            Triple(0, "首页", Icons.Rounded.Home),
            Triple(1, "搜索", Icons.Rounded.Search),
            Triple(2, "直播", Icons.Rounded.LiveTv),
            Triple(3, "片库", Icons.Rounded.History),
            Triple(4, "设置", Icons.Rounded.Settings)
        )
    }
    val dockShape = RoundedCornerShape(30.dp)
    val dockBg = if (isDark) Color(0xFF0B1120).copy(alpha = 0.84f) else Color.White.copy(alpha = 0.88f)
    val rimBrush = if (isDark) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.28f),
                NextPalette.AccentCyan.copy(alpha = 0.16f),
                Color.White.copy(alpha = 0.06f)
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.95f),
                Color(0xFF94A3B8).copy(alpha = 0.26f)
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(dockShape)
                .background(dockBg)
                .border(width = 1.dp, brush = rimBrush, shape = dockShape)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            navItems.forEach { (tabIdx, label, icon) ->
                val selected = selectedTab == tabIdx
                val motionOn = SolisMotionPrefs.enabled
                val scale by animateFloatAsState(
                    targetValue = if (selected && motionOn) 1.12f else 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    ),
                    label = "next_dock_scale_$tabIdx"
                )
                val pillShape = RoundedCornerShape(24.dp)
                val itemBg = if (selected) {
                    Modifier
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    NextPalette.AccentCyan.copy(alpha = if (isDark) 0.26f else 0.18f),
                                    NextPalette.AccentIndigo.copy(alpha = if (isDark) 0.22f else 0.15f)
                                )
                            ),
                            pillShape
                        )
                        .border(
                            0.8.dp,
                            NextPalette.AccentCyan.copy(alpha = if (isDark) 0.45f else 0.35f),
                            pillShape
                        )
                } else {
                    Modifier
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(pillShape)
                        .then(itemBg)
                        .clickable { onSelectTab(tabIdx) }
                        .padding(vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = if (selected) {
                            if (isDark) Color(0xFF7DD3FC) else Color(0xFF0284C7)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                        },
                        modifier = Modifier
                            .size(21.dp)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = label,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) {
                            if (isDark) Color.White else Color(0xFF0369A1)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                        },
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * 播放器 & 业务页面通用的现代液态玻璃半屏弹出面板（支持点击外部关闭）
 */
@Composable
fun NextPlayerGlassSheet(
    title: String,
    subtitle: String? = null,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    headerAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.52f))
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onDismiss() })
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 620.dp)
                .heightIn(max = 520.dp)
                .clip(sheetShape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF131B2E).copy(alpha = 0.94f),
                            Color(0xFF090D18).copy(alpha = 0.97f)
                        )
                    )
                )
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.28f),
                            Color.White.copy(alpha = 0.05f),
                            Color.Transparent
                        )
                    ),
                    shape = sheetShape
                )
                .pointerInput(Unit) { detectTapGestures { } }
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            // 顶部拖动手柄
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.26f))
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (headerAction != null) {
                    headerAction()
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                        .clickable { onDismiss() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            content()
        }
    }
}

/**
 * 播放器顶部/中部/底部现代玻璃圆形按钮
 */
@Composable
fun NextPlayerCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    iconSize: Dp = 22.dp,
    highlighted: Boolean = false
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "next_player_circle_scale"
    )
    val bg = if (highlighted) {
        NextPalette.AccentCyan.copy(alpha = 0.30f)
    } else {
        Color.Black.copy(alpha = 0.42f)
    }
    val borderColor = if (highlighted) {
        NextPalette.AccentCyan.copy(alpha = 0.72f)
    } else {
        Color.White.copy(alpha = 0.24f)
    }
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, borderColor, CircleShape)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (highlighted) Color(0xFFBAE6FD) else Color.White,
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * 播放器底部玻璃感工具胶囊按钮
 */
@Composable
fun NextPlayerToolChip(
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "next_tool_chip_scale"
    )
    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(
                if (active) NextPalette.AccentCyan.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f)
            )
            .border(
                width = 0.8.dp,
                color = if (active) NextPalette.AccentCyan.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.14f),
                shape = shape
            )
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) Color(0xFF7DD3FC) else Color.White.copy(alpha = 0.92f),
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            color = if (active) Color(0xFFBAE6FD) else Color.White.copy(alpha = 0.84f),
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}
