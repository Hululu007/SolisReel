package com.solisreel.android.tv

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.solisreel.android.BuildConfig
import kotlinx.coroutines.launch

object TvMode {
    fun isTv(context: Context): Boolean {
        if (BuildConfig.IS_TV_FLAVOR) return true
        val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        if (uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) return true
        val pm = context.packageManager
        if (pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) return true
        return !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    }

    fun isCar(context: Context): Boolean {
        if (BuildConfig.IS_CAR_FLAVOR) return true
        val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        if (uiMode?.currentModeType == Configuration.UI_MODE_TYPE_CAR) return true
        return context.packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)
    }

    fun isWideRailLayout(context: Context): Boolean = isTv(context) || isCar(context)

    val isTvFlavor: Boolean
        get() = BuildConfig.IS_TV_FLAVOR

    val isCarFlavor: Boolean
        get() = BuildConfig.IS_CAR_FLAVOR

    val abiTag: String
        get() = BuildConfig.SOLIS_ABI_TAG
}

/**
 * TV 端全局高对比度焦点高亮渲染引擎（通过 LocalIndication + LocalUseFallbackRippleImplementation 注入）：
 * 自动为全应用所有 Material3 Button / OutlinedButton / TextButton / FilterChip / IconButton /
 * DropdownMenuItem / Surface(onClick) / AlertDialog / ModalBottomSheet / clickable 元件绘制
 * 醒目的青绿光晕 + 3dp 纯白圆角焦点框，不增加任何额外焦点节点。
 */
object TvGlobalFocusIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode {
        return TvGlobalFocusIndicationNode(interactionSource)
    }

    override fun hashCode(): Int = -17017017
    override fun equals(other: Any?): Boolean = other === this
}

private class TvGlobalFocusIndicationNode(
    private val interactionSource: InteractionSource
) : Modifier.Node(), DrawModifierNode {
    private var focusCount = 0
    private var pressCount = 0

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                var changed = false
                when (interaction) {
                    is FocusInteraction.Focus -> {
                        focusCount++
                        changed = true
                    }
                    is FocusInteraction.Unfocus -> {
                        focusCount = (focusCount - 1).coerceAtLeast(0)
                        changed = true
                    }
                    is PressInteraction.Press -> {
                        pressCount++
                        changed = true
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        pressCount = (pressCount - 1).coerceAtLeast(0)
                        changed = true
                    }
                }
                if (changed) invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val isFocused = focusCount > 0
        val isPressed = pressCount > 0
        if (!isFocused && !isPressed) return

        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return

        val inset = 1.5.dp.toPx()
        val rectW = (w - inset * 2f).coerceAtLeast(1f)
        val rectH = (h - inset * 2f).coerceAtLeast(1f)
        val radiusPx = if (h <= 62.dp.toPx()) {
            (rectH / 2f).coerceAtMost(24.dp.toPx())
        } else {
            12.dp.toPx()
        }
        val cr = CornerRadius(radiusPx, radiusPx)
        val topLeft = Offset(inset, inset)
        val rectSize = Size(rectW, rectH)

        if (isFocused) {
            drawRoundRect(
                color = Color(0x3000E5B0),
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = cr
            )
            drawRoundRect(
                color = Color(0xAA00E5B0),
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = cr,
                style = Stroke(width = 5.dp.toPx())
            )
            drawRoundRect(
                color = Color.White,
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = cr,
                style = Stroke(width = 2.8.dp.toPx())
            )
        } else if (isPressed) {
            drawRoundRect(
                color = Color(0x22FFFFFF),
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = cr
            )
        }
    }
}

/**
 * 为任意 Material3 Button / OutlinedButton / TextButton / FilterChip / IconButton /
 * DropdownMenuItem / Surface(onClick) 在 TV 端叠加高对比度青绿光晕 + 3dp 纯白圆角焦点框 + 弹跳缩放。
 * 不增加额外焦点节点，drawWithContent 绘制在组件背景与文字之上，保证在深色弹窗和任意主题下都清晰可见。
 */
