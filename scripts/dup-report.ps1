#Requires -Version 7.0
<#
重复代码块普查：找出 8 行以上、跨文件重复的代码块（忽略空白差异），用于判断"还剩多少真冗余"。

口径：
- 只扫各模块 src 下的 .java / .ts / .vue 文件；
- 跳过空行、纯括号/花括号行、import/package、单行注释（不跳过块注释内部，可能出现误报，人工复核）；
- 窗口 = 8 行连续有效行，归一化（去首尾空白、压缩空格）后拼接取 SHA256；
- 同一哈希出现在 2 个及以上不同位置即计为重复，按"首现位置"归组；
- 只输出重复行数合计 ≥ 16 的行组，避免噪声。

用法：pwsh -NoProfile -File scripts\dup-report.ps1 [-MinWindow 8] [-Top 30]
#>
[CmdletBinding()]
param(
    [int]$MinWindow = 8,
    [int]$Top = 30
)

$root = Split-Path -Parent $PSScriptRoot
$exts = @('.java', '.ts', '.vue')
$skip = '^\s*(import |package |[{}()\[\];,]*\s*$)'

$files = Get-ChildItem -Path $root -Recurse -File |
    Where-Object { $exts -contains $_.Extension -and $_.FullName -match '\\src\\' -and $_.FullName -notmatch '\\(target|node_modules|dist)\\' }

$index = @{}
foreach ($f in $files) {
    $rel = $f.FullName.Substring($root.Length + 1)
    $lines = @()
    $no = 0
    foreach ($l in [IO.File]::ReadLines($f.FullName)) {
        $no++
        if ($l -match $skip) { continue }
        if ($l -match '^\s*//') { continue }
        $norm = ($l.Trim() -replace '\s+', ' ')
        $lines += [pscustomobject]@{ No = $no; Norm = $norm }
    }
    if ($lines.Count -lt $MinWindow) { continue }
    for ($i = 0; $i -le $lines.Count - $MinWindow; $i++) {
        $window = ($lines[$i..($i + $MinWindow - 1)] | ForEach-Object { $_.Norm }) -join "`n"
        $h = (Get-FileHash -InputStream ([IO.MemoryStream]::new([Text.Encoding]::UTF8.GetBytes($window))) -Algorithm SHA256).Hash
        if (-not $index.ContainsKey($h)) { $index[$h] = @() }
        $index[$h] += [pscustomobject]@{ File = $rel; Line = $lines[$i].No; Text = $window }
    }
}

$groups = @{}
foreach ($h in $index.Keys) {
    $hits = $index[$h]
    $places = ($hits | ForEach-Object { "$($_.File):$($_.Line)" } | Sort-Object -Unique)
    if ($places.Count -lt 2) { continue }
    $key = $places -join ' | '
    if (-not $groups.ContainsKey($key)) { $groups[$key] = $hits[0] }
}

$rows = $groups.GetEnumerator() | ForEach-Object {
    [pscustomobject]@{
        Places = $_.Key
        Lines = $MinWindow
        Snip = ($_.Value.Text -split "`n" | Select-Object -First 2) -join ' / '
    }
} | Sort-Object { ($_.Places -split ' \| ').Count } -Descending

"窗口=$MinWindow 行；跨文件重复块数=$($rows.Count)"
$rows | Select-Object -First $Top | Format-Table -AutoSize -Wrap
