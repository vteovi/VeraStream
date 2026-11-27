# VeraStream v1 设计规格

> Android 端苹果CMS（MacCMS V10）订阅源聚合播放器，对标 TVBox / ZyPlayer 的"能播、能搜、能管源"体验。
> 状态：待评审　日期：2026-11-27

## 1. 定位与边界

VeraStream 是一个**纯客户端**的影视聚合播放器：本身不提供任何内容，只负责加载用户自备的苹果CMS 接口源、聚合展示、并播放源返回的媒体地址。

明确的边界：

- **不做**账号体系、云端、内购。所有状态本地存储。
- **不内置**任何源。首次启动为空态，引导用户添加 API 或导入订阅。
- **不上架** Google Play（第三方源自带版权风险），交付形态为本地构建 APK 侧载。

## 2. 技术选型与环境

| 项 | 选择 |
|---|---|
| 语言 / UI | Kotlin + Jetpack Compose（Material 3） |
| 播放 | AndroidX Media3 / ExoPlayer + `media3-datasource-okhttp` |
| 网络 | OkHttp（直接构造请求，便于按字节做字符集嗅探与逐请求设置 UA/Referer） |
| 本地库 | Room 2.6.1（KSP1 生成，`exportSchema` 开启） |
| 偏好存储 | DataStore Preferences |
| 依赖注入 | Hilt |
| 图片 | Coil 3 |
| 异步 | 协程 + Flow |
| 导航 | androidx.navigation-compose，单 Activity |
| 日志 | Timber（release 关闭） |
| 构建 | Gradle KTS + Version Catalog（`libs.versions.toml`），minSdk 24 / compileSdk 35 / targetSdk 35，JDK 17 |

本机 SDK 当前只装了 platform-34 / build-tools 34.0.0；近版本 Compose 与 Media3 要求 compileSdk 35，因此首次构建前需一次性安装：

```
sdkmanager "platforms;android-35" "build-tools;35.0.0"
```

包名：`com.verastream.app`。

## 3. 模块划分

```
:app                  Application、MainActivity、导航图、Hilt 聚合
:core:model           领域模型（纯 Kotlin，无 Android 依赖）
:core:common          Result/DataError、协程调度器、时间与字符串工具
:core:network         OkHttp/Retrofit 配置、UA/Header 拦截器、字符集嗅探、重试
:core:database        Room 实体、DAO、数据库、迁移
:core:datastore       SettingsRepository（DataStore）
:core:ui              设计系统：主题、三态容器（加载/空/错误）、通用卡片与列表项
:data:source          源仓库、苹果CMS 协议适配与解析、订阅导入、健康检查
:data:library         收藏、观看历史
:feature:home         首页多源聚合
:feature:browse       分类浏览
:feature:search       聚合搜索
:feature:detail       详情与选集
:feature:player       播放器
:feature:settings     设置、源管理、订阅导入
:feature:library      收藏、观看历史
```

依赖方向单向：`feature:* → data:* → core:*`；`feature` 之间互不依赖，通过导航参数与共享的 `:core:model` 协作。

## 4. 分层与数据流

```
Compose Screen ──(事件)──> ViewModel ──(挂起/Flow)──> Repository ──> RemoteDataSource(苹果CMS)
     ^                        │                              └──> LocalDataSource(Room / DataStore)
     └──(UiState: StateFlow)──┘
```

约定：

- 每个 Screen 一个 ViewModel，对外只暴露一个 `StateFlow<XxxUiState>`，UiState 为不可变 data class，含 `loading / data / error / empty` 四个显式字段而非"靠 null 推断"。
- 不引入独立 UseCase 层；跨仓库的编排（如聚合搜索）以仓库方法或小型 `*Coordinator` 形式存在于 `data` 层。
- 一次性事件（Toast、导航、播放器跳转）走 `Channel`。

## 5. 领域模型

```kotlin
data class Source(
    val id: Long, val name: String, val apiUrl: String,
    val enabled: Boolean, val sortOrder: Int,
    val subscriptionName: String?,           // 来自哪个订阅，手工添加为 null
    val health: SourceHealth, val latencyMs: Long?, val lastCheckedAt: Long?
)

enum class SourceHealth { UNKNOWN, OK, DEGRADED, DEAD }

data class Category(
    val sourceId: Long, val typeId: String, val name: String,
    val parentId: String?, val sortOrder: Int
)

data class VodSummary(
    val sourceId: Long, val sourceName: String, val vodId: String,
    val name: String, val pic: String?, val remarks: String?,
    val year: String?, val area: String?, val typeName: String?
)

data class VodDetail(
    val summary: VodSummary,
    val director: String?, val actors: String?, val content: String?,
    val lines: List<PlayLine>
)

data class PlayLine(
    val name: String,                 // 来自 vod_play_from，如"线路一"
    val note: String?,                // 来自 vod_play_note
    val episodes: List<Episode>
)

data class Episode(val index: Int, val name: String, val url: String)
```

搜索结果以 `SearchGroup(sourceId, sourceName, health, hits: List<VodSummary>, error: DataError?)` 分组，便于"某源失败但其他源正常"的表达。

