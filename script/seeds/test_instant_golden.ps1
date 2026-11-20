param(
    [switch]$AppendCode,
    [switch]$InstallApk,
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

if (-not $AppendCode) {
    Write-Host ">>> Launching Golden Instant & Anti-Trap Suite (02_instant_golden_and_trap.json)..." -ForegroundColor Yellow
    $forwardArgs = @{
        Case = "02_instant_golden_and_trap.json"
    }
    if ($InstallApk) { $forwardArgs["InstallApk"] = $true }
    if ($Model -ne "") { $forwardArgs["Model"] = $Model }
    if ($Device -ne "") { $forwardArgs["Device"] = $Device }

    & (Join-Path $PSScriptRoot "inject_seed.ps1") @forwardArgs
    Write-Host ""
    Write-Host "[TIP] Watch the emulator:" -ForegroundColor Cyan
    Write-Host "  1. SF pickup code [A2-3-8091] stays permanently in Focus list with [Copy] chip (NO 30s expiry!)." -ForegroundColor Gray
    Write-Host "  2. Roommate OTP complaint & JD 'VIP888' promo are rejected by AI (NOT Golden Cards)." -ForegroundColor Gray
    Write-Host "  3. Three real 2FA/OTP cards (Authenticator, CMB 839204, GitHub 491082) pin at VERY TOP (#1 newest)." -ForegroundColor Gray
    Write-Host "  4. After 30s -> Golden Cards tuck neatly into '⏳ Expired Verification Codes' bar right below top (isolated from ads)!" -ForegroundColor Gray
    Write-Host "  5. Run with '-AppendCode' anytime to stack one extra live random OTP without clearing DB!" -ForegroundColor Gray
    exit 0
}

# -AppendCode mode: dynamically generate a random 6-digit OTP and stack onto current inbox without clearing
$adb = Resolve-AdbPath
$deviceArgs = @()
if ($Device -ne "") {
    $deviceArgs = @("-s", $Device)
}

& $adb @deviceArgs reverse tcp:11434 tcp:11434 | Out-Null

$randOtp = Get-Random -Minimum 100000 -Maximum 999999
$dynamicPayload = @{
    name = "Dynamic OTP #$randOtp"
    clearBefore = $false
    messages = @(
        @{
            delayMs = 0
            packageName = "com.github.android"
            messageType = 3
            senderName = "GitHub 2FA"
            content = "[GitHub] Verification code: $randOtp. Enter this code within 5 minutes to confirm your sign-in."
        }
    )
} | ConvertTo-Json -Depth 5

$tempLocal = Join-Path $env:TEMP "inboxzero_dynamic_otp.json"
[System.IO.File]::WriteAllText($tempLocal, $dynamicPayload, (New-Object System.Text.UTF8Encoding($false)))

$remoteDir = "/sdcard/Android/data/com.example.inboxzero/cache"
$remoteFile = "debug_dynamic_otp.json"

& $adb @deviceArgs shell mkdir -p $remoteDir | Out-Null
& $adb @deviceArgs push $tempLocal "$remoteDir/$remoteFile" | Out-Null
Remove-Item $tempLocal -Force -ErrorAction SilentlyContinue

$broadcastArgs = @()
$broadcastArgs += $deviceArgs
$broadcastArgs += @(
    "shell", "am", "broadcast",
    "-n", "com.example.inboxzero/com.example.inboxzero.debug.DebugSeedReceiver",
    "-a", "com.example.inboxzero.debug.ACTION_INJECT_SEED",
    "--es", "file_name", $remoteFile
)
& $adb @broadcastArgs | Out-Null
Write-Host "[OK] Stacked fresh live OTP [$randOtp] via 0ms AI fast-track! ( Existing cards kept intact )" -ForegroundColor Green
