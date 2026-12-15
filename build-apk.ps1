#Requires -Version 5.1
<#
.SYNOPSIS
    构建主分支（main）的 VeraStream 完整版 APK：编译 + 打包 + 出包一次完成。

.DESCRIPTION
    本脚本只认 main 分支和 full（完整版，含 TVBox 爬虫源）。
    Lite 版在 lite 分支上用自己的 build-apk-lite.ps1。（版本号）
    - 一次 assemble 同时完成编译与打包，没有"只编译不出包"的模式。
    - 构建前按 SemVer + Conventional Commits 自动升版本号，versionCode 每次 +1；
      构建失败自动回滚，避免空跳。
    - 成功后把版本基线自动提交（可用 -NoCommit 跳过）。
    - 构建结束清理残留 java 进程（Gradle / Kotlin 守护进程）。
    - 产物复制为 VeraStream-<版本>-full-<variant>.apk 放在项目根目录。

.PARAMETER Install
    构建完成后通过 adb 覆盖安装到已连接设备（需开启 USB 调试）。

.PARAMETER DebugApk
    改打 Debug 包（不需要签名配置）。

.PARAMETER Clean
    构建前先 clean（全量重编，耗时明显变长）。

.PARAMETER AllowOtherBranch
    跳过"必须在 main 分支"的校验。

.PARAMETER NoCommit
    构建成功后不自动提交版本基线。

.EXAMPLE
    .\build-apk.ps1

.EXAMPLE
    .\build-apk.ps1 -Clean -Install
#>
[CmdletBinding()]
param(
    [switch]$Install,
    [switch]$DebugApk,
    [switch]$Clean,
    [switch]$AllowOtherBranch,
    [switch]$NoCommit
)

. (Join-Path $PSScriptRoot 'build-common.ps1')

Assert-CurrentBranch -Expected 'main' -AllowAny:$AllowOtherBranch

$gradlew = Initialize-BuildEnv -RequireKeystore:(-not $DebugApk)

$variant = if ($DebugApk) { 'debug' } else { 'release' }
$variantTask = $variant.Substring(0, 1).ToUpper() + $variant.Substring(1)

$versionInfo = Get-NextVersion
Set-GradleVersion -VersionInfo $versionInfo

Write-Host ""
Write-Host "[build] VeraStream $($versionInfo.Version) 完整版（$variant）" -ForegroundColor Cyan

$result = Invoke-GradleAssemble -Gradlew $gradlew -Clean:$Clean -Tasks @(":app:assembleFull$variantTask")

if ($result.ExitCode -ne 0) {
    Restore-GradleVersion -VersionInfo $versionInfo
    throw "构建失败，退出码 $($result.ExitCode)（版本号已回滚到 $($versionInfo.CurrentVersion)）"
}

Write-Host ""
Write-Host "[done ] 构建成功，耗时 $($result.Minutes) 分钟" -ForegroundColor Green

$apks = @()
$apks += Copy-BuildApk -Edition 'full' -Variant $variant -Version $versionInfo.Version -BuildStartedAt $result.StartedAt

Save-VersionBaseline -VersionInfo $versionInfo -Skip:$NoCommit

if ($Install) {
    Install-BuildApks -Apks $apks
}
