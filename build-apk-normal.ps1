#Requires -Version 5.1
<#
.SYNOPSIS
    构建 normal 分支的 VeraStream 普通版 APK：编译 + 打包 + 出包一次完成。

.DESCRIPTION
    普通版（applicationId 为 com.verastream.app.normal）不含 JS 爬虫运行时与直播功能，
    只保留 JAR 爬虫、Python 爬虫与苹果CMS 采集站；与 Pro 版包名不同，可以同时安装。

    本脚本只认 normal 分支。Pro 版在主分支上用 build-apk.ps1，Lite 版用 build-apk-lite.ps1。
    - 一次 assemble 同时完成编译与打包，没有"只编译不出包"的模式。
    - 构建前按 SemVer + Conventional Commits 自动升版本号，versionCode 每次 +1；
      构建失败自动回滚。
    - 成功后把版本基线自动提交（可用 -NoCommit 跳过）。
    - 构建结束清理残留 java 进程。
    - 产物复制为 VeraStream-<版本>-normal-<variant>.apk 放在项目根目录。

    双击运行时请用同目录的 build-normal.bat：它会自动切到 normal 分支，
    并在结束时停住窗口，避免报错一闪就关掉看不到原因。

.PARAMETER Install
    构建完成后通过 adb 覆盖安装到已连接设备（需开启 USB 调试）。

.PARAMETER DebugApk
    改打 Debug 包（不需要签名配置）。

.PARAMETER Clean
    构建前先 clean（全量重编，耗时明显变长）。

.PARAMETER AllowOtherBranch
    跳过"必须在 normal 分支"的校验。

.PARAMETER NoCommit
    构建成功后不自动提交版本基线。

.EXAMPLE
    .\build-apk-normal.ps1

.EXAMPLE
    .\build-apk-normal.ps1 -Clean -Install
#>
[CmdletBinding()]
param(
    [switch]$Install,
    [switch]$DebugApk,
    [switch]$Clean,
    [switch]$AllowOtherBranch,
    [switch]$NoCommit
)

$ErrorActionPreference = 'Stop'

try {
    . (Join-Path $PSScriptRoot 'build-common.ps1')

    Assert-CurrentBranch -Expected 'normal' -AllowAny:$AllowOtherBranch

    $gradlew = Initialize-BuildEnv -RequireKeystore:(-not $DebugApk)

    $variant = if ($DebugApk) { 'debug' } else { 'release' }
    $variantTask = $variant.Substring(0, 1).ToUpper() + $variant.Substring(1)

    $versionInfo = Get-NextVersion
    Set-GradleVersion -VersionInfo $versionInfo

    Write-Host ""
    Write-Host "[build] VeraStream $($versionInfo.Version) 普通版（$variant）" -ForegroundColor Cyan

    $result = Invoke-GradleAssemble -Gradlew $gradlew -Clean:$Clean -Tasks @(":app:assembleFull$variantTask")

    if ($result.ExitCode -ne 0) {
        Restore-GradleVersion -VersionInfo $versionInfo
        throw "构建失败，退出码 $($result.ExitCode)（版本号已回滚到 $($versionInfo.CurrentVersion)）"
    }

    Write-Host ""
    Write-Host "[done ] 构建成功，耗时 $($result.Minutes) 分钟" -ForegroundColor Green

    $apks = @()
    $apks += Copy-BuildApk -Edition 'full' -NameTag 'normal' -Variant $variant `
        -Version $versionInfo.Version -BuildStartedAt $result.StartedAt

    Save-VersionBaseline -VersionInfo $versionInfo -Skip:$NoCommit

    if ($Install) {
        Install-BuildApks -Apks $apks
    }
} catch {
    $message = $_.Exception.Message
    Write-Host ""
    Write-Host "[失败] $message" -ForegroundColor Red
    if ($message -like '*本脚本只用于*') {
        Write-Host "[提示] 先切到 normal 分支再运行，例如：git checkout normal" -ForegroundColor Yellow
        Write-Host "       或者直接双击同目录的 build-normal.bat，它会自动帮你切分支。" -ForegroundColor Yellow
    }
    Write-Host ""
    # 双击运行时控制台窗口会立刻关闭，这里等一次回车，错误原因才看得清
    if ($Host.Name -eq 'ConsoleHost' -and -not [Console]::IsInputRedirected) {
        Read-Host "按回车键关闭窗口" | Out-Null
    }
    exit 1
}
