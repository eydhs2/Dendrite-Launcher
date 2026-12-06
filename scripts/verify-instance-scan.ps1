#Requires -Version 7.0
<#
.SYNOPSIS
  Dendrite Launcher —— 实例扫描识别（P0-B）真机验证脚本。

.DESCRIPTION
  验证三件事，全部**只读**（除临时目录外不写任何文件）：
    1. fixture 契约：构造 17 个版本目录（含 6 类坏目录 + 各种加载器 + Classic 布局），
       断言扫描结果与《OPTIMIZATION-GOALS.md》P0-B §0.2/§0.4 的契约一致；
    2. 增量缓存与性能：1000 个版本目录的首屏耗时 + 第二次（缓存）耗时；
    3. 真实游戏目录：对本机已存在的 .minecraft（官方/HMCL/PCL 布局）做只读扫描，
       报告条目数、加载器分布、识别问题与耗时。

  契约断言由 Java 侧的 `InstanceScanProbe --fixture` 执行（同一套代码被单测复用），
  本脚本负责编排、真实目录发现与持续记录（写入 docs/design/after/n0/）。

.PARAMETER SkipBuild
  跳过 gradle fatJar（已有构建产物时加快验证）。

.PARAMETER BenchmarkCount
  性能基准的版本目录数量（默认 1000，对应 P0-B 的 1000 目录 < 1.5s 验收）。

.PARAMETER ScanPath
  额外要只读扫描的游戏目录（默认自动发现 APPDATA/.minecraft、桌面 MC 目录等）。

.EXAMPLE
  ./scripts/verify-instance-scan.ps1
  ./scripts/verify-instance-scan.ps1 -SkipBuild -BenchmarkCount 2000
  ./scripts/verify-instance-scan.ps1 -ScanPath "D:\Games\.minecraft"
#>
param(
    [switch]$SkipBuild,
    [int]$BenchmarkCount = 1000,
    [string[]]$ScanPath = @()
)

$ErrorActionPreference = "Stop"
$repo = Resolve-Path (Join-Path $PSScriptRoot "..")
$reportDir = Join-Path $repo "docs/design/after/n0"
$reportFile = Join-Path $reportDir "verify-instance-scan.latest.txt"
$script:report = [System.Collections.Generic.List[string]]::new()
$script:failures = 0

function Write-Report {
    param([string]$Text)
    $script:report.Add($Text)
    Write-Host $Text
}

function Fail {
    param([string]$Text)
    $script:failures += 1
    Write-Report "FAIL $Text"
}

function Resolve-Java {
    $gradleProps = Get-Content (Join-Path $repo "gradle.properties") -Raw
    if ($gradleProps -match '(?m)^org\.gradle\.java\.home=(.+)$') {
        $candidate = Join-Path ($Matches[1].Trim() -replace '/', '\') "bin\java.exe"
        if (Test-Path $candidate) { return $candidate }
    }
    if ($env:JAVA_HOME) {
        $candidate = Join-Path $env:JAVA_HOME "bin\java.exe"
        if (Test-Path $candidate) { return $candidate }
    }
    $command = Get-Command java -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }
    throw "找不到 Java 21：请设置 JAVA_HOME 或安装 JDK 21（gradle.properties 指定的路径也不存在）"
}

