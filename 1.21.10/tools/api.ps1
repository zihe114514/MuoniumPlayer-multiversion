param([Parameter(Mandatory=$true)][string[]]$Classes, [string]$Filter)
$projectRoot = Split-Path -Parent $PSScriptRoot
$cp = (Get-Content (Join-Path $projectRoot 'build/compile-classpath.txt') -Raw).Trim()
$javap = $null
if ($env:JAVA_HOME) {
    $candidate = Join-Path $env:JAVA_HOME $(if ($IsWindows -or $env:OS -eq 'Windows_NT') { 'bin/javap.exe' } else { 'bin/javap' })
    if (Test-Path $candidate) { $javap = $candidate }
}
if (-not $javap) { $javap = (Get-Command javap -ErrorAction Stop).Source }
foreach ($c in $Classes) {
    "===== $c ====="
    $out = & $javap -classpath $cp $c 2>&1
    if ($Filter) { $out | Select-String -Pattern $Filter } else { $out }
}
