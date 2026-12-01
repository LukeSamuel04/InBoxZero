param(
    [switch]$Rebuild,
    [switch]$SkipInstall,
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
        throw "No authorized Android device detected. Enable 'USB Debugging' on your phone and tap 'Allow' on the prompt."
    }

    $physicalSerials = @($onlineSerials | Where-Object { $_ -notlike "emulator-*" })
    if ($physicalSerials.Count -ge 1) {
        if ($onlineSerials.Count -gt 1) {
            Write-Host ">>> Multiple devices connected ($($onlineSerials -join ', ')); auto-selected physical phone: $($physicalSerials[0])" -ForegroundColor Cyan
        }
        return $physicalSerials[0]
    }

    Write-Host "[WARN] No physical USB phone detected; falling back to connected emulator: $($onlineSerials[0])" -ForegroundColor Yellow
    return $onlineSerials[0]
}

$adb = Resolve-AdbPath
$targetSerial = Select-TargetDevice -adbExe $adb -explicitSerial $Device
$deviceArgs = @("-s", $targetSerial)

$brand = (& $adb @deviceArgs shell getprop ro.product.manufacturer 2>$null).Trim()
$model = (& $adb @deviceArgs shell getprop ro.product.model 2>$null).Trim()
$sdk = (& $adb @deviceArgs shell getprop ro.build.version.sdk 2>$null).Trim()
$rel = (& $adb @deviceArgs shell getprop ro.build.version.release 2>$null).Trim()
Write-Host "==========================================================" -ForegroundColor Cyan
Write-Host "  InboxZero Real-Device One-Click Deployment & Sniffer    " -ForegroundColor Cyan
Write-Host "  Device : $brand $model ($targetSerial)                  " -ForegroundColor Green
Write-Host "  OS     : Android $rel (API $sdk)                        " -ForegroundColor Green
Write-Host "==========================================================" -ForegroundColor Cyan

$apkPath = Join-Path $repoRoot "app\build\outputs\apk\debug\app-debug.apk"
if ($Rebuild -or -not (Test-Path $apkPath)) {
    Write-Host ">>> [1/5] Building latest Debug APK (assembleDebug)..." -ForegroundColor Cyan
    Push-Location $repoRoot
    try {
        $jbrCandidate = "C:\Users\Work\DevTools\AndroidStudio\jbr"
        if ((-not $env:JAVA_HOME) -and (Test-Path $jbrCandidate)) {
            $env:JAVA_HOME = $jbrCandidate
        }
        & .\gradlew.bat assembleDebug
        if ($LASTEXITCODE -ne 0) { throw "Gradle assembleDebug failed." }
    } finally {
        Pop-Location
    }
} else {
    Write-Host ">>> [1/5] Using existing Debug APK: $apkPath (pass -Rebuild to recompile)" -ForegroundColor Gray
}

if (-not $SkipInstall) {
    Write-Host ">>> [2/5] Installing app-debug.apk onto $targetSerial..." -ForegroundColor Cyan
    Write-Host "    [IMPORTANT] Keep your phone UNLOCKED and watch the phone screen!" -ForegroundColor Yellow
    Write-Host "    If vivo/Xiaomi pops up an install prompt, tap 'Continue Install' (继续安装) immediately!" -ForegroundColor Yellow
    & $adb @deviceArgs install -r -t $apkPath
    if ($LASTEXITCODE -ne 0) {
        Write-Host "[ERROR] APK installation was rejected by the phone." -ForegroundColor Red
        Write-Host "  Fix for vivo / iQOO (OriginOS):" -ForegroundColor Yellow
        Write-Host "    1. Keep phone screen UNLOCKED while running this command, and tap '继续安装' (or enter lockscreen password/fingerprint) on the popup!" -ForegroundColor White
        Write-Host "    2. Or check Settings -> Security (安全) -> More Security Settings (更多安全设置) -> Install via USB / Unknown App Install." -ForegroundColor White
        Write-Host "    3. Or click the green Run (▶) button next to 'vivo V2443BA' at the top of Android Studio, then run: .\script\setup_real_device.ps1 -SkipInstall" -ForegroundColor Cyan
        exit 1
    }
} else {
    Write-Host ">>> [2/5] Skipping APK install (-SkipInstall)." -ForegroundColor Gray
}

$component = "com.example.inboxzero/com.example.inboxzero.core.notificationlistening.service.NotificationInterceptService"
Write-Host ">>> [3/5] Unlocking Restricted Settings & force-rebinding NotificationListenerService via ADB..." -ForegroundColor Cyan
$ErrorActionPreference = "Continue"
& $adb @deviceArgs shell appops set com.example.inboxzero ACCESS_RESTRICTED_SETTINGS allow 2>&1 | Out-Null
# Force false -> true transition so OEM NotificationManagerService rebinds after APK update (adb install -r)
& $adb @deviceArgs shell cmd notification disallow_listener $component 2>&1 | Out-Null
Start-Sleep -Milliseconds 400
$grantOut = (& $adb @deviceArgs shell cmd notification allow_listener $component 2>&1) -join " "
Start-Sleep -Milliseconds 600
$listenersOut = (& $adb @deviceArgs shell settings get secure enabled_notification_listeners 2>&1) -join " "
$liveDump = (& $adb @deviceArgs shell dumpsys notification --noredact 2>&1 | Select-String "NotificationInterceptService.*Stub") -join " "
$ErrorActionPreference = "Stop"

if ($liveDump -ne "") {
    Write-Host "[OK] NotificationInterceptService is LIVE and bound in system server!" -ForegroundColor Green
} elseif ($listenersOut -match "com\.example\.inboxzero") {
    Write-Host "[WARN] Permission is ON, but OEM ROM delayed live service binding. Opening InboxZero will auto-rebind." -ForegroundColor Yellow
} else {
    Write-Host "[WARN] ADB auto-grant was blocked by OEM security ($grantOut)." -ForegroundColor Yellow
    Write-Host "       -> Either enable 'USB debugging (Security settings)' in Developer Options," -ForegroundColor Yellow
    Write-Host "       -> OR tap 'Service & Permissions -> Grant' inside InboxZero Settings on your phone." -ForegroundColor Yellow
}

Write-Host ">>> [4/5] Adding InboxZero to Doze / Battery Optimization whitelist..." -ForegroundColor Cyan
$ErrorActionPreference = "Continue"
& $adb @deviceArgs shell dumpsys deviceidle whitelist +com.example.inboxzero | Out-Null
$ErrorActionPreference = "Stop"

Write-Host ">>> [5/5] Establishing USB Ollama Tunnel (Phone 127.0.0.1:11434 -> PC 127.0.0.1:11434)..." -ForegroundColor Cyan
& (Join-Path $PSScriptRoot "connect_usb_tunnel.ps1") -Device $targetSerial

& $adb @deviceArgs shell am start -n "com.example.inboxzero/.MainActivity" | Out-Null
Write-Host ""
Write-Host "[READY] InboxZero is running on $brand $model!" -ForegroundColor Green
Write-Host "Next: Let your phone receive real notifications (WeChat, Email, QQ, SMS), then run:" -ForegroundColor Cyan
Write-Host "      .\script\pull_raw_logs.ps1" -ForegroundColor White
