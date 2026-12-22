package com.solisreel.android.next

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class NextSettingsGroupItem(
    val tabIndex: Int,
    val title: String,
    val subtitle: String,
    val badge: String = "",
    val icon: ImageVector,
    val iconStartColor: Color,
    val iconEndColor: Color
)

/**
 * Next 现代分组导航式设置首页（替代传统顶栏平铺 Tab）
 */
@Composable
fun NextSettingsOverview(
    themeLabel: String,
    themePreviewColor: Color,
    engineLabel: String,
    sourceCount: Int,
    driveLoggedCount: Int,
    appVersion: String,
    onSelectSection: (Int) -> Unit
) {
    val isDark = isNextDarkSurface()
    val primaryGroup = listOf(
        NextSettingsGroupItem(
            tabIndex = 0,
            title = "外观与播放体验",
            subtitle = "主题皮肤、壁纸通透度、内核与倍速、弹幕 API",
            badge = "$themeLabel · $engineLabel",
            icon = Icons.Rounded.Palette,
            iconStartColor = Color(0xFF38BDF8),
            iconEndColor = Color(0xFF6366F1)
        )
    )
    val resourceGroup = listOf(
        NextSettingsGroupItem(
            tabIndex = 1,
            title = "订阅与片源管理",
            subtitle = "点播源、音乐音源、直播源、本地导入与一键测活",
            badge = if (sourceCount > 0) "${sourceCount} 源" else "未导入",
            icon = Icons.Rounded.RssFeed,
            iconStartColor = Color(0xFF10B981),
            iconEndColor = Color(0xFF06B6D4)
        ),
        NextSettingsGroupItem(
            tabIndex = 2,
            title = "网盘账户中心",
            subtitle = "夸克、UC、百度、阿里云盘扫码与 Cookie 同步",
            badge = if (driveLoggedCount > 0) "已登 $driveLoggedCount 个" else "去登录",
            icon = Icons.Rounded.CloudQueue,
            iconStartColor = Color(0xFFF59E0B),
            iconEndColor = Color(0xFFEF4444)
        )
    )
    val systemGroup = listOf(
        NextSettingsGroupItem(
            tabIndex = 3,
            title = "数据备份与日志",
            subtitle = "配置导入导出、崩溃诊断日志与缓存清理",
            icon = Icons.Rounded.Backup,
            iconStartColor = Color(0xFF8B5CF6),
            iconEndColor = Color(0xFFEC4899)
        ),
        NextSettingsGroupItem(
            tabIndex = 4,
            title = "关于曜影 Next",
            subtitle = "版本信息、在线更新检查与开源声明",
            badge = "v$appVersion",
            icon = Icons.Rounded.Info,
            iconStartColor = Color(0xFF64748B),
            iconEndColor = Color(0xFF334155)
        )
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 顶部液态玻璃状态概览卡
        NextGlassCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 24.dp,
            alpha = 0.72f
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(NextPalette.GradientPrimary)
                                .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayCircleOutline,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "SolisReel 曜影 Next",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "所有数据仅保存在本机 · 独立预览版",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(themePreviewColor)
                            .border(2.dp, Color.White.copy(alpha = 0.7f), CircleShape)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NextStatChip("已导入源", "$sourceCount", Modifier.weight(1f))
                    NextStatChip("网盘已登", "$driveLoggedCount", Modifier.weight(1f))
                    NextStatChip("播放内核", engineLabel, Modifier.weight(1f))
                }
            }
        }

        NextSettingsSectionLabel("个性化与播放")
        NextSettingsGroupCard(primaryGroup, isDark, onSelectSection)

        NextSettingsSectionLabel("片源与网盘")
        NextSettingsGroupCard(resourceGroup, isDark, onSelectSection)

        NextSettingsSectionLabel("系统与备份")
        NextSettingsGroupCard(systemGroup, isDark, onSelectSection)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = "独立包名 com.solisreel.android.next · 与旧版互不覆盖",
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.60f),
                fontSize = 11.sp
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun NextStatChip(label: String, value: String, modifier: Modifier = Modifier) {
    val isDark = isNextDarkSurface()
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f))
            .border(0.7.dp, Color.White.copy(alpha = if (isDark) 0.10f else 0.30f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun NextSettingsSectionLabel(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.5.sp,
        modifier = Modifier.padding(start = 6.dp, top = 2.dp)
    )
}

@Composable
private fun NextSettingsGroupCard(
    items: List<NextSettingsGroupItem>,
    isDark: Boolean,
    onSelectSection: (Int) -> Unit
) {
    NextGlassCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 22.dp,
        alpha = 0.66f
    ) {
        items.forEachIndexed { idx, item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectSection(item.tabIndex) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Brush.linearGradient(listOf(item.iconStartColor, item.iconEndColor))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = item.subtitle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (item.badge.isNotBlank()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
                            )
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = item.badge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(18.dp)
                )
            }
            if (idx < items.lastIndex) {
                HorizontalDivider(
                    modifier = Modifier.padding(start = 66.dp, end = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                )
            }
        }
    }
}

/**
 * 二级设置子页顶部液态玻璃返回栏
 */
@Composable
fun NextSettingsSubHeader(
    title: String,
    onBack: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.60f))
                .border(0.8.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                .clickable { onBack() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.ArrowBack,
                contentDescription = "返回设置首页",
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = title,
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
