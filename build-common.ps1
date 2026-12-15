#Requires -Version 5.1
<#
    VeraStream 构建公共实现。

    build-apk.ps1（主分支 / 完整版）与 build-apk-lite.ps1（lite 分支 / Lite 版）
    都 dot-source 这个文件，避免两份脚本各改各的、行为漂移。

    约定：
    - 一次调用完成「编译 + 打包 + 复制产物」，不提供只编译不出包的模式；
    - assemble 本身就是完整编译，不再单独跑 compile 任务；
    - 构建失败回滚版本号；构建结束清理残留 java 进程。
#>

$ErrorActionPreference = 'Stop'

# ---------- 基础 ----------

function Get-RepoRoot {
    return $PSScriptRoot
}

function Resolve-GitExe {
    $cmd = Get-Command git -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) { return $cmd.Source }
    # 兜底：安装时没写进 PATH 的常见位置
    foreach ($candidate in @(
            'C:\Users\Administrator\Git\cmd\git.exe',
            'C:\Program Files\Git\cmd\git.exe',
            'C:\Program Files (x86)\Git\cmd\git.exe')) {
        if (Test-Path $candidate) { return $candidate }
    }
    return $null
}

function Invoke-Git {
    param([Parameter(Mandatory)][string[]]$Arguments, [string]$RepoRoot)
    $git = Resolve-GitExe
    if (-not $git) { return $null }
    if (-not $RepoRoot) { $RepoRoot = Get-RepoRoot }
    $output = & $git -C $RepoRoot @Arguments 2>$null
    if ($LASTEXITCODE -ne 0) { return $null }
    return (($output | Out-String).Trim())
}

function Assert-CurrentBranch {
    param(
        [Parameter(Mandatory)][string]$Expected,
        [switch]$AllowAny
    )
    $branch = Invoke-Git -Arguments @('branch', '--show-current')
    if (-not $branch) {
        Write-Warning "无法读取当前 git 分支（找不到 git 或不在仓库内），跳过分支校验。"
        return
    }
    if ($branch -eq $Expected) {
        Write-Host "[git  ] 当前分支 $branch" -ForegroundColor DarkGray
        return
    }
    if ($AllowAny) {
        Write-Warning "当前分支是 $branch，期望 $Expected（已用 -AllowOtherBranch 放行）。"
        return
    }
    throw "当前分支是 $branch，本脚本只用于 $Expected 分支。确认要构建请加 -AllowOtherBranch。"
}

# ---------- 环境 ----------

