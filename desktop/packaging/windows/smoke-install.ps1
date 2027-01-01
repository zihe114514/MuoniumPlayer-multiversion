#requires -Version 7.2
# An explicit local MSI round trip. The normal packaging command never installs the application.
param([Parameter(Mandatory)][string]$Build)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

function Invoke-LocalMsi([string[]]$Arguments) {
    $info = [Diagnostics.ProcessStartInfo]::new("$env:SystemRoot\System32\msiexec.exe")
    $info.UseShellExecute = $false
    $info.WindowStyle = [Diagnostics.ProcessWindowStyle]::Hidden
    $info.CreateNoWindow = $true
    # Only the property value goes inside the quotes for MSI paths with spaces.
    $info.Arguments = ($Arguments | ForEach-Object {
        if ($_.Contains('"')) { throw 'Unexpected quote in a package or audit path' }
        if ($_ -match '^([A-Z]+)=(.*)$') { $Matches[1] + '="' + $Matches[2] + '"' }
        elseif ($_ -match '\s') { '"' + $_ + '"' }
        else { $_ }
    }) -join ' '
    $process = [Diagnostics.Process]::Start($info)
    try {
        if (!$process.WaitForExit(150000)) { throw "Installer timeout. Check $audit and process $($process.Id)" }
        if ($process.ExitCode -ne 0) { throw "msiexec returned $($process.ExitCode). See $audit" }
    } finally { $process.Dispose() }
}

function Get-InstallerValue($Database, [string]$Query) {
    $view = $Database.GetType().InvokeMember('OpenView','InvokeMethod',$null,$Database,@($Query))
    [void]$view.GetType().InvokeMember('Execute','InvokeMethod',$null,$view,$null)
    try {
        $record = $view.GetType().InvokeMember('Fetch','InvokeMethod',$null,$view,$null)
        if (!$record) { throw "Missing MSI row for $Query" }
        $record.GetType().InvokeMember('StringData','GetProperty',$null,$record,@(1))
    } finally { [void]$view.GetType().InvokeMember('Close','InvokeMethod',$null,$view,$null) }
}

$root = (Resolve-Path -LiteralPath $Build).Path
$paths = @(Get-ChildItem -LiteralPath $root -File -Filter 'MuoniumPlayer-*-Windows-x64.msi')
if ($paths.Count -ne 1) { throw 'Choose the build directory with exactly one new desktop MSI' }
$msi = $paths[0].FullName
$hash = (Get-FileHash -LiteralPath $msi -Algorithm SHA256).Hash
if (([IO.File]::ReadAllText("$msi.sha256") -split '\s+')[0] -ne $hash) { throw 'Unexpected MSI hash' }

$installer = New-Object -ComObject WindowsInstaller.Installer
$db = $installer.GetType().InvokeMember('OpenDatabase','InvokeMethod',$null,$installer,@($msi,0))
$upgrade = Get-InstallerValue $db "SELECT Property.Value FROM Property WHERE Property.Property='UpgradeCode'"
$product = Get-InstallerValue $db "SELECT Property.Value FROM Property WHERE Property.Property='ProductCode'"
if ($upgrade -ne '{01A2CF2D-CB72-7572-A38F-E5363C081043}' -or $product -notmatch '^\{[0-9A-F-]{36}\}$') {
    throw 'This is not the expected desktop product'
}
foreach ($key in 'MusicMenu','MusicDesktop') {
    $target = Get-InstallerValue $db "SELECT Target FROM Shortcut WHERE Shortcut='$key'"
    if ($target -ne '[INSTALLFOLDER]MuoniumPlayer.exe') { throw "Wrong shortcut target for $key" }
}
$related = @($installer.GetType().InvokeMember('RelatedProducts','GetProperty',$null,$installer,@($upgrade)))
$registry = 'HKCU:\Software\MuoniumPlayer\Desktop'
if ($related.Count -or (Test-Path -LiteralPath $registry)) {
    throw 'Existing installation or registration detected. Use a clean test account.'
}

$audit = (New-Item -ItemType Directory -Path (Join-Path $root ('audit-' + (Get-Date -Format 'yyyyMMdd-HHmmss')))).FullName
$testDir = Join-Path $audit '独立 安装'
$original = Join-Path $root 'MuoniumPlayer'
$installed = $false
$marker = Join-Path $testDir 'unmanaged-check.txt'
try {
    Invoke-LocalMsi @('/i',$msi,'/qn','/norestart',"INSTALLFOLDER=$testDir",'INSTALLSHORTCUTS=0','/L*v',"$audit\install.log")
    $installed = $true
    if ((Get-ItemPropertyValue -LiteralPath $registry -Name 'InstallLocation').TrimEnd('\') -ne $testDir) {
        throw 'Installer did not use the isolated target'
    }
    $files = @(Get-ChildItem -LiteralPath $original -Recurse -File)
    if (@(Get-ChildItem -LiteralPath $testDir -Recurse -File).Count -ne $files.Count) { throw 'Unexpected installed file count' }
    foreach ($file in $files) {
        $name = [IO.Path]::GetRelativePath($original,$file.FullName)
        $copy = Join-Path $testDir $name
        if ((Get-FileHash -LiteralPath $copy).Hash -ne (Get-FileHash -LiteralPath $file.FullName).Hash) {
            throw "Changed payload $name"
        }
    }
    [IO.File]::WriteAllText($marker,$product)
    & "$PSScriptRoot/verify.ps1" -Image $testDir -Frames "$audit/frames"
} finally {
    if ($installed) {
        Invoke-LocalMsi @('/x',$product,'/qn','/norestart','/L*v',"$audit\uninstall.log")
    }
}
if ([IO.File]::ReadAllText($marker) -ne $product -or (Test-Path -LiteralPath "$testDir\MuoniumPlayer.exe") -or
    (Get-ItemProperty -LiteralPath $registry -Name 'InstallLocation' -ErrorAction SilentlyContinue)) {
    throw 'Uninstall did not preserve unrelated data or remove the product'
}
[ordered]@{product=$product;sha256=$hash;files=$files.Count;verified=$true;removed=$true;unmanagedPreserved=$true} |
    ConvertTo-Json | Set-Content -LiteralPath "$audit/install-result.json" -Encoding utf8NoBOM
Write-Output "Verified MSI installation, UI and uninstall. Receipt $audit"
