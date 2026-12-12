#Requires -Version 5.1
<#
.SYNOPSIS
    构建 VeraStream APK（默认 Release，自动签名、复制产物、清理 Java 进程）。

.DESCRIPTION
    - 自动设置 JAVA_HOME（默认 C:\Java\jdk-17）
    - 构建前按 SemVer + Conventional Commits 自动提升版本号（versionCode 每次 +1）：
      最新 commit 是 BREAKING CHANGE/! -> MAJOR；feat: -> MINOR；其余(fix: 等) -> PATCH。
      构建失败会回滚版本号，避免空跳。
    - 从 app/build.gradle.kts 读取 versionName 用于产物命名
    - 构建结束后清理残留的 java 进程（Gradle/Kotlin 守护进程）
    - 产物复制为 VeraStream-<版本>-<edition>-<variant>.apk 放在项目根目录

.PARAMETER Edition
    构建哪个版本：full（默认，完整版，含爬虫源）/ lite（Lite 版，只有采集站）/ both（两个都打）。
    main 分支只发完整版，Lite 版在独立的 lite 分支上构建；两个版本 applicationId 不同，可以同时安装。

.PARAMETER Install
    构建完成后通过 adb 覆盖安装到已连接设备（需开启 USB 调试）。

.PARAMETER DebugApk
    改打 Debug 包（不需要签名配置）。

.PARAMETER Clean
    构建前先执行 clean（全量重编，耗时明显变长）。

.EXAMPLE
    .\build-apk.ps1

.EXAMPLE
    .\build-apk.ps1 -Edition lite -Install

.EXAMPLE
    .\build-apk.ps1 -Clean -Install
