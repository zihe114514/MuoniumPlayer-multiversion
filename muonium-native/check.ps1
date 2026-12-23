param([Parameter(Mandatory)] [string] $Jdk)
$ErrorActionPreference = 'Stop'
$out = Join-Path $PSScriptRoot '../build/smtc-check'
New-Item -ItemType Directory -Force $out | Out-Null
& g++.exe -std=c++20 -O2 -shared -static "-I$Jdk/include" "-I$Jdk/include/win32" "$PSScriptRoot/probe.cpp" -o "$out/probe.dll" -lruntimeobject -lole32 -luuid
if ($LASTEXITCODE) { throw 'Native compilation failed' }
& "$Jdk/bin/javac.exe" --release 17 -d $out "$PSScriptRoot/SmtcProbe.java"
if ($LASTEXITCODE) { throw 'Probe compilation failed' }
& "$Jdk/bin/java.exe" -Xcheck:jni -cp $out com.muoniumplayer.core.ncm.music.SmtcProbe "$out/probe.dll"
if ($LASTEXITCODE) { throw 'JNI probe failed' }
