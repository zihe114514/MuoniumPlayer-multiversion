param([Parameter(Mandatory)][string]$Image, [Parameter(Mandatory)][string]$Frames)
$ErrorActionPreference = 'Stop'
$exe = (Resolve-Path -LiteralPath "$Image/MuoniumPlayer.exe").Path
$dir = New-Item -ItemType Directory -Path $Frames
# Run only the built application, with no development JDK, MSVC or launcher directories on PATH.
$processInfo = [Diagnostics.ProcessStartInfo]::new($exe)
$processInfo.WorkingDirectory = $Image
$processInfo.CreateNoWindow = $true
$processInfo.UseShellExecute = $false
$processInfo.WindowStyle = [Diagnostics.ProcessWindowStyle]::Hidden
$processInfo.ArgumentList.Add("-Dmuonium.desktop.frames=$($dir.FullName)")
$processInfo.ArgumentList.Add('--verify')
foreach ($name in 'JAVA_HOME','GRAALVM_HOME','CLASSPATH','JAVA_TOOL_OPTIONS','JDK_JAVA_OPTIONS','_JAVA_OPTIONS') {
    [void]$processInfo.Environment.Remove($name)
}
$processInfo.Environment['PATH'] = "$env:SystemRoot\System32;$env:SystemRoot"
$processInfo.Environment['ALSOFT_DRIVERS'] = 'null'
$process = [Diagnostics.Process]::Start($processInfo)
try {
    if (!$process.WaitForExit(220000)) {
        $process.Kill($true)
        throw "Native verification timed out. See $Frames"
    }
    if ($process.ExitCode -ne 0) { throw "Native verification exited with $($process.ExitCode). See $Frames" }
} finally { $process.Dispose() }

$log = [IO.File]::ReadAllText("$Frames/desktop.log")
if ($log -notmatch 'PASS streaming before EOF' -or $log -notmatch 'PASS account profile, playlists, tracks and protected credentials' -or
        $log -notmatch 'PlayerScreen rendered in an isolated SDL window' -or $log -notmatch 'Paused at (\d+) ms, checked again' -or
        $log -match 'UnsupportedCharsetException|NoClassDefFoundError|Exception in thread|MissingReflectionRegistration|UnsatisfiedLinkError|UnsupportedFeatureError|MissingResourceRegistration|MissingJNIRegistration|Could not initialize class|Failed to get charset|Version of org.bytedeco:ffmpeg could not be found') {
    throw "Native runtime failed verification. See $Frames/desktop.log"
}
$receipt = [ordered]@{}
foreach ($page in 'home','home-1152','home-720','home-1920','home-folded','search','library','drop','indexed','playing','paused','lyrics','queue',
                  'theme','effects','sources','settings','resize','return') {
    $path = Join-Path $Frames "$page.png"
    $bytes = [IO.File]::ReadAllBytes($path)
    $width = [Net.IPAddress]::NetworkToHostOrder([BitConverter]::ToInt32($bytes,16))
    $height = [Net.IPAddress]::NetworkToHostOrder([BitConverter]::ToInt32($bytes,20))
    $expected = if ($page -in 'resize','return') { '1080x680' }
        elseif ($page -eq 'home-1152') { '1152x648' }
        elseif ($page -eq 'home-720') { '720x460' }
        elseif ($page -in 'home-1920','home-folded') { '1920x1009' }
        else { '1440x900' }
    if ($bytes.Length -lt 15000 -or $bytes[0] -ne 137 -or "${width}x${height}" -ne $expected) {
        throw "Unexpected frame $path"
    }
    $receipt[$page] = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash
}
[ordered]@{
    executable = (Get-FileHash -LiteralPath $exe -Algorithm SHA256).Hash
    jdkOnPath = $false
    playback = 'Silent local WAV, timed sidecar, OpenAL null driver'
    frames = $receipt
} | ConvertTo-Json -Depth 3 | Set-Content -LiteralPath "$Frames/verification.json" -Encoding utf8NoBOM
Write-Output "Verified native UI and local playback in $Frames"