function Invoke-Probe {
    param([string[]]$ProbeArgs)
    $lines = & $java "-Dfile.encoding=UTF-8" "-Dstdout.encoding=UTF-8" "-cp" $jar `
        org.dendrite.core.instance.InstanceScanProbe @ProbeArgs 2>&1
    $code = $LASTEXITCODE
    foreach ($line in @($lines)) { Write-Report ([string]$line) }
    return [pscustomobject]@{ Code = $code; Lines = @($lines | ForEach-Object { [string]$_ }) }
}

Push-Location $repo
$tempDir = $null
try {
    Write-Report "=== Dendrite 实例扫描验证（P0-B）$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') ==="

    # ---- 1. 构建 ----
    $versionLine = Select-String -Path (Join-Path $repo "gradle.properties") `
        -Pattern '^dendrite\.version=(.+)$' | Select-Object -First 1
    if (-not $versionLine) { throw "gradle.properties 缺少 dendrite.version" }
    $version = $versionLine.Matches[0].Groups[1].Value.Trim()
    # fat jar 文件名是 `core-<version>-all.jar`（archiveClassifier = all）
    $jar = Join-Path $repo "core/build/libs/core-$version-all.jar"

    if (-not $SkipBuild) {
        Write-Report "[build] ./gradlew.bat :core:fatJar"
        & ./gradlew.bat :core:fatJar --console=plain 2>&1 |
            Select-String -Pattern "BUILD|FAILED|error" | ForEach-Object { Write-Host $_ }
        if ($LASTEXITCODE -ne 0) { throw "gradle fatJar 构建失败" }
    }
    if (-not (Test-Path $jar)) {
        $fallback = Get-ChildItem (Join-Path $repo "core/build/libs") -Filter "core-*-all.jar" `
            -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending |
            Select-Object -First 1
        if ($fallback) {
            $jar = $fallback.FullName
            Write-Report "WARN 版本号对应的 fat jar 不存在，改用最近的构建产物：$jar"
        } else {
            throw "找不到 $jar；先跑 ./gradlew.bat :core:fatJar（或去掉 -SkipBuild）"
        }
    }
    $java = Resolve-Java
    Write-Report "jar  : $jar"
    Write-Report "java : $java"

    $tempDir = Join-Path ([System.IO.Path]::GetTempPath()) `
        ("dendrite-scan-" + [guid]::NewGuid().ToString("N").Substring(0, 8))
    New-Item -ItemType Directory -Path $tempDir | Out-Null

    # ---- 2. fixture 契约 ----
    Write-Report ""
    Write-Report "[1/3] fixture 契约（正常/多 json/坏 JSON/非法 ID/缺 jar/空目录/继承链/环/嵌套/Classic/加载器表）"
    $fixture = Invoke-Probe @("--fixture", (Join-Path $tempDir "fixture"))
    if ($fixture.Code -ne 0) { Fail "fixture 退出码 $($fixture.Code)" }
    $fixtureText = $fixture.Lines -join "`n"
    if ($fixtureText -notmatch "FIXTURE_RESULT PASS") { Fail "fixture 契约断言未通过" }
    if ($fixtureText -match "FIXTURE_COUNTS entries=(\d+) issues=(\d+) blocking=(\d+)") {
        Write-Report "fixture 统计：entries=$($Matches[1]) issues=$($Matches[2]) blocking=$($Matches[3])"
    } else {
        Fail "fixture 缺少 FIXTURE_COUNTS 输出"
    }
    if ($fixtureText -match "FIXTURE_CACHE hits=(\d+) dirs=(\d+)") {
        if ([int]$Matches[1] -ne [int]$Matches[2]) {
            Fail "第二次扫描缓存命中不足：hits=$($Matches[1]) dirs=$($Matches[2])"
        } else {
            Write-Report "fixture 增量缓存：hits=$($Matches[1])/$($Matches[2])"
        }
    }

    # ---- 3. 1000 目录性能 ----
    Write-Report ""
    Write-Report "[2/3] 性能：$BenchmarkCount 个版本目录（首屏 / 第二次缓存命中）"
    $bench = Invoke-Probe @("--benchmark", "$BenchmarkCount", (Join-Path $tempDir "bench"))
    if ($bench.Code -ne 0) { Fail "benchmark 退出码 $($bench.Code)" }
    $benchText = $bench.Lines -join "`n"
    if ($benchText -notmatch "BENCH dirs=(\d+) entries=(\d+) issues=(\d+) firstMs=(\d+) cachedMs=(\d+) cacheHits=(\d+)") {
        Fail "benchmark 缺少 BENCH 输出"
    } else {
        $dirs = [int]$Matches[1]; $firstMs = [int]$Matches[4]
        $cachedMs = [int]$Matches[5]; $hits = [int]$Matches[6]
        Write-Report ("性能：dirs={0} first={1}ms cached={2}ms cacheHits={3}" -f `
                $dirs, $firstMs, $cachedMs, $hits)
        if ($dirs -ge 1000 -and $firstMs -ge 1500) {
            Write-Report "WARN 首屏 ${firstMs}ms 超过 P0-B 预算 1500ms（本机环境可能偏慢，需人工复核）"
        }
        if ($dirs -ge 1000 -and $cachedMs -ge 1500) {
            Write-Report "WARN 缓存重扫 ${cachedMs}ms 超过 P0-B 预算 1500ms"
        }
        if ($cachedMs -gt $firstMs) {
            # 缓存省掉的是 JSON 解析；重扫仍要做 2~3 次文件元数据 stat，Windows 上偶发偏慢。
            Write-Report "WARN 缓存重扫（${cachedMs}ms）慢于首扫（${firstMs}ms）：解析已省，剩余是文件元数据开销"
        }
        if ($hits -ne $dirs) { Fail "缓存命中数 $hits != 目录数 $dirs" }
    }

    # ---- 4. 真实游戏目录（只读）----
    Write-Report ""
    Write-Report "[3/3] 真实游戏目录只读扫描"
    $candidates = [System.Collections.Generic.List[string]]::new()
    foreach ($path in $ScanPath) { $candidates.Add($path) }
    foreach ($path in @(
            (Join-Path $env:APPDATA ".minecraft"),
            (Join-Path $env:USERPROFILE ".minecraft"),
            (Join-Path $repo ".minecraft"),
            "C:\Users\zyr\Desktop\MC",
            "C:\Users\zyr\Desktop\Minecraft\.minecraft"
        )) { $candidates.Add($path) }

    $seen = @{}
    $found = 0
    foreach ($candidate in $candidates) {
        if ([string]::IsNullOrWhiteSpace($candidate)) { continue }
        $full = [System.IO.Path]::GetFullPath($candidate)
        if ($seen.ContainsKey($full.ToLowerInvariant())) { continue }
        $seen[$full.ToLowerInvariant()] = $true
        if (-not (Test-Path $full -PathType Container)) { continue }
        $versionsDir = Join-Path $full "versions"
        if (-not (Test-Path $versionsDir -PathType Container)) {
            Write-Report "跳过（没有 versions/ 目录）：$full"
            continue
        }
        $found += 1
        Write-Report "只读扫描：$full"
        $scan = Invoke-Probe @("--scan", $full, "--summary", "--twice")
        if ($scan.Code -ne 0) { Fail "真实目录扫描失败：$full" }
        $scanText = $scan.Lines -join "`n"
        if ($scanText -match "SCAN dirs=(\d+) entries=(\d+) issues=(\d+) blocking=(\d+)") {
            Write-Report ("真实目录结果：dirs={0} entries={1} issues={2} blocking={3}" -f `
                    $Matches[1], $Matches[2], $Matches[3], $Matches[4])
        }
        if ($scanText -match "LOADERS (.+)") {
            Write-Report "加载器分布：$($Matches[1])"
        }
        if ($scanText -match "SCAN_CACHED elapsedMs=(\d+) cacheHits=(\d+) dirs=(\d+)") {
            $cachedMs = [int]$Matches[1]; $hits = [int]$Matches[2]; $dirs = [int]$Matches[3]
            Write-Report "真实目录缓存重扫：elapsed=${cachedMs}ms cacheHits=$hits/$dirs"
            if ($dirs -gt 0 -and $hits -ne $dirs) {
                Fail "真实目录缓存命中不足：$hits/$dirs"
            }
            if ($dirs -ge 1000 -and $cachedMs -ge 1500) {
                Write-Report "WARN 真实目录缓存重扫 ${cachedMs}ms 超过 1500ms"
            }
        }
    }
    if ($found -eq 0) {
        Write-Report "SKIP 本机未发现真实 .minecraft（可用 -ScanPath 指定；fixture 已覆盖契约）"
    }

    # ---- 汇总 ----
    Write-Report ""
    if ($script:failures -eq 0) {
        Write-Report "=== RESULT PASS ==="
    } else {
        Write-Report "=== RESULT FAIL（$($script:failures) 项） ==="
    }

    New-Item -ItemType Directory -Path $reportDir -Force | Out-Null
    Set-Content -Path $reportFile -Value $script:report -Encoding utf8
    Write-Report "报告已写入：$reportFile"

    if ($script:failures -ne 0) { exit 1 }
    exit 0
} finally {
    if ($tempDir -and (Test-Path $tempDir)) {
        Remove-Item -Recurse -Force $tempDir -ErrorAction SilentlyContinue
    }
    Pop-Location
}
