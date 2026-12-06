# =============================================================================
#  check-dev-env.ps1 —— 开发环境自检（磁盘 / TEMP 泄漏 / 残留进程）
#
#  背景：headless Edge 的临时 profile（%TEMP%\dendrite-check-…）曾经累计 218 个 /
#  33 GB，把 C 盘写满导致构建与下载报 ENOSPC。本脚本只做**只读检查 + 提示**，
#  不清理任何东西；要清理用 scripts/clean-edge-sessions.ps1。
#
#  检查项：
#    1. 工作区所在磁盘剩余空间（默认 < 5 GB 告警）；
#    2. %TEMP%\dendrite-* 临时 profile 总量（默认 > 2 GB 告警）与数量；
#    3. 本项目遗留的 headless Edge 进程（只统计 --user-data-dir 在 %TEMP% 下的）；
#    4. 本项目遗留的 node 工具进程（serve-dist / ui-check / capture，>10 分钟告警）；
#    5. 内存可用量；Edge 版本与 Crashpad 崩溃转储数量（取证用信息）。
#
#  用法：
#    pwsh -File scripts/check-dev-env.ps1                 # 人读输出
#    pwsh -File scripts/check-dev-env.ps1 -Json           # 机器可读（给 CI / agent）
#    pwsh -File scripts/check-dev-env.ps1 -MinFreeGB 8 -MaxProfileMB 1024
#
#  退出码：0 = 无告警；1 = 有告警（磁盘/TEMP 泄漏/残留进程）；2 = 脚本自身出错。
# =============================================================================

#Requires -Version 5.1
[CmdletBinding()]
param(
    [double]$MinFreeGB = 5,
    [double]$MaxProfileMB = 2048,
    [int]$MaxProfileCount = 30,
    [int]$StaleNodeMinutes = 10,
    [switch]$Json
)

$ErrorActionPreference = 'Stop'

function Get-UserDataDir([string]$commandLine) {
    if ([string]::IsNullOrWhiteSpace($commandLine)) { return $null }
    $match = [regex]::Match($commandLine, '(?i)--user-data-dir=(?:"(?<q>[^"]+)"|(?<u>[^\s"]+))')
    if (-not $match.Success) { return $null }
    if ($match.Groups['q'].Success -and $match.Groups['q'].Value) { return $match.Groups['q'].Value }
    if ($match.Groups['u'].Success -and $match.Groups['u'].Value) { return $match.Groups['u'].Value }
    return $null
}

function Format-SizeMb([double]$bytes) {
    if ($bytes -ge 1GB) { return ("{0:N2} GB" -f ($bytes / 1GB)) }
    return ("{0:N1} MB" -f ($bytes / 1MB))
}

$warnings = New-Object System.Collections.Generic.List[string]
$checks = New-Object System.Collections.Generic.List[object]