## 6. 苹果CMS 协议适配层

### 6.1 接口映射

| 用途 | 请求 | 取值 |
|---|---|---|
| 分类树 | `GET {api}?ac=list` | `class[]`：`type_id` / `type_name` / `type_pid` |
| 首页最新 | `GET {api}?ac=detail&pg=1` | `list[]`，`page` / `pagecount` / `total` |
| 分类列表 | `GET {api}?ac=detail&t={typeId}&pg={n}` | 同上；可选 `year` / `area` / `by`（`time`/`hits`/`score`） |
| 搜索 | `GET {api}?ac=detail&wd={keyword}&pg={n}` | 同上 |
| 详情 | `GET {api}?ac=detail&ids={vodId}` | `list[0]`，含 `vod_play_from` / `vod_play_url` |

兼容处理：

- 部分站点只实现 `ac=videolist`（不含播放地址），探测失败时降级尝试，并把该源标记为 `DEGRADED`，详情页明确提示"该源仅支持浏览，无播放地址"。
- 部分站点 `ac=detail` 需要 `ids` 才返回播放地址，列表页仅取摘要。
- 站点可能返回 XML（`at=xml`）——v1 不支持，识别后明确报 `DataError.Unsupported`，而不是静默空列表。

### 6.2 播放地址解析（重点容错）

`vod_play_from` 与 `vod_play_url` 均以 `$$$` 分隔线路，逐线路对齐；线路内以 `#` 分集，分集为 `名称$地址`。

必须覆盖的畸形输入：

1. `vod_play_url` 为空、为 `null`、或线路数与 `vod_play_from` 不一致 → 以较少方为准，丢弃多余项。
2. 分集名中不含 `$` → 名称取序号，整串视作地址。
3. 地址含 `$`（CDN 参数）→ 以**第一个** `$` 切分，后半整段为地址。
4. 地址为相对路径 → 用 api 的 scheme+host 补全。
5. 地址为 `magnet:` / `ed2k:` / 空串 → 该分集标记为不可播放，UI 置灰。
6. 分集名重复 → 保留原顺序，index 递增，不做去重。
7. 站点返回 GBK 编码 → 响应体按 `Content-Type`、`<meta charset>` 与字节嗅探三级判定后转 UTF-8。
8. 数字型字段（`type_id`、`vod_id`）可能是整型或字符串 → 统一按字符串接收。

解析器为**纯函数**，输入 `(from, url, baseUrl)`，输出 `List<PlayLine>`；不依赖 Android 与网络，便于单测。

### 6.3 健康检查与降级

- 添加源时立即执行一次 `ac=list`：成功则记录 `latencyMs` 并置 `OK`；超时/网络错误置 `DEGRADED`。
- 首屏与每次进入源管理时可触发批量体检（并发上限 3，单源超时 8s）。
- 连续失败 3 次的源自动置 `DEAD`，首页聚合与搜索默认跳过，但保留在列表中可手动重试。
- 单源失败永不阻塞其他源：聚合处统一 `supervisorScope` + 单源 `withTimeout`。

## 7. 订阅导入

自定义订阅格式（自有主格式）：

```json
{
  "version": 1,
  "name": "我的源",
  "sources": [
    { "name": "示例站", "api": "https://example.com/api.php/provide/vod/", "enabled": true }
  ]
}
```

导入入口支持：粘贴文本、URL 拉取、本地文件（SAF）。

同时做**尽力兼容**：

- 裸数组 `[{ "name": ..., "api": ... }]`。
- TVBox JSON 中的 `sites[]`：仅提取 `type == 1`（API 型）且 `api` 指向 `api.php/provide/vod` 的条目；`type == 0/3` 的 spider/XPath 条目跳过并在导入结果中提示"已跳过 N 个不兼容源"。
- 同一 `apiUrl` 已存在时按"更新"处理，不重复插入。

导入结果页展示：新增 / 更新 / 跳过 三类计数与原因。

## 8. 关键功能实现要点

**首页**：并发拉取所有启用源的第一页最新，按源分组成横向卡片行；首屏骨架屏；单源错误只在该行展示重试。

**分类浏览**：进入时加载分类树（Room 缓存 24h），左侧分类、右侧网格，分页加载（触底 +2 页预取），保留滚动位置。

**聚合搜索**：输入 300ms 防抖；`supervisorScope` 并发所有源第 1 页；结果**按到达顺序渐进渲染**，每源独立 loading/error 态；点"加载更多"按源分别翻页。

**详情**：先渲染列表页带来的摘要，再异步补全详情，避免白屏；线路切换保留当前分集在同序号上的尝试；收藏按钮带源信息，避免跨源 ID 冲突。

**收藏 / 历史**：以 `(sourceId, vodId)` 为主键；历史按最后观看时间倒序，卡片直接显示进度条；支持单条删除与清空。

## 9. 播放器设计

