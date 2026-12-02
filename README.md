# VeraStream

VeraStream 是一个 Android 原生流媒体聚合播放器（Kotlin + Jetpack Compose），支持接入苹果 CMS、通用 XML 订阅源与 TVBox 风格接口，把多个视频站的影片聚合到一处浏览、搜索、收藏与播放。

- 应用 ID：`com.verastream.app`
- 版本：0.22.0（versionCode 38）
- 最低系统：Android 7.0（minSdk 24），targetSdk 35

## 功能

**视频源管理**
- 支持苹果 CMS（JSON 接口、XML 接口）、通用 XML 订阅源、TVBox 风格 JSON 接口（含加密配置）。
- 一键检测全部源的可用性，检测在后台继续，离开页面不中断；不可用源会被自动标记。
- 支持单源重试、置顶排序、长按删除、一键清除不可用源。

**首页 / 分类**
- 首页按源聚合推荐，单源失败只影响该源卡片，可就地重试。
- 分类页支持三种展示方式：竖向海报、横向海报（16:10）、瀑布流；长按视图按钮可切换海报尺寸（小 / 中 / 大）。展示方式按源记忆，尺寸全局记忆。
- 分类页左右滑动切换分类，切换分类自动回到顶部。
- 右下角悬浮搜索按钮。

**搜索**
- 首页入口为多源聚合搜索，结果按源分组、按返回顺序排列。
- 分类页入口为“本站搜索”，只请求当前站点，竖向网格展示并沿用该源的海报展示方式与尺寸；滑到底部自动加载下一页。

**详情页**
- 海报按实际比例展示（横版按高度等比缩放），带虚化氛围背景。
- 多播放线路切换、左右滑动切换线路；线路选择优先使用 m3u8 源，手动选择后不会被默认逻辑覆盖。
- 收藏、自动续播（记录线路与分集）。
- 内部播放 / 外部播放器切换按钮（状态持久化）；外部播放时可在详情页临时开启 `.m3u` 选集列表（默认关闭，不持久化）。
- 网页播放页地址会自动解析出真实媒体地址后再播放。

**播放器**
- 基于 Media3（ExoPlayer），支持 HLS。
- 单击显示/隐藏控制、双击暂停、长按临时 2 倍速。
- 横滑调节进度，竖滑左侧调亮度、右侧调音量。
- 画中画（关闭画中画即暂停播放）、画面旋转、倍速选择、选集弹层。
- 播放下一个分集、记忆播放进度。

**收藏与历史**
- 收藏、历史两个页签，支持左右滑动切换；可继续播放或移除记录。

**设置**
- 主题配色、深色模式、User-Agent / Referer、连接与读取超时、默认倍速、自动连播、聚合搜索源数量上限、外部播放器选择、海报尺寸等。

## 技术栈

| 类别 | 选型 |
| --- | --- |
| 语言 / UI | Kotlin 2.1.0、Jetpack Compose（BOM 2025.01.00）、Material 3 |
| 构建 | AGP 8.7.3、Gradle 8.12、KSP |
| 依赖注入 | Hilt 2.53.1 |
| 播放 | Media3 / ExoPlayer 1.5.1（HLS、Cast） |
| 网络 / 解析 | OkHttp 4.12.0、kotlinx.serialization |
| 图片 | Coil 3 |
| 本地存储 | Room（视频源、收藏、历史）、DataStore（设置） |
| 导航 | Navigation Compose |

## 模块结构

```
app                     应用入口、导航、主题装配
core:model              领域模型与错误类型
core:common             通用工具（时间格式化等）
core:ui                 通用 Compose 组件（海报卡片、状态容器等）
core:network            OkHttp 客户端与网络配置
core:database           Room 数据库、DAO、实体
core:datastore          设置持久化（DataStore）
data:source             视频源接入：苹果 CMS / XML / TVBox、订阅导入、聚合搜索与播放地址解析
data:library            收藏、历史、搜索历史
feature:home            首页
feature:browse          分类浏览
feature:search          搜索
feature:detail          影片详情与线路/选集
feature:player          播放器页面与播放控制
feature:settings        设置
feature:library         收藏与历史
```

## 构建

环境要求：JDK 17、Android SDK（compileSdk 35）。

安装到已连接设备（开启 USB 调试）：

```powershell
.\build-apk.ps1 -Install
```

脚本参数：

| 参数 | 说明 |
| --- | --- |
| `-Install` | 构建完成后通过 adb 覆盖安装 |
| `-DebugApk` | 打 Debug 包（无需签名配置） |
| `-Clean` | 构建前先执行 clean |

行为说明：

- Release 签名读取根目录 `keystore.properties`，缺失时请改用 `-DebugApk`。
- 构建前按 Conventional Commits 自动升版，`versionCode` 每次 +1：最新 commit 为 `feat:` 升 MINOR，`fix:` 等升 PATCH，`type!:`/BREAKING CHANGE 升 MAJOR；构建失败会回滚版本号。
- 产物复制为根目录 `VeraStream-<版本>-release.apk`。
- 构建结束后清理残留 Java 进程。

仅做编译检查（不打包）：

```powershell
.\gradlew.bat :app:compileDebugKotlin --no-daemon --console=plain
```

## 开发约定

- 代码注释使用中文，提交信息使用中文 Conventional Commits（`feat:` / `fix:` / `chore:` 等）。
- 每个功能点完成后单独提交，不混入无关改动。
- 构建产物（`*.apk`）不提交到版本库；`local.properties`、签名相关配置属于本机环境配置。

## 开源协议

本项目基于 [GNU General Public License v3.0](LICENSE) 开源发布。你可以自由使用、修改和分发，但衍生作品需同样以 GPLv3 开源，并保留版权声明。
