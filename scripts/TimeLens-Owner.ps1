# Android development enrollment for an authorized, account-free test phone.
# No resets, account removal, profile removal or automatic fallback.
[CmdletBinding(SupportsShouldProcess)]
param(
    [Parameter(Mandatory)][ValidatePattern('^[A-Za-z0-9._:-]+$')][string]$Serial,
    [switch]$Enroll
)
$ErrorActionPreference = 'Stop'
$adb = if (Get-Command adb.exe -ErrorAction SilentlyContinue) {
    (Get-Command adb.exe).Source
} elseif ($env:ANDROID_HOME) {
    Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
} else {
    Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
}
function Invoke-TimeLensShell([string]$Command) {
    $output = & $adb -s $Serial shell $Command
    if ($LASTEXITCODE -ne 0) { throw 'Android refused a check. Stop and review the phone.' }
    return ($output -join "`n").Trim()
}
$package = 'com.veilafk.timelens'
$admin = "$package/in.venusapp.timelens.platform.TimeLensAdminReceiver"
if ((Invoke-TimeLensShell 'getprop sys.boot_completed') -ne '1') { throw 'Wait for Android to start.' }
if ((Invoke-TimeLensShell 'am get-current-user') -ne '0') { throw 'Use the primary device user.' }
if ((Invoke-TimeLensShell "pm path $package") -notmatch '^package:') { throw 'Install TimeLens first.' }
$owners = Invoke-TimeLensShell 'dpm list-owners'
if ($owners -match 'com\.veilafk\.timelens/.*DeviceOwner') { Write-Output 'TimeLens is already Device Owner.'; return }
if ($owners -ne 'no owners') { throw 'Existing management or unsupported ownership check. Leave this phone unchanged.' }
if (([regex]::Matches((Invoke-TimeLensShell 'pm list users'), 'UserInfo\{')).Count -ne 1) {
    throw 'Multiple users or profiles detected. Do not delete them. Use monitor mode.'
}
# Keep account identifiers on the phone. Only the count is returned.
$count = Invoke-TimeLensShell "dumpsys account | grep -E '^[[:space:]]*Accounts: [0-9]+[[:space:]]*$'"
if ($count -ne 'Accounts: 0') { throw 'Accounts detected or check unavailable. Keep accounts and use monitor mode.' }
Write-Output "Basic checks passed for $Serial. Android makes the final decision."
if (!$Enroll) { Write-Output 'Read-only check complete. No changes made.'; return }
if (!$PSCmdlet.ShouldProcess($Serial, 'Assign full Device Owner authority to TimeLens')) { return }
$approval = Invoke-TimeLensShell "am broadcast --receiver-registered-only -a $package.OWNER_CHECK -p $package"
if ($approval -notmatch 'data="TIMELENS_APPROVED"') { throw 'Open Blocking protection > Set up with a PC, verify your PIN on the phone, and keep that screen open.' }
$result = Invoke-TimeLensShell "dpm set-device-owner $admin"
if ($result -notmatch 'Success' -or (Invoke-TimeLensShell 'dpm list-owners') -notmatch 'com\.veilafk\.timelens/.*DeviceOwner') {
    throw 'Enrollment unconfirmed. Check Android admin state. Do not reset the phone or delete accounts.'
}
Write-Output 'Device Owner confirmed. Refresh owner status in TimeLens. Disconnect USB and turn off USB debugging.'
