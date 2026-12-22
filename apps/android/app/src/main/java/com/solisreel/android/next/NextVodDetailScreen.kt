package com.solisreel.android.next

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.solisreel.android.CastAvatar
import com.solisreel.android.VodDetail
import com.solisreel.android.VodEpisode
import com.solisreel.android.VodRoute

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NextVodDetailFullScreen(
    detail: VodDetail,
    playButtonText: String,
    mergedMetaTags: List<String>,
    displaySynopsis: String,
    displayCast: List<CastAvatar>,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    routes: List<VodRoute>,
    safeRouteIndex: Int,
    onSelectRoute: (Int) -> Unit,
    episodes: List<VodEpisode>,
    safeEpisodeIndex: Int,
    isLoadingRoutes: Boolean,
    onPlayMain: () -> Unit,
    onPlayEpIndex: (Int) -> Unit,
    onQuickSearch: (String) -> Unit,
    onBack: () -> Unit
) {
    val isDark = isNextDarkSurface()
    val bgColor = MaterialTheme.colorScheme.background
    val currentRouteName = routes.getOrNull(safeRouteIndex)?.name.orEmpty()
    val specTags = remember(detail.title, detail.description, currentRouteName, routes) {
        extractMediaSpecTags(detail.title, currentRouteName, routes.joinToString(" ") { it.name })
    }
    var synopsisExpanded by rememberSaveable(detail.id, detail.sourceKey) { mutableStateOf(false) }
    var reverseOrder by rememberSaveable(detail.id, detail.sourceKey, safeRouteIndex) { mutableStateOf(false) }
    var selectedPageIndex by rememberSaveable(detail.id, detail.sourceKey, safeRouteIndex) {
        mutableIntStateOf(if (safeEpisodeIndex >= 0) safeEpisodeIndex / 50 else 0)
    }

    val indexedEpisodes = remember(episodes, reverseOrder) {
        val base = episodes.mapIndexed { idx, ep -> idx to ep }
        if (reverseOrder) base.reversed() else base
    }
    val pageCount = ((indexedEpisodes.size + 49) / 50).coerceAtLeast(1)
    val safePage = selectedPageIndex.coerceIn(0, pageCount - 1)
    val pageEpisodes = remember(indexedEpisodes, safePage) {
        val from = safePage * 50
        val to = (from + 50).coerceAtMost(indexedEpisodes.size)
        if (from < to) indexedEpisodes.subList(from, to) else emptyList()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
    ) {
        // 1. 顶部无接缝沉浸式渐隐海报氛围背景
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
        ) {
            if (detail.poster.isNotBlank()) {
                AsyncImage(
                    model = detail.poster,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(if (isDark) 0.42f else 0.25f)
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to bgColor.copy(alpha = 0.25f),
                            0.55f to bgColor.copy(alpha = 0.72f),
                            1f to bgColor
                        )
                    )
            )
        }

        // 2. 主滚动内容
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 36.dp)
        ) {
            // 顶部悬浮圆形玻璃操作栏
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NextPlayerCircleButton(
                        icon = Icons.Rounded.ArrowBack,
                        contentDescription = "返回",
                        onClick = onBack,
                        size = 40.dp,
                        iconSize = 20.dp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NextPlayerCircleButton(
                            icon = Icons.Rounded.Search,
                            contentDescription = "同名换源",
                            onClick = { onQuickSearch(detail.title) },
                            size = 40.dp,
                            iconSize = 20.dp
                        )
                        NextPlayerCircleButton(
                            icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = "收藏",
                            highlighted = isFavorite,
                            onClick = onToggleFavorite,
                            size = 40.dp,
                            iconSize = 20.dp
                        )
                    }
                }
            }

            // 左海报右信息紧凑头卡
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(
                        modifier = Modifier
                            .width(114.dp)
                            .height(162.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF141C2E))
                            .border(
                                1.dp,
                                Brush.verticalGradient(
                                    listOf(Color.White.copy(alpha = 0.35f), Color.White.copy(alpha = 0.08f))
                                ),
                                RoundedCornerShape(16.dp)
                            )
                    ) {
                        AsyncImage(
                            model = detail.poster,
                            contentDescription = detail.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = detail.title,
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.ExtraBold,
                            lineHeight = 26.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        // 纯文字画质规格徽章行
                        if (specTags.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                specTags.forEachIndexed { idx, tag ->
                                    NextSpecBadge(text = tag, highlighted = idx == 0)
                                }
                            }
                        }

                        // 评分 / 年代 / 地区 / 类型标签
                        if (mergedMetaTags.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                mergedMetaTags.take(5).forEach { tag ->
                                    val isRating = tag.startsWith("豆瓣")
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(
                                                if (isRating) NextPalette.AccentAmber.copy(alpha = 0.18f)
                                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                                            )
                                            .border(
                                                0.7.dp,
                                                if (isRating) NextPalette.AccentAmber.copy(alpha = 0.45f)
                                                else Color.White.copy(alpha = 0.10f),
                                                RoundedCornerShape(8.dp)
                                            )
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        Text(
                                            text = tag,
                                            color = if (isRating) NextPalette.AccentAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 11.sp,
                                            fontWeight = if (isRating) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = "来源 · ${detail.sourceKey}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 通栏渐变流光「立即播放」+「同名换源」
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(NextPalette.GradientPlayCta)
                            .border(1.dp, Color.White.copy(alpha = 0.30f), RoundedCornerShape(24.dp))
                            .clickable(enabled = episodes.isNotEmpty()) { onPlayMain() },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = playButtonText.removePrefix("▶").trim(),
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    NextGlassPillButton(
                        text = if (isFavorite) "已追剧" else "追剧",
                        icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        onClick = onToggleFavorite,
                        height = 48.dp
                    )
                }
            }

            // 可折叠液态玻璃简介卡
            if (displaySynopsis.isNotBlank()) {
                item {
                    NextGlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .animateContentSize(),
                        cornerRadius = 18.dp,
                        onClick = { synopsisExpanded = !synopsisExpanded }
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "剧情简介",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (synopsisExpanded) "收起" else "展开",
                                    color = NextPalette.AccentCyan,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = displaySynopsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                maxLines = if (synopsisExpanded) 20 else 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 演员胶囊横向条
            if (displayCast.isNotEmpty()) {
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(displayCast.take(12)) { cast ->
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                    .border(0.7.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                                    .clickable { onQuickSearch(cast.name) }
                                    .padding(start = 5.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(NextPalette.AccentCyan.copy(alpha = 0.22f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (cast.avatarUrl.isNotBlank()) {
                                        AsyncImage(
                                            model = cast.avatarUrl,
                                            contentDescription = cast.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Text(
                                            text = cast.name.take(1),
                                            color = NextPalette.AccentCyan,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = cast.name,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // 播放线路横向玻璃胶囊
            item {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "播放线路",
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (isLoadingRoutes) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = NextPalette.AccentCyan
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("解析线路中...", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                            }
                        } else {
                            Text(
                                text = "共 ${routes.size} 条",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(routes) { idx, route ->
                            val selected = idx == safeRouteIndex
                            val shape = RoundedCornerShape(14.dp)
                            Row(
                                modifier = Modifier
                                    .clip(shape)
                                    .then(
                                        if (selected) {
                                            Modifier
                                                .background(NextPalette.GradientPrimary, shape)
                                                .border(1.dp, Color.White.copy(alpha = 0.35f), shape)
                                        } else {
                                            Modifier
                                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), shape)
                                                .border(0.8.dp, Color.White.copy(alpha = 0.12f), shape)
                                        }
                                    )
                                    .clickable {
                                        onSelectRoute(idx)
                                        selectedPageIndex = 0
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = route.name,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "${route.episodes.size}",
                                    color = if (selected) Color.White.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }

            // 选集标题 + 正序/倒序 + 50 集分组胶囊
            if (episodes.isNotEmpty()) {
                item {
                    Column(modifier = Modifier.padding(top = 16.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "选集 (${episodes.size})",
                                color = MaterialTheme.colorScheme.onBackground,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                    .clickable {
                                        reverseOrder = !reverseOrder
                                        selectedPageIndex = 0
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SwapVert,
                                    contentDescription = "排序",
                                    tint = NextPalette.AccentCyan,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (reverseOrder) "倒序" else "正序",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        if (pageCount > 1) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                repeat(pageCount) { p ->
                                    val startNo = p * 50 + 1
                                    val endNo = ((p + 1) * 50).coerceAtMost(indexedEpisodes.size)
                                    val active = p == safePage
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(
                                                if (active) NextPalette.AccentCyan.copy(alpha = 0.24f)
                                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                            )
                                            .border(
                                                0.8.dp,
                                                if (active) NextPalette.AccentCyan else Color.White.copy(alpha = 0.10f),
                                                CircleShape
                                            )
                                            .clickable { selectedPageIndex = p }
                                            .padding(horizontal = 12.dp, vertical = 5.dp)
                                    ) {
                                        Text(
                                            text = "$startNo-$endNo",
                                            color = if (active) NextPalette.AccentCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 12.sp,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // 选集现代触控网格（每行 3 或 4 列自适应）
                        val cols = remember(pageEpisodes) {
                            val avgLen = pageEpisodes.take(12).map { it.second.name.length }.average()
                            if (avgLen > 9) 2 else if (avgLen > 5) 3 else 4
                        }
                        val rows = pageEpisodes.chunked(cols)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rows.forEach { rowPairs ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowPairs.forEach { (origIdx, ep) ->
                                        val isSelected = origIdx == safeEpisodeIndex
                                        val epShape = RoundedCornerShape(12.dp)
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(42.dp)
                                                .clip(epShape)
                                                .background(
                                                    if (isSelected) NextPalette.AccentCyan.copy(alpha = 0.24f)
                                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f)
                                                )
                                                .border(
                                                    width = if (isSelected) 1.2.dp else 0.7.dp,
                                                    color = if (isSelected) NextPalette.AccentCyan else Color.White.copy(alpha = 0.10f),
                                                    shape = epShape
                                                )
                                                .clickable { onPlayEpIndex(origIdx) }
                                                .padding(horizontal = 8.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = ep.name,
                                                color = if (isSelected) Color(0xFFBAE6FD) else MaterialTheme.colorScheme.onSurface,
                                                fontSize = 12.sp,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    repeat(cols - rowPairs.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
