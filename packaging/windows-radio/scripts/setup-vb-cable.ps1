[CmdletBinding()]
param(
    [switch]$DryRun,
    [switch]$NonInteractive,
    [switch]$SimulateInstalled,
    [switch]$SimulateCancel
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$VendorZipName = 'VBCABLE_Driver_Pack46.zip'
$ExpectedSha256 = 'BC44E8974191A5A2427D6C979E2DAB08DBB09925F3F435DFA2F0BA3E45B6EB90'
$ExpectedPublisherPattern = 'BUREL VINCENT'

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$CompanionDir = Split-Path -Parent $ScriptDir
$VendorZip = Join-Path $CompanionDir $VendorZipName
$ShaFile = Join-Path $CompanionDir ($VendorZipName + '.sha256')

function Test-VbCableInstalled {
    param([switch]$ForceDetected)
    if ($ForceDetected) {
        return @{ Installed = $true; Detail = 'Simulated existing VB-Audio Virtual Cable driver' }
    }
    try {
        $soundDevices = Get-CimInstance -ClassName Win32_SoundDevice -ErrorAction SilentlyContinue
        foreach ($dev in $soundDevices) {
            if ($dev.Name -match 'VB-Audio Virtual Cable|VBCABLE') {
                return @{ Installed = $true; Detail = "Sound device: $($dev.Name) ($($dev.Status))" }
            }
        }
    } catch {}
    try {
        $renderRoot = 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\MMDevices\Audio\Render'
        if (Test-Path $renderRoot) {
            foreach ($ep in Get-ChildItem -Path $renderRoot -ErrorAction SilentlyContinue) {
                $propsPath = Join-Path $ep.PSPath 'Properties'
                if (Test-Path $propsPath) {
                    $props = Get-ItemProperty -Path $propsPath -ErrorAction SilentlyContinue
                    foreach ($p in $props.PSObject.Properties) {
                        if ($p.Value -is [string] -and $p.Value -match 'CABLE Input|VB-Audio Virtual Cable') {
                            return @{ Installed = $true; Detail = "Audio endpoint: $($p.Value)" }
                        }
                    }
                }
            }
        }
    } catch {}
    return @{ Installed = $false; Detail = 'Not detected' }
}

Write-Host '======================================================================' -ForegroundColor Cyan
Write-Host ' JEG Vehicle Radio — Optional Windows VB-CABLE Setup' -ForegroundColor Cyan
Write-Host '======================================================================' -ForegroundColor Cyan
Write-Host ' Product : VB-Audio VB-CABLE (regular free package, unmodified AS IS)'
Write-Host ' Origin  : www.vb-cable.com  (VB-Audio Software — Vincent Burel)'
Write-Host ' License : VB-CABLE is a donationware, all participations are welcome.'
Write-Host '           https://vb-audio.com/Services/licensing.htm'
Write-Host '           (Professional/institutional deploys require WebShop licenses.)'
Write-Host '----------------------------------------------------------------------'
if ($DryRun) {
    Write-Host '[DRY-RUN] No driver will be installed and no UAC elevation will occur.' -ForegroundColor Yellow
}

if (-not (Test-Path $VendorZip)) {
    Write-Error "Bundled vendor archive not found: $VendorZip"
    exit 2
}

$actualHash = (Get-FileHash -Path $VendorZip -Algorithm SHA256).Hash.ToUpperInvariant()
if ($actualHash -ne $ExpectedSha256) {
    Write-Error "SHA-256 mismatch for $VendorZipName against pinned vendor hash! Expected $ExpectedSha256, got $actualHash. Aborting."
    exit 3
}
if (Test-Path $ShaFile) {
    $line = (Get-Content $ShaFile -TotalCount 1).Trim()
    if ($line -notmatch '^([0-9A-Fa-f]{64})' -or $Matches[1].ToUpperInvariant() -ne $ExpectedSha256) {
        Write-Error "Checksum file $ShaFile does not match pinned vendor hash $ExpectedSha256. Aborting."
        exit 3
    }
}
Write-Host "[OK] Archive SHA-256 verified against pinned vendor hash: $actualHash" -ForegroundColor Green

$detect = Test-VbCableInstalled -ForceDetected:$SimulateInstalled
if ($detect.Installed) {
    Write-Host "[INFO] Existing VB-CABLE detected ($($detect.Detail))." -ForegroundColor Yellow
    Write-Host '       You do not need to reinstall unless you want to repair or remove it.'
} else {
    Write-Host '[INFO] Existing VB-CABLE driver: not detected.'
}

$setupExeName = if ([Environment]::Is64BitOperatingSystem) { 'VBCABLE_Setup_x64.exe' } else { 'VBCABLE_Setup.exe' }
$tempExtract = Join-Path $env:TEMP ('jeg-vbcable-setup-' + [guid]::NewGuid().ToString('N').Substring(0, 8))

try {
    New-Item -ItemType Directory -Force -Path $tempExtract | Out-Null
    Expand-Archive -Path $VendorZip -DestinationPath $tempExtract -Force
    $setupExe = Join-Path $tempExtract $setupExeName
    if (-not (Test-Path $setupExe)) {
        Write-Error "Expected native vendor installer '$setupExeName' not found inside $VendorZipName."
        exit 4
    }

    $sig = Get-AuthenticodeSignature -FilePath $setupExe
    $subject = if ($sig.SignerCertificate) { $sig.SignerCertificate.Subject } else { '<none>' }
    if ($sig.Status -ne 'Valid' -or $subject -notmatch $ExpectedPublisherPattern) {
        Write-Error "Publisher signature check failed for $setupExeName (Status=$($sig.Status), Subject=$subject). Aborting."
        exit 5
    }
    Write-Host "[OK] Native installer signature valid: $setupExeName ($subject)" -ForegroundColor Green

    Write-Host ''
    Write-Host 'What happens if you continue:'
    Write-Host "  1. Windows will ask for Administrator permission (UAC) to run $setupExeName."
    Write-Host '  2. The native VB-Audio installer opens (click "Install Driver" or "Remove Driver").'
    Write-Host '  3. Reboot Windows afterward so the virtual audio cable initializes cleanly.'
    Write-Host '  4. Keep your normal speakers/headphones as Windows default Output (NOT CABLE Input).'
    Write-Host ''

    $proceed = $false
    if ($SimulateCancel) {
        Write-Host '[CANCELLED] User declined setup. No changes were made.' -ForegroundColor Yellow
        exit 0
    } elseif ($NonInteractive) {
        if ($detect.Installed) {
            Write-Host '[SKIPPED] Existing VB-CABLE detected; skipping install in non-interactive mode.' -ForegroundColor Yellow
            exit 0
        }
        $proceed = $true
    } else {
        $prompt = if ($detect.Installed) {
            'VB-CABLE is already installed. Open the native VB-Audio installer anyway (reinstall/remove)? [y/N]'
        } else {
            'Launch the official VB-Audio VB-CABLE installer now? [y/N]'
        }
        $reply = Read-Host $prompt
        $proceed = $reply -match '^(y|yes)$'
    }

    if (-not $proceed) {
        Write-Host '[CANCELLED] No changes were made. You can re-run this script anytime.' -ForegroundColor Yellow
        exit 0
    }

    if ($DryRun) {
        Write-Host "[DRY-RUN] Would launch elevated native installer: $setupExe" -ForegroundColor Cyan
        Write-Host '[DRY-RUN] Completed cleanly without elevation or system changes.' -ForegroundColor Green
        exit 0
    }

    Write-Host "Launching native VB-Audio installer ($setupExeName)..." -ForegroundColor Cyan
    try {
        Start-Process -FilePath $setupExe -WorkingDirectory $tempExtract -Verb RunAs -Wait
    } catch [System.ComponentModel.Win32Exception] {
        Write-Host '[CANCELLED] UAC elevation was cancelled by user. No changes were made.' -ForegroundColor Yellow
        exit 0
    }

    Write-Host ''
    Write-Host '[DONE] Native VB-Audio installer closed.' -ForegroundColor Green
    Write-Host 'Next steps:'
    Write-Host '  - Reboot Windows if you installed or removed the driver.'
    Write-Host '  - Verify your speakers/headphones remain the Windows default Output device.'
    Write-Host '  - In Minecraft, click Spotify in Vehicle Radio (streams immediately in No-echo mode).'
    Write-Host '  - For local 3D in-game audio too, set Spotify Output to "CABLE Input (VB-Audio Virtual Cable)"'
    Write-Host '    in Windows Settings -> System -> Sound -> Volume mixer (switch back to Default anytime).'
    Write-Host '    Note: Spotify may need to reopen its audio stream (pause/play or restart Spotify) after'
    Write-Host '    changing its output device for Windows to move the active session.'
    Write-Host '  - To uninstall later, re-run this script and click "Remove Driver".'
} finally {
    if (Test-Path $tempExtract) {
        Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $tempExtract
    }
}
