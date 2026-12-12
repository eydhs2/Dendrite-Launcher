# 诊断：下载页三个 scope（正式版/含快照/考古版本）各显示多少版本
param([Parameter(Mandatory = $true)][string]$Exe)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient
Add-Type -AssemblyName UIAutomationTypes
Add-Type -AssemblyName System.Drawing
Add-Type @"
using System;
using System.Runtime.InteropServices;
public static class DWin {
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint flags, uint dx, uint dy, uint data, UIntPtr extra);
}
"@

$out = "docs\design\after\diag-versions"
New-Item -ItemType Directory -Force -Path $out | Out-Null
$tmp = Join-Path $env:TEMP ("dendrite-diagv-" + [guid]::NewGuid().ToString('N').Substring(0, 6))
New-Item -ItemType Directory -Path $tmp | Out-Null
$env:DENDRITE_HOME = Join-Path $tmp "home"
$env:DENDRITE_GAME_DIR = Join-Path $tmp "minecraft"
$proc = Start-Process -FilePath $Exe -PassThru
try {
  Start-Sleep -Seconds 9
  $root = [System.Windows.Automation.AutomationElement]::RootElement
  $cond = New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::ProcessIdProperty, $proc.Id)
  $window = $root.FindFirst([System.Windows.Automation.TreeScope]::Children, $cond)
  if (-not $window) { throw "找不到窗口" }
  $hwnd = [IntPtr]$window.Current.NativeWindowHandle
  [void][DWin]::ShowWindow($hwnd, 9); [void][DWin]::SetForegroundWindow($hwnd)
  Start-Sleep -Milliseconds 700

  function Click-Contains([string]$pattern, [int]$timeoutMs = 1500) {
    $deadline = (Get-Date).AddMilliseconds($timeoutMs)
    while ((Get-Date) -lt $deadline) {
      $btns = $window.FindAll([System.Windows.Automation.TreeScope]::Descendants,
        (New-Object System.Windows.Automation.PropertyCondition(
          [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
          [System.Windows.Automation.ControlType]::Button)))
      $b = $btns | Where-Object { $_.Current.Name -and $_.Current.Name -like "*$pattern*" } | Select-Object -First 1
      if ($b) {
        $r = $b.Current.BoundingRectangle
        [void][DWin]::SetCursorPos([int]($r.X + $r.Width/2), [int]($r.Y + $r.Height/2))
        Start-Sleep -Milliseconds 110
        [DWin]::mouse_event(0x0002, 0, 0, 0, [UIntPtr]::Zero); [DWin]::mouse_event(0x0004, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 500
        return $true
      }
      Start-Sleep -Milliseconds 180
    }
    return $false
  }
  function Shot([string]$name) {
    $r = $window.Current.BoundingRectangle
    $bmp = New-Object System.Drawing.Bitmap([int]$r.Width, [int]$r.Height)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.CopyFromScreen([int]$r.X, [int]$r.Y, 0, 0, $bmp.Size)
    $bmp.Save((Join-Path $out $name), [System.Drawing.Imaging.ImageFormat]::Png)
    $g.Dispose(); $bmp.Dispose()
  }
  function VersionCount() {
    $t = $window.FindAll([System.Windows.Automation.TreeScope]::Descendants,
      (New-Object System.Windows.Automation.PropertyCondition(
        [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
        [System.Windows.Automation.ControlType]::Text)))
    $names = @($t | ForEach-Object { $_.Current.Name } | Where-Object { $_ })
    $vers = @($names | Where-Object { $_ -match '^\d+\.\d+(\.\d+)?$' } | Select-Object -Unique)
    $hint = @($names | Where-Object { $_ -match '正在|读取|没有可用|重试|错误|失败|清单' } | Select-Object -First 4) -join ' | '
    return [pscustomobject]@{ Versions = $vers.Count; Sample = ($vers | Select-Object -First 3) -join ','; Hint = $hint }
  }

  foreach ($s in @('开始','下一步','一键滚到底','同意','跳过自检','进入启动器','完成')) { $null = Click-Contains $s 800 }
  $null = Click-Contains '下载' 2500
  Start-Sleep -Seconds 8
  $r1 = VersionCount; Shot '01-release.png'
  "正式版: versions=$($r1.Versions) sample=[$($r1.Sample)] hint=[$($r1.Hint)]"

  $null = Click-Contains '含快照' 1500
  Start-Sleep -Seconds 4
  $r2 = VersionCount; Shot '02-all.png'
  "含快照: versions=$($r2.Versions) sample=[$($r2.Sample)] hint=[$($r2.Hint)]"

  $null = Click-Contains '考古版本' 1500
  Start-Sleep -Seconds 4
  $r3 = VersionCount; Shot '03-archaeology.png'
  "考古版本: versions=$($r3.Versions) sample=[$($r3.Sample)] hint=[$($r3.Hint)]"

  echo "=== Core 缓存文件 ==="
  $cache = Join-Path $env:DENDRITE_HOME "cache"
  if (Test-Path $cache) { Get-ChildItem $cache -File | Select-Object Name,@{n='KB';e={[math]::Round($_.Length/1KB,0)}} | Format-Table -AutoSize } else { "cache 目录不存在：$cache" }
} finally {
  Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
  Start-Sleep -Seconds 2
  Get-CimInstance Win32_Process -Filter "Name='java.exe'" -ErrorAction SilentlyContinue |
    Where-Object { $_.CommandLine -match 'dendrite|core-all' } |
    ForEach-Object { taskkill /PID $_.ProcessId /T /F 2>&1 | Out-Null }
  Copy-Item -Recurse -Force (Join-Path $tmp 'home') (Join-Path $out 'home-snapshot') -ErrorAction SilentlyContinue
  Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
}
