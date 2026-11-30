param(
    [int]$Limit = 80,
    [string]$Package = "",
    [switch]$IncludeSeeds,
    [switch]$WatchLogcat,
    [string]$Device = ""
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path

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

function Select-TargetDevice([string]$adbExe, [string]$explicitSerial) {
    if ($explicitSerial -ne "") { return $explicitSerial }

    $rawLines = & $adbExe devices
    $onlineSerials = @()
    foreach ($line in $rawLines) {
        if ($line -match "^(\S+)\s+device$") {
            $onlineSerials += $Matches[1]
        }
    }

    if ($onlineSerials.Count -eq 0) {
        throw "No connected Android device/emulator found."
    }

    $physicalSerials = @($onlineSerials | Where-Object { $_ -notlike "emulator-*" })
    if ($physicalSerials.Count -ge 1) {
        if ($onlineSerials.Count -gt 1) {
            Write-Host ">>> Auto-selected physical phone: $($physicalSerials[0])" -ForegroundColor Cyan
        }
        return $physicalSerials[0]
    }
    return $onlineSerials[0]
}

$adb = Resolve-AdbPath
$targetSerial = Select-TargetDevice -adbExe $adb -explicitSerial $Device
$deviceArgs = @("-s", $targetSerial)

if ($WatchLogcat) {
    Write-Host ">>> Streaming live raw notification sniffer logs from [$targetSerial] (Press Ctrl+C to stop)..." -ForegroundColor Cyan
    & $adb @deviceArgs logcat -v time -s InboxZero_RawSniffer:D InboxZero_Parser:D InboxZero_Scheduler:I
    exit 0
}

$excludeSeedVal = if ($IncludeSeeds) { "false" } else { "true" }
Write-Host ">>> [1/2] Requesting raw notification snapshot from [$targetSerial] (Limit=$Limit, Package='$Package', ExcludeSeeds=$excludeSeedVal)..." -ForegroundColor Cyan

$bcastArgs = @()
$bcastArgs += $deviceArgs
$bcastArgs += @(
    "shell", "am", "broadcast",
    "-n", "com.example.inboxzero/com.example.inboxzero.debug.DebugSeedReceiver",
    "-a", "com.example.inboxzero.debug.ACTION_DUMP_RAW_LOGS",
    "--ei", "limit", "$Limit",
    "--ez", "exclude_seed", $excludeSeedVal
)
if ($Package -ne "") {
    $bcastArgs += @("--es", "pkg_filter", $Package)
}

$bcastOut = (& $adb @bcastArgs) -join "`n"
Write-Host "    Broadcast response: $bcastOut" -ForegroundColor DarkGray

$outDir = Join-Path $repoRoot "captures\sniffer"
if (-not (Test-Path $outDir)) {
    New-Item -ItemType Directory -Path $outDir -Force | Out-Null
}

$localLatestMd = Join-Path $outDir "raw_notifications_latest.md"
$localLatestJson = Join-Path $outDir "raw_notifications_latest.json"
$stamp = Get-Date -Format "yyyyMMdd_HHmmss"
$localArchiveMd = Join-Path $outDir "raw_notifications_$stamp.md"

function Pull-SnifferFile([string]$fileName, [string]$destPath) {
    if (Test-Path $destPath) { Remove-Item $destPath -Force }

    $remoteExt = "/sdcard/Android/data/com.example.inboxzero/cache/sniffer/$fileName"
    $ErrorActionPreference = "Continue"
    & $adb @deviceArgs pull $remoteExt $destPath 2>&1 | Out-Null
    $ErrorActionPreference = "Stop"

    if ((Test-Path $destPath) -and ((Get-Item $destPath).Length -gt 0)) {
        return $true
    }

    # Fallback via run-as internal cache (for Android 14+ scoped-storage shells)
    $ErrorActionPreference = "Continue"
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $adb
    $psi.Arguments = "-s $targetSerial exec-out run-as com.example.inboxzero cat cache/sniffer/$fileName"
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.UseShellExecute = $false
    $proc = [System.Diagnostics.Process]::Start($psi)
    $ms = New-Object System.IO.MemoryStream
    $proc.StandardOutput.BaseStream.CopyTo($ms)
    $proc.WaitForExit()
    $ErrorActionPreference = "Stop"

    if ($proc.ExitCode -eq 0 -and $ms.Length -gt 0) {
        [System.IO.File]::WriteAllBytes($destPath, $ms.ToArray())
        return $true
    }
    return $false
}

Write-Host ">>> [2/2] Pulling unpacked Markdown & JSON reports to PC..." -ForegroundColor Cyan
$okMd = Pull-SnifferFile -fileName "raw_notifications_latest.md" -destPath $localLatestMd
$okJson = Pull-SnifferFile -fileName "raw_notifications_latest.json" -destPath $localLatestJson

if (-not $okMd) {
    Write-Host "[ERROR] Failed to pull sniffer report. Make sure latest Debug APK is installed (run .\script\setup_real_device.ps1 -Rebuild)." -ForegroundColor Red
    exit 1
}

Copy-Item -Path $localLatestMd -Destination $localArchiveMd -Force

Write-Host ""
Write-Host "[OK] Raw notification structures exported successfully!" -ForegroundColor Green
Write-Host "  -> Latest Markdown Report : $localLatestMd" -ForegroundColor White
Write-Host "  -> Latest JSON Snapshot   : $localLatestJson" -ForegroundColor Gray
Write-Host "  -> Timestamped Archive    : $localArchiveMd" -ForegroundColor DarkGray

if ($okJson) {
    try {
        $jsonObj = ([System.IO.File]::ReadAllText($localLatestJson, [System.Text.Encoding]::UTF8)) | ConvertFrom-Json
        Write-Host ""
        Write-Host "Summary on [$($jsonObj.device)]: $($jsonObj.count) notification(s) captured." -ForegroundColor Cyan
        if ($jsonObj.items.Count -gt 0) {
            $grouped = $jsonObj.items | Group-Object packageName | Sort-Object Count -Descending
            foreach ($g in $grouped) {
                $sampleApp = $g.Group[0].appName
                Write-Host ("  - {0} ({1}): {2} item(s)" -f $sampleApp, $g.Name, $g.Count) -ForegroundColor Green
            }
        }
    } catch {
        # Ignore summary display errors
    }
}