fun Modifier.tvFocusHighlight(
    cornerRadius: Dp = 999.dp,
    focusedScale: Float = 1.05f
): Modifier = composed {
    val context = LocalContext.current
    val isTv = remember(context) { TvMode.isTv(context) }
    if (!isTv) {
        this
    } else {
        var focused by remember { mutableStateOf(false) }
        val scale by animateFloatAsState(
            targetValue = if (focused) focusedScale else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "tvHighlightScale"
        )
        this
            .scale(scale)
            .onFocusChanged { focused = it.isFocused || it.hasFocus }
            .drawWithContent {
                drawContent()
                if (focused) {
                    val w = size.width
                    val h = size.height
                    if (w > 0f && h > 0f) {
                        val inset = 1.5.dp.toPx()
                        val rw = (w - inset * 2f).coerceAtLeast(1f)
                        val rh = (h - inset * 2f).coerceAtLeast(1f)
                        val r = if (cornerRadius >= 900.dp) {
                            (rh / 2f).coerceAtMost(24.dp.toPx())
                        } else {
                            cornerRadius.toPx().coerceAtMost(rh / 2f)
                        }
                        val cr = CornerRadius(r, r)
                        val tl = Offset(inset, inset)
                        val sz = Size(rw, rh)
                        drawRoundRect(
                            color = Color(0x3000E5B0),
                            topLeft = tl,
                            size = sz,
                            cornerRadius = cr
                        )
                        drawRoundRect(
                            color = Color(0xBB00E5B0),
                            topLeft = tl,
                            size = sz,
                            cornerRadius = cr,
                            style = Stroke(width = 5.dp.toPx())
                        )
                        drawRoundRect(
                            color = Color.White,
                            topLeft = tl,
                            size = sz,
                            cornerRadius = cr,
                            style = Stroke(width = 3.dp.toPx())
                        )
                    }
                }
            }
    }
}

/**
 * TV 端设置开关行/点击行专用高对比度高亮框架（单焦点节点 + 3dp 纯白粗边框 + 青绿高亮底 + 弹跳缩放）
 */
fun Modifier.tvFocusRowToggle(
    cornerRadius: Dp = 14.dp,
    onClick: () -> Unit
): Modifier = composed {
    val context = LocalContext.current
    val isTv = remember(context) { TvMode.isTv(context) }
    if (!isTv) {
        this.clickable(onClick = onClick)
    } else {
        val interactionSource = remember { MutableInteractionSource() }
        val focusedInt by interactionSource.collectIsFocusedAsState()
        var focusedMod by remember { mutableStateOf(false) }
        val focused = focusedInt || focusedMod
        val scale by animateFloatAsState(
            targetValue = if (focused) 1.025f else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "tvFocusRowScale"
        )
        val shape = RoundedCornerShape(cornerRadius)
        this
            .scale(scale)
            .clip(shape)
            .then(
                if (focused) {
                    Modifier
                        .background(Color(0xFF00E5B0).copy(alpha = 0.24f), shape)
                        .border(3.dp, Color.White, shape)
                } else {
                    Modifier
                }
            )
            .onFocusChanged { focusedMod = it.isFocused || it.hasFocus }
            .onKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyUp &&
                    (ev.key == Key.DirectionCenter || ev.key == Key.Enter || ev.key == Key.NumPadEnter)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
    }
}

fun Modifier.tvFocusableCard(
    cornerRadius: Dp = 12.dp,
    focusedScale: Float = 1.045f,
    focusedBorderColor: Color = Color.White,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val focusedInt by interactionSource.collectIsFocusedAsState()
    var focusedMod by remember { mutableStateOf(false) }
    val focused = focusedInt || focusedMod
    val scale by animateFloatAsState(
        targetValue = if (focused) focusedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "tvFocusScale"
    )
    val shape = RoundedCornerShape(cornerRadius)
    this
        .scale(scale)
        .onFocusChanged { focusedMod = it.isFocused || it.hasFocus }
        .then(
            if (focused) {
                Modifier
                    .background(Color(0xFF00E5B0).copy(alpha = 0.22f), shape)
                    .border(3.dp, focusedBorderColor, shape)
            } else {
                Modifier
            }
        )
        .onKeyEvent { ev ->
            if (ev.type == KeyEventType.KeyUp &&
                (ev.key == Key.DirectionCenter || ev.key == Key.Enter || ev.key == Key.NumPadEnter)
            ) {
                onClick()
                true
            } else {
                false
            }
        }
        .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
}

data class TvNavItem(
    val route: String,
    val label: String,
    val icon: ImageVector
)

