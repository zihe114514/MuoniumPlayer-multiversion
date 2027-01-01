param([string]$Version, [string]$Build, [string]$Shared)
$ErrorActionPreference = 'Stop'
# Wrap the exact same PNG in a single-image Windows icon directory.
$png = [IO.File]::ReadAllBytes("$Shared/resources/assets/muonium/icon.png")
$width = [Net.IPAddress]::NetworkToHostOrder([BitConverter]::ToInt32($png, 16))
$height = [Net.IPAddress]::NetworkToHostOrder([BitConverter]::ToInt32($png, 20))
if ($width -ne $height -or $width -lt 1 -or $width -gt 256) { throw 'Expected a square, icon-sized PNG' }
$writer = [IO.BinaryWriter]::new([IO.File]::Create("$Build/muonium.ico"))
try {
    $writer.Write([byte[]]@(0,0,1,0,1,0,($width % 256),($height % 256),0,0,1,0,32,0))
    $writer.Write([int]$png.Length)
    $writer.Write([int]22)
    $writer.Write($png)
} finally { $writer.Dispose() }

Copy-Item -LiteralPath "$PSScriptRoot/application.manifest" -Destination $Build
$number = $Version.Replace('.',',') + ',0'
@"
1 ICON "muonium.ico"
1 24 "application.manifest"
1 VERSIONINFO
 FILEVERSION $number
 PRODUCTVERSION $number
 FILEOS 0x40004L
 FILETYPE 0x1L
BEGIN
 BLOCK "StringFileInfo"
 BEGIN
  BLOCK "040904B0"
  BEGIN
   VALUE "CompanyName", "MuoniumPlayer Team\0"
   VALUE "FileDescription", "MuoniumPlayer Desktop\0"
   VALUE "FileVersion", "$Version\0"
   VALUE "InternalName", "MuoniumPlayer\0"
   VALUE "OriginalFilename", "MuoniumPlayer.exe\0"
   VALUE "ProductName", "MuoniumPlayer\0"
   VALUE "ProductVersion", "$Version\0"
  END
 END
 BLOCK "VarFileInfo"
 BEGIN
  VALUE "Translation", 0x409, 1200
 END
END
"@ | Set-Content -LiteralPath "$Build/brand.rc" -Encoding ascii
Push-Location $Build
try {
    & rc.exe /nologo /fo brand.res brand.rc
    if ($LASTEXITCODE) { throw 'Could not compile executable icon and version resources' }
} finally { Pop-Location }
