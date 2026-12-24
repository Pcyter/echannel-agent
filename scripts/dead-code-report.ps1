#Requires -Version 7.0
<#
零引用代码普查（Java）：只报"可判定为死代码"的三类，误报由人工复核。

口径：
1) 未使用 import：import a.b.C; 之后，文件正文里除该 import 行外不再出现标识符 C（含 C<、C.、C( 等）。
2) 未使用 private 方法：`private [static] 返回类型 名(` 声明，除声明外全文（含测试）不再出现 `名(`。
3) 未使用 private 字段：`private [static] [final]` 字段声明，除声明外全文不再出现该标识符。

排除：注解驱动回调（@Override/@ExceptionHandler/@Scheduled/@PostConstruct/@PreDestroy/@Bean/@EventListener/@GetMapping/@PostMapping/@RequestMapping）、构造函数、record 组件。
用法：pwsh -NoProfile -File scripts/dead-code-report.ps1 [-Root 路径]
#>
[CmdletBinding()]
param(
    [string]$Root
)

if (-not $Root) { $Root = Split-Path -Parent $PSScriptRoot }

$files = Get-ChildItem -Path $Root -Recurse -File -Filter *.java |
    Where-Object { $_.FullName -notmatch '\\(target|node_modules|dist)\\' }

$texts = @{}
foreach ($f in $files) { $texts[$f.FullName] = [IO.File]::ReadAllText($f.FullName) }
$all = ($texts.Values -join "`n")

$rows = @()

function Occurrences([string]$text, [string]$pattern) {
    return ([regex]::Matches($text, $pattern)).Count
}

foreach ($kv in $texts.GetEnumerator()) {
    $rel = $kv.Key.Substring($Root.Length + 1)
    if ($rel -match '\\src\\test\\') { continue }
    $text = $kv.Value
    $lines = $text -split "`r?`n"
    $clsName = [IO.Path]::GetFileNameWithoutExtension($kv.Key)

    # 1) 未使用 import
    foreach ($m in [regex]::Matches($text, '(?m)^import\s+(?:static\s+)?([\w\.]+);')) {
        $sym = $m.Groups[1].Value.Split('.')[-1]
        if ($sym -eq '*') { continue }
        $body = $text.Remove($m.Index, $m.Length)
        if ((Occurrences $body ('\b' + [regex]::Escape($sym) + '\b')) -eq 0) {
            $rows += [pscustomobject]@{ Kind = 'IMPORT'; Where = $rel; Name = $sym }
        }
    }

    for ($i = 0; $i -lt $lines.Count; $i++) {
        $line = $lines[$i]

        # 2) 未使用 private 方法
        if ($line -match '^\s+private\s+(?:static\s+)?(?:final\s+)?(?:synchronized\s+)?[\w<>\[\],\s\.]+\s+(\w+)\s*\(') {
            $name = $Matches[1]
            if ($name -eq $clsName) { continue }
            $window = ($lines[[Math]::Max(0, $i - 3)..$i] -join ' ')
            if ($window -match '@(Override|ExceptionHandler|Scheduled|PostConstruct|PreDestroy|Bean|EventListener|GetMapping|PostMapping|RequestMapping)') { continue }
            if ((Occurrences $all ('\b' + [regex]::Escape($name) + '\s*\(')) -gt 1) { continue }
            $rows += [pscustomobject]@{ Kind = 'METHOD'; Where = ("${rel}:{0}" -f ($i + 1)); Name = $name }
            continue
        }

        # 3) 未使用 private 字段
        if ($line -match '^\s+private\s+(?:static\s+)?(?:final\s+)?[\w<>\[\],\s\.]+\s+(\w+)\s*(?:=|;)') {
            $name = $Matches[1]
            if ((Occurrences $all ('\b' + [regex]::Escape($name) + '\b')) -gt 1) { continue }
            $rows += [pscustomobject]@{ Kind = 'FIELD'; Where = ("${rel}:{0}" -f ($i + 1)); Name = $name }
        }
    }
}

"零引用候选合计: $($rows.Count)"
$rows | Sort-Object Kind, Where | Format-Table -AutoSize