- 独立 `PlayerActivity`，横屏沉浸式；`ExoPlayer` 随 Activity 生命周期创建释放（v1 不做后台音频）。
- `OkHttpDataSource.Factory` 注入源级 UA / Referer；`ResolvingDataSource` 处理相对地址与协议补全。
- 渲染：硬解优先（`MediaCodecVideoRenderer` 默认选择硬件解码器）。Media3 官方包**不含**视频软解器，因此"软解"不作为 v1 能力承诺：解码失败时提示原因并提供"换线路"；真实软解待 v1.1 接入 FFmpeg 扩展。
- 交互：双击播放/暂停、横向拖动进度、纵向左半边调亮度右半边调音量、长按 2 倍速（松手恢复）、倍速菜单（0.5/0.75/1/1.25/1.5/2）、画面比例（适应/拉伸/裁剪）、锁定、Android 12+ 画中画。
- 进度：每 5s 与 `onPause` 写 Room；再次进入该片自动定位到上次分集与位置。
- 选集：底部抽屉；自动连播下一集，倒数 5s 可取消；播完最后一集回到详情。
- 字幕：支持 Media3 原生解析的内嵌字幕轨与外挂 SRT（用户手动选择文件）。
- 错误：`PlayerError` 分类提示（网络 / 解码 / 源不可用），提供"换线路"/"重试"两个动作。

## 10. 存储设计

Room 表：

| 表 | 主键 | 关键字段 |
|---|---|---|
| `sources` | `id` 自增 | `api_url` 唯一、`name`、`enabled`、`sort_order`、`subscription_name`、`health`、`latency_ms`、`last_checked_at` |
| `categories` | `(source_id, type_id)` | `name`、`parent_id`、`sort_order`、`cached_at` |
| `favorites` | `(source_id, vod_id)` | `vod_name`、`vod_pic`、`source_name`、`added_at` |
| `watch_history` | `(source_id, vod_id)` | `vod_name`、`vod_pic`、`line_name`、`line_index`、`episode_index`、`episode_name`、`position_ms`、`duration_ms`、`updated_at` |
| `search_history` | `keyword` | `last_used_at` |

DataStore 键：`ua`、`referer`、`connect_timeout_ms`、`read_timeout_ms`、`default_speed`、`auto_play_next`、`max_search_sources`、`theme`。

## 11. 错误处理

统一 `DataError` 枚举：`Network`、`Timeout`、`Http(code)`、`Parse`、`Empty`、`Unsupported`、`SourceDead`、`Unknown`。

- UI 层统一三态容器：加载（骨架）、空（带引导文案）、错误（带原因与重试）。
- 源级错误不升级为全局错误；全局错误仅用于"无任何可用源"。
- 所有网络失败保留原始 URL 与状态码到 Timber，release 仅记录聚合计数。

## 12. 测试策略

- **纯 JVM 单测**（重点）：`MaccmsPlayUrlParserTest`（第 6.2 节 8 种畸形输入全覆盖）、`MaccmsJsonParserTest`（缺字段/类型漂移/GBK/XML 识别）、`SubscriptionParserTest`（自有格式/裸数组/TVBox sites 过滤）。
- **网络层**：MockWebServer 覆盖分页、404、超时、重定向、错误编码。
- **数据库**：Robolectric 下 DAO 测试（upsert 覆盖、历史排序、级联删除）。
- **聚合调度**：假源（成功/超时/异常）验证搜索与首页"部分失败不影响整体"。
- **UI**：Compose 测试覆盖首屏空态→添加源→出现内容的关键路径。
- 不追求覆盖率指标，但上述解析与聚合逻辑必须有测试守护。

## 13. 风险与对策

| 风险 | 影响 | 对策 |
|---|---|---|
| 苹果CMS 各站字段差异大 | 解析失败、白屏 | 宽松 JSON + 纯函数解析 + 真源回归样例；未知结构报 `Parse` 而非空列表 |
| m3u8 / HLS 畸形 | 无法播放 | OkHttp DataSource + 线路切换 + 失败提示；v1.1 引入 FFmpeg 软解扩展 |
| 源随时失效 | 体验断裂 | 健康检查 + 自动置 DEAD + 聚合跳过 + 一键重试 |
| Media3 无内置软解 | 少数编码无法播放 | v1 明确提示并引导切线路；v1.1 评估 `nextlib-media3ext` |
| 无法上架 | 分发受限 | 侧载 APK，应用内首次启动展示"用户自备源、仅作播放器"声明 |

## 14. v1 不做 / 后续路线

**v1 不做**：直播、TVBox spider（type 0/3）源、下载离线、投屏/DLNA、弹幕、WebDAV 同步、后台音频、多语言。

- **v1.1**：投屏（Cast + DLNA）、画中画增强、后台音频（MediaSessionService）、FFmpeg 软解
- **v2**：直播（M3U/TXT）、TVBox JSON 部分兼容、m3u8 下载缓存
- **v3**：WebDAV 备份与多设备同步、弹幕源、豆瓣元数据补全

## 15. 交付与构建

- Git 管理，每完成一个功能点提交一次。
- 构建：`gradlew assembleDebug` / `assembleRelease`（签名由使用者本地配置，仓库内不提交 keystore）。
- 构建结束清理 Java/Gradle 守护进程。
- 首次启动引导：添加 API → 或导入订阅 → 健康检查 → 进入首页。
