<#
.SYNOPSIS
  一条命令同步 MuoniumPlayer 的版本号 —— 十树各三处 + 共享 Extension.VERSION。
.DESCRIPTION
  版本号在本仓库有 10×3+1 个硬编码点（详见 docs\实现约定-版本号管理.md）：

    九个现代版本树：
      1. gradle.properties                       -> mod_version=...
      2. src/main/java/.../MuoniumPlayerClient.java
           -> public static final String MOD_VERSION = "...";
      3. src/test/java/.../UpdateCheckStaticTest.java
           -> private static final String MOD_VERSION = "...";
    1.7.10 的第二、三处为 client 下的 Client.MOD_VERSION 与 Extension.VERSION。
    共享模块（现代树）：
      4. muonium-common/src/main/java/.../MuoniumPlayerExtension.java
           -> public static final String VERSION = "...";

  本脚本把所有点改成同一个值；任何一处模式没匹配上就报错退出，绝不半途静默跳过。
  文件按原编码（UTF-8 无 BOM + CRLF）写回，不碰其余内容。

  至少五树 bump 时（发一个覆盖所有线的新版本），共享 Extension.VERSION 也同步成同一值；
  只 bump 少于五树的子集（如 1.20.1 单线热修）时 Extension 默认不动，需要就显式传 -ExtensionVersion。

  历史教训：2.1.1 发版只改了 gradle.properties，漏了常量与测试，靠后续提交补同步 ——
  这就是本脚本存在的理由。
.PARAMETER Version
  目标版本号，必须是 X.Y.Z 纯数字三段（UpdateCheckStaticTest 要求发布号不带预发布标记）。
.PARAMETER Trees
  要 bump 的版本目录名。默认全部九个；单线热修传子集，如 -Trees '1.20.1 recode'。
.PARAMETER ExtensionVersion
  MuoniumPlayerExtension.VERSION 的目标值。省略时：至少五树 = 同 Version，少于五树 = 不动。
.PARAMETER CheckOnly
  只盘点当前各处版本号，不改任何文件（当版本清单用）。
.EXAMPLE
  .\bump-version.bat -Version 2.2.0
.EXAMPLE
  .\bump-version.bat -Version 2.1.2 -Trees '1.20.1 recode' -ExtensionVersion 2.1.2
.EXAMPLE
  .\bump-version.bat -CheckOnly
