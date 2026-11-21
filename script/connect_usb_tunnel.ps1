param(
    [string]$Device = ""
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$repoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")

function Resolve-AdbPath {
    $cmd = Get-Command "adb" -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }

    $localProps = Join-Path $repoRoot "local.properties"
    if (Test-Path $localProps) {
        foreach ($line in (Get-Content $localProps)) {
            if ($line -match "^sdk\.dir=(.+)$") {
                $rawSdk = $Matches[1].Trim() -replace "\\:", ":" -replace "\\\\", "\"
                $candidate = Join-Path $rawSdk "platform-tools\adb.exe"
                if (Test-Path $candidate) { return $candidate }
            }
        }
    }

    $defaultSdk = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
    if (Test-Path $defaultSdk) { return $defaultSdk }

    throw "Could not find adb.exe. Please install Android SDK platform-tools."
}

$adb = Resolve-AdbPath
$deviceArgs = @()
if ($Device -ne "") { $deviceArgs = @("-s", $Device) }

Write-Host ">>> Checking connected Android USB device / emulator..." -ForegroundColor Cyan
$devices = & $adb devices
Write-Host $devices -ForegroundColor Gray

& $adb @deviceArgs reverse tcp:11434 tcp:11434
if ($LASTEXITCODE -ne 0) {
    Write-Host "[ERROR] Failed to establish USB/ADB tunnel. Ensure USB Debugging is enabled on your phone." -ForegroundColor Red
    exit 1
}

Write-Host "[OK] USB Tunnel Active: Phone 127.0.0.1:11434 <===> PC 127.0.0.1:11434 (Ollama)" -ForegroundColor Green
$reverseList = & $adb @deviceArgs reverse --list
if ($reverseList) {
    Write-Host "     Active ADB Reverse Rules: $reverseList" -ForegroundColor DarkGray
}

try {
    $modelsResp = Invoke-RestMethod -Uri "http://127.0.0.1:11434/v1/models" -Method Get -TimeoutSec 3
    $names = @($modelsResp.data | ForEach-Object { $_.id }) -join ", "
    Write-Host "[OK] Host Ollama is online! Installed models: $names" -ForegroundColor Green
} catch {
    Write-Host "[WARN] Tunnel is established, but local Ollama (127.0.0.1:11434) did not respond. Please start Ollama on Windows." -ForegroundColor Yellow
}
