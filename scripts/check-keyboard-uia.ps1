# 键盘输入探针（Windows UI Automation）
#
# 为什么：UI 自检只在静态页面里跑断言，从没验证过**真实 Tauri 窗口**里
# 「点输入框 → 按键 → 值变化」这条链路。键盘完全失效这种 P0 只能这样复现。
#
# 用法：
#   pwsh -File scripts/check-keyboard-uia.ps1 -Exe "dist\...\dendrite-launcher.exe"
# 退出码：0 = 正常；1 = 复现失败（打印在哪一步）。

param(
  [Parameter(Mandatory = $true)][string]$Exe,
  [int]$WaitSeconds = 10
)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient
Add-Type -AssemblyName UIAutomationTypes
Add-Type -AssemblyName System.Windows.Forms

$problems = @()
function Report([bool]$ok, [string]$label, [string]$detail = "") {
  $tag = if ($ok) { "[PASS]" } else { "[FAIL]" }
  Write-Host "$tag $label$([string]::IsNullOrEmpty($detail) ? '' : '：' + $detail)"
  if (-not $ok) { $script:problems += "$label$([string]::IsNullOrEmpty($detail) ? '' : '：' + $detail)" }
}

$tmp = Join-Path $env:TEMP ("dendrite-uia-" + [guid]::NewGuid().ToString('N').Substring(0, 6))
New-Item -ItemType Directory -Path $tmp | Out-Null
$env:DENDRITE_HOME = Join-Path $tmp "home"
$env:DENDRITE_GAME_DIR = Join-Path $tmp "minecraft"