#>
[CmdletBinding()]
param(
    [string]   $Version,
    [string[]] $Trees = @('1.20.1 recode', '1.21.1', '1.21.10', '1.21.11 recode', '26.1.2', '26.2', '26.3', '26.4', '26.4.1', '1.7.10-lwjgl3ify'),
    [string]   $ExtensionVersion,
    [switch]   $CheckOnly
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot

$extensionFile = Join-Path $repoRoot 'muonium-common\src\main\java\com\muoniumplayer\core\MuoniumPlayerExtension.java'

# gradle.properties / 源码 / 测试三个落点。现代八树使用同一组路径与模式，模式带锚定组，
# 只吃版本号本身，别的一个字节不动。
$perTreeSpots = @(
    @{ Name = 'gradle.properties';
       Rel  = 'gradle.properties';
       Pattern = '(?m)^mod_version=\d+\.\d+\.\d+(?=\r?$)';
       Replacement = { param($v) "mod_version=$v" } },
    @{ Name = 'MuoniumPlayerClient.MOD_VERSION';
       Rel  = 'src\main\java\com\muoniumplayer\MuoniumPlayerClient.java';
       Pattern = 'public static final String MOD_VERSION = "\d+\.\d+\.\d+";';
       Replacement = { param($v) "public static final String MOD_VERSION = `"$v`";" } },
    @{ Name = 'UpdateCheckStaticTest.MOD_VERSION';
       Rel  = 'src\test\java\com\muoniumplayer\core\update\UpdateCheckStaticTest.java';
       Pattern = 'private static final String MOD_VERSION = "\d+\.\d+\.\d+";';
       Replacement = { param($v) "private static final String MOD_VERSION = `"$v`";" } }
)

function Get-VersionSpots([string] $Tree) {
    if ($Tree -ne '1.7.10-lwjgl3ify') { return $perTreeSpots }
    $client = $perTreeSpots[1].Clone()
    $client.Rel = 'client\' + $client.Rel
    $extension = @{
        Name = 'MuoniumPlayerExtension.VERSION'
        Rel = 'client\src\main\java\com\muoniumplayer\core\MuoniumPlayerExtension.java'
        Pattern = 'public static final String VERSION = "\d+\.\d+\.\d+";'
        Replacement = { param($v) 'public static final String VERSION = "' + $v + '";' }
    }
    return $perTreeSpots[0], $client, $extension
}

function Read-TextPreserving([string] $Path) {
    # ReadAllText 自动识别 BOM；把「有没有 BOM」记下来，写回时原样保留。
    $bytes = [System.IO.File]::ReadAllBytes($Path)
    $script:hadBom = ($bytes.Length -ge 3 -and $bytes[0] -eq 0xEF -and $bytes[1] -eq 0xBB -and $bytes[2] -eq 0xBF)
    return [System.IO.File]::ReadAllText($Path)
}

function Write-TextPreserving([string] $Path, [string] $Text) {
    # 默认源文件都是 UTF-8 无 BOM；如果原本带 BOM 就照旧带上。
    $enc = New-Object System.Text.UTF8Encoding $script:hadBom
    [System.IO.File]::WriteAllText($Path, $Text, $enc)
}

function Get-CurrentVersion([string] $Path, [string] $Pattern, [string] $Label) {
    if (-not (Test-Path -LiteralPath $Path)) { throw "文件不存在（$Label）：$Path" }
    $text = Read-TextPreserving $Path
    $m = [regex]::Match($text, $Pattern)
    if (-not $m.Success) { throw "模式没匹配上（$Label）：$Path" }
    return [regex]::Match($m.Value, '\d+\.\d+\.\d+').Value
}

# ---------- 盘点模式 ----------
if ($CheckOnly) {
    Write-Host ""
    Write-Host "MuoniumPlayer 版本号盘点（MC 根目录为 $repoRoot）"
    Write-Host ""
    foreach ($tree in $Trees) {
        $base = Join-Path $repoRoot $tree
        $values = foreach ($spot in (Get-VersionSpots $tree)) {
            $value = Get-CurrentVersion (Join-Path $base $spot.Rel) $spot.Pattern "$tree/$($spot.Name)"
            [pscustomobject]@{ Name = $spot.Name; Value = $value }
        }
        $ok = @($values.Value | Sort-Object -Unique).Count -eq 1
        $mark = if ($ok) { 'OK ' } else { '!!!' }
        $summary = ($values | ForEach-Object { "$($_.Name)=$($_.Value)" }) -join '  '
        Write-Host "  [$mark] $tree  $summary" -ForegroundColor $(if ($ok) { 'Gray' } else { 'Red' })
    }
    if (Test-Path -LiteralPath $extensionFile) {
        $ev = Get-CurrentVersion $extensionFile 'public static final String VERSION = "\d+\.\d+\.\d+";' 'Extension'
        Write-Host ("  [   ] (共享) MuoniumPlayerExtension.VERSION = {0}" -f $ev)
    }
    # 版本号散落检查：共享层里凡是以字面量出现的 X.Y.Z 都要报出来。
    # 首启引导的欢迎页曾经把「MINECRAFT MUSIC CLIENT · 1.9.2」写死在小标里，
    # 四轮发版都没人发现 —— 玩家打开游戏第一眼看到的就是一个两年前的版本号。
    # 只报不改（改了会撞到注释里的历史版本、第三方 UA 之类），让每次盘点看得见。
    #
    # 扫的是 screens/ 这一层而不是整个共享层：UA 串、SVG path、Skija 包版本、汽水后端包名
    # 里全是 X.Y.Z，那是它们自己的版本号，不该跟着 mod 版本走 —— 全库扫一遍 85 条真命中
    # 都会被噪音埋掉。screens/ 是玩家直接看见的那一层，这里出现版本号才算可疑。
    $uiRoot = Join-Path $repoRoot 'muonium-common\src\main\java\com\muoniumplayer\core\screens'
    if (Test-Path -LiteralPath $uiRoot) {
        $stray = Get-ChildItem -Path $uiRoot -Recurse -Filter *.java |
            Select-String -Pattern '"[^"]*\d+\.\d+\.\d+[^"]*"' |
            Where-Object {
                $_.Line -notmatch '^\s*(//|\*|/\*)' -and      # 注释里引历史版本是正常的
                $_.Line -notmatch '\d+\.\d+\.\d+\.\d+'          # 四段是 IP / UA 里的版本，不是 mod 版本
            }
        if ($stray) {
            Write-Host ""
            Write-Host "  UI 层还有这些字面量版本号（是不是该改读 MuoniumPlayerExtension.VERSION？）" -ForegroundColor Yellow
            foreach ($hit in $stray) {
                $rel = $hit.Path.Substring($repoRoot.Length).TrimStart('\')
                Write-Host ("    {0}:{1}  {2}" -f $rel, $hit.LineNumber, $hit.Line.Trim())
            }
        }
    }
    Write-Host ""
    return
}

# ---------- 执行模式 ----------
if (-not $Version) { throw '必须传 -Version X.Y.Z（盘点用 -CheckOnly）' }
if ($Version -notmatch '^\d+\.\d+\.\d+$') {
    throw "版本号必须是 X.Y.Z 纯数字三段，收到：'$Version'（发布号不许带预发布标记，见 UpdateCheckStaticTest）"
}

# 少于五树时共享 Extension 默认不动；至少五树时跟着同步，除非显式给了别的值。
# （曾经硬编码 -eq 5，七树化之后全树 bump 会静默漏掉 Extension —— 改按规模判断。）
$effectiveExt = $ExtensionVersion
if (-not $effectiveExt -and $Trees.Count -ge 5) { $effectiveExt = $Version }

$changed = New-Object System.Collections.Generic.List[string]
foreach ($tree in $Trees) {
    $base = Join-Path $repoRoot $tree
    if (-not (Test-Path -LiteralPath $base)) { throw "版本目录不存在：$base" }
    foreach ($spot in (Get-VersionSpots $tree)) {
        $path = Join-Path $base $spot.Rel
        $text = Read-TextPreserving $path
        $new  = [regex]::Replace($text, $spot.Pattern, (& $spot.Replacement $Version))
        if ($new -eq $text) {
            # 没变化：要么已经是目标值（幂等重跑），要么模式失效。用当前值匹配区分这两种情况。
            $current = [regex]::Match($text, $spot.Pattern)
            if ($current.Success -and $current.Value.Contains($Version)) { continue }
            throw "$($spot.Name) 替换后无变化且当前值不是 $Version —— 模式与源文件不符？：$path"
        }
        Write-TextPreserving $path $new
        $changed.Add("$tree\$($spot.Rel)")
    }
    Write-Host "[$tree] 三处已同步 -> $Version"
}

if ($effectiveExt) {
    $text = Read-TextPreserving $extensionFile
    $current = [regex]::Match($text, 'public static final String VERSION = "(\d+\.\d+\.\d+)";')
    if (-not $current.Success) { throw "MuoniumPlayerExtension.VERSION 模式没匹配上：$extensionFile" }
    if ($current.Groups[1].Value -ne $effectiveExt) {
        $new = [regex]::Replace($text, 'public static final String VERSION = "\d+\.\d+\.\d+";', "public static final String VERSION = `"$effectiveExt`";")
        Write-TextPreserving $extensionFile $new
        $changed.Add('muonium-common\...\MuoniumPlayerExtension.java')
        Write-Host "[共享] MuoniumPlayerExtension.VERSION -> $effectiveExt"
    } else {
        Write-Host "[共享] MuoniumPlayerExtension.VERSION 已是 $effectiveExt，跳过"
    }
}

Write-Host ""
Write-Host ("完成：{0} 个文件被改。" -f $changed.Count)
foreach ($c in $changed) { Write-Host "  $c" }
Write-Host ""
Write-Host "发版别忘了仓库外的两步："
Write-Host "  1. MuoniumPlayer-updates 仓库的 update.json（UpdateChecker 的远端真源）"
Write-Host "  2. 提交建议：chore(release): MuoniumPlayer -> $Version"
