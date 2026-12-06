# =============================================================================
#  clean-edge-sessions.ps1 —— 只清理「本项目自产」的 Edge / node 残留
#
#  ⚠️ 红线：**绝对不要**用 `Get-Process msedge | Stop-Process -Force` 或
#     `taskkill /f /im msedge.exe` 这类**按进程名全局杀**的命令。
#     用户自己的 Edge 和我们的 headless Edge 同名，全局杀会把用户浏览器一起杀掉，
#     表现就是「Edge 标签页全部关闭、后台还残留 crashpad/gpu 进程」。
#     背景与取证见 docs/design/EDGE-STABILITY.md。
#
#  判定规则（全部按命令行精确匹配，不看进程名）：
#    Edge/Chrome 进程：仅当 `--user-data-dir` 位于 %TEMP% 下、且目录名以
#      `dendrite-` 开头（如 dendrite-check-1730…、dendrite-m8-final-…）时，
#      才视为「我们启动的浏览器」，整棵进程树按 PID 结束。
#      用户正常 Edge（默认 user-data-dir，无 --user-data-dir 参数）永不触碰，
#      脚本会显式列出它们作为「受保护」。
#    node 进程：命令行含 scripts/serve-dist.mjs、scripts/ui-check.mjs 或
#      …/tools/capture.mjs，且启动超过 -MinNodeAgeMinutes（默认 10 分钟）才结束。
#    临时 profile 目录：%TEMP%\dendrite-* 且是 Chromium profile（含 Local State）、
#      未被存活浏览器占用、超过 -ProfileMinAgeMinutes（默认 15 分钟）才删。
#
#  用法：
#    pwsh -File scripts/clean-edge-sessions.ps1                 # 默认 DryRun：只打印将清理什么
#    pwsh -File scripts/clean-edge-sessions.ps1 -Force          # 真正执行
#    pwsh -File scripts/clean-edge-sessions.ps1 -Force -SkipNode -SkipProfiles
#    pwsh -File scripts/clean-edge-sessions.ps1 -Force -SkipBrowsers   # 只删过期 profile，不结束任何进程
#
#  退出码：0 = 正常（含 DryRun）；1 = 有清理项执行失败。
# =============================================================================

#Requires -Version 5.1
[CmdletBinding()]
param(
    # 默认 DryRun；加 -Force 才真的结束进程/删目录。
    [switch]$Force,

    # 跳过 node 残留清理（调试时只想清浏览器用）。
    [switch]$SkipNode,

    # 跳过临时 profile 目录清理。
    [switch]$SkipProfiles,

    # 跳过浏览器进程清理（只想删过期 profile / 只想清 node 时用；仍会统计受保护的进程）。
    [switch]$SkipBrowsers,

    # node 残留至少存活多少分钟才清理（防止杀掉正在跑的 serve-dist / ui-check）。
    [int]$MinNodeAgeMinutes = 10,

    # 临时 profile 目录至少「闲置」多少分钟才删除（按 LastWriteTime）。
    [int]$ProfileMinAgeMinutes = 15,

    # 兜底开关：把「--headless 且 user-data-dir 在 %TEMP% 下」的浏览器也算作我们的
    # （默认关闭；本项目的工具都会用 dendrite- 前缀的 profile，不需要它）。
    [switch]$IncludeAnyTempHeadless,

    # 只处理 profile 路径含此子串（不区分大小写）的项。用于安全自测 / 只清单个运行：
    #   -OnlyProfile cleanup-selftest
    [string]$OnlyProfile = '',

    # 只输出，不打印帮助性提示（给脚本调用方用）。
    [switch]$Quiet
)

$ErrorActionPreference = 'Continue'

# ---------------------------------------------------------------------------
#  小工具
# ---------------------------------------------------------------------------
function Write-Section([string]$text) {
    if ($Quiet) { return }
    Write-Host ""
    Write-Host "== $text ==" -ForegroundColor Cyan
}

function Format-SizeMb([double]$bytes) {
    if ($bytes -ge 1GB) { return ("{0:N2} GB" -f ($bytes / 1GB)) }
    return ("{0:N1} MB" -f ($bytes / 1MB))
}