$proc = Start-Process -FilePath $Exe -PassThru
try {
  Start-Sleep -Seconds $WaitSeconds

  $root = [System.Windows.Automation.AutomationElement]::RootElement
  $pidCond = New-Object System.Windows.Automation.PropertyCondition(
    [System.Windows.Automation.AutomationElement]::ProcessIdProperty, $proc.Id)
  $window = $root.FindFirst([System.Windows.Automation.TreeScope]::Children, $pidCond)
  Report ($null -ne $window) "找到主窗口" $(if ($window) { $window.Current.Name } else { "无" })
  if (-not $window) { throw "找不到窗口，无法继续" }

  # 真实鼠标点击一个 UIA 元素（用户就是这样点的；UIA Invoke 是程序化调用，
  # 不产生真实的鼠标事件，会让 WebView2 的焦点状态不完整 → 测出假阴性）
  Add-Type @"
using System;
using System.Runtime.InteropServices;
public static class KbdWin {
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint flags, uint dx, uint dy, uint data, UIntPtr extra);
}
"@

  function Click-Element($element) {
    if (-not $element) { return $false }
    $r = $element.Current.BoundingRectangle
    if ($r.Width -le 1 -or $r.Height -le 1) { return $false }
    $x = [int]($r.X + $r.Width / 2); $y = [int]($r.Y + $r.Height / 2)
    [void][KbdWin]::SetCursorPos($x, $y)
    Start-Sleep -Milliseconds 150
    [KbdWin]::mouse_event(0x0002, 0, 0, 0, [UIntPtr]::Zero)
    [KbdWin]::mouse_event(0x0004, 0, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 700
    return $true
  }

  # 首次启动会进入 3 步引导（合规：条款必须滑到底才能同意，主界面 inert）。
  # 探针要模拟真实用户走完它：欢迎 → 条款(一键滚到底 + 同意) → 自检(跳过/进入启动器)。
  function Try-Click-Contains([string]$pattern, [int]$timeoutMs = 2500) {
    $deadline = (Get-Date).AddMilliseconds($timeoutMs)
    while ((Get-Date) -lt $deadline) {
      $btns = $window.FindAll([System.Windows.Automation.TreeScope]::Descendants,
        (New-Object System.Windows.Automation.PropertyCondition(
          [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
          [System.Windows.Automation.ControlType]::Button)))
      $b = $btns | Where-Object { $_.Current.Name -and $_.Current.Name -like "*$pattern*" } | Select-Object -First 1
      if ($b) { $null = Click-Element $b; return $true }
      Start-Sleep -Milliseconds 200
    }
    return $false
  }
  foreach ($step in @('开始', '下一步', '一键滚到底', '同意', '跳过自检', '进入启动器', '完成')) {
    $null = Try-Click-Contains $step 1200
    Start-Sleep -Milliseconds 500
  }
  # UIA 的 SetFocus 只设 DOM 焦点，不保证窗口在前台；SendKeys 发给的是前台窗口，
  # 所以必须先把窗口真正带到前台，否则会把"没在前台"误判成"键盘失效"。
  $hwnd = [IntPtr]$window.Current.NativeWindowHandle
  [void][KbdWin]::ShowWindow($hwnd, 9)          # SW_RESTORE
  [void][KbdWin]::SetForegroundWindow($hwnd)
  try { $window.SetFocus() } catch { }
  Start-Sleep -Milliseconds 700
  $fg = [KbdWin]::GetForegroundWindow()
  Report ($fg -eq $hwnd) "启动器窗口在前台" "foreground=$fg / window=$hwnd"

  # 先看 UIA 能否看到 WebView 里的控件（主页没有输入框，所以先导航到设置页）
  $buttons = $window.FindAll([System.Windows.Automation.TreeScope]::Descendants,
    (New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Button)))
  $names = @($buttons | ForEach-Object { $_.Current.Name } | Where-Object { $_ } | Select-Object -First 12)
  Write-Host ("  UIA 可见按钮：" + ($names -join " / "))
  $settingsBtn = $buttons | Where-Object { $_.Current.Name -eq "设置" } | Select-Object -First 1
  if ($settingsBtn) {
    try {
      $null = Click-Element $settingsBtn
      Write-Host "  已用真实鼠标点击打开「启动器设置」"
      Start-Sleep -Milliseconds 1200
      # 个性化页签没有文本输入框，切到「账户」页签（有 Azure 应用 ID 输入框）
      $tabButtons = $window.FindAll([System.Windows.Automation.TreeScope]::Descendants,
        (New-Object System.Windows.Automation.PropertyCondition(
          [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
          [System.Windows.Automation.ControlType]::Button)))
      $accountTab = $tabButtons | Where-Object { $_.Current.Name -eq "账户" } | Select-Object -First 1
      if ($accountTab) {
        try {
          $null = Click-Element $accountTab
          Write-Host "  已用真实鼠标点击切到「账户」页签"
          Start-Sleep -Milliseconds 1000
        } catch { }
      }
    } catch { Write-Host "  Invoke 失败：$($_.Exception.Message)" }
  }

  # WebView2 对 UIA 暴露 DOM；找第一个可编辑控件（Edit）
  $editCond = New-Object System.Windows.Automation.PropertyCondition(
    [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
    [System.Windows.Automation.ControlType]::Edit)
  # 设置页已改为单页长滚动：DOM 里同时存在多个锚点的输入框，
  # 必须选「在当前视口内可见」的那一个（否则会测到别的锚点，例如窗口宽）。
  $edits = $window.FindAll([System.Windows.Automation.TreeScope]::Descendants, $editCond)
  $wr = $window.Current.BoundingRectangle
  $edit = $null
  foreach ($candidate in $edits) {
    $r = $candidate.Current.BoundingRectangle
    if ($r.Width -gt 1 -and $r.Height -gt 1 -and $r.Top -ge $wr.Top -and $r.Bottom -le $wr.Bottom) { $edit = $candidate; break }
  }
  if (-not $edit -and $edits.Count -gt 0) { $edit = $edits[0] }
  Report ($null -ne $edit) "找到输入框（UIA Edit）" $(if ($edit) { $edit.Current.ClassName + " / " + $edit.Current.Name } else { "无" })

  if ($edit) {
    # 真实鼠标点击输入框中心：UIA 的 SetFocus 只设 DOM 焦点，不把 Windows 键盘焦点交给 WebView2，
    # 用它测"能不能打字"会得到假阴性（2026-12 踩过，误报过一次"键盘全失效"）。
    $r = $edit.Current.BoundingRectangle
    $cx = [int]($r.X + $r.Width / 2); $cy = [int]($r.Y + $r.Height / 2)
    [void][KbdWin]::SetCursorPos($cx, $cy)
    Start-Sleep -Milliseconds 200
    [KbdWin]::mouse_event(0x0002, 0, 0, 0, [UIntPtr]::Zero)  # LEFTDOWN
    [KbdWin]::mouse_event(0x0004, 0, 0, 0, [UIntPtr]::Zero)  # LEFTUP
    Start-Sleep -Milliseconds 500
    $focused = [System.Windows.Automation.AutomationElement]::FocusedElement
    Report ($null -ne $focused -and $focused.Current.ControlType -eq [System.Windows.Automation.ControlType]::Edit) `
      "输入框持有键盘焦点" $(if ($focused) { $focused.Current.ClassName } else { "焦点为空" })

    # 真实按键：模拟用户输入
    [System.Windows.Forms.SendKeys]::SendWait("kbdprobe")
    Start-Sleep -Milliseconds 700

    $value = $null
    try {
      $valuePattern = $edit.GetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern)
      $value = $valuePattern.Current.Value
    } catch {
      Report $false "读取输入框 Value" $_.Exception.Message
    }
    # 判定分两层：字符是否「到达」、是否被「原样接受」。
    # 2026-12 实测：真实点击后字符会到达，但被输入法（IME）处理变形（kbdprobe → k'b'd'probe），
    # 这属于 IME 交互问题，不是键盘事件丢失。两层分开报，避免把 IME 问题误判成"键盘完全无效"。
    $arrived = $value -and $value -match '[a-zA-Z]'
    Report ([bool]$arrived) "按键到达了输入框" "value=$([string]::IsNullOrEmpty($value) ? '<空>' : $value)"
    if ($arrived) {
      $verbatim = $value -eq "kbdprobe"
      if ($verbatim) { Write-Host "  [PASS] 字符被原样接受：value='$value'" } else { Write-Host "  [WARN] 字符到达但被输入法改写（非失败，仅提示）：value='$value'" }
      if (-not $verbatim) {
        Write-Host "  ⚠ 字符到达但被改写：高度怀疑输入法（IME）交互异常。"
        Write-Host "    请确认：① 当前是否中文输入法？② 切到 ENG 再试是否正常？"
      }
    }

    if ($value -ne "kbdprobe") {
      # workaround 假设：点窗口外再点回来会重建键盘路由（CEF/WebView2 冷启动焦点问题）
      Write-Host "  → 尝试 workaround：点击窗口外再回到窗口"
      $rect = $window.Current.BoundingRectangle
      [System.Windows.Forms.Cursor]::Position = New-Object System.Drawing.Point(
        [int]($rect.Right + 120), [int]($rect.Top + 40))
      Start-Sleep -Milliseconds 200
      $window.SetFocus()
      Start-Sleep -Milliseconds 300
      try { $edit.SetFocus() } catch { }
      Start-Sleep -Milliseconds 300
      [System.Windows.Forms.SendKeys]::SendWait("kbdprobe")
      Start-Sleep -Milliseconds 700
      try {
        $valuePattern = $edit.GetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern)
        $value = $valuePattern.Current.Value
      } catch { }
      Write-Host "  [INFO] workaround 后 value='$([string]::IsNullOrEmpty($value) ? '<空>' : $value)'（此步仅参考，不计失败）"
    }
  }
} finally {
  Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
  Start-Sleep -Seconds 1
  Get-Process java, javaw -ErrorAction SilentlyContinue |
    Where-Object { $_.StartTime -gt (Get-Date).AddMinutes(-3) } |
    Stop-Process -Force -ErrorAction SilentlyContinue
  Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
}

if ($problems.Count -gt 0) {
  Write-Host "`n键盘探针失败 $($problems.Count) 项："
  $problems | ForEach-Object { Write-Host "  - $_" }
  exit 1
}
Write-Host "`n键盘探针全部通过 ✔"
exit 0
