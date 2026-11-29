param(
    [Parameter(Position = 0)]
    [string]$Case = "",
    [Alias("NoClear")]
    [switch]$Append,
    [switch]$ApplyRules,
    [switch]$ClearRules,
    [switch]$InstallApk,
    [string]$Model = "",
    [string]$Device = ""
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$repoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")

function Resolve-AdbPath {
    $cmd = Get-Command "adb" -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }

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

# Optional APK reinstall or stale-APK warning check
$localApk = Join-Path $repoRoot "app\build\outputs\apk\debug\app-debug.apk"
if ($InstallApk) {
    if (Test-Path $localApk) {
        Write-Host ">>> Reinstalling latest local app-debug.apk onto emulator..." -ForegroundColor Magenta
        & $adb @deviceArgs install -r -t -g $localApk | Out-Null
        & $adb @deviceArgs shell am start -n "com.example.inboxzero/.MainActivity" | Out-Null
        Start-Sleep -Milliseconds 1200
    } else {
        Write-Host "[WARN] app-debug.apk not found at $localApk; skipping -InstallApk." -ForegroundColor Yellow
    }
} elseif (Test-Path $localApk) {
    try {
        $apkWriteTime = (Get-Item $localApk).LastWriteTime
        $pkgDump = & $adb @deviceArgs shell dumpsys package com.example.inboxzero
        $matchLine = $pkgDump | Select-String "lastUpdateTime=(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2})" | Select-Object -First 1
        if ($matchLine) {
            $installedTime = [datetime]::ParseExact($matchLine.Matches[0].Groups[1].Value, "yyyy-MM-dd HH:mm:ss", $null)
            if (($apkWriteTime - $installedTime).TotalMinutes -gt 2) {
                Write-Host "[WARN] Local app-debug.apk ($($apkWriteTime.ToString('MM-dd HH:mm'))) is newer than emulator base APK ($($installedTime.ToString('MM-dd HH:mm')))." -ForegroundColor Yellow
                Write-Host "       If you changed Kotlin code recently, add '-InstallApk' or run Stop + Run in Android Studio." -ForegroundColor DarkYellow
            }
        }
    } catch {
        # Ignore locale/time parsing differences silently
    }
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
    Write-Host "  [0] Clear & Reset Database Only (reset_db.ps1)" -ForegroundColor Yellow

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

# Step 1: Always invoke reset_db.ps1 first to clean dirty data & cancel timers unless -Append is specified
if (-not $Append) {
    Write-Host ">>> [Step 1/2] Calling reset_db.ps1 to clean dirty database & cancel pending timers..." -ForegroundColor Yellow
    & (Join-Path $PSScriptRoot "reset_db.ps1") -Device $Device -Model $Model -ClearRules:$ClearRules
    Start-Sleep -Milliseconds 400
} else {
    Write-Host ">>> [Step 1/2] Append mode (-Append): keeping existing messages on screen." -ForegroundColor DarkYellow
}

# Step 2: Push selected test case payload and trigger replay
$remoteDir = "/sdcard/Android/data/com.example.inboxzero/cache"
$remoteFileName = "debug_seed_payload.json"
$remoteFullPath = "$remoteDir/$remoteFileName"

& $adb @deviceArgs shell mkdir -p $remoteDir | Out-Null
Write-Host ">>> [Step 2/2] Injecting test case [$($selectedFile.Name)] (ApplyRules=$ApplyRules)..." -ForegroundColor Cyan
& $adb @deviceArgs push $selectedFile.FullName $remoteFullPath | Out-Null

$broadcastArgs = @()
$broadcastArgs += $deviceArgs
$broadcastArgs += @(
    "shell", "am", "broadcast",
    "-n", "com.example.inboxzero/com.example.inboxzero.debug.DebugSeedReceiver",
    "-a", "com.example.inboxzero.debug.ACTION_INJECT_SEED",
    "--es", "file_name", $remoteFileName
)

if ($ApplyRules) {
    $broadcastArgs += @("--ez", "apply_rules", "true")
}
if ($Append -and $Model -ne "") {
    $broadcastArgs += @("--es", "set_model", $Model)
}

$out = & $adb @broadcastArgs
Write-Host $out -ForegroundColor DarkGray
Write-Host "[OK] Injected [$($selectedFile.Name)]! Watch emulator screen & Logcat (InboxZero_AI_Benchmark)." -ForegroundColor Green