#>
[CmdletBinding()]
param(
    [ValidateSet('full', 'lite', 'both')]
    [string]$Edition = 'full',
    [switch]$Install,
    [switch]$DebugApk,
    [switch]$Clean
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
Set-Location $root

# ---------- 环境准备 ----------
if ([string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
    $fallbackJdk = 'C:\Java\jdk-17'
    if (-not (Test-Path $fallbackJdk)) {
        throw "未设置 JAVA_HOME，且默认路径 $fallbackJdk 不存在。请先安装 JDK 17 或手动设置 JAVA_HOME。"
    }
    $env:JAVA_HOME = $fallbackJdk
    Write-Host "[env ] JAVA_HOME=$env:JAVA_HOME" -ForegroundColor DarkGray
}
$env:Path = "$env:JAVA_HOME\bin;$env:Path"

$gradlew = Join-Path $root 'gradlew.bat'
if (-not (Test-Path $gradlew)) {
    throw "找不到 gradlew.bat，请确认脚本位于项目根目录。"
}

if (-not $DebugApk -and -not (Test-Path (Join-Path $root 'keystore.properties'))) {
    throw "找不到 keystore.properties，无法签名 Release 包。可改用 -DebugApk。"
}

# ---------- 读取并自动提升版本号（SemVer + Conventional Commits） ----------
# 升档规则按业界通用约定，依据最新一次 commit 的类型判断：
#   BREAKING CHANGE / type!:  -> MAJOR（1.0.4 -> 2.0.0）
#   feat:                    -> MINOR（0.2.4 -> 0.3.0）
#   fix: / 其他              -> PATCH（0.2.4 -> 0.2.5）
# versionCode 每次 +1（Android 要求单调递增，覆盖安装依赖它）。
$gradleFile = Join-Path $root 'app\build.gradle.kts'
$gradleText = [System.IO.File]::ReadAllText($gradleFile)
$versionMatch = [regex]::Match($gradleText, 'versionName\s*=\s*"([^"]+)"')
$codeMatch = [regex]::Match($gradleText, 'versionCode\s*=\s*(\d+)')
if (-not $versionMatch.Success -or -not $codeMatch.Success) {
    throw "无法从 app\build.gradle.kts 解析 versionName / versionCode"
}
$currentVersion = $versionMatch.Groups[1].Value
$versionCode = [int]$codeMatch.Groups[1].Value

$subject = ''
try { $subject = ((& git -C $root log -1 --pretty=%s 2>$null) | Out-String).Trim() } catch { }

$bump = 'patch'
if ($subject -match 'BREAKING CHANGE' -or $subject -match '^[a-z]+(\([^)]*\))?!:') {
    $bump = 'major'
} elseif ($subject -match '^feat(\(|:)') {
    $bump = 'minor'
}

$parts = $currentVersion.Split('.')
$major = [int]$parts[0]
$minor = [int]$parts[1]
$patch = [int]$parts[2]
switch ($bump) {
    'major' { $major++; $minor = 0; $patch = 0 }
    'minor' { $minor++; $patch = 0 }
    'patch' { $patch++ }
}
$version = "$major.$minor.$patch"
$newVersionCode = $versionCode + 1

$gradleTextOriginal = $gradleText
$gradleText = $gradleText -replace 'versionCode\s*=\s*\d+', "versionCode = $newVersionCode"
$gradleText = $gradleText -replace 'versionName\s*=\s*"[^"]+"', ('versionName = "' + $version + '"')
[System.IO.File]::WriteAllText($gradleFile, $gradleText)

Write-Host "[ver  ] $currentVersion -> $version (versionCode $newVersionCode, 升 $bump 档)" -ForegroundColor Yellow
if ($subject) { Write-Host "[ver  ] 依据最新 commit: $subject" -ForegroundColor DarkGray }

# ---------- 构建 ----------
$variant = if ($DebugApk) { 'debug' } else { 'release' }
$variantTask = $variant.Substring(0, 1).ToUpper() + $variant.Substring(1)
# both 会一次把两个版本都打出来：完整版 + Lite 版
$editions = if ($Edition -eq 'both') { @('full', 'lite') } else { @($Edition) }
$tasks = @()
if ($Clean) { $tasks += 'clean' }
# 有 flavor 维度后必须指定到具体变体：assembleRelease 会同时打 full/lite 两个包
foreach ($item in $editions) {
    $editionTask = $item.Substring(0, 1).ToUpper() + $item.Substring(1)
    $tasks += ":app:assemble$editionTask$variantTask"
}

Write-Host ""
Write-Host "[build] 开始构建 VeraStream $version ($($editions -join ' + ') $variant)" -ForegroundColor Cyan
Write-Host "[build] gradlew $($tasks -join ' ')" -ForegroundColor DarkGray

$buildStartedAt = Get-Date
$stopwatch = [System.Diagnostics.Stopwatch]::StartNew()
# Python 运行时安装 pip 包时会往 stderr 写进度，PowerShell 5 在 Stop 模式下会把它当成
# 致命错误并提前掐断构建，这里放宽到 Continue，只认 Gradle 的退出码
$ErrorActionPreference = 'Continue'
& $gradlew @tasks --no-daemon --console=plain
$exitCode = $LASTEXITCODE
$ErrorActionPreference = 'Stop'
$stopwatch.Stop()

# 构建结束清理残留 Java 进程（与本项目"构建后不留 Java 进程"的约定一致）
Get-Process java -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue

if ($exitCode -ne 0) {
    # 构建失败时回滚版本号，避免下次构建空跳一档
    [System.IO.File]::WriteAllText($gradleFile, $gradleTextOriginal)
    throw "构建失败，退出码 $exitCode（版本号已回滚到 $currentVersion）"
}

# ---------- 复制产物 ----------
# 产物路径带 flavor 维度：app/build/outputs/apk/<edition>/<variant>/app-<edition>-<variant>.apk
# 每个版本都复制一份到项目根目录：VeraStream-<版本>-<edition>-<variant>.apk
$producedApks = @()
foreach ($item in $editions) {
    $apkPath = Join-Path $root "app\build\outputs\apk\$item\$variant\app-$item-$variant.apk"
    if (-not (Test-Path $apkPath)) {
        throw "构建成功但未找到产物：$apkPath"
    }
    # 防呆：产物比本次构建开始时间还旧，说明拿到的是上次的残留（比如输出路径改过），
    # 报错总比悄悄装上一个旧包好
    if ((Get-Item $apkPath).LastWriteTime -lt $buildStartedAt) {
        throw "产物比本次构建还旧（$apkPath），像是旧残留。请先执行 .\build-apk.ps1 -Edition $Edition -Clean"
    }
    $targetApk = Join-Path $root ("VeraStream-{0}-{1}-{2}.apk" -f $version, $item, $variant)
    Copy-Item $apkPath $targetApk -Force
    $producedApks += $targetApk
}

Write-Host ""
Write-Host "[done ] 构建成功，耗时 $([math]::Round($stopwatch.Elapsed.TotalMinutes, 1)) 分钟" -ForegroundColor Green
foreach ($produced in $producedApks) {
    $sizeMb = [math]::Round((Get-Item $produced).Length / 1MB, 1)
    Write-Host "[apk  ] $produced ($sizeMb MB)" -ForegroundColor Green
}

# ---------- 可选安装 ----------
if ($Install) {
    $adb = Get-Command adb -ErrorAction SilentlyContinue
    if (-not $adb) {
        Write-Warning "未找到 adb，跳过安装。请把 Android SDK 的 platform-tools 加入 PATH。"
        return
    }

    $devices = & adb devices | Select-String -Pattern '^\S+\s+device$'
    if (-not $devices) {
        Write-Warning "没有已授权的设备，跳过安装。请连接数据线并开启 USB 调试。"
        return
    }

    Write-Host "[adb  ] 开始安装到设备" -ForegroundColor Cyan
    foreach ($produced in $producedApks) {
        & adb install -r $produced
        if ($LASTEXITCODE -ne 0) {
            Write-Warning "安装失败：$produced（退出码 $LASTEXITCODE）。若提示签名不一致，请先卸载手机上的旧版本。"
        } else {
            Write-Host "[adb  ] 安装完成：$(Split-Path $produced -Leaf)" -ForegroundColor Green
        }
    }
}
