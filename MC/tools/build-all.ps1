<#
.SYNOPSIS
  一次性构建 MuoniumPlayer 的多个版本工程，并把成品集中到一个目录。
.DESCRIPTION
  对每个版本目录调用它自己的 gradlew.bat（每个版本的 Gradle JDK / mappings / fabric-api
  都不同，必须各自跑，不能合成一个 Gradle 多项目构建）。

  Gradle 的 buildAll 任务会先把本版本 jar 汇总到MC 根目录的 dist/。脚本默认会在构建前清掉
  旧的 MuoniumPlayer-*.jar，避免上一次构建或旧版本号残留；如果指定 -OutputDir，则会再把
  成品复制到该目录。输出同时写入控制台与日志，任一版本失败时最终退出码为 1。
.PARAMETER Versions
  要构建的版本目录名。默认 buildAll 覆盖十树，其他任务覆盖九棵现代树，显式 -Versions 优先。
.PARAMETER Task
  传给 Gradle 的任务，默认 buildAll。
.PARAMETER OutputDir
  统一成品目录。默认是MC 根目录的 dist。相对路径按MC 根目录解析。
.PARAMETER Offline
  传给 Gradle --offline。
.PARAMETER NoDaemon
  传给 Gradle --no-daemon。
.PARAMETER LogFile
  日志文件路径。相对路径按MC 根目录解析。
.PARAMETER KeepOldJars
  不清理输出目录里旧的 MuoniumPlayer-*.jar。
.EXAMPLE
  .\build-all.bat
.EXAMPLE
  .\build-all.bat -Versions '1.21.1','26.2' -Offline
.EXAMPLE
  powershell -NoProfile -ExecutionPolicy Bypass -File tools\build-all.ps1 -OutputDir releases\1.4.9
.EXAMPLE
  powershell -NoProfile -ExecutionPolicy Bypass -File tools\build-all.ps1 -Task ':fabric:build'
#>
[CmdletBinding()]
param(
    [string[]] $Versions  = @('1.20.1 recode', '1.21.1', '1.21.10', '1.21.11 recode', '26.1.2', '26.2', '26.3', '26.4', '26.4.1'),
    [string]   $Task      = 'buildAll',
    [string]   $OutputDir = 'dist',
    [switch]   $Offline,
    [switch]   $NoDaemon,
    [string]   $LogFile   = '_build_all.log',
    [string]   $AfterBuildScript,
    [switch]   $KeepOldJars
)

$ErrorActionPreference = 'Stop'

if ($Task -eq 'buildAll' -and -not $PSBoundParameters.ContainsKey('Versions')) {
    $Versions += '1.7.10-lwjgl3ify'
}
$repoRoot = Split-Path -Parent $PSScriptRoot
$gradleDistPath = [System.IO.Path]::GetFullPath((Join-Path $repoRoot 'dist'))
if ([System.IO.Path]::IsPathRooted($OutputDir)) {
    $outputPath = [System.IO.Path]::GetFullPath($OutputDir)
} else {
    $outputPath = [System.IO.Path]::GetFullPath((Join-Path $repoRoot $OutputDir))
}
if ([System.IO.Path]::IsPathRooted($LogFile)) {
    $logPath = [System.IO.Path]::GetFullPath($LogFile)
} else {
    $logPath = [System.IO.Path]::GetFullPath((Join-Path $repoRoot $LogFile))
}

New-Item -ItemType Directory -Force -Path $outputPath | Out-Null
Set-Content -LiteralPath $logPath -Value '' -Encoding UTF8

function Write-Both([string] $Text) {
    Write-Host $Text
    Add-Content -LiteralPath $logPath -Value $Text -Encoding UTF8
}

function Remove-OldMuoniumJars([string] $Path) {
    if (-not (Test-Path -LiteralPath $Path)) {
        return
    }
    Get-ChildItem -LiteralPath $Path -Filter 'MuoniumPlayer-*.jar' -File -ErrorAction SilentlyContinue |
        Remove-Item -Force
}

if (-not $KeepOldJars) {
    # Gradle 固定输出到MC 根目录 dist/；指定 OutputDir 时最终还会复制一份。
    # 只清 MuoniumPlayer-*.jar，避免误删用户放在同一个目录里的其他文件。
    $cleanupPaths = @($gradleDistPath, $outputPath) |
        ForEach-Object { [System.IO.Path]::GetFullPath($_) } |
        Select-Object -Unique
    foreach ($path in $cleanupPaths) {
        Remove-OldMuoniumJars -Path $path
    }
}

Write-Both '===== MuoniumPlayer batch build ====='
Write-Both "Versions : $($Versions -join ', ')"
Write-Both "Task     : $Task"
Write-Both "Output   : $outputPath"
Write-Both "Log      : $logPath"
Write-Both "Offline  : $($Offline.IsPresent)"
Write-Both "NoDaemon : $($NoDaemon.IsPresent)"

