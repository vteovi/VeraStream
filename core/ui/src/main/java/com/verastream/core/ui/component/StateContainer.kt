package com.verastream.core.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.verastream.core.model.DataError

/** 加载 / 空 / 错误 三态统一容器，避免每个页面各写一套。 */
@Composable
fun StateContainer(
    loading: Boolean,
    error: DataError?,
    isEmpty: Boolean,
    emptyText: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier.fillMaxSize()) {
        when {
            error != null -> ErrorState(error, onRetry)
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
            isEmpty -> EmptyState(emptyText)
            else -> content()
        }
    }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 32.dp),
        )
    }
}

@Composable
fun ErrorState(error: DataError, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = error.toDisplayText(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onRetry) { Text("重试") }
    }
}

fun DataError.toDisplayText(): String = when (this) {
    is DataError.Network -> "网络连接失败，请检查网络或源地址"
    is DataError.Timeout -> "请求超时，源站响应过慢"
    is DataError.Http -> "源站返回异常状态码 $code"
    // 有具体原因时优先显示（例如播放失败的错误码），不要一律吞成"无法解析"
    is DataError.Parse -> message ?: "源站返回的数据无法解析"
    is DataError.Unsupported -> message ?: "该源使用了暂不支持的接口格式"
    is DataError.Empty -> message ?: "没有找到相关内容"
    is DataError.SourceDead -> "该源已多次失败，暂时不可用"
    is DataError.Unknown -> message ?: "发生未知错误"
}
