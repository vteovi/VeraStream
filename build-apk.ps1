#Requires -Version 5.1
<#
.SYNOPSIS
    构建 VeraStream APK（默认 Release，自动签名、复制产物、清理 Java 进程）。

.DESCRIPTION
    - 自动设置 JAVA_HOME（默认 C:\Java\jdk-17）
    - 从 app/build.gradle.kts 读取 versionName 用于产物命名
    - 构建结束后清理残留的 java 进程（Gradle/Kotlin 守护进程）
    - Release 产物复制为 VeraStream-<版本>-release.apk 放在项目根目录

.PARAMETER Install
    构建完成后通过 adb 覆盖安装到已连接设备（需开启 USB 调试）。

.PARAMETER DebugApk
    改打 Debug 包（不需要签名配置）。

.PARAMETER Clean
    构建前先执行 clean（全量重编，耗时明显变长）。

.EXAMPLE
    .\build-apk.ps1

.EXAMPLE
    .\build-apk.ps1 -Install

.EXAMPLE
    .\build-apk.ps1 -Clean -Install
#>
[CmdletBinding()]
param(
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

# ---------- 读取版本号 ----------
$gradleFile = Join-Path $root 'app\build.gradle.kts'
$version = '0.0.0'
$versionLine = Select-String -Path $gradleFile -Pattern 'versionName\s*=\s*"([^"]+)"' | Select-Object -First 1
if ($versionLine) {
    $version = $versionLine.Matches[0].Groups[1].Value
}

# ---------- 构建 ----------
$variant = if ($DebugApk) { 'debug' } else { 'release' }
$tasks = @()
if ($Clean) { $tasks += 'clean' }
$tasks += ":app:assemble$($variant.Substring(0,1).ToUpper())$($variant.Substring(1))"

Write-Host ""
Write-Host "[build] 开始构建 VeraStream $version ($variant)" -ForegroundColor Cyan
Write-Host "[build] gradlew $($tasks -join ' ')" -ForegroundColor DarkGray

$stopwatch = [System.Diagnostics.Stopwatch]::StartNew()
& $gradlew @tasks --no-daemon --console=plain
$exitCode = $LASTEXITCODE
$stopwatch.Stop()

# 构建结束清理残留 Java 进程（与本项目"构建后不留 Java 进程"的约定一致）
Get-Process java -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue

if ($exitCode -ne 0) {
    throw "构建失败，退出码 $exitCode（耗时 $([math]::Round($stopwatch.Elapsed.TotalMinutes, 1)) 分钟）"
}

# ---------- 复制产物 ----------
$apkPath = Join-Path $root "app\build\outputs\apk\$variant\app-$variant.apk"
if (-not (Test-Path $apkPath)) {
    throw "构建成功但未找到产物：$apkPath"
}

$targetApk = Join-Path $root ("VeraStream-{0}-{1}.apk" -f $version, $variant)
Copy-Item $apkPath $targetApk -Force

$sizeMb = [math]::Round((Get-Item $targetApk).Length / 1MB, 1)
Write-Host ""
Write-Host "[done ] 构建成功，耗时 $([math]::Round($stopwatch.Elapsed.TotalMinutes, 1)) 分钟" -ForegroundColor Green
Write-Host "[apk  ] $targetApk ($sizeMb MB)" -ForegroundColor Green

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
    & adb install -r $targetApk
    if ($LASTEXITCODE -ne 0) {
        Write-Warning "安装失败（退出码 $LASTEXITCODE）。若提示签名不一致，请先卸载手机上的旧版本。"
    } else {
        Write-Host "[adb  ] 安装完成" -ForegroundColor Green
    }
}