function Get-UserDataDir([string]$commandLine) {
    if ([string]::IsNullOrWhiteSpace($commandLine)) { return $null }
    $match = [regex]::Match($commandLine, '(?i)--user-data-dir=(?:"(?<q>[^"]+)"|(?<u>[^\s"]+))')
    if (-not $match.Success) { return $null }
    if ($match.Groups['q'].Success -and $match.Groups['q'].Value) { return $match.Groups['q'].Value }
    if ($match.Groups['u'].Success -and $match.Groups['u'].Value) { return $match.Groups['u'].Value }
    return $null
}

function Get-NormalizedDir([string]$path) {
    if ([string]::IsNullOrWhiteSpace($path)) { return $null }
    try {
        return [System.IO.Path]::GetFullPath($path.Trim('"')).TrimEnd('\')
    } catch {
        return $null
    }
}

function Test-OurBrowser([string]$commandLine) {
    <#
      这是唯一允许「结束浏览器进程」的判定入口。
      必须同时满足：
        1. 显式 --user-data-dir；
        2. 该目录在 %TEMP% 之下；
        3. 目录名（叶子）以 dendrite- 开头（本项目所有测试/截图工具都用这个前缀）。
      用户的日常 Edge 不带 --user-data-dir（用默认 profile），第一条就不满足。
    #>
    $udd = Get-UserDataDir $commandLine
    if (-not $udd) { return $false }
    $full = Get-NormalizedDir $udd
    $temp = Get-NormalizedDir $env:TEMP
    if (-not $full -or -not $temp) { return $false }
    if (-not $full.StartsWith($temp + '\', [System.StringComparison]::OrdinalIgnoreCase)) { return $false }
    $leaf = Split-Path $full -Leaf
    return ($leaf -like 'dendrite-*')
}

function Test-OnlyProfileMatch([string]$userDataDir) {
    if ([string]::IsNullOrWhiteSpace($OnlyProfile)) { return $true }
    if ([string]::IsNullOrWhiteSpace($userDataDir)) { return $false }
    return ($userDataDir.IndexOf($OnlyProfile, [System.StringComparison]::OrdinalIgnoreCase) -ge 0)
}

function Test-TempHeadless([string]$commandLine) {
    if ($IncludeAnyTempHeadless.IsPresent -eq $false) { return $false }
    if ($commandLine -notmatch '(?i)--headless') { return $false }
    $udd = Get-UserDataDir $commandLine
    if (-not $udd) { return $false }
    $full = Get-NormalizedDir $udd
    $temp = Get-NormalizedDir $env:TEMP
    return (($full -and $temp) -and $full.StartsWith($temp + '\', [System.StringComparison]::OrdinalIgnoreCase))
}

function Test-PidStillMatches([int]$processId, [scriptblock]$predicate) {
    <#
      杀之前再核一次命令行：防止 PID 复用（上一次查询到的 PID 已经退出、被别的进程占掉）。
    #>
    $proc = Get-CimInstance Win32_Process -Filter "ProcessId=$processId" -ErrorAction SilentlyContinue
    if (-not $proc) { return $false }
    $cmd = [string]$proc.CommandLine
    if ([string]::IsNullOrWhiteSpace($cmd)) { return $false }
    return [bool](& $predicate $cmd)
}

$killedEdge = 0
$killedNode = 0
$removedProfiles = 0
$freedBytes = 0.0
$failures = New-Object System.Collections.Generic.List[string]

$tempRoot = Get-NormalizedDir $env:TEMP
$modeText = if ($Force) { '执行模式（-Force）' } else { 'DryRun（只打印，不修改任何东西；加 -Force 才执行）' }
if (-not $Quiet) {
    Write-Host "clean-edge-sessions —— 只清本项目产生的 Edge / node 残留" -ForegroundColor White
    Write-Host "TEMP = $tempRoot"
    Write-Host "模式 = $modeText" -ForegroundColor $(if ($Force) { 'Yellow' } else { 'DarkGray' })
}

# ---------------------------------------------------------------------------
#  1) 浏览器进程：区分「我们的」与「用户的」
# ---------------------------------------------------------------------------
Write-Section '浏览器进程（Edge / Chrome）'
$browserProcs = @()
foreach ($name in 'msedge.exe', 'chrome.exe') {
    $browserProcs += @(Get-CimInstance Win32_Process -Filter "Name='$name'" -ErrorAction SilentlyContinue)
}

$ourPids = New-Object System.Collections.Generic.HashSet[int]
$ourRows = @()
$skippedRows = @()
$protectedRows = @()
foreach ($proc in $browserProcs) {
    $cmd = [string]$proc.CommandLine
    if ([string]::IsNullOrWhiteSpace($cmd)) { continue }
    $isOurBrowser = (Test-OurBrowser $cmd) -or (Test-TempHeadless $cmd)
    $isOurs = $isOurBrowser -and (Test-OnlyProfileMatch (Get-UserDataDir $cmd))
    $row = [pscustomobject]@{
        PID      = [int]$proc.ProcessId
        PPID     = [int]$proc.ParentProcessId
        IsOurs   = $isOurs
        IsOurBrowser = $isOurBrowser
        IsChild  = ($cmd -match '(?i)--type=')
        Headless = ($cmd -match '(?i)--headless')
        UDD      = Get-UserDataDir $cmd
        Started  = $proc.CreationDate
        Cmd      = $cmd
    }
    if ($isOurs) {
        [void]$ourPids.Add($row.PID)
        $ourRows += $row
    } elseif ($isOurBrowser) {
        $skippedRows += $row
    } else {
        $protectedRows += $row
    }
}

$protectedMains = @($protectedRows | Where-Object { -not $_.IsChild })
$ourMains = @($ourRows | Where-Object { -not $_.IsChild })
$ourHeadless = @($ourRows | Where-Object { $_.Headless })

if ($ourRows.Count -eq 0) {
    Write-Host "没有发现本项目产生的浏览器进程。" -ForegroundColor Green
} else {
    Write-Host ("发现我们的浏览器进程 {0} 个（主进程 {1}，headless {2}）：" -f $ourRows.Count, $ourMains.Count, $ourHeadless.Count) -ForegroundColor Yellow
    $ourRows |
        Sort-Object Started |
        Select-Object PID, PPID,
            @{ n = '类型'; e = { if ($_.Headless) { 'headless' } elseif ($_.IsChild) { 'child' } else { 'main' } } },
            @{ n = '启动'; e = { $_.Started.ToString('HH:mm:ss') } },
            @{ n = 'Profile'; e = { $_.UDD } } |
        Format-Table -AutoSize | Out-String -Width 220 | Write-Host
}

if ($skippedRows.Count -gt 0) {
    Write-Host ("本次未处理（-OnlyProfile '$OnlyProfile' 之外的）本项目浏览器进程 {0} 个：{1}" -f
        $skippedRows.Count, (($skippedRows | ForEach-Object { "PID $($_.PID)" }) -join ', ')) -ForegroundColor DarkGray
}
Write-Host ("受保护（用户正常 Edge，不碰）主进程 {0} 个：{1}" -f $protectedMains.Count,
    (($protectedMains | ForEach-Object { "PID $($_.PID)" }) -join ', ')) -ForegroundColor Green

# 只结束「主进程」的整棵树；父进程已消失的孤儿子进程后面兜底按 PID 清。
    $roots = @($ourMains | Where-Object { $ourPids.Contains($_.PPID) -eq $false })
if ($roots.Count -eq 0) { $roots = @($ourRows) }

if ($Force -and -not $SkipBrowsers) {
    foreach ($root in $roots) {
        if (-not (Test-PidStillMatches $root.PID { param($c) ((Test-OurBrowser $c) -or (Test-TempHeadless $c)) -and (Test-OnlyProfileMatch (Get-UserDataDir $c)) })) {
            Write-Host "  跳过 PID $($root.PID)：进程已退出或命令行已变化" -ForegroundColor DarkGray
            continue
        }
        & taskkill.exe /PID $root.PID /T /F 2>&1 | Out-Null
        if ($LASTEXITCODE -eq 0) { $killedEdge++ }
    }
    Start-Sleep -Milliseconds 700
    # 兜底：整树杀之后仍残留的孤儿子进程（父进程早已不在，/T 找不到它们）
    $remaining = @(Get-CimInstance Win32_Process -Filter "Name='msedge.exe' OR Name='chrome.exe'" -ErrorAction SilentlyContinue |
        Where-Object {
            $cmdLine = [string]$_.CommandLine
            ((Test-OurBrowser $cmdLine) -or (Test-TempHeadless $cmdLine)) -and (Test-OnlyProfileMatch (Get-UserDataDir $cmdLine))
        })
    foreach ($proc in $remaining) {
        $pidToKill = [int]$proc.ProcessId
        if (-not (Test-PidStillMatches $pidToKill { param($c) ((Test-OurBrowser $c) -or (Test-TempHeadless $c)) -and (Test-OnlyProfileMatch (Get-UserDataDir $c)) })) { continue }
        & taskkill.exe /PID $pidToKill /T /F 2>&1 | Out-Null
        if ($LASTEXITCODE -eq 0) { $killedEdge++ }
    }
}

# ---------------------------------------------------------------------------
#  2) node 残留：只清我们自己的工具，且必须「够老」
# ---------------------------------------------------------------------------
$nodeRows = @()
if (-not $SkipNode) {
    Write-Section 'node 残留进程'
    $now = Get-Date
    $nodePattern = '(?i)(scripts[\\/]+(serve-dist|ui-check)\.mjs|tools[\\/]+capture\.mjs|capture\.mjs)'
    $nodeProcs = @(Get-CimInstance Win32_Process -Filter "Name='node.exe'" -ErrorAction SilentlyContinue)
    foreach ($proc in $nodeProcs) {
        $cmd = [string]$proc.CommandLine
        if ($cmd -notmatch $nodePattern) { continue }
        $ageMinutes = ($now - $proc.CreationDate).TotalMinutes
        $nodeRows += [pscustomobject]@{
            PID        = [int]$proc.ProcessId
            PPID       = [int]$proc.ParentProcessId
            AgeMinutes = [math]::Round($ageMinutes, 1)
            Eligible   = ($ageMinutes -ge $MinNodeAgeMinutes)
            Started    = $proc.CreationDate
            Cmd        = $cmd
        }
    }
    if ($nodeRows.Count -eq 0) {
        Write-Host "没有发现 serve-dist / ui-check / capture 的 node 进程。" -ForegroundColor Green
    } else {
        $nodeRows |
            Select-Object PID, PPID, AgeMinutes,
                @{ n = '可清理'; e = { if ($_.Eligible) { '是' } else { "否（< $MinNodeAgeMinutes 分钟）" } } },
                @{ n = '启动'; e = { $_.Started.ToString('HH:mm:ss') } } |
            Format-Table -AutoSize | Out-String -Width 160 | Write-Host
        if ($Force) {
            foreach ($row in @($nodeRows | Where-Object { $_.Eligible })) {
                if (-not (Test-PidStillMatches $row.PID { param($c) $c -match '(?i)(scripts[\\/]+(serve-dist|ui-check)\.mjs|tools[\\/]+capture\.mjs|capture\.mjs)' })) { continue }
                & taskkill.exe /PID $row.PID /T /F 2>&1 | Out-Null
                if ($LASTEXITCODE -eq 0) { $killedNode++ }
            }
        }
    }
}

# ---------------------------------------------------------------------------
#  3) 临时浏览器 profile：只看「Chromium profile 目录」+ 未被占用 + 够老
# ---------------------------------------------------------------------------
$staleProfiles = @()
if (-not $SkipProfiles) {
    Write-Section '临时浏览器 profile（%TEMP%\dendrite-*）'
    $profileDirs = @(Get-ChildItem -LiteralPath $tempRoot -Directory -Filter 'dendrite-*' -ErrorAction SilentlyContinue)
    $liveUdds = @($ourRows | Where-Object { $_.UDD } | ForEach-Object { Get-NormalizedDir $_.UDD } |
        Where-Object { $_ } | Sort-Object -Unique)
    $liveUserUdds = @($protectedRows | Where-Object { $_.UDD } | ForEach-Object { Get-NormalizedDir $_.UDD } |
        Where-Object { $_ } | Sort-Object -Unique)
    $now = Get-Date
    $allProfiles = @()
    foreach ($dir in $profileDirs) {
        # 只认真正的 Chromium profile（有 Local State），避免误删 serve 根目录
        # （%TEMP%\dendrite-n2n4-shots）或冒烟目录（%TEMP%\dendrite-core-smoke…）。
        if (-not (Test-Path -LiteralPath (Join-Path $dir.FullName 'Local State'))) { continue }
        if (-not (Test-OnlyProfileMatch $dir.FullName)) { continue }
        $size = 0.0
        try {
            $measure = Get-ChildItem -LiteralPath $dir.FullName -Recurse -File -ErrorAction SilentlyContinue |
                Measure-Object -Property Length -Sum
            if ($measure.Sum) { $size = [double]$measure.Sum }
        } catch { $size = 0.0 }
        $fullDir = Get-NormalizedDir $dir.FullName
        $inUse = $false
        foreach ($udd in ($liveUdds + $liveUserUdds)) {
            if ($fullDir -and $udd -and (($udd -eq $fullDir) -or $udd.StartsWith($fullDir + '\', [System.StringComparison]::OrdinalIgnoreCase))) {
                $inUse = $true
                break
            }
        }
        $ageMinutes = ($now - $dir.LastWriteTime).TotalMinutes
        $allProfiles += [pscustomobject]@{
            Name        = $dir.Name
            FullName    = $dir.FullName
            SizeBytes   = $size
            AgeMinutes  = [math]::Round($ageMinutes, 1)
            InUse       = $inUse
            Eligible    = ((-not $inUse) -and ($ageMinutes -ge $ProfileMinAgeMinutes))
        }
    }
    $totalBytes = ($allProfiles | Measure-Object -Property SizeBytes -Sum).Sum
    if (-not $totalBytes) { $totalBytes = 0 }
    Write-Host ("共 {0} 个 dendrite 临时 profile，合计 {1}（含正在使用的）" -f $allProfiles.Count, (Format-SizeMb $totalBytes)) -ForegroundColor Gray
    $staleProfiles = @($allProfiles | Where-Object { $_.Eligible })
    if ($staleProfiles.Count -gt 0) {
        $staleBytes = ($staleProfiles | Measure-Object -Property SizeBytes -Sum).Sum
        Write-Host ("可清理 {0} 个（闲置 ≥ {1} 分钟、未被占用），约 {2}：" -f $staleProfiles.Count, $ProfileMinAgeMinutes, (Format-SizeMb $staleBytes)) -ForegroundColor Yellow
        $staleProfiles |
            Sort-Object AgeMinutes -Descending |
            Select-Object Name, @{ n = '大小'; e = { Format-SizeMb $_.SizeBytes } }, AgeMinutes |
            Format-Table -AutoSize | Out-String -Width 140 | Write-Host
        if ($Force) {
            foreach ($profile in $staleProfiles) {
                try {
                    Remove-Item -LiteralPath $profile.FullName -Recurse -Force -ErrorAction Stop
                    $removedProfiles++
                    $freedBytes += $profile.SizeBytes
                } catch {
                    $failures.Add("删除 profile 失败：$($profile.FullName) — $($_.Exception.Message)")
                }
            }
        }
    } else {
        Write-Host "没有可清理的过期待临时 profile。" -ForegroundColor Green
    }
}

# ---------------------------------------------------------------------------
#  4) 汇总
# ---------------------------------------------------------------------------
Write-Section '汇总'
$summary = [ordered]@{
    '模式'               = if ($Force) { '执行（-Force）' } else { 'DryRun（未修改任何东西）' }
    '我们的浏览器进程'   = $ourRows.Count
    '  其中 headless'    = $ourHeadless.Count
    '过滤外未处理（我们的）' = $skippedRows.Count
    '受保护的用户浏览器' = $protectedRows.Count
    '受保护的用户主进程' = $protectedMains.Count
    '已结束浏览器进程'   = if ($SkipBrowsers) { '已跳过' } else { $killedEdge }
    'node 候选 / 已结束' = if ($SkipNode) { '已跳过' } else { "$($nodeRows.Count) / $killedNode" }
    '临时 profile 可清理 / 已删除' = if ($SkipProfiles) { '已跳过' } else { "$($staleProfiles.Count) / $removedProfiles" }
    '已释放空间'         = Format-SizeMb $freedBytes
}
foreach ($key in $summary.Keys) {
    Write-Host ("  {0,-28} {1}" -f ($key + '：'), $summary[$key])
}
if (-not $Force) {
    Write-Host ""
    Write-Host "这是 DryRun。确认列表只包含本项目的东西后，再执行：" -ForegroundColor Yellow
    Write-Host "  pwsh -File scripts/clean-edge-sessions.ps1 -Force" -ForegroundColor Yellow
}
if ($failures.Count -gt 0) {
    Write-Host ""
    foreach ($failure in $failures) { Write-Warning $failure }
    exit 1
}
exit 0
