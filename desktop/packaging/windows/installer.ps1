param([string]$Version, [string]$Build, [string]$Wix)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$image = (Resolve-Path -LiteralPath (Join-Path $Build 'MuoniumPlayer')).Path
$payload = @(Get-ChildItem -LiteralPath $image -File | Sort-Object Name)
$relativeNames = @(Get-ChildItem -LiteralPath $image -File -Recurse | ForEach-Object {
    [IO.Path]::GetRelativePath($image, $_.FullName)
})
$unexpected = @($relativeNames | Where-Object {
    $_ -notmatch '^(?:MuoniumPlayer\.exe|[a-zA-Z0-9_.-]+\.dll|LICENSE|NOTICE|Runtime-Notices\.txt|lib\\fontconfig\.bfc)$'
})
if ($unexpected.Count) { throw "Unexpected files in the installer: $unexpected" }
if (!(Test-Path -LiteralPath "$Build/verified-native/verification.json" -PathType Leaf)) {
    throw 'Run the native player check before packaging the verified directory'
}
$verification = Get-Content -LiteralPath "$Build/verified-native/verification.json" -Raw | ConvertFrom-Json
if ($verification.executable -ne (Get-FileHash -LiteralPath "$image/MuoniumPlayer.exe").Hash) {
    throw 'Native executable changed since the last UI check'
}

$msi = "MuoniumPlayer-$Version-Windows-x64.msi"
$files = foreach ($file in $payload) {
    $id = 'File_' + ($file.Name -replace '[^A-Za-z0-9_]', '_')
    if ($file.Name -eq 'MuoniumPlayer.exe') { $id = 'NativePlayer' }
    '    <File Id="' + $id + '" Source="$(var.Payload)\' + $file.Name + '" />'
}
@('<Include xmlns="http://schemas.microsoft.com/wix/2006/wi">') + $files + @('</Include>') |
    Set-Content -LiteralPath "$Build/files.wxi" -Encoding utf8NoBOM
$license = [IO.File]::ReadAllText("$image/LICENSE").Replace('\','\\').Replace('{','\{').Replace('}','\}')
$rtf = '{\rtf1\ansi\deff0{\fonttbl{\f0 Segoe UI;}}\f0\fs19 ' + ($license -replace '\r?\n','\par ') + '}'
[IO.File]::WriteAllText("$Build/license.rtf", $rtf, [Text.Encoding]::ASCII)
Push-Location $Build
try {
    & "$Wix/candle.exe" -nologo -arch x64 "-dPayload=$image" "-dBuild=$Build" "-dVersion=$Version" "-I$Build" -out 'player.wixobj' "$PSScriptRoot/player.wxs"
    if ($LASTEXITCODE) { throw 'WiX compilation failed' }
    & "$Wix/light.exe" -nologo -cc "$Build/cabinets" -reusecab -ext "$Wix/WixUIExtension.dll" '-cultures:zh-cn' -out $msi 'player.wixobj'
    if ($LASTEXITCODE) { throw 'Windows Installer linking failed' }
    $sum = (Get-FileHash -LiteralPath $msi -Algorithm SHA256).Hash.ToLowerInvariant()
    "$sum  $msi" | Set-Content -LiteralPath "$msi.sha256" -Encoding ascii
    Write-Output "Windows x64 installer $Build\$msi"
    Write-Output "SHA-256 $sum"
} finally { Pop-Location }
