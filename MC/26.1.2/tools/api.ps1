param(
    [Parameter(Mandatory=$true)][string[]]$Classes,
    [string]$Filter,
    [Parameter(Mandatory=$true)][ValidateSet('fabric', 'neoforge')][string]$Loader
)
$ErrorActionPreference = 'Stop'
$tree = Split-Path -Parent $PSScriptRoot
$path = Join-Path $tree "$Loader/build/compile-classpath.txt"
if (!(Test-Path -LiteralPath $path)) { throw "Run the selected tree's gradlew :${Loader}:dumpCompileClasspath first." }
$cp = (Get-Content -LiteralPath $path -Raw).Trim()
$javap = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/javap.exe' } else { (Get-Command javap).Source }
foreach ($c in $Classes) {
    "===== $c ====="
    $out = & $javap -classpath $cp $c 2>&1
    if ($LASTEXITCODE) { throw "javap failed for $c on $Loader. $out" }
    if ($Filter) { $out | Select-String -Pattern $Filter } else { $out }
}
