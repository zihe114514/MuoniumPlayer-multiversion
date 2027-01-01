param([switch]$Offline)
$ErrorActionPreference = 'Stop'
$jdk = $env:JAVA_HOME
if (-not $jdk) { throw 'Set JAVA_HOME to the Windows x64 JDK 25 directory.' }
$pack = Join-Path $jdk 'bin/jpackage.exe'
if (-not (Test-Path -LiteralPath $pack -PathType Leaf)) { throw "Missing $pack" }
if ((& $pack --version) -notmatch '^25(\.|$)') { throw 'Use jpackage from JDK 25.' }

Push-Location $PSScriptRoot
try {
    $options = @('test', 'verifyWindow', 'installDist', '--max-workers=1')
    if ($Offline) { $options += '--offline' }
    & .\gradlew.bat @options
    if ($LASTEXITCODE) { throw 'Desktop build or GPU verification failed' }

    $source = (Resolve-Path 'build/install/muonium-desktop').Path
    $dest = New-Item -ItemType Directory -Path ('build/preview-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
    & $pack --type app-image --name MuoniumPreview --dest $dest.FullName --input "$source/lib" `
        --main-jar muonium-desktop.jar --main-class com.muoniumplayer.desktop.DesktopPreview `
        --java-options '--enable-native-access=ALL-UNNAMED' `
        --add-modules 'java.desktop,java.sql,java.xml,jdk.unsupported,jdk.localedata'
    if ($LASTEXITCODE) { throw 'Could not assemble the Windows preview' }

    $app = Join-Path $dest.FullName 'MuoniumPreview'
    foreach ($name in 'LICENSE', 'NOTICE', 'README.md') {
        Copy-Item -LiteralPath (Join-Path $source $name) -Destination $app
    }
    $exe = Join-Path $app 'MuoniumPreview.exe'
    $check = Start-Process -FilePath $exe -ArgumentList '--verify' -WorkingDirectory $app -WindowStyle Hidden -PassThru
    try {
        if (-not $check.WaitForExit(90000)) {
            $check.Kill()
            throw 'Packaged GPU check timed out'
        }
        if ($check.ExitCode -ne 0) { throw "Packaged GPU check failed: $($check.ExitCode)" }
    } finally {
        $check.Dispose()
    }
    Write-Output "Verified preview: $exe"
} finally {
    Pop-Location
}
