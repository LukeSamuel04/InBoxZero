param(
    [Parameter(Position = 0)]
    [string]$Case = "",
    [switch]$Clear,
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
$casesDir = Join-Path $PSScriptRoot "cases"
$caseFiles = @(Get-ChildItem -Path $casesDir -Filter "*.json" | Sort-Object Name)

if ($caseFiles.Count -eq 0) {
    Write-Host "[ERROR] No test case JSON files found in $casesDir" -ForegroundColor Red
    exit 1
}

$deviceArgs = @()
if ($Device -ne "") {
    $deviceArgs = @("-s", $Device)
}

$stateOut = & $adb @deviceArgs get-state 2>&1
if ($LASTEXITCODE -ne 0) {
    Write-Host "[ERROR] No active Android emulator/device detected ($stateOut)." -ForegroundColor Red
    exit 1
}

# Ensure ADB reverse tunnel (emulator 127.0.0.1:11434 -> host Windows 127.0.0.1:11434 Ollama) is active
& $adb @deviceArgs reverse tcp:11434 tcp:11434 | Out-Null

$selectedFile = $null

if ($Case -ne "") {
    if (Test-Path $Case) {
        $selectedFile = Get-Item $Case
    } else {
        $exactOrPartial = $caseFiles | Where-Object {
            $_.Name -eq $Case -or $_.BaseName -eq $Case -or $_.Name -like "*$Case*"
        } | Select-Object -First 1

        if ($exactOrPartial) {
            $selectedFile = $exactOrPartial
        } elseif ($Case -match "^\d+$") {
            $idx = [int]$Case - 1
            if ($idx -ge 0 -and $idx -lt $caseFiles.Count) {
                $selectedFile = $caseFiles[$idx]
            }
        }
    }

    if (-not $selectedFile) {
        Write-Host "[ERROR] Could not match test case '$Case'." -ForegroundColor Red
        exit 1
    }
} else {
    Write-Host ""
    Write-Host "==========================================================" -ForegroundColor Cyan
    Write-Host "   InboxZero Remote Seed & AI Test Injector (Emulator)    " -ForegroundColor Cyan
    Write-Host "==========================================================" -ForegroundColor Cyan
    Write-Host "  [0] Clear & Reset Database (reset_db.ps1)" -ForegroundColor Yellow

    for ($i = 0; $i -lt $caseFiles.Count; $i++) {
        $f = $caseFiles[$i]
        $jsonText = [System.IO.File]::ReadAllText($f.FullName, [System.Text.Encoding]::UTF8)
        $parsed = $jsonText | ConvertFrom-Json
        $num = $i + 1
        Write-Host ("  [{0}] {1}" -f $num, $f.Name) -ForegroundColor Green
        Write-Host ("      -> {0} ({1} msgs)" -f $parsed.name, $parsed.messages.Count) -ForegroundColor Gray
    }
    Write-Host "==========================================================" -ForegroundColor Cyan
    $choice = Read-Host "Select case number (0..$($caseFiles.Count))"

    if ($choice -eq "0") {
        & (Join-Path $PSScriptRoot "reset_db.ps1") -Device $Device -Model $Model
        exit 0
    }

    if ($choice -match "^\d+$") {
        $idx = [int]$choice - 1
        if ($idx -ge 0 -and $idx -lt $caseFiles.Count) {
            $selectedFile = $caseFiles[$idx]
        }
    }

    if (-not $selectedFile) {
        Write-Host "[ABORT] Invalid selection." -ForegroundColor Red
        exit 1
    }
}

$remoteDir = "/sdcard/Android/data/com.example.inboxzero/cache"
$remoteFileName = "debug_seed_payload.json"
$remoteFullPath = "$remoteDir/$remoteFileName"

Write-Host ">>> Preparing remote cache directory on emulator..." -ForegroundColor DarkCyan
& $adb @deviceArgs shell mkdir -p $remoteDir | Out-Null

Write-Host ">>> Pushing test case [$($selectedFile.Name)]..." -ForegroundColor Cyan
& $adb @deviceArgs push $selectedFile.FullName $remoteFullPath | Out-Null

$broadcastArgs = @()
$broadcastArgs += $deviceArgs
$broadcastArgs += @(
    "shell", "am", "broadcast",
    "-n", "com.example.inboxzero/com.example.inboxzero.debug.DebugSeedReceiver",
    "-a", "com.example.inboxzero.debug.ACTION_INJECT_SEED",
    "--es", "file_name", $remoteFileName
)

if ($Clear) {
    $broadcastArgs += @("--ez", "clear_before", "true")
}
if ($Model -ne "") {
    $broadcastArgs += @("--es", "set_model", $Model)
}

$out = & $adb @broadcastArgs
Write-Host $out -ForegroundColor DarkGray
Write-Host "[OK] Injected [$($selectedFile.Name)] into InboxZero! Watch emulator screen & Logcat (InboxZero_AI_Benchmark)." -ForegroundColor Green
