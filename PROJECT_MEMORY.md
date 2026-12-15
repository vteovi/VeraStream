# VeraStream 项目记忆

> 面向后续开发/AI 会话的项目上下文。最后更新：2026-12-15（直播链路修复：列表型/点播内直播/播放器重试）。

## 1. 技术栈与模块

- Kotlin + Jetpack Compose + Media3/ExoPlayer，原生 Android，Gradle 多模块，依赖方向 `feature → data → core`。
- 模块：`core:{model,common,ui,network,database,datastore}`、`data:{source,library}`、`feature:{home,browse,search,detail,player,settings,library,sync}`、`thirdparty:{catvod,chaquo,quickjs,js}`、`app`。
- 网络统一走 OkHttp（不用 Retrofit）：GBK/UTF-8 嗅探、逐请求自定义头。默认 UA `okhttp/3.15`，放行自签/过期/域名不匹配证书与老 TLS（对齐 TVBox）。
- 数据全本地（Room + SharedPreferences + 文件缓存），无云端账号。

## 2. 分支与版本

| 分支 | 包名 | 说明 |
| --- | --- | --- |
| `main` | `com.verastream.app` | 主线，默认只构建 full |
| `pro` | `com.verastream.pro` | 0.46 直播分支，已冻结，仅 full |
| `lite` | `com.verastream.app.lite` | 只保留采集站，无爬虫运行时 |

- `app/build.gradle.kts` 里 `defaultConfig` 的 `versionCode = 42 / versionName = "0.25.1"` 是**占位基线**，每次出包时临时改成递增的真实版本号，构建完立刻 `git checkout -- app/build.gradle.kts` 还原，**版本号改动不进提交**。
- 产物命名：`VeraStream-<版本>-full-release.apk`，复制到项目根目录（Pro 版为 `VeraStream-Pro-...`）。

## 3. 工作约定（硬性）

- **不要自动构建 APK**：用户说「出包 / 构建」才构建。
- **不要自动 push**：用户说「推送」才推送。本地提交可以。
- 改完代码默认只做 `./gradlew :app:compileFullDebugKotlin` 之类的编译验证。
- 不主动创建文档/README；注释用中文，只写「为什么」，不复述代码。
- 仓库根目录有 `keystore.properties`（release 签名），不得提交/外泄。

## 4. 常用命令

```powershell
./gradlew :app:compileFullDebugKotlin     # 快速编译验证（full）
./gradlew :app:compileLiteDebugKotlin     # 顺手验证 lite 不被破坏
./gradlew :app:assembleFullRelease        # 出包
```

## 5. 源类型与导入

`SourceType`：`CMS`（采集站）、`JAR`（`csp_Xxx`）、`PYTHON`（`.py`）、`JS`（drpy，`.js`）。

- 订阅解析在 `SubscriptionParser`，导入在 `SubscriptionImporter`（TVBox 多仓递归深度 2、最多 5 个子配置）。
- `csp_` 源先用 `ext` 判采集接口，是采集站就按 CMS 导入（Lite 也能用）；否则需要 `jar`，缺失即跳过。
- 相对路径补全：`jar` / `ext` / `.js` / `.py` / `parses` / `lives` 都按配置文件地址补全，否则爬虫里 `substring` 会崩。
- 去重键：JAR 用 `类名|jar|ext`，JS/PYTHON 用原始 api，CMS 用规范化 api。
- `lives` 存 `LiveSourceStore`，`LiveSource` 保留 `type` / `api` / `ext`；支持 m3u / txt / json 列表与 `proxy://do=live&type=txt&ext=<base64|urlencode>`，`clan://`、`assets://` 这类手机本地文件保留但会在直播页提示读不到；`parses`（网页解析接口）存 `ParseApiStore`，**都是导入时写入，改完要重新导入订阅才生效**。

## 6. 播放链路（关键）

