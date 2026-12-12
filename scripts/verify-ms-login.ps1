# 真机验证：preview.9 微软登录向导能否走到设备码（生成 user_code 并显示）
param([Parameter(Mandatory = $true)][string]$Exe)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient
Add-Type -AssemblyName UIAutomationTypes
Add-Type -AssemblyName System.Drawing
Add-Type @"
using System;
using System.Runtime.InteropServices;
public static class MWin {
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint flags, uint dx, uint dy, uint data, UIntPtr extra);
}
"@

$out = "docs\design\after\ms-login\real"
New-Item -ItemType Directory -Force -Path $out | Out-Null
$tmp = Join-Path $env:TEMP ("dendrite-mslogin-" + [guid]::NewGuid().ToString('N').Substring(0, 6))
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
  [void][MWin]::ShowWindow($hwnd, 9); [void][MWin]::SetForegroundWindow($hwnd)
  Start-Sleep -Milliseconds 700

  function Click-Contains([string]$pattern, [int]$timeoutMs = 1800) {
    $deadline = (Get-Date).AddMilliseconds($timeoutMs)
    while ((Get-Date) -lt $deadline) {
      $btns = $window.FindAll([System.Windows.Automation.TreeScope]::Descendants,
        (New-Object System.Windows.Automation.PropertyCondition(
          [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
          [System.Windows.Automation.ControlType]::Button)))
      $b = $btns | Where-Object { $_.Current.Name -and $_.Current.Name -like "*$pattern*" } | Select-Object -First 1
      if ($b) {
        $r = $b.Current.BoundingRectangle
        [void][MWin]::SetCursorPos([int]($r.X + $r.Width/2), [int]($r.Y + $r.Height/2))
        Start-Sleep -Milliseconds 110
        [MWin]::mouse_event(0x0002, 0, 0, 0, [UIntPtr]::Zero); [MWin]::mouse_event(0x0004, 0, 0, 0, [UIntPtr]::Zero)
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
  function AllTexts() {
    $t = $window.FindAll([System.Windows.Automation.TreeScope]::Descendants,
      (New-Object System.Windows.Automation.PropertyCondition(
        [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
        [System.Windows.Automation.ControlType]::Text)))
    @($t | ForEach-Object { $_.Current.Name } | Where-Object { $_ })
  }

  # 走完首次引导
  foreach ($s in @('开始','下一步','一键滚到底','同意','跳过自检','进入启动器','完成')) { $null = Click-Contains $s 900 }

  # 账户：点侧栏账户卡（未登录时文案含「未登录」/「添加账户」）
  $null = Click-Contains '账户' 2500
  Start-Sleep -Milliseconds 800
  Shot '01-accounts-page.png'

  # 微软正版登录 → 开始登录
  $null = Click-Contains '微软正版登录' 2500
  Start-Sleep -Milliseconds 600
  $null = Click-Contains '开始登录' 2500
  Start-Sleep -Seconds 4
  Shot '02-device-code.png'

  $texts = AllTexts
  "=== 界面文本（登录相关）==="
  $texts | Where-Object { $_ -match 'microsoft\.com/link|代码|码|浏览器|等待|授权|登录|批准|client|Azure' } | Select-Object -First 12
  $code = $texts | Where-Object { $_ -match '^[A-Z0-9]{6,12}$' } | Select-Object -First 1
  "提取到的疑似设备码: $code"
} finally {
  Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
  Start-Sleep -Seconds 2
  Get-CimInstance Win32_Process -Filter "Name='java.exe'" -ErrorAction SilentlyContinue |
    Where-Object { $_.CommandLine -match 'dendrite|core-all' } |
    ForEach-Object { taskkill /PID $_.ProcessId /T /F 2>&1 | Out-Null }
  Copy-Item -Recurse -Force (Join-Path $tmp 'home') (Join-Path $out 'home-snapshot') -ErrorAction SilentlyContinue
  Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
}
