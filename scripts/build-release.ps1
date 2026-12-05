# =============================================================================
#  Dendrite Launcher 发行版构建脚本
#
#  用法（在仓库根目录执行）：
#      pwsh -File scripts/build-release.ps1
#      pwsh -File scripts/build-release.ps1 -SkipInstaller     # 只出便携版
#
#  产物（dist/）：
#      Dendrite-Launcher-<ver>-x64-setup.exe     NSIS 安装包（含 Core jar）
#      Dendrite-Launcher-<ver>-portable-x64.zip  便携版（解压即用）
#      SHA256SUMS.txt                          校验和
#      RELEASE-NOTES-<ver>.md                  发行说明
#
#  前置：JDK 21、Rust + MSVC、Node/pnpm 已就绪；首次执行 NSIS 打包会联网
#        下载 NSIS 工具链（Tauri 官方二进制，带哈希校验）。
# =============================================================================

param(
    [switch]$SkipInstaller,
    [switch]$SkipTests
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
Set-Location $repo

# ---- 版本号：唯一来源 gradle.properties ----
$versionLine = Select-String -Path 'gradle.properties' -Pattern '^dendrite\.version=(.+)$'
if (-not $versionLine) { throw 'gradle.properties 中找不到 dendrite.version' }
$version = $versionLine.Matches[0].Groups[1].Value.Trim()
Write-Host "==> 发行版本号：$version" -ForegroundColor Cyan

# ---- 0. 版本一致性 ----
if (-not $SkipTests) {
    Write-Host '==> 校验四端版本号一致' -ForegroundColor Cyan
    & .\gradlew.bat ':core:checkVersion' --console=plain
    if ($LASTEXITCODE -ne 0) { throw '版本号不一致' }

    Write-Host '==> 运行全部离线测试' -ForegroundColor Cyan
    & .\gradlew.bat ':core:test' --console=plain
    if ($LASTEXITCODE -ne 0) { throw '测试未通过，终止发布' }
}

# ---- 1. Core fat jar 并暂存到打包资源目录 ----
Write-Host '==> 构建 Core fat jar 并暂存到 ui/src-tauri/resources' -ForegroundColor Cyan
& .\gradlew.bat ':core:stageCoreJar' --console=plain
if ($LASTEXITCODE -ne 0) { throw 'Core 打包失败' }

$coreJar = 'ui\src-tauri\resources\core-all.jar'
if (-not (Test-Path $coreJar)) { throw "未找到 $coreJar" }
$coreSize = [math]::Round((Get-Item $coreJar).Length / 1MB, 2)
Write-Host "    core-all.jar: $coreSize MB"

# ---- 2. NSIS 安装包 ----
$installerPath = $null
if (-not $SkipInstaller) {
    Write-Host '==> 构建 Tauri 安装包（cargo release + NSIS）' -ForegroundColor Cyan
    Push-Location 'ui'
    try {
        & pnpm tauri build
        if ($LASTEXITCODE -ne 0) { throw 'Tauri 打包失败' }
    } finally {
        Pop-Location
    }
    $installerPath = Get-ChildItem 'ui\src-tauri\target\release\bundle\nsis' -Filter '*-setup.exe' |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $installerPath) { throw '未生成 NSIS 安装包' }
    Write-Host "    $($installerPath.Name)"
} else {
    Write-Host '==> 跳过安装包（-SkipInstaller）' -ForegroundColor Yellow
    Push-Location 'ui'
    try {
        & pnpm tauri build --no-bundle
        if ($LASTEXITCODE -ne 0) { throw 'Tauri 构建失败' }
    } finally {
        Pop-Location
    }
}

$exe = 'ui\src-tauri\target\release\dendrite-launcher.exe'
if (-not (Test-Path $exe)) { throw "未找到 $exe" }

# ---- 3. 便携版 ----
Write-Host '==> 组装便携版' -ForegroundColor Cyan
$dist = Join-Path $repo 'dist'
New-Item -ItemType Directory -Force -Path $dist | Out-Null
$portableDir = Join-Path $dist "Dendrite-Launcher-$version-portable-x64"
if (Test-Path $portableDir) { Remove-Item $portableDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $portableDir | Out-Null

Copy-Item $exe $portableDir
# 放在可执行文件同级：locate_core_jar 的第一个候选路径
Copy-Item $coreJar (Join-Path $portableDir 'core-all.jar')

@"
Dendrite Launcher $version · 便携版
================================================

启动方式
--------
双击 dendrite-launcher.exe。

运行要求
--------
* Windows 10/11 x64，且已安装 WebView2 运行时（Win11 自带；Win10 若缺，
  装一次 https://developer.microsoft.com/microsoft-edge/webview2/ 即可）
* Java 21（Core 需要）。三种方式任选其一：
    1) 把 JRE 目录放到本文件旁边并命名为 jre\（即 jre\bin\java.exe）
       —— 推荐，整个文件夹可随身携带，不受系统环境影响
    2) 设置环境变量 JAVA_HOME 指向 JDK/JRE 21
    3) 把 java.exe 放进 PATH

目录说明
--------
* 启动器配置（账号、实例、日志）：%APPDATA%\DendriteLauncher
  想做成完全绿色版：在本目录放一个空文件 portable.txt，
  配置就会写到 .\dendrite-data
* 游戏文件（.minecraft）：默认 %APPDATA%\.minecraft
  想用已有的游戏目录：设置环境变量 DENDRITE_GAME_DIR，或在配置里改 gameDirectory

文件
----
dendrite-launcher.exe   外壳（窗口 + 前端，前端已内嵌）
core-all.jar          Java 核心（下载 / 安装 / 启动 / 诊断 / 内容源）

卸载
----
便携版直接删掉整个文件夹即可。配置与游戏文件不会被删除。

更多
----
功能现状：docs/FEATURES.md
常见问题：docs/DEVELOPMENT.md
"@ | Set-Content (Join-Path $portableDir 'README.txt') -Encoding utf8

$portableZip = Join-Path $dist "Dendrite-Launcher-$version-portable-x64.zip"
if (Test-Path $portableZip) { Remove-Item $portableZip -Force }
Compress-Archive -Path "$portableDir\*" -DestinationPath $portableZip -CompressionLevel Optimal
Write-Host "    $(Split-Path $portableZip -Leaf)"

# ---- 4. 安装包归位 ----
if ($installerPath) {
    $installerOut = Join-Path $dist "Dendrite-Launcher-$version-x64-setup.exe"
    Copy-Item $installerPath.FullName $installerOut -Force
    Write-Host "    $(Split-Path $installerOut -Leaf)"
}

# ---- 5. 校验和 ----
Write-Host '==> 生成 SHA256 校验和' -ForegroundColor Cyan
$sums = Get-ChildItem $dist -File |
    Where-Object { $_.Extension -in '.exe', '.zip' } |
    Sort-Object Name |
    ForEach-Object {
        $hash = (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLower()
        "$hash  $($_.Name)"
    }
$sums | Set-Content (Join-Path $dist 'SHA256SUMS.txt') -Encoding utf8
$sums | ForEach-Object { Write-Host "    $_" }

Write-Host ''
Write-Host "==> 完成，产物在 $dist" -ForegroundColor Green
Get-ChildItem $dist -File | ForEach-Object {
    Write-Host ("    {0,-48} {1,8:N2} MB" -f $_.Name, ($_.Length / 1MB))
}
