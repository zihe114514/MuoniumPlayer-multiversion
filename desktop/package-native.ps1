#requires -Version 7.2
param(
    [string]$GraalHome = $env:GRAALVM_HOME,
    [string]$WixHome = $env:WIX,
    [string]$VcVars,
    [string]$Destination = (Join-Path $PSScriptRoot 'build/windows'),
    [switch]$Offline,
    [switch]$Quick
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
if (!$IsWindows -or [System.Runtime.InteropServices.RuntimeInformation]::OSArchitecture -ne 'X64') {
    throw 'The desktop image targets Windows x64.'
}
$localTools = Join-Path $env:LOCALAPPDATA 'MuoniumPlayerBuild/windows.json'
if (Test-Path -LiteralPath $localTools -PathType Leaf) {
    $paths = Get-Content -Raw -LiteralPath $localTools | ConvertFrom-Json -AsHashtable
    if (!$GraalHome) { $GraalHome = $paths['GraalHome'] }
    if (!$WixHome) { $WixHome = $paths['WixHome'] }
    if (!$VcVars -and !(Get-Command cl.exe -ErrorAction SilentlyContinue)) { $VcVars = $paths['VcVars'] }
}
if (!$GraalHome -or !$WixHome) { throw 'Specify GraalHome and WixHome or set GRAALVM_HOME and WIX.' }

$graal = (Resolve-Path -LiteralPath $GraalHome).Path
$compiler = Join-Path $graal 'bin/native-image.cmd'
$wix = (Resolve-Path -LiteralPath $WixHome).Path
if (Test-Path -LiteralPath (Join-Path $wix 'bin/candle.exe')) { $wix = Join-Path $wix 'bin' }
foreach ($file in @($compiler, "$graal/bin/javac.exe", "$graal/lib/fontconfig.bfc",
                    "$wix/candle.exe", "$wix/light.exe", "$wix/WixUIExtension.dll")) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing $file" }
}
if (!((Get-Content -LiteralPath "$graal/release" -Raw) -match '(?m)^JAVA_VERSION="25(\.|")')) {
    throw 'Use a GraalVM distribution for JDK 25.'
}

