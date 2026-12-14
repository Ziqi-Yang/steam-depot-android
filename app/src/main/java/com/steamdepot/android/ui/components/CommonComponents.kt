package com.steamdepot.android.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.SubcomposeAsyncImage
import com.steamdepot.android.download.TransferRecord
import com.steamdepot.android.download.TransferStatus
import com.steamdepot.android.ui.theme.DepotTheme
import com.steamdepot.android.util.Formatters
import kotlin.math.abs

@Composable
@ReadOnlyComposable
fun expressiveCardColor(): Color =
    if (DepotTheme.colors.isDark) {
        MaterialTheme.colorScheme.surfaceContainerLow
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }

fun groupedCardShape(
    index: Int,
    count: Int,
    outerRadius: Dp = 20.dp,
    innerRadius: Dp = 4.dp,
): RoundedCornerShape =
    when {
        count <= 1 -> {
            RoundedCornerShape(outerRadius)
        }

        index == 0 -> {
            RoundedCornerShape(
                topStart = outerRadius,
                topEnd = outerRadius,
                bottomStart = innerRadius,
                bottomEnd = innerRadius,
            )
        }

        index == count - 1 -> {
            RoundedCornerShape(
                topStart = innerRadius,
                topEnd = innerRadius,
                bottomStart = outerRadius,
                bottomEnd = outerRadius,
            )
        }

        else -> {
            RoundedCornerShape(innerRadius)
        }
    }

@Composable
fun ExpressiveSurfaceCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(20.dp),
    containerColor: Color = expressiveCardColor(),
    borderColor: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val borderMod =
        if (borderColor != null) {
            Modifier.border(1.dp, borderColor, shape)
        } else {
            Modifier
        }
    val clickMod =
        if (onClick != null) {
            Modifier.clickable(onClick = onClick)
        } else {
            Modifier
        }
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .then(borderMod)
                .then(clickMod),
        shape = shape,
        color = containerColor,
        tonalElevation = 0.dp,
    ) {
        content()
    }
}

