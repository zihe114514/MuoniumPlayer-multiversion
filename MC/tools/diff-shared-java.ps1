<#
.SYNOPSIS
  比较九棵现代版本工程之间「版本差异层」Java 源文件的内容差异。
.DESCRIPTION
  共享主体已经抽到MC 根目录的 muonium-common，见该目录 AGENTS.md，
  这个脚本管的是**还留在各树里的那一层**：compat/、mixin/、以及功能集没对齐的那几个文件。
  这些文件按设计就该各树一份，但「按设计不同」和「漂移了」长得一样，所以按下述方式核对：
  按 SHA-256 逐文件比对，列出哪些文件在某些树里与基准树不一致，用于改动前后的核对。

  要核对共享层本身有没有被动过，用 git（共享层就一份，改动直接可见）；
  新增跨版本中立文件时直接维护共享根，按目录规范验证。
.PARAMETER Reference
  基准版本目录，默认 26.3（新功能都在这棵上开发，逐树核对差异）。
.PARAMETER Path
  相对各版本根的路径，默认版本差异层 compat/。
#>
[CmdletBinding()]
param(
    [string] $Reference = '26.3',
    [string] $Path      = 'src\main\java\com\muoniumplayer\compat'
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$versions = @('1.20.1 recode', '1.21.1', '1.21.10', '1.21.11 recode', '26.1.2', '26.2', '26.3', '26.4', '26.4.1')

function Get-Hashes([string]$dir) {
    $abs = Join-Path $root $dir
    if (-not (Test-Path $abs)) { return @{} }
    $map = @{}
    Get-ChildItem -Path (Join-Path $abs $Path) -Recurse -File -Filter *.java -ErrorAction SilentlyContinue | ForEach-Object {
        $rel = $_.FullName.Substring($abs.Length).TrimStart('\')
        $map[$rel] = (Get-FileHash $_.FullName -Algorithm SHA256).Hash
    }
    return $map
}

$ref = Get-Hashes $Reference
Write-Host "基准 $Reference ：$($ref.Count) 个文件"
Write-Host ''

foreach ($v in $versions) {
    if ($v -eq $Reference) { continue }
    $cur = Get-Hashes $v
    $onlyRef = @($ref.Keys | Where-Object { -not $cur.ContainsKey($_) })
    $onlyCur = @($cur.Keys | Where-Object { -not $ref.ContainsKey($_) })
    $diff    = @($ref.Keys | Where-Object { $cur.ContainsKey($_) -and $cur[$_] -ne $ref[$_] })
    $same    = $ref.Count - $onlyRef.Count - $diff.Count

    $mark = if ($onlyRef.Count -or $onlyCur.Count -or $diff.Count) { 'DRIFT' } else { 'IN SYNC' }
    Write-Host ("[{0}] {1}  相同={2} 内容不同={3} 仅基准有={4} 仅它有的={5}" -f `
        $mark, $v, $same, $diff.Count, $onlyRef.Count, $onlyCur.Count)

    foreach ($f in $diff)    { Write-Host "    改: $f" }
    foreach ($f in $onlyRef) { Write-Host "    缺: $f" }
    foreach ($f in $onlyCur) { Write-Host "    多: $f" }
    Write-Host ''
}