# Adopt the toolchain only in this process. A Visual Studio x64 developer shell already has these.
if ($VcVars) {
    $setup = (Resolve-Path -LiteralPath $VcVars).Path
    $settings = & cmd.exe /d /c "call `"$setup`" >nul && set"
    if ($LASTEXITCODE) { throw 'Could not load the Visual C++ toolchain' }
    foreach ($entry in $settings) {
        if ($entry -match '^(PATH|INCLUDE|LIB|LIBPATH|VC\w*|WindowsSdk\w*)=(.*)$') {
            [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2], 'Process')
        }
    }
}
foreach ($tool in 'cl.exe','link.exe','rc.exe','editbin.exe') { Get-Command $tool -ErrorAction Stop | Out-Null }

$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$shared = Join-Path $root 'muonium-common/src/main'
$identity = Get-Content -Raw -LiteralPath "$shared/java/com/muoniumplayer/core/MuoniumPlayerExtension.java"
if ($identity -notmatch 'public static final String VERSION = "(\d+\.\d+\.\d+)"') { throw 'Unknown player version' }
$version = $Matches[1]
$folder = New-Item -ItemType Directory -Force -Path $Destination
$build = (New-Item -ItemType Directory -Path (Join-Path $folder.FullName ("$version-" + (Get-Date -Format 'yyyyMMdd-HHmmss')))).FullName
$image = (New-Item -ItemType Directory -Path "$build/MuoniumPlayer").FullName
$inputs = Join-Path $PSScriptRoot 'build/native-input'
$classes = (New-Item -ItemType Directory -Path "$build/classes").FullName

Push-Location $PSScriptRoot
try {
    $options = @('check','verifyWindow','verifyPlayer','nativeInputs','--console=plain','--max-workers=2')
    if ($Offline) { $options += '--offline' }
    & .\gradlew.bat @options
    if ($LASTEXITCODE) { throw 'Desktop compilation, tests or window verification failed' }
    Copy-Item -LiteralPath "$inputs/classes/META-INF" -Destination $classes -Recurse
    $classpath = "$classes;$inputs/*"
    $sources = @(Get-ChildItem -LiteralPath 'src/native/java' -Filter '*.java' -Recurse -File | ForEach-Object FullName)
    & "$graal/bin/javac.exe" --add-modules org.graalvm.nativeimage -proc:none -encoding UTF-8 -cp $classpath -d $classes @sources
    if ($LASTEXITCODE) { throw 'Could not compile Native Image integration' }
    & "$PSScriptRoot/packaging/windows/branding.ps1" -Version $version -Build $build -Shared $shared
} finally { Pop-Location }

Push-Location $image
try {
    $level = if ($Quick) { '-Ob' } else { '-O1' }
    $options = @('--no-fallback', $level, '-march=compatibility','--parallelism=3',
                 '-J-Xmx5200m','-J-Xss4m','--enable-native-access=ALL-UNNAMED',
                 '--enable-url-protocols=http,https','-H:+ReportExceptionStackTraces',
                 '-H:+UnlockExperimentalVMOptions','-H:+AddAllCharsets',
                 '-H:IncludeLocales=en,zh,zh-CN,zh-TW,ko,ja',
                 "-H:NativeLinkerOption=$build\brand.res",'-H:-UnlockExperimentalVMOptions',
                 '-cp', $classpath, '-o','MuoniumPlayer','com.muoniumplayer.desktop.NativePlayer')
    & $compiler @options
    if ($LASTEXITCODE) { throw 'GraalVM Native Image failed' }
    & editbin.exe /nologo /subsystem:windows '.\MuoniumPlayer.exe'
    if ($LASTEXITCODE) { throw 'Windows subsystem configuration failed' }
    if ([Diagnostics.FileVersionInfo]::GetVersionInfo("$image\MuoniumPlayer.exe").ProductVersion -ne $version) {
        throw 'The executable has no matching version resource'
    }
    $lib = New-Item -ItemType Directory -Path "$image/lib"
    Copy-Item -LiteralPath "$graal/lib/fontconfig.bfc" -Destination $lib.FullName
    foreach ($name in 'vcruntime140.dll','vcruntime140_1.dll','msvcp140.dll') {
        Copy-Item -LiteralPath "$graal/bin/$name" -Destination $image
    }
    foreach ($name in 'LICENSE','NOTICE') { Copy-Item -LiteralPath "$root/$name" -Destination $image }
    $legal = [System.Text.StringBuilder]::new()
    foreach ($module in 'java.base','java.desktop','java.logging','java.management','java.net.http',
                        'java.sql','java.xml','jdk.charsets','jdk.crypto.ec','jdk.localedata','jdk.unsupported') {
        foreach ($notice in Get-ChildItem -LiteralPath "$graal/legal/$module" -File | Sort-Object Name) {
            [void]$legal.AppendLine("=== $module / $($notice.Name) ===")
            [void]$legal.AppendLine([IO.File]::ReadAllText($notice.FullName))
        }
    }
    [void]$legal.AppendLine([IO.File]::ReadAllText("$graal/lib/svm/LICENSE_NATIVEIMAGE.txt"))
    [IO.File]::WriteAllText("$image/Runtime-Notices.txt",$legal.ToString())
    if (Get-ChildItem -LiteralPath $image -Recurse -File | Where-Object { $_.Extension -eq '.jar' -or $_.Name -in 'java.exe','javaw.exe' }) {
        throw 'Unexpected JVM application in the native payload'
    }
    & "$PSScriptRoot/packaging/windows/verify.ps1" -Image $image -Frames "$build/verified-native"
    & "$PSScriptRoot/packaging/windows/installer.ps1" -Version $version -Build $build -Wix $wix
} finally { Pop-Location }