1. 详情：`VodRepository.detail` → CMS 走 `MacCmsClient`，其余走 `jsClient/pyClient/jarClient.detailContent`。
   - **始终以请求时的 `vodId` 为准**（爬虫常改写 id，直接用会导致 `match of undefined`）。
   - 详情里没有 `vod_play_url/from` 时走 `fallbackDetail`（TVBox 同款）：用 `ext` 里的站点地址直连 `video_detail?id=` / `/detail?vod_id=` / `?ac=detail&ids=`，UA `Dart/2.14 (dart:io);LoamenWebKit/524`。
   - 直播类源（IPTV / 「直播」JS 源）的 `vod_id` 常是频道或列表地址（`分组$$$http://…`），detail 报错或返回空时用 `liveDetail` 按 id 里的地址合成一条「直播」线路，不再直接「打开失败」。
2. 线路：`MacCmsPlayUrlParser` 解析 `$$$`/`#`/`$`，兼容 JSON 数组字段，线路数按 `vod_play_url` 段数保留，名称缺失补「线路N」；**含可播 m3u8 的线路排最前**，详情页与播放页共用该顺序。
3. 播放解析 `VodRepository.resolvePlayPage`：
   - 非 CMS 源先调爬虫 `playerContent(flag, id)`；返回 `parse != 0` 时 `needSniff=true`，只拿网页地址。
   - 线路地址是直播列表（`.txt` / `.m3u` / `.json` / `proxy://`）时，`LiveRepository.expandPlaylist` 先展开成频道，取第一条线路播（点播源里的直播常给列表地址而不是流）。
   - 直链直接播；网页线路先抓源码 `PlayPageResolver.extractMediaUrl`，再试 `<播放页>/index.m3u8`。
   - 仍无地址 → 用 `parses` 解析接口（`type=1` JSON 接口并发取 `{url}`；`type=0` 拼 `接口+播放页`）。
   - 最后交给播放器 WebView 嗅探（`PlayerScreen.SniffLayer`），并把网页真实拉流请求的 Referer/Origin/UA 透传给 ExoPlayer。
4. 播放器：`PlayerController` 是进程级单例，解析任务带 `loadToken` 取消校验；换集/换线路在嗅探态会重新解析。

## 7. 易错点（踩过的坑）

- 详情无线路不要自动跳搜索：留在详情页提示「该源没有返回可播放的线路」+ 手动「在其它源搜索」。
- 爬虫播放地址必须完整保留 `Referer`/`User-Agent`，否则 CDN 403。
- 爬虫非主线程异常必须隔离（`SpiderCrashGuard` + 崩溃标记），否则整个 App 闪退；坏实例要 evict。
- JAR 加载：Android 14+ 用 `InMemoryDexClassLoader` + `JarResourceClassLoader`（读 jar 内资源）；低版本只读 `DexClassLoader`。
- 爬虫包名必须保持 `com.github.catvod.*`，改包名即加载失败。
- 爬虫内部请求要注入设置里的 UA，否则源「能加载但没数据」。
- 路由参数里的影片 ID 必须十六进制转义，含 `/` 会匹配失败崩溃。
- 详情缓存按「源+影片」存，有效期 30 分钟，先写临时文件再原子改名。
- 线路切换必须记住「用户手动选过」，否则会回退到第一条。

## 8. 已知差距 / 后续方向

- `lives` 里 `type` 非 0 的爬虫型直播源（`LiveSpider.lazy()` / `liveContent()`）仍不支持：频道由 jar / js 的 Live 类提供，本项目没有那套爬虫 ABI。现在这类条目会保留到 `LiveSourceStore`，并在直播页明确提示「爬虫型直播源，当前版本只支持列表型」，不再静默丢弃。
- 直播列表加载已逐源记录失败原因（`LiveLoadResult.problems`），直播页顶部会显示「哪条源失败 + 原因」，排查时优先看这行提示。
- 部分 TVBox 源的 `parses` 多为失效公共接口，解析失败会回落到 WebView 嗅探，最多多等 6 秒。
- `box.iqinu.com` 根路径是宝塔默认页，配置地址需由用户提供才能复现具体源。
