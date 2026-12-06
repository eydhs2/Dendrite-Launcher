# 干净实验：只用真实鼠标点击 + 真实按键（复刻用户操作），不混入 UIA 程序化聚焦。
param([Parameter(Mandatory = $true)][string]$Exe)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient
Add-Type -AssemblyName UIAutomationTypes
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing

Add-Type @"
using System;
using System.Runtime.InteropServices;
public static class KbdClean {
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint flags, uint dx, uint dy, uint data, UIntPtr extra);
  public const uint LEFTDOWN = 0x0002;
  public const uint LEFTUP = 0x0004;
}
"@

$tmp = Join-Path $env:TEMP ("dendrite-clean-" + [guid]::NewGuid().ToString('N').Substring(0, 6))
New-Item -ItemType Directory -Path $tmp | Out-Null
$env:DENDRITE_HOME = Join-Path $tmp "home"
$env:DENDRITE_GAME_DIR = Join-Path $tmp "minecraft"
$proc = Start-Process -FilePath $Exe -PassThru
try {
  Start-Sleep -Seconds 9
  $root = [System.Windows.Automation.AutomationElement]::RootElement
  $cond = New-Object System.Windows.Automation.PropertyCondition(
    [System.Windows.Automation.AutomationElement]::ProcessIdProperty, $proc.Id)
  $window = $root.FindFirst([System.Windows.Automation.TreeScope]::Children, $cond)
  if (-not $window) { throw "找不到窗口" }
  $hwnd = [IntPtr]$window.Current.NativeWindowHandle
  [void][KbdClean]::ShowWindow($hwnd, 9)
  [void][KbdClean]::SetForegroundWindow($hwnd)
  Start-Sleep -Milliseconds 800

  # 用真实鼠标点击侧栏「启动器设置」
  function Click-ByName([string]$name, [switch]$Last) {
    $buttons = $window.FindAll([System.Windows.Automation.TreeScope]::Descendants,
      (New-Object System.Windows.Automation.PropertyCondition(
        [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
        [System.Windows.Automation.ControlType]::Button)))
    $candidates = @($buttons | Where-Object { $_.Current.Name -eq $name })
    $btn = if ($Last) { $candidates | Select-Object -Last 1 } else { $candidates | Select-Object -First 1 }
    if (-not $btn) { throw "找不到按钮：$name" }
    $r = $btn.Current.BoundingRectangle
    $x = [int]($r.X + $r.Width / 2); $y = [int]($r.Y + $r.Height / 2)
    [void][KbdClean]::SetCursorPos($x, $y)
    Start-Sleep -Milliseconds 150
    [KbdClean]::mouse_event([KbdClean]::LEFTDOWN, 0, 0, 0, [UIntPtr]::Zero)
    [KbdClean]::mouse_event([KbdClean]::LEFTUP, 0, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 700
  }

  Click-ByName "启动器设置"
  Click-ByName "账户" -Last
  Start-Sleep -Milliseconds 600

  $edit = $window.FindFirst([System.Windows.Automation.TreeScope]::Descendants,
    (New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Edit)))
  if (-not $edit) { throw "找不到输入框" }
  $r = $edit.Current.BoundingRectangle
  $x = [int]($r.X + $r.Width / 2); $y = [int]($r.Y + $r.Height / 2)

  # 真实鼠标点击输入框
  [void][KbdClean]::SetCursorPos($x, $y)
  Start-Sleep -Milliseconds 200
  [KbdClean]::mouse_event([KbdClean]::LEFTDOWN, 0, 0, 0, [UIntPtr]::Zero)
  [KbdClean]::mouse_event([KbdClean]::LEFTUP, 0, 0, 0, [UIntPtr]::Zero)
  Start-Sleep -Milliseconds 500

  $vp = $edit.GetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern)
  Write-Host "点击前 value = '$($vp.Current.Value)'"

  # 只输入一次，立刻读
  [System.Windows.Forms.SendKeys]::SendWait("only")
  Start-Sleep -Milliseconds 800
  $v1 = $vp.Current.Value
  Write-Host "输入 only 后 800ms：'$v1'"
  Start-Sleep -Seconds 2
  $v2 = $vp.Current.Value
  Write-Host "再等 2s：'$v2'"
  Write-Host ""
  if ($v1 -eq "only") { Write-Host "结论：真实点击路径下键盘【实时生效】" }
  elseif ($v2 -eq "only") { Write-Host "结论：真实点击路径下键盘【延迟后生效】" }
  else { Write-Host "结论：真实点击路径下键盘【完全无效】" }
} finally {
  Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
  Start-Sleep -Seconds 1
  Get-Process java, javaw -ErrorAction SilentlyContinue |
    Where-Object { $_.StartTime -gt (Get-Date).AddMinutes(-3) } |
    Stop-Process -Force -ErrorAction SilentlyContinue
  Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
}