@Composable
fun TvSideRail(
    currentRoute: String,
    onSelectRoute: (String) -> Unit,
    onOpenQrPush: () -> Unit,
    appVersion: String,
    isCarMode: Boolean = false,
    modifier: Modifier = Modifier
) {
    val navItems = remember(isCarMode) {
        val all = listOf(
            TvNavItem("home", "首页", Icons.Default.Home),
            TvNavItem("search", "搜索", Icons.Default.Search),
            TvNavItem("live", "直播", Icons.Default.LiveTv),
            TvNavItem("music", "音乐", Icons.Default.MusicNote),
            TvNavItem("history", "历史", Icons.Default.History),
            TvNavItem("library", "片库", Icons.Default.Bookmark),
            TvNavItem("settings", "设置", Icons.Default.Settings)
        )
        if (isCarMode) all.filterNot { it.route == "music" || it.route == "library" } else all
    }
    val cs = MaterialTheme.colorScheme
    val railBrush = if (isCarMode) {
        Brush.verticalGradient(listOf(cs.surface.copy(alpha = 0.96f), cs.surfaceVariant.copy(alpha = 0.72f)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFF0A141C), Color(0xFF071017)))
    }

    Column(
        modifier = modifier
            .width(if (isCarMode) 136.dp else 126.dp)
            .fillMaxHeight()
            .background(railBrush)
            .padding(vertical = 10.dp, horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 10.dp)
        ) {
            Surface(
                modifier = Modifier.size(32.dp),
                shape = RoundedCornerShape(9.dp),
                color = if (isCarMode) cs.primary else Color(0xFF10B981)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = if (isCarMode) cs.onPrimary else Color(0xFF052017),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column {
                Text(
                    text = if (isCarMode) "曜影 车机" else "曜影 TV",
                    color = if (isCarMode) cs.onSurface else Color(0xFFF1F8FF),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "v$appVersion",
                    color = if (isCarMode) cs.onSurfaceVariant else Color(0xFF8FB3C8),
                    fontSize = 10.sp
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            navItems.forEach { item ->
                val selected = currentRoute == item.route
                var focused by remember { mutableStateOf(false) }
                val focusScale by animateFloatAsState(
                    targetValue = if (focused) 1.06f else 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    label = "rail_item_bounce"
                )
                val bg = if (isCarMode) {
                    when {
                        focused -> cs.primary
                        selected -> cs.primaryContainer
                        else -> Color.Transparent
                    }
                } else {
                    when {
                        focused -> Color(0xFF00E5B0)
                        selected -> Color(0xFF10B981).copy(alpha = 0.22f)
                        else -> Color.Transparent
                    }
                }
                val borderStroke = if (isCarMode) {
                    when {
                        focused -> BorderStroke(2.dp, cs.onPrimary)
                        selected -> BorderStroke(1.2.dp, cs.primary.copy(alpha = 0.55f))
                        else -> null
                    }
                } else {
                    when {
                        focused -> BorderStroke(3.dp, Color.White)
                        selected -> BorderStroke(1.2.dp, Color(0xFF34D399).copy(alpha = 0.55f))
                        else -> null
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = bg,
                    border = borderStroke,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .scale(focusScale)
                        .clip(RoundedCornerShape(12.dp))
                        .onFocusChanged { focused = it.isFocused || it.hasFocus }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSelectRoute(item.route) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.label,
                            tint = if (isCarMode) {
                                when {
                                    focused -> cs.onPrimary
                                    selected -> cs.primary
                                    else -> cs.onSurfaceVariant
                                }
                            } else {
                                when {
                                    focused -> Color(0xFF042219)
                                    selected -> Color(0xFF6EE7B7)
                                    else -> Color(0xFFB4C9D8)
                                }
                            },
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = item.label,
                            color = if (isCarMode) {
                                when {
                                    focused -> cs.onPrimary
                                    selected -> cs.onPrimaryContainer
                                    else -> cs.onSurface
                                }
                            } else {
                                when {
                                    focused -> Color(0xFF042219)
                                    selected -> Color.White
                                    else -> Color(0xFFC9DAE6)
                                }
                            },
                            fontSize = 14.sp,
                            fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        var qrFocused by remember { mutableStateOf(false) }
        val qrScale by animateFloatAsState(
            targetValue = if (qrFocused) 1.06f else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "rail_qr_bounce"
        )
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (isCarMode) {
                if (qrFocused) cs.primary else cs.primaryContainer.copy(alpha = 0.55f)
            } else {
                if (qrFocused) Color(0xFF00E5B0) else Color.White.copy(alpha = 0.06f)
            },
            border = if (isCarMode) {
                if (qrFocused) BorderStroke(2.dp, cs.onPrimary) else BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.65f))
            } else {
                if (qrFocused) BorderStroke(3.dp, Color.White) else BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .scale(qrScale)
                .clip(RoundedCornerShape(12.dp))
                .onFocusChanged { qrFocused = it.isFocused || it.hasFocus }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenQrPush
                )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.QrCode2,
                    contentDescription = "扫码推源",
                    tint = if (isCarMode) {
                        if (qrFocused) cs.onPrimary else cs.primary
                    } else {
                        if (qrFocused) Color(0xFF042219) else Color(0xFF6EE7B7)
                    },
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "扫码推源",
                    color = if (isCarMode) {
                        if (qrFocused) cs.onPrimary else cs.onSurface
                    } else {
                        if (qrFocused) Color(0xFF042219) else Color(0xFFE6F4FA)
                    },
                    fontSize = 12.sp,
                    fontWeight = if (qrFocused) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = TvMode.abiTag,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            fontSize = 10.sp
        )
    }
}
