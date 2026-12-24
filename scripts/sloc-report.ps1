#Requires -Version 7.0
<#
.SYNOPSIS
    统计仓库的有效代码行（SLOC），用于 slim-code-30 变更的度量口径。

.DESCRIPTION
    口径（固定，不要随便改）：
      - 只统计 .java / .vue / .ts
      - 只统计 src/main（Java）与 echannel-agent-web/src（前端）
      - 剔除空行、块注释 /* */、行注释 //（.vue 只剔块注释，模板与 script 都算代码）
      - 剔除 src/test、node_modules、target、dist、.git 等目录
      - 不统计 SQL、YAML、Markdown、HTML 文档、openspec 规划产物

    输出：按模块的主代码 / 测试代码 / 合计，以及全仓主代码总数。

.PARAMETER Json
    以 JSON 输出，便于脚本化比较。

.EXAMPLE
    pwsh -File scripts/sloc-report.ps1
#>
[CmdletBinding()]
param(
    [switch]$Json
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$excludeDir = '\\(node_modules|target|dist|\.git|\.idea|logs|openspec|docs|\.ai-collab|\.playwright-mcp|\.workbuddy|\.claude|build_report)\\'

function Get-Sloc {
    param([string]$Path)

    $ext = [IO.Path]::GetExtension($Path).ToLowerInvariant()
    $stripLineComment = $ext -in '.java', '.ts'
    $inBlock = $false
    $count = 0

    foreach ($raw in [IO.File]::ReadLines($Path)) {
        $line = $raw

        if ($inBlock) {
            $end = $line.IndexOf('*/')
            if ($end -lt 0) { continue }
            $line = $line.Substring($end + 2)
            $inBlock = $false
        }

        if ($ext -in '.java', '.ts', '.vue') {
            $line = $line -replace '/\*.*?\*/', ''
            $start = $line.IndexOf('/*')
            if ($start -ge 0) {
                $line = $line.Substring(0, $start)
                $inBlock = $true
            }
            if ($stripLineComment) {
                $idx = $line.IndexOf('//')
                if ($idx -ge 0) { $line = $line.Substring(0, $idx) }
            }
        }

        if ($line.Trim().Length -gt 0) { $count++ }
    }

    return $count
}

$files = Get-ChildItem -LiteralPath $root -Recurse -File |
    Where-Object {
        $_.Extension -in '.java', '.vue', '.ts' -and
        $_.FullName -notmatch $excludeDir -and
        $_.FullName -match '\\src\\'
    }

$rows = foreach ($f in $files) {
    $rel = $f.FullName.Substring($root.Length + 1)
    $parts = $rel -split '\\'
    $module = $parts[0]
    if ($module -notlike 'echannel-agent-*') { continue }

    $kind = if ($rel -match '\\src\\test\\') { 'Test' }
            elseif ($rel -match '\\src\\main\\') { 'Main' }
            elseif ($module -eq 'echannel-agent-web') { 'Main' }
            else { 'Other' }

    [pscustomobject]@{
        Module = $module
        Kind   = $kind
        Sloc   = Get-Sloc -Path $f.FullName
    }
}

$summary = $rows | Group-Object Module | ForEach-Object {
    $main = ($_.Group | Where-Object Kind -eq 'Main' | Measure-Object Sloc -Sum).Sum
    $test = ($_.Group | Where-Object Kind -eq 'Test' | Measure-Object Sloc -Sum).Sum
    [pscustomobject]@{
        Module = $_.Name
        Main   = [int]$main
        Test   = [int]$test
        Total  = [int]($main + $test)
    }
} | Sort-Object Main -Descending

$mainTotal = ($summary | Measure-Object Main -Sum).Sum
$testTotal = ($summary | Measure-Object Test -Sum).Sum

if ($Json) {
    [pscustomobject]@{
        mainTotal = [int]$mainTotal
        testTotal = [int]$testTotal
        modules   = $summary
    } | ConvertTo-Json -Depth 4
    return
}

$summary | Format-Table -AutoSize
"主代码合计: {0}" -f $mainTotal
"测试代码合计: {0}" -f $testTotal
"含测试合计: {0}" -f ($mainTotal + $testTotal)
