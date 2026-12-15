package com.verastream.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.verastream.core.model.SourceHealth

/**
 * 源健康状况在界面上的统一说法。首页、单源首页、源管理页共用同一套文案，
 * 避免一个地方叫"不可用"、另一个地方叫"失效"。
 */
val SourceHealth.label: String
    get() = when (this) {
        SourceHealth.OK -> "可用"
        SourceHealth.DEGRADED -> "不稳定"
        SourceHealth.DEAD -> "不可用"
        SourceHealth.UNKNOWN -> "未检测"
    }

/** 指示灯颜色：绿 = 可用，黄 = 不稳定，红 = 不可用，灰 = 还没检测过。 */
val SourceHealth.dotColor: Color
    get() = when (this) {
        SourceHealth.OK -> Color(0xFF34C759)
        SourceHealth.DEGRADED -> Color(0xFFFFB300)
        SourceHealth.DEAD -> Color(0xFFE53935)
        SourceHealth.UNKNOWN -> Color(0xFF9E9E9E)
    }

/** 只有一个圆点的状态指示灯，适合放在源名或菜单项前面。 */
@Composable
fun SourceHealthDot(
    health: SourceHealth,
    modifier: Modifier = Modifier,
    size: Dp = 8.dp,
) {
    val description = "源状态：${health.label}"
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(health.dotColor)
            .semantics { contentDescription = description },
    )
}

/** 圆点 + 文字，适合放在内容块的标题里，让用户不用回忆颜色含义。 */
@Composable
fun SourceHealthBadge(
    health: SourceHealth,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SourceHealthDot(health, size = 7.dp)
        Text(
            text = health.label,
            style = MaterialTheme.typography.labelSmall,
            color = health.dotColor,
        )
    }
}
