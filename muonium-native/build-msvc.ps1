param([ValidateSet('x64','arm64')][string]$Architecture='x64',[string]$Jdk=$env:JAVA_HOME)
$ErrorActionPreference='Stop'
if (!(Test-Path "$Jdk/include/jni.h")) { throw 'Specify -Jdk with JNI headers' }
$setup=(Get-Command "msvc-$Architecture.cmd").Source
$root=Split-Path $PSScriptRoot -Parent
$out=New-Item -ItemType Directory -Force "$root/build/smtc/$Architecture"
Push-Location $out
try {
    cmd.exe /d /c "call ""$setup"" && cl /nologo /std:c++20 /O2 /MT /EHsc /LD /DNOMINMAX /I""$Jdk/include"" /I""$Jdk/include/win32"" ""$PSScriptRoot/src/MuoniumMedia.cpp"" /link windowsapp.lib user32.lib shell32.lib advapi32.lib ole32.lib uuid.lib propsys.lib"
    if ($LASTEXITCODE) {throw 'DLL compilation failed'}
    $arch=if($Architecture -eq 'x64'){'x86_64'}else{'arm64'}
    $dest=New-Item -ItemType Directory -Force "$root/muonium-common/src/main/resources/muonium/native/windows-$arch"
    Copy-Item -LiteralPath "$out/MuoniumMedia.dll" -Destination $dest -Force
} finally {Pop-Location}
