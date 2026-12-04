param(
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

Write-Host ">>> [1/3] Triggering full diagnostic .zip export on [$targetSerial]..." -ForegroundColor Cyan
$bcastArgs = @()
$bcastArgs += $deviceArgs
$bcastArgs += @(
    "shell", "am", "broadcast",
    "-n", "com.example.inboxzero/com.example.inboxzero.debug.DebugSeedReceiver",
    "-a", "com.example.inboxzero.debug.ACTION_EXPORT_DIAGNOSTIC_ZIP"
)

$bcastOut = (& $adb @bcastArgs) -join "`n"
Write-Host "    Broadcast response: $bcastOut" -ForegroundColor DarkGray

if ($bcastOut -notmatch 'data="OK\|file=([^|]+)\|msgs=(\d+)\|raws=(\d+)') {
    throw "Failed to generate diagnostic zip on device. Response:`n$bcastOut"
}

$zipFileName = $Matches[1]
$msgCount = $Matches[2]
$rawCount = $Matches[3]

$outRoot = Join-Path $repoRoot "captures\diagnostic_exports"
if (-not (Test-Path $outRoot)) {
    New-Item -ItemType Directory -Path $outRoot -Force | Out-Null
}

$localZipPath = Join-Path $outRoot $zipFileName
if (Test-Path $localZipPath) { Remove-Item $localZipPath -Force }

Write-Host ">>> [2/3] Pulling [$zipFileName] (msgs=$msgCount, raws=$rawCount)..." -ForegroundColor Cyan
$remoteExt = "/sdcard/Android/data/com.example.inboxzero/cache/exports/$zipFileName"
$ErrorActionPreference = "Continue"
& $adb @deviceArgs pull $remoteExt $localZipPath 2>&1 | Out-Null
$ErrorActionPreference = "Stop"

if (-not ((Test-Path $localZipPath) -and ((Get-Item $localZipPath).Length -gt 0))) {
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $adb
    $psi.Arguments = "-s $targetSerial exec-out run-as com.example.inboxzero cat cache/exports/$zipFileName"
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.UseShellExecute = $false
    $proc = [System.Diagnostics.Process]::Start($psi)
    $ms = New-Object System.IO.MemoryStream
    $proc.StandardOutput.BaseStream.CopyTo($ms)
    $proc.WaitForExit()
    if ($proc.ExitCode -eq 0 -and $ms.Length -gt 0) {
        [System.IO.File]::WriteAllBytes($localZipPath, $ms.ToArray())
    } else {
        throw "Failed to pull $zipFileName from device."
    }
}

$unpackDir = Join-Path $outRoot ([System.IO.Path]::GetFileNameWithoutExtension($zipFileName))
if (Test-Path $unpackDir) { Remove-Item $unpackDir -Recurse -Force }
Write-Host ">>> [3/3] Extracting diagnostic bundle to [$unpackDir]..." -ForegroundColor Cyan
Expand-Archive -Path $localZipPath -DestinationPath $unpackDir -Force

Write-Host ""
Write-Host "[OK] Full diagnostic archive exported & unpacked!" -ForegroundColor Green
Write-Host "  -> Zip File     : $localZipPath" -ForegroundColor White
Write-Host "  -> Unpacked Dir : $unpackDir" -ForegroundColor Cyan
Get-ChildItem $unpackDir | Select-Object Name, Length | Format-Table -AutoSize
