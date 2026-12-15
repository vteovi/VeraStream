package com.verastream.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.verastream.core.model.SourceType

/**
 * 源类型在界面上的短标签。
 * 采集站最常见，写全称会太占位置；爬虫类用运行时的缩写更直观。
 */
val SourceType.shortLabel: String
    get() = when (this) {
        SourceType.CMS -> "CMS"
        SourceType.JAR -> "JAR"
        SourceType.PYTHON -> "PY"
        SourceType.JS -> "JS"
    }

/**
 * 类型标签的颜色。特意和健康状态灯（绿 / 黄 / 红 / 灰）错开色系，
 * 避免两个信息在同一个标题行里看混。
 */
val SourceType.tagColor: Color
    get() = when (this) {
        SourceType.CMS -> Color(0xFF4C8DFF)
        SourceType.JAR -> Color(0xFFAF6BFF)
        SourceType.PYTHON -> Color(0xFF00C2B2)
        SourceType.JS -> Color(0xFFFF9F0A)
    }

/** 源类型小徽标：跟在源名后面，一眼看出这是采集站还是哪种爬虫。 */
@Composable
fun SourceTypeTag(
    type: SourceType,
    modifier: Modifier = Modifier,
) {
    val description = when (type) {
        SourceType.CMS -> "采集站"
        SourceType.JAR -> "JAR 爬虫"
        SourceType.PYTHON -> "Python 爬虫"
        SourceType.JS -> "JS 爬虫"
    }
    Text(
        text = type.shortLabel,
        style = MaterialTheme.typography.labelSmall,
        color = type.tagColor,
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(type.tagColor.copy(alpha = 0.14f))
            .padding(horizontal = 5.dp, vertical = 1.dp)
            .semantics { contentDescription = "源类型：$description" },
    )
}