@Composable
fun StatusPill(
    text: String,
    textColor: Color,
    backgroundColor: Color,
    modifier: Modifier = Modifier,
    dotColor: Color? = null,
    minWidth: Dp? = null,
) {
    val widthMod = if (minWidth != null) modifier.widthIn(min = minWidth) else modifier
    Row(
        modifier =
            widthMod
                .clip(CircleShape)
                .background(backgroundColor)
                .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (dotColor != null) {
            Box(
                modifier =
                    Modifier
                        .padding(end = 5.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor),
            )
        }
        Text(
            text = text,
            color = textColor,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

data class SegmentedTabItem(
    val label: String,
    val icon: ImageVector? = null,
)

@Composable
fun ExpressiveSegmentedPills(
    items: List<SegmentedTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(colors.surfaceContainer)
                .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEachIndexed { index, item ->
            val selected = index == selectedIndex
            val bg by animateColorAsState(
                targetValue = if (selected) colors.primaryContainer else Color.Transparent,
                animationSpec = tween(durationMillis = 180),
                label = "segBg",
            )
            val fg by animateColorAsState(
                targetValue = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                animationSpec = tween(durationMillis = 180),
                label = "segFg",
            )
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(bg)
                        .clickable { onSelect(index) }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            ) {
                if (item.icon != null) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = fg,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = fg,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier,
    )
}

@Composable
fun GameCoverArtwork(
    appId: Int,
    name: String,
    primaryUrl: String,
    fallbackUrl: String? = null,
    modifier: Modifier = Modifier,
    showMonogramOnFallback: Boolean = true,
    monogramFontSizeSp: Int = 14,
    onAllUrlsFailed: (() -> Unit)? = null,
) {
    val urls =
        remember(primaryUrl, fallbackUrl) {
            listOfNotNull(primaryUrl.takeIf { it.isNotBlank() }, fallbackUrl?.takeIf { it.isNotBlank() && it != primaryUrl })
        }
    var urlIndex by remember(urls) { mutableIntStateOf(0) }
    var notifiedFailure by remember(appId, urls) { mutableStateOf(false) }
    val latestOnAllUrlsFailed by rememberUpdatedState(onAllUrlsFailed)
    val gradient = remember(appId) { artworkGradientFor(appId) }
    val initials = remember(name) { computeMonogramInitials(name) }

    val currentUrl = urls.getOrNull(urlIndex)
    if (currentUrl == null) {
        ArtworkGradientPlaceholder(
            gradient = gradient,
            initials = initials,
            showMonogram = showMonogramOnFallback,
            fontSizeSp = monogramFontSizeSp,
            modifier = modifier,
        )
    } else {
        SubcomposeAsyncImage(
            model = currentUrl,
            contentDescription = name,
            contentScale = ContentScale.Crop,
            modifier = modifier.background(gradient),
            onError = {
                if (urlIndex + 1 < urls.size) {
                    urlIndex += 1
                } else if (!notifiedFailure) {
                    notifiedFailure = true
                    latestOnAllUrlsFailed?.invoke()
                }
            },
            loading = {
                ArtworkGradientPlaceholder(
                    gradient = gradient,
                    initials = initials,
                    showMonogram = showMonogramOnFallback,
                    fontSizeSp = monogramFontSizeSp,
                    modifier = Modifier.fillMaxSize(),
                )
            },
            error = {
                ArtworkGradientPlaceholder(
                    gradient = gradient,
                    initials = initials,
                    showMonogram = showMonogramOnFallback,
                    fontSizeSp = monogramFontSizeSp,
                    modifier = Modifier.fillMaxSize(),
                )
            },
        )
    }
}

@Composable
fun GameThumbnail(
    appId: Int,
    name: String,
    headerImageUrl: String,
    fallbackUrl: String? = null,
    width: Dp = 64.dp,
    height: Dp = 42.dp,
    cornerRadius: Dp = 10.dp,
    onAllUrlsFailed: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    GameCoverArtwork(
        appId = appId,
        name = name,
        primaryUrl = headerImageUrl,
        fallbackUrl = fallbackUrl,
        onAllUrlsFailed = onAllUrlsFailed,
        modifier =
            modifier
                .width(width)
                .height(height)
                .clip(RoundedCornerShape(cornerRadius)),
        monogramFontSizeSp = 11,
    )
}

@Composable
private fun ArtworkGradientPlaceholder(
    gradient: Brush,
    initials: String,
    showMonogram: Boolean,
    fontSizeSp: Int,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.background(gradient),
        contentAlignment = Alignment.Center,
    ) {
        if (showMonogram) {
            Text(
                text = initials,
                color = Color.White.copy(alpha = 0.88f),
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = fontSizeSp.sp,
                letterSpacing = 0.8.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun MiniActiveTransferBar(
    record: TransferRecord,
    headerImageUrl: String =
        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/${record.request.appId}/header.jpg",
    onOpenDownloads: () -> Unit,
    onPause: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = DepotTheme.colors
    val animatedProgress by animateFloatAsState(
        targetValue = record.progressFraction.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 250),
        label = "miniProgress",
    )
    val percent = (record.progressFraction * 100).toInt().coerceIn(0, 100)
    val remainingBytes = (record.totalBytes - record.downloadedBytes).coerceAtLeast(0L)
    val eta = Formatters.formatEta(remainingBytes, record.bytesPerSecond)
    val subtitle =
        buildList {
            when (record.status) {
                TransferStatus.PREPARING -> add("Preparing...")
                TransferStatus.VALIDATING -> add("Verifying...")
                else -> add("$percent%")
            }
            if (record.bytesPerSecond > 0L) add(Formatters.formatSpeed(record.bytesPerSecond))
            if (eta.isNotBlank()) add(eta)
        }.joinToString(" · ")

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(semantic.heroCardBg)
                .border(1.dp, semantic.heroCardBorder, RoundedCornerShape(16.dp))
                .clickable(onClick = onOpenDownloads),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GameCoverArtwork(
                appId = record.request.appId,
                name = record.request.gameName,
                primaryUrl = headerImageUrl,
                fallbackUrl =
                    "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/${record.request.appId}/header.jpg",
                modifier = Modifier.width(60.dp).height(32.dp).clip(RoundedCornerShape(8.dp)),
                monogramFontSizeSp = 10,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = record.request.gameName,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.heroCardSubtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier =
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(semantic.heroCardAccent.copy(alpha = 0.2f))
                        .clickable(onClick = onPause),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Pause,
                    contentDescription = "Pause download",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(semantic.heroCardTrack),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth(animatedProgress)
                        .height(3.dp)
                        .background(semantic.heroCardAccent),
            )
        }
    }
}

@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
) {
    val semantic = DepotTheme.colors
    val transition = rememberInfiniteTransition(label = "shimmer")
    val translate by transition.animateFloat(
        initialValue = -300f,
        targetValue = 900f,
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = 1150, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
        label = "shimmerX",
    )
    val brush =
        Brush.linearGradient(
            colors = listOf(semantic.shimmerBase, semantic.shimmerHighlight, semantic.shimmerBase),
            start = Offset(translate, 0f),
            end = Offset(translate + 320f, 220f),
        )
    Box(modifier = modifier.clip(shape).background(brush))
}

@Composable
fun LibraryGridSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(3) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ShimmerBox(
                    modifier = Modifier.weight(1f).aspectRatio(0.69f),
                    shape = RoundedCornerShape(18.dp),
                )
                ShimmerBox(
                    modifier = Modifier.weight(1f).aspectRatio(0.69f),
                    shape = RoundedCornerShape(18.dp),
                )
            }
        }
    }
}

@Composable
fun DetailSectionSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ShimmerBox(modifier = Modifier.fillMaxWidth().height(92.dp), shape = RoundedCornerShape(20.dp))
        ShimmerBox(modifier = Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(20.dp))
        ShimmerBox(modifier = Modifier.fillMaxWidth().height(132.dp), shape = RoundedCornerShape(20.dp))
    }
}

fun computeMonogramInitials(name: String): String =
    name
        .split(' ', '-', ':', '_')
        .filter { it.isNotBlank() }
        .take(3)
        .joinToString("") { it.first().uppercase() }
        .ifBlank { "APP" }

fun artworkGradientFor(appId: Int): Brush {
    val pair = ArtworkGradientPairs[abs(appId) % ArtworkGradientPairs.size]
    return Brush.linearGradient(colors = pair)
}

private val ArtworkGradientPairs =
    listOf(
        listOf(Color(0xFF1F3554), Color(0xFF3E2850), Color(0xFF121A26)),
        listOf(Color(0xFF4A2E2B), Color(0xFF7B4330), Color(0xFF1F1517)),
        listOf(Color(0xFF1E4D40), Color(0xFF347A5D), Color(0xFF112620)),
        listOf(Color(0xFF25385A), Color(0xFF6B2840), Color(0xFF161524)),
        listOf(Color(0xFF274252), Color(0xFF1D5C6E), Color(0xFF102029)),
        listOf(Color(0xFF3E3554), Color(0xFF5A3B69), Color(0xFF181624)),
    )
