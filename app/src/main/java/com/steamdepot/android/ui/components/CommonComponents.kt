package com.steamdepot.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.SubcomposeAsyncImage
import com.steamdepot.android.ui.theme.LocalMaritimePalette
import kotlin.math.abs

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
                .clip(RoundedCornerShape(6.dp))
                .background(backgroundColor)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (dotColor != null) {
            Box(
                modifier =
                    Modifier
                        .padding(end = 6.dp)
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

@Composable
fun SegmentedTabs(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMaritimePalette.current
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(palette.surface)
                .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (selected) palette.bg else Color.Transparent)
                        .clickable { onSelect(index) }
                        .padding(horizontal = 6.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.onBackground else palette.muted,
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
    val palette = LocalMaritimePalette.current
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = palette.muted,
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier,
    )
}

@Composable
fun GameThumbnail(
    appId: Int,
    name: String,
    headerImageUrl: String,
    width: Dp = 64.dp,
    height: Dp = 42.dp,
    modifier: Modifier = Modifier,
) {
    val fallbackBg =
        ThumbnailSwatches[abs(appId) % ThumbnailSwatches.size]
    val initials =
        name
            .split(' ', '-', ':')
            .filter { it.isNotBlank() }
            .take(3)
            .joinToString("") { it.first().uppercase() }
            .ifBlank { "APP" }

    SubcomposeAsyncImage(
        model = headerImageUrl,
        contentDescription = name,
        contentScale = ContentScale.Crop,
        modifier =
            modifier
                .width(width)
                .height(height)
                .clip(RoundedCornerShape(7.dp))
                .background(fallbackBg),
        loading = {
            MonogramPlaceholder(initials = initials, background = fallbackBg)
        },
        error = {
            MonogramPlaceholder(initials = initials, background = fallbackBg)
        },
    )
}

@Composable
private fun MonogramPlaceholder(
    initials: String,
    background: Color,
) {
    Box(
        modifier =
            Modifier
                .background(background)
                .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials,
            color = Color.White,
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            letterSpacing = 0.6.sp,
            maxLines = 1,
        )
    }
}

@Composable
fun BorderedContainer(
    modifier: Modifier = Modifier,
    backgroundColor: Color = LocalMaritimePalette.current.bg,
    content: @Composable () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(backgroundColor)
                .border(1.dp, palette.border, RoundedCornerShape(12.dp)),
    ) {
        content()
    }
}

private val ThumbnailSwatches =
    listOf(
        Color(0xFF16324F),
        Color(0xFF2A3D52),
        Color(0xFF2A5B4B),
        Color(0xFF42334D),
        Color(0xFF5E2B2B),
        Color(0xFF314D63),
    )