try {
    # -----------------------------------------------------------------------
    #  0) 基本信息
    # -----------------------------------------------------------------------
    $workspace = (Get-Location).Path
    $tempRoot = [System.IO.Path]::GetFullPath($env:TEMP).TrimEnd('\')
    $driveLetter = (Split-Path -Qualifier $workspace).TrimEnd(':')
    if (-not $driveLetter) { $driveLetter = 'C' }
    $drive = Get-PSDrive -Name $driveLetter -ErrorAction SilentlyContinue
    $freeBytes = if ($drive -and $null -ne $drive.Free) { [double]$drive.Free } else { 0 }
    $freeGB = [math]::Round($freeBytes / 1GB, 2)

    # -----------------------------------------------------------------------
    #  1) 磁盘剩余空间
    # -----------------------------------------------------------------------
    $diskOk = $freeBytes -ge ($MinFreeGB * 1GB)
    if (-not $diskOk) {
        $warnings.Add("${driveLetter}: 剩余 $freeGB GB < 阈值 $MinFreeGB GB——先清理 %TEMP%\\dendrite-* profile 再构建/下载。")
    }
    $checks.Add([pscustomobject]@{
        name = 'disk_free'; ok = $diskOk; value = "$driveLetter`: $freeGB GB"; threshold = ">= $MinFreeGB GB"
    })

    # -----------------------------------------------------------------------
    #  2) %TEMP% 下的 dendrite 临时 profile
    # -----------------------------------------------------------------------
    $profileDirs = @()
    if (Test-Path -LiteralPath $tempRoot) {
        $profileDirs = @(Get-ChildItem -LiteralPath $tempRoot -Directory -Filter 'dendrite-*' -ErrorAction SilentlyContinue)
    }
    # 只统计真正的 Chromium profile（有 Local State），避免把 serve 根目录/冒烟目录算进来。
    $profileBytes = 0.0
    $profileCount = 0
    $profileRows = @()
    foreach ($dir in $profileDirs) {
        if (-not (Test-Path -LiteralPath (Join-Path $dir.FullName 'Local State'))) { continue }
        $measure = Get-ChildItem -LiteralPath $dir.FullName -Recurse -File -ErrorAction SilentlyContinue |
            Measure-Object -Property Length -Sum
        $size = if ($measure.Sum) { [double]$measure.Sum } else { 0.0 }
        $profileBytes += $size
        $profileCount++
        $profileRows += [pscustomobject]@{ Name = $dir.Name; MB = [math]::Round($size / 1MB, 1); Modified = $dir.LastWriteTime }
    }
    $profileMB = [math]::Round($profileBytes / 1MB, 1)
    $profileOk = (($profileBytes -le ($MaxProfileMB * 1MB)) -and ($profileCount -le $MaxProfileCount))
    if ($profileCount -gt $MaxProfileCount) {
        $warnings.Add("TEMP 下 dendrite 临时 profile $profileCount 个（上限 $MaxProfileCount）——跑过多次 ui-check/capture，先执行 scripts/clean-edge-sessions.ps1 -Force。")
    }
    if ($profileBytes -gt ($MaxProfileMB * 1MB)) {
        $warnings.Add("TEMP 下 dendrite 临时 profile 合计 $profileMB MB（上限 $MaxProfileMB MB）——曾发生过 33 GB 写满磁盘的事故，先清理。")
    }
    $checks.Add([pscustomobject]@{
        name = 'temp_profiles'; ok = $profileOk; value = "$profileCount 个 / $profileMB MB"; threshold = "<= $MaxProfileCount 个 且 <= $MaxProfileMB MB"
        top = @($profileRows | Sort-Object MB -Descending | Select-Object -First 5)
    })

    # -----------------------------------------------------------------------
    #  3) 我们自己的 headless 浏览器残留
    # -----------------------------------------------------------------------
    $ourBrowser = @()
    $userBrowserMains = @()
    foreach ($name in 'msedge.exe', 'chrome.exe') {
        foreach ($proc in @(Get-CimInstance Win32_Process -Filter "Name='$name'" -ErrorAction SilentlyContinue)) {
            $cmd = [string]$proc.CommandLine
            if ([string]::IsNullOrWhiteSpace($cmd)) { continue }
            $udd = Get-UserDataDir $cmd
            $isOurs = $false
            if ($udd) {
                $full = [System.IO.Path]::GetFullPath($udd).TrimEnd('\')
                $leaf = Split-Path $full -Leaf
                $isOurs = $full.StartsWith($tempRoot + '\', [System.StringComparison]::OrdinalIgnoreCase) -and ($leaf -like 'dendrite-*')
            }
            if ($isOurs) {
                $ourBrowser += [pscustomobject]@{ PID = [int]$proc.ProcessId; UDD = $udd; Headless = ($cmd -match '(?i)--headless') }
            } elseif ($cmd -notmatch '(?i)--type=') {
                $userBrowserMains += [int]$proc.ProcessId
            }
        }
    }
    $browserOk = ($ourBrowser.Count -eq 0)
    if (-not $browserOk) {
        $warnings.Add("发现 $($ourBrowser.Count) 个本项目遗留的浏览器进程（headless / dendrite profile）——执行 scripts/clean-edge-sessions.ps1 -DryRun 查看，再 -Force 清理。")
    }
    $checks.Add([pscustomobject]@{
        name = 'our_browsers'; ok = $browserOk; value = "$($ourBrowser.Count) 个"; threshold = '== 0'
        userEdgeMainPids = $userBrowserMains
    })

    # -----------------------------------------------------------------------
    #  4) 本项目 node 工具残留（serve-dist / ui-check / capture）
    # -----------------------------------------------------------------------
    $staleNode = @()
    $nodePattern = '(?i)(scripts[\\/]+(serve-dist|ui-check)\.mjs|tools[\\/]+capture\.mjs|capture\.mjs)'
    $now = Get-Date
    foreach ($proc in @(Get-CimInstance Win32_Process -Filter "Name='node.exe'" -ErrorAction SilentlyContinue)) {
        $cmd = [string]$proc.CommandLine
        if ($cmd -notmatch $nodePattern) { continue }
        $age = [math]::Round(($now - $proc.CreationDate).TotalMinutes, 1)
        if ($age -ge $StaleNodeMinutes) {
            $staleNode += [pscustomobject]@{ PID = [int]$proc.ProcessId; AgeMinutes = $age; Cmd = $cmd }
        }
    }
    $nodeOk = ($staleNode.Count -eq 0)
    if (-not $nodeOk) {
        $warnings.Add("发现 $($staleNode.Count) 个启动超过 $StaleNodeMinutes 分钟的 node 工具进程（serve-dist/ui-check/capture）——多为无人引用的孤儿服务，确认后可 scripts/clean-edge-sessions.ps1 -Force 清理。")
    }
    $checks.Add([pscustomobject]@{
        name = 'stale_node'; ok = $nodeOk; value = "$($staleNode.Count) 个"; threshold = '== 0'
        pids = @($staleNode | ForEach-Object { $_.PID })
    })

    # -----------------------------------------------------------------------
    #  5) 内存 / Edge 版本 / Crashpad（信息项，不告警）
    # -----------------------------------------------------------------------
    $os = Get-CimInstance Win32_OperatingSystem -ErrorAction SilentlyContinue
    $freeRamGB = if ($os) { [math]::Round($os.FreePhysicalMemory / 1MB, 2) } else { $null }
    $totalRamGB = if ($os) { [math]::Round($os.TotalVisibleMemorySize / 1MB, 2) } else { $null }
    if ($null -ne $freeRamGB -and $freeRamGB -lt 2) {
        $warnings.Add("可用物理内存只有 $freeRamGB GB——headless 浏览器与构建同时跑容易触发换页/失败。")
    }

    $edgeExe = @(
        'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe',
        'C:\Program Files\Microsoft\Edge\Application\msedge.exe'
    ) | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    $edgeVersion = if ($edgeExe) { (Get-Item -LiteralPath $edgeExe).VersionInfo.ProductVersion } else { $null }
    $crashDumps = 0
    $crashpadDir = Join-Path $env:LOCALAPPDATA 'Microsoft\Edge\User Data\Crashpad\reports'
    if (Test-Path -LiteralPath $crashpadDir) {
        $crashDumps = @(Get-ChildItem -LiteralPath $crashpadDir -File -Filter '*.dmp' -ErrorAction SilentlyContinue).Count
    }
    $edgeExitType = $null
    $prefsPath = Join-Path $env:LOCALAPPDATA 'Microsoft\Edge\User Data\Default\Preferences'
    if (Test-Path -LiteralPath $prefsPath) {
        try {
            $prefs = Get-Content -LiteralPath $prefsPath -Raw -ErrorAction Stop | ConvertFrom-Json
            if ($prefs.profile) { $edgeExitType = $prefs.profile.exit_type }
        } catch { $edgeExitType = $null }
    }

    $checks.Add([pscustomobject]@{
        name = 'memory'; ok = $true; value = if ($null -ne $freeRamGB) { "$freeRamGB GB 可用 / $totalRamGB GB 总计" } else { 'n/a' }
    })
    $checks.Add([pscustomobject]@{
        name = 'edge_info'; ok = $true
        value = "版本 $edgeVersion；Crashpad 转储 $crashDumps 个；上次退出类型 $edgeExitType"
    })

    # -----------------------------------------------------------------------
    #  输出
    # -----------------------------------------------------------------------
    $hasWarning = $warnings.Count -gt 0
    if ($Json) {
        # 注意：PowerShell 7.7 里 `@(<空的 Generic List>)` 会抛 "Argument types do not
        # match"，所以这里用 .ToArray() 显式转换，别写 @($checks) / @($warnings)。
        [pscustomobject]@{
            ok = (-not $hasWarning)
            workspace = $workspace
            temp = $tempRoot
            warnings = $warnings.ToArray()
            checks = $checks.ToArray()
            generatedAt = (Get-Date).ToString('o')
        } | ConvertTo-Json -Depth 6
    } else {
        Write-Host "Dendrite 开发环境自检" -ForegroundColor White
        Write-Host "  工作区：$workspace"
        Write-Host "  TEMP  ：$tempRoot"
        Write-Host ""
        foreach ($check in $checks) {
            $mark = if ($check.ok) { '[ OK ]' } else { '[WARN]' }
            $color = if ($check.ok) { 'Green' } else { 'Yellow' }
            Write-Host ("  {0} {1,-16} {2}" -f $mark, $check.name, $check.value) -ForegroundColor $color
            if ($check.name -eq 'temp_profiles' -and $check.top -and $check.top.Count -gt 0) {
                foreach ($row in $check.top) {
                    Write-Host ("         · {0}  {1} MB  {2}" -f $row.Name, $row.MB, $row.Modified.ToString('MM-dd HH:mm'))
                }
            }
        }
        Write-Host ""
        if ($hasWarning) {
            Write-Host "告警（$($warnings.Count) 条）：" -ForegroundColor Yellow
            foreach ($warning in $warnings) { Write-Host "  ! $warning" -ForegroundColor Yellow }
            Write-Host ""
            Write-Host "清理（先看 DryRun，再执行）：" -ForegroundColor Yellow
            Write-Host "  pwsh -File scripts/clean-edge-sessions.ps1" -ForegroundColor Yellow
            Write-Host "  pwsh -File scripts/clean-edge-sessions.ps1 -Force" -ForegroundColor Yellow
        } else {
            Write-Host "环境正常：磁盘、TEMP profile、残留进程都在阈值内。" -ForegroundColor Green
        }
    }
    exit $(if ($hasWarning) { 1 } else { 0 })
} catch {
    $stack = $_.ScriptStackTrace
    if ($Json) {
        [pscustomobject]@{ ok = $false; error = $_.Exception.Message; stack = $stack } | ConvertTo-Json
    } else {
        Write-Error "check-dev-env 失败：$($_.Exception.Message)"
        Write-Verbose $stack
    }
    exit 2
}
