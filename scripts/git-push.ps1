# 稳定推送：git 全局配置指向本地代理（7897），但代理会挂/换模式。
# 本脚本按"代理 → 直连 → 再等 → 重试"轮换，避免单次失败阻断。
param([string[]]$ExtraArgs = @())
$ErrorActionPreference = "Continue"
$env:GIT_TERMINAL_PROMPT = "0"
$proxy = "http://127.0.0.1:7897"
$attempts = @(
  @{ name = "proxy"; args = @("-c", "http.proxy=$proxy", "-c", "https.proxy=$proxy") },
  @{ name = "direct"; args = @("-c", "http.proxy=", "-c", "https.proxy=") }
)
for ($round = 1; $round -le 3; $round++) {
  foreach ($a in $attempts) {
    $out = & git @($a.args) push @($ExtraArgs) origin 2>&1
    if ($LASTEXITCODE -eq 0) {
      Write-Host "[push] OK via $($a.name) (round $round)"
      $out | Select-Object -Last 2 | ForEach-Object { Write-Host "  $_" }
      exit 0
    }
    Write-Host "[push] $($a.name) failed: $(($out | Select-Object -Last 1))"
  }
  Start-Sleep -Seconds 5
}
Write-Host "[push] FAILED after 3 rounds（本地提交仍在，代理恢复后重跑本脚本即可）"
exit 1