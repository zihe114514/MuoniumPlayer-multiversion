param([Parameter(Mandatory=$true)][string[]]$Classes, [string]$Filter)
# 编译类路径由 fabric:dumpCompileClasspath 导出到 fabric/build/compile-classpath.txt。
$cpFile = Join-Path $PSScriptRoot '..\fabric\build\compile-classpath.txt'
$cp = (Get-Content $cpFile -Raw).Trim()
# javap 优先取 JAVA_HOME\bin，否则回退 PATH 上的 javap。
if ($env:JAVA_HOME) { $javap = Join-Path $env:JAVA_HOME 'bin\javap.exe' } else { $javap = 'javap' }
foreach ($c in $Classes) {
  "===== $c ====="
  $out = & $javap -classpath $cp $c 2>&1
  if ($Filter) { $out | Select-String -Pattern $Filter } else { $out }
}
