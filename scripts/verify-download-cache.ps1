# 验证 preview.8：下载页版本清单（首次耗时 / 版本数 / 缓存命中）与设置页「能力」框已移除
param([Parameter(Mandatory = $true)][string]$Exe)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient
Add-Type -AssemblyName UIAutomationTypes
Add-Type -AssemblyName System.Drawing
Add-Type @"
using System;
using System.Runtime.InteropServices;
public static class VWin {
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint flags, uint dx, uint dy, uint data, UIntPtr extra);
}
"@

$out = "docs\design\after\n0b\verify"
New-Item -ItemType Directory -Force -Path $out | Out-Null
$tmp = Join-Path $env:TEMP ("dendrite-verify-" + [guid]::NewGuid().ToString('N').Substring(0, 6))
New-Item -ItemType Directory -Path $tmp | Out-Null
$env:DENDRITE_HOME = Join-Path $tmp "home"
$env:DENDRITE_GAME_DIR = Join-Path $tmp "minecraft"
$proc = Start-Process -FilePath $Exe -PassThru
try {
  Start-Sleep -Seconds 8
  $root = [System.Windows.Automation.AutomationElement]::RootElement
  $cond = New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::ProcessIdProperty, $proc.Id)
  $window = $root.FindFirst([System.Windows.Automation.TreeScope]::Children, $cond)
  if (-not $window) { throw "找不到窗口" }
  $hwnd = [IntPtr]$window.Current.NativeWindowHandle
  [void][VWin]::ShowWindow($hwnd, 9); [void][VWin]::SetForegroundWindow($hwnd)
  Start-Sleep -Milliseconds 700

  function Click-Contains([string]$pattern, [int]$timeoutMs = 1200) {
    $deadline = (Get-Date).AddMilliseconds($timeoutMs)
    while ((Get-Date) -lt $deadline) {
      $btns = $window.FindAll([System.Windows.Automation.TreeScope]::Descendants,
        (New-Object System.Windows.Automation.PropertyCondition(
          [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
          [System.Windows.Automation.ControlType]::Button)))
      $b = $btns | Where-Object { $_.Current.Name -and $_.Current.Name -like "*$pattern*" } | Select-Object -First 1
      if ($b) {
        $r = $b.Current.BoundingRectangle
        [void][VWin]::SetCursorPos([int]($r.X + $r.Width/2), [int]($r.Y + $r.Height/2))
        Start-Sleep -Milliseconds 110
        [VWin]::mouse_event(0x0002, 0, 0, 0, [UIntPtr]::Zero); [VWin]::mouse_event(0x0004, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 450
        return $true
      }
      Start-Sleep -Milliseconds 180
    }
    return $false
  }
  foreach ($s in @('开始','下一步','一键滚到底','同意','跳过自检','进入启动器','完成')) { $null = Click-Contains $s 800 }

  function Shot([string]$name) {
    $r = $window.Current.BoundingRectangle
    $bmp = New-Object System.Drawing.Bitmap([int]$r.Width, [int]$r.Height)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.CopyFromScreen([int]$r.X, [int]$r.Y, 0, 0, $bmp.Size)
    $bmp.Save((Join-Path $out $name), [System.Drawing.Imaging.ImageFormat]::Png)
    $g.Dispose(); $bmp.Dispose()
  }
  function VisibleTexts() {
    $texts = $window.FindAll([System.Windows.Automation.TreeScope]::Descendants,
      (New-Object System.Windows.Automation.PropertyCondition(
        [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
        [System.Windows.Automation.ControlType]::Text)))
    @($texts | ForEach-Object { $_.Current.Name } | Where-Object { $_ })
  }

  # —— 1. 下载页：首次加载耗时与版本数 ——
  $null = Click-Contains '下载' 2500
  $sw = [Diagnostics.Stopwatch]::StartNew()
  $found = $false
  while ($sw.Elapsed.TotalSeconds -lt 25 -and -not $found) {
    Start-Sleep -Milliseconds 400
    $v = VisibleTexts
    if ($v | Where-Object { $_ -match '^1\.\d' }) { $found = $true }
  }
  "下载页首次出现版本行：{0}（{1:N1}s）" -f $found, $sw.Elapsed.TotalSeconds
  Shot '01-download-first.png'
  $texts = VisibleTexts
  $versionRows = @($texts | Where-Object { $_ -match '^1\.\d+(\.\d+)?$' })
  "可见版本号节点数：$($versionRows.Count)（前 5：$($versionRows[0..4] -join ', ')）"
  "是否仍显示「正在读取版本清单」：$([bool]($texts | Where-Object { $_ -like '*正在读取版本清单*' }))"

  # —— 2. 切走再回来（缓存命中）——
  $null = Click-Contains '主页' 2000; Start-Sleep -Milliseconds 800
  $sw2 = [Diagnostics.Stopwatch]::StartNew()
  $null = Click-Contains '下载' 2000
  $found2 = $false
  while ($sw2.Elapsed.TotalSeconds -lt 10 -and -not $found2) {
    Start-Sleep -Milliseconds 150
    if ((VisibleTexts) | Where-Object { $_ -match '^1\.\d' }) { $found2 = $true }
  }
  "二次进入下载页出现版本行：{0}（{1:N3}s）" -f $found2, $sw2.Elapsed.TotalSeconds
  Shot '02-download-second.png'

  # —— 3. 设置 → 启动：不应再有「能力」——
  $null = Click-Contains '设置' 2000; Start-Sleep -Milliseconds 900
  Shot '03-settings.png'
  $settingsText = (VisibleTexts) -join ' | '
  "设置页包含「能力」：$([bool]($settingsText -match '能力'))"
  "设置页包含「运行时能力」：$([bool]($settingsText -match '运行时能力'))"

  # —— 4. 缓存文件 ——
  $cacheDir = Join-Path $tmp 'home\cache'
  if (Test-Path $cacheDir) {
    Get-ChildItem $cacheDir -File | ForEach-Object { "缓存文件：{0}  {1:N0} bytes" -f $_.Name, $_.Length }
  } else { "缓存目录不存在：$cacheDir" }
} finally {
  Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
  Start-Sleep -Seconds 2
  Get-Process java -ErrorAction SilentlyContinue | Where-Object { $_.StartTime -gt (Get-Date).AddMinutes(-5) } | Stop-Process -Force -ErrorAction SilentlyContinue
  Start-Sleep -Seconds 1
  Copy-Item -Recurse -Force (Join-Path $tmp 'home') (Join-Path $out 'home-snapshot') -ErrorAction SilentlyContinue
  Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
}