# 只选择 wrapper 启动器。daemon 与编译目标仍由各树的 properties 和 toolchain 决定。
# 允许调用者明确设置 JAVA25_HOME；其他情况下使用已配置的 JAVA_HOME 或 PATH。
$launcher = $env:JAVA25_HOME

$results = @()
$totalStopwatch = [System.Diagnostics.Stopwatch]::StartNew()

foreach ($version in $Versions) {
    $dir = Join-Path $repoRoot $version
    $gradlew = Join-Path $dir 'gradlew.bat'
    if (-not (Test-Path -LiteralPath $dir -PathType Container) -or
        -not (Test-Path -LiteralPath $gradlew -PathType Leaf)) {
        Write-Both ''
        Write-Both "===== SKIP $version (目录或 gradlew.bat 不存在) ====="
        $results += [pscustomobject]@{
            Version = $version
            Task    = $Task
            Result  = 'MISSING'
            Seconds = 0.0
        }
        continue
    }

    Write-Both ''
    Write-Both "===== BUILD $version ($Task) ====="
    $stopwatch = [System.Diagnostics.Stopwatch]::StartNew()
    $exitCode = $null

    $gradleArgs = @($Task)
    if ($Offline)  { $gradleArgs += '--offline' }
    if ($NoDaemon) { $gradleArgs += '--no-daemon' }

    $previousJavaHome = $env:JAVA_HOME
    if ($launcher) {
        $env:JAVA_HOME = $launcher
        Write-Both "JavaHome : $env:JAVA_HOME"
    }

    Push-Location -LiteralPath $dir
    try {
        # Gradle 把编译警告写到 stderr；脚本全局 $ErrorActionPreference='Stop' 会把
        # 这些警告当成致命错误直接中断。调用 Gradle 时临时降为 Continue，只靠退出码判断成败。
        $oldEAP = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        & $gradlew @gradleArgs 2>&1 | ForEach-Object { Write-Both $_.ToString() }
        $exitCode = $LASTEXITCODE
        $ErrorActionPreference = $oldEAP
    } finally {
        Pop-Location
        $env:JAVA_HOME = $previousJavaHome
    }

    $stopwatch.Stop()
    if ($exitCode -eq 0) {
        $result = 'OK'
    } else {
        $result = "FAIL($exitCode)"
    }
    $results += [pscustomobject]@{
        Version = $version
        Task    = $Task
        Result  = $result
        Seconds = [math]::Round($stopwatch.Elapsed.TotalSeconds, 1)
    }
}

$totalStopwatch.Stop()

# Gradle 的 collectDist 任务固定写入MC 根目录 dist/。用户指定其他 OutputDir 时，
# 构建结束后统一复制过去；默认 OutputDir 就是 dist/，则不额外复制。
if ($outputPath -ne $gradleDistPath -and (Test-Path -LiteralPath $gradleDistPath)) {
    Get-ChildItem -LiteralPath $gradleDistPath -Filter 'MuoniumPlayer-*.jar' -File |
        Copy-Item -Destination $outputPath -Force
}

Write-Both ''
Write-Both '===== SUMMARY ====='
$summary = $results | Format-Table -AutoSize | Out-String
Write-Both $summary.TrimEnd()
Write-Both "Total seconds: $([math]::Round($totalStopwatch.Elapsed.TotalSeconds, 1))"

Write-Both ''
Write-Both "===== 统一产物目录：$outputPath ====="
$jars = @(Get-ChildItem -LiteralPath $outputPath -Filter 'MuoniumPlayer-*.jar' -File -ErrorAction SilentlyContinue)
if ($jars.Count -gt 0) {
    $jarTable = $jars |
        Sort-Object Name |
        Select-Object Name, @{ n = 'MB'; e = { [math]::Round($_.Length / 1MB, 1) } } |
        Format-Table -AutoSize | Out-String
    Write-Both $jarTable.TrimEnd()
    Write-Both "Jar count: $($jars.Count)"
} else {
    Write-Both '（没有找到 MuoniumPlayer-*.jar）'
}

$failed = @($results | Where-Object { $_.Result -ne 'OK' })
if ($failed.Count -gt 0) {
    Write-Both "Build failed: $($failed.Count) item(s)"
    exit 1
}

if ($AfterBuildScript) {
    if ($KeepOldJars -or $Task -ne 'buildAll' -or !$jars.Count) { throw 'Post-build export requires a clean buildAll with output JARs.' }
    & (Resolve-Path -LiteralPath $AfterBuildScript).Path -Directory $outputPath
    if ($LASTEXITCODE) { throw 'Post-build export failed' }
}

exit 0
