package com.verastream.core.ui.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.rememberAsyncImagePainter

/** 海报展示方式：分类页与本站搜索结果共用，按源记忆。 */
enum class PosterLayout {
    Poster, Landscape, Waterfall,
    ;

    companion object {
        /** 设置里存的是枚举名，兼容历史数据里的大小写写法。 */
        fun fromName(name: String?): PosterLayout =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: Poster
    }
}

/** 海报尺寸档位：每列目标宽度随之变化，列数按屏宽自动换算。 */
enum class PosterSizeSpec(
    val label: String,
    val posterWidth: Float,
    val landscapeWidth: Float,
    val waterfallWidth: Float,
) {
    Small("小", 110f, 210f, 130f),
    Medium("中", 150f, 280f, 175f),
    Large("大", 200f, 360f, 230f),
    ;

    companion object {
        /** 设置里存的是枚举名，兼容历史数据里的大写写法。 */
        fun fromName(name: String?): PosterSizeSpec =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: Small
    }
}

/**
 * 瀑布流卡片：图片按真实比例展示、不裁剪，图片高度自然不同形成错落。
 * [ratio] 是提前取好的宽高比：尽量一开始就按最终高度排版，
 * 否则卡片滚到眼前才变高，会把上面的内容不断往下推。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WaterfallPosterCard(
    title: String,
    posterUrl: String?,
    subtitle: String?,
    ratio: Float?,
    onRatioResolved: (Float) -> Unit,
    onClick: () -> Unit,
    /** 长按回调：首页/分类页用来按片名聚合搜索。 */
    onLongClick: (() -> Unit)? = null,
) {
    val painter = rememberAsyncImagePainter(model = posterUrl)
    val intrinsic = painter.intrinsicSize
    val measured = if (intrinsic.isSpecified && intrinsic.width > 0f && intrinsic.height > 0f) {
        intrinsic.width / intrinsic.height
    } else {
        null
    }
    // 预取没命中时，用真实加载到的尺寸兜底并记进缓存，下次不再变
    LaunchedEffect(measured) {
        if (ratio == null && measured != null) onRatioResolved(measured)
    }
    val effective = ratio ?: measured ?: (2f / 3f)
    Column(Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(effective)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Image(
                painter = painter,
                contentDescription = title,
                // 容器比例与图片一致，Crop 实际等同于完整展示
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