function Initialize-BuildEnv {
    param([switch]$RequireKeystore = $true)

    $root = Get-RepoRoot
    Set-Location $root

    if ([string]::IsNullOrWhiteSpace($env:JAVA_HOME) -or -not (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) {
        $fallbackJdk = 'C:\Java\jdk-17'
        if (-not (Test-Path $fallbackJdk)) {
            throw "未设置可用的 JAVA_HOME，且默认路径 $fallbackJdk 不存在。请安装 JDK 17 或手动设置 JAVA_HOME。"
        }
        $env:JAVA_HOME = $fallbackJdk
    }
    $env:Path = "$env:JAVA_HOME\bin;$env:Path"
    Write-Host "[env  ] JAVA_HOME=$env:JAVA_HOME" -ForegroundColor DarkGray

    $gradlew = Join-Path $root 'gradlew.bat'
    if (-not (Test-Path $gradlew)) {
        throw "找不到 gradlew.bat，请确认脚本位于项目根目录。"
    }
    if ($RequireKeystore -and -not (Test-Path (Join-Path $root 'keystore.properties'))) {
        throw "找不到 keystore.properties，无法签名 Release 包。可改用 -DebugApk。"
    }
    return $gradlew
}

# ---------- 版本号 ----------

<#
    读 app/build.gradle.kts 的 versionName / versionCode，按最新 commit 的
    Conventional Commits 类型升一档，返回新版本（不落盘）。

    BREAKING CHANGE / type!: -> MAJOR；feat: -> MINOR；其余 -> PATCH。
    versionCode 永远 +1（Android 覆盖安装依赖它单调递增）。
#>
function Get-NextVersion {
    $root = Get-RepoRoot
    $gradleFile = Join-Path $root 'app\build.gradle.kts'
    $text = [System.IO.File]::ReadAllText($gradleFile)

    $versionMatch = [regex]::Match($text, 'versionName\s*=\s*"([^"]+)"')
    $codeMatch = [regex]::Match($text, 'versionCode\s*=\s*(\d+)')
    if (-not $versionMatch.Success -or -not $codeMatch.Success) {
        throw "无法从 app\build.gradle.kts 解析 versionName / versionCode"
    }
    $currentVersion = $versionMatch.Groups[1].Value
    $currentCode = [int]$codeMatch.Groups[1].Value

    # 只看 HEAD 的一条提交，在攒了一串改动后再出包时容易只加补丁号，和实际内容不符。
    # 这里取"上一次版本基线提交之后"的全部提交，按最高档位升：
    # 有 BREAKING / type!: -> MAJOR，有 feat -> MINOR，否则 PATCH。
    $subjects = @()
    $baseline = Invoke-Git -Arguments @('log', '-1', '--grep=^chore: 版本基线对齐', '--pretty=%H')
    if ($baseline) {
        $raw = Invoke-Git -Arguments @('log', "$($baseline.Trim())..HEAD", '--pretty=%s')
        if ($raw) {
            $subjects = @($raw -split "`r?`n" | Where-Object { $_ -and $_ -notmatch '^chore: 版本基线对齐' })
        }
    }
    if ($subjects.Count -eq 0) {
        $raw = Invoke-Git -Arguments @('log', '-20', '--pretty=%s')
        if ($raw) { $subjects = @($raw -split "`r?`n" | Where-Object { $_ }) }
    }
    if ($subjects.Count -eq 0) {
        $latest = Invoke-Git -Arguments @('log', '-1', '--pretty=%s')
        if ($latest) { $subjects = @($latest) }
    }

    $bump = 'patch'
    foreach ($s in $subjects) {
        if ($s -match 'BREAKING CHANGE' -or $s -match '^[a-z]+(\([^)]*\))?!:') {
            $bump = 'major'
            break
        }
        if ($s -match '^feat(\(|:)') { $bump = 'minor' }
    }
    $subject = "$($subjects.Count) 条提交：$(@($subjects) -join ' ｜ ')"

    $parts = $currentVersion.Split('.')
    $major = [int]$parts[0]
    $minor = [int]$parts[1]
    $patch = [int]$parts[2]
    switch ($bump) {
        'major' { $major++; $minor = 0; $patch = 0 }
        'minor' { $minor++; $patch = 0 }
        'patch' { $patch++ }
    }

    return [pscustomobject]@{
        GradleFile     = $gradleFile
        OriginalText   = $text
        CurrentVersion = $currentVersion
        CurrentCode    = $currentCode
        Version        = "$major.$minor.$patch"
        VersionCode    = $currentCode + 1
        Bump           = $bump
        Subject        = $subject
    }
}

function Set-GradleVersion {
    param([Parameter(Mandatory)]$VersionInfo)
    $text = $VersionInfo.OriginalText
    $text = $text -replace 'versionCode\s*=\s*\d+', "versionCode = $($VersionInfo.VersionCode)"
    $text = $text -replace 'versionName\s*=\s*"[^"]+"', ('versionName = "' + $VersionInfo.Version + '"')
    [System.IO.File]::WriteAllText($VersionInfo.GradleFile, $text)
    Write-Host ("[ver  ] {0} -> {1} (versionCode {2}, 升 {3} 档)" -f `
            $VersionInfo.CurrentVersion, $VersionInfo.Version, $VersionInfo.VersionCode, $VersionInfo.Bump) -ForegroundColor Yellow
    if ($VersionInfo.Subject) {
        Write-Host "[ver  ] 依据 $( $VersionInfo.Subject )" -ForegroundColor DarkGray
    }
}

function Restore-GradleVersion {
    param([Parameter(Mandatory)]$VersionInfo)
    [System.IO.File]::WriteAllText($VersionInfo.GradleFile, $VersionInfo.OriginalText)
}

# 构建成功后把版本基线提交掉，下次构建才有"上一个版本"可参照
function Save-VersionBaseline {
    param([Parameter(Mandatory)]$VersionInfo, [switch]$Skip)
    if ($Skip) {
        Write-Host "[git  ] 按参数跳过版本基线提交（app/build.gradle.kts 保持已修改）" -ForegroundColor DarkGray
        return
    }
    if (-not (Resolve-GitExe)) { return }
    $null = Invoke-Git -Arguments @('add', 'app/build.gradle.kts')
    $message = "chore: 版本基线对齐 $($VersionInfo.Version) (vc $($VersionInfo.VersionCode))"
    $result = Invoke-Git -Arguments @('commit', '-m', $message)
    if ($result) {
        Write-Host "[git  ] 已提交版本基线：$message" -ForegroundColor DarkGray
    } else {
        Write-Warning "版本基线提交失败，请手动提交 app/build.gradle.kts。"
    }
}

# ---------- 构建 ----------

<#
    一次 assemble 完成编译 + 打包。没有任何"只编译"的分支：
    想验证代码就是直接出包，省掉重复编译的时间。
#>
function Invoke-GradleAssemble {
    param(
        [Parameter(Mandatory)][string[]]$Tasks,
        [string]$Gradlew,
        [switch]$Clean
    )
    $root = Get-RepoRoot
    $allTasks = @()
    if ($Clean) { $allTasks += 'clean' }
    $allTasks += $Tasks

    Write-Host ""
    Write-Host "[build] gradlew $($allTasks -join ' ')" -ForegroundColor DarkGray
    $startedAt = Get-Date
    $stopwatch = [System.Diagnostics.Stopwatch]::StartNew()

    # Python 运行时装 pip 包时会往 stderr 写进度，Stop 模式下会被当成致命错误，
    # 这里放宽到 Continue，只认 Gradle 的退出码
    $ErrorActionPreference = 'Continue'
    & $Gradlew @allTasks --no-daemon --console=plain
    $exitCode = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    $stopwatch.Stop()

    Clear-JavaProcesses

    return [pscustomobject]@{
        ExitCode  = $exitCode
        StartedAt = $startedAt
        Minutes   = [math]::Round($stopwatch.Elapsed.TotalMinutes, 1)
    }
}

function Clear-JavaProcesses {
    Get-Process java -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
}

# ---------- 产物 ----------

<#
    把 app/build/outputs/apk/<edition>/<variant>/app-<edition>-<variant>.apk
    复制到项目根，命名 VeraStream-<版本>[-<nameTag>]-<edition>-<variant>.apk。
    <edition> 是 Gradle flavor 名（full / lite），<nameTag> 用于区分同 flavor 的不同产品线
    （例如普通版也是 full flavor，但产物要标成 normal，避免和 Pro 版同名）。
#>
function Copy-BuildApk {
    param(
        [Parameter(Mandatory)][string]$Edition,
        [Parameter(Mandatory)][string]$Variant,
        [Parameter(Mandatory)][string]$Version,
        [Parameter(Mandatory)][datetime]$BuildStartedAt,
        [string]$NameTag = ''
    )
    $root = Get-RepoRoot
    $apkPath = Join-Path $root "app\build\outputs\apk\$Edition\$Variant\app-$Edition-$Variant.apk"
    if (-not (Test-Path $apkPath)) {
        throw "构建成功但未找到产物：$apkPath"
    }
    # 防呆：产物比本次构建开始时间还旧，说明拿到的是上次残留（留 5 秒容差）
    if ((Get-Item $apkPath).LastWriteTime -lt $BuildStartedAt.AddSeconds(-5)) {
        throw "产物比本次构建还旧（$apkPath），像是旧残留。请加 -Clean 再试一次。"
    }
    $tagPart = if ([string]::IsNullOrWhiteSpace($NameTag)) { '' } else { "-$NameTag" }
    $targetApk = Join-Path $root ("VeraStream-{0}{1}-{2}-{3}.apk" -f $Version, $tagPart, $Edition, $Variant)
    Copy-Item $apkPath $targetApk -Force
    $sizeMb = [math]::Round((Get-Item $targetApk).Length / 1MB, 1)
    Write-Host "[apk  ] $targetApk ($sizeMb MB)" -ForegroundColor Green
    return $targetApk
}

# ---------- 安装 ----------

function Install-BuildApks {
    param([Parameter(Mandatory)][string[]]$Apks)
    $adbPath = $null
    $cmd = Get-Command adb -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) {
        $adbPath = $cmd.Source
    } else {
        $fallback = 'C:\Android\Sdk\platform-tools\adb.exe'
        if (Test-Path $fallback) { $adbPath = $fallback }
    }
    if (-not $adbPath) {
        Write-Warning "未找到 adb，跳过安装。请把 Android SDK 的 platform-tools 加入 PATH。"
        return
    }
    $devices = & $adbPath devices | Select-String -Pattern '^\S+\s+device$'
    if (-not $devices) {
        Write-Warning "没有已授权的设备，跳过安装。请连接数据线并开启 USB 调试。"
        return
    }
    Write-Host "[adb  ] 开始安装到设备" -ForegroundColor Cyan
    foreach ($apk in $Apks) {
        & $adbPath install -r $apk
        if ($LASTEXITCODE -ne 0) {
            Write-Warning "安装失败：$apk（退出码 $LASTEXITCODE）。若提示签名不一致或降级，请先卸载设备上的旧版本。"
        } else {
            Write-Host "[adb  ] 安装完成：$(Split-Path $apk -Leaf)" -ForegroundColor Green
        }
    }
}
