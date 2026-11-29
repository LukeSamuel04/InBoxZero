param(
    [switch]$ResetPrefs,
    [switch]$ClearRules,
    [string]$Model = "",
    [string]$Device = ""
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

function Resolve-AdbPath {
    $cmd = Get-Command "adb" -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }

    $repoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
    $localProps = Join-Path $repoRoot "local.properties"
    if (Test-Path $localProps) {
        $lines = Get-Content $localProps
        foreach ($line in $lines) {
            if ($line -match "^sdk\.dir=(.+)$") {
                $rawSdk = $Matches[1].Trim() -replace "\\:", ":" -replace "\\\\", "\"
                $candidate = Join-Path $rawSdk "platform-tools\adb.exe"
                if (Test-Path $candidate) { return $candidate }
            }
        }
    }

    $defaultSdk = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
    if (Test-Path $defaultSdk) { return $defaultSdk }

    throw "Could not find adb.exe. Please ensure Android SDK platform-tools is installed."
}

$adb = Resolve-AdbPath
$deviceArgs = @()
if ($Device -ne "") {
    $deviceArgs = @("-s", $Device)
}

# Verify at least one emulator/device is online
$devicesOut = & $adb @deviceArgs get-state 2>&1
if ($LASTEXITCODE -ne 0) {
    Write-Host "[ERROR] No active Android emulator/device detected ($devicesOut)." -ForegroundColor Red
    exit 1
}

# Keep ADB reverse tunnel for local Ollama active
& $adb @deviceArgs reverse tcp:11434 tcp:11434 | Out-Null

$broadcastArgs = @()
$broadcastArgs += $deviceArgs
$broadcastArgs += @(
    "shell", "am", "broadcast",
    "-n", "com.example.inboxzero/com.example.inboxzero.debug.DebugSeedReceiver",
    "-a", "com.example.inboxzero.debug.ACTION_RESET_DB"
)

if ($ResetPrefs) {
    $broadcastArgs += @("--ez", "reset_prefs", "true")
}
if ($ClearRules) {
    $broadcastArgs += @("--ez", "clear_rules", "true")
}
if ($Model -ne "") {
    $broadcastArgs += @("--es", "set_model", $Model)
}

Write-Host ">>> Sending DB Clear & Reset command to InboxZero..." -ForegroundColor Cyan
$out = & $adb @broadcastArgs
Write-Host $out -ForegroundColor DarkGray

if ($ResetPrefs) {
    Write-Host "[OK] Database cleared, rules cleared & preferences restored to defaults." -ForegroundColor Green
} elseif ($ClearRules) {
    Write-Host "[OK] Database (hot + cold) AND intercept rules cleared." -ForegroundColor Green
} elseif ($Model -ne "") {
    Write-Host "[OK] Database cleared (existing rules preserved) & active AI model switched to [$Model]." -ForegroundColor Green
} else {
    Write-Host "[OK] Database (hot + cold tables) cleared (existing rules preserved) & pending AI timers cancelled." -ForegroundColor Green
}
