param([string]$AdbPath, [switch]$EnableAccessibility)

$ErrorActionPreference = 'Stop'
if (!$AdbPath) {
    $command = Get-Command adb.exe -ErrorAction SilentlyContinue
    $candidates = @(
        $command.Source,
        (Join-Path $PSScriptRoot 'adb.exe'),
        (Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe')
    )
    $AdbPath = $candidates | Where-Object { $_ -and (Test-Path -LiteralPath $_ -PathType Leaf) } | Select-Object -First 1
}
if (!$AdbPath) { throw 'ADB not found. Run this script again with -AdbPath pointing to adb.exe.' }
$AdbPath = (Resolve-Path -LiteralPath $AdbPath).Path

$devices = @(& $AdbPath devices | ForEach-Object {
    if ($_ -match '^([\w.:\[\]-]+)\s+device\s*$') { $Matches[1] }
})
$targets = @($devices | Where-Object {
    $device = $_
    $paths = & $AdbPath -s $device shell pm path dev.codex.pickup 2>$null
    $paths -match '^package:'
})
if ($targets.Count -ne 1) { throw 'Connect exactly one authorized Android device with Pickup Inbox installed.' }

$bootstrap = @'
set -eu
apk=$(pm path dev.codex.pickup | sed -n 's/^package://p' | head -n 1)
test -n "$apk"
response=$(content call --uri content://dev.codex.pickup.bootstrap --method activation_token)
token=$(printf '%s\n' "$response" | sed -n 's/^.*activation=\([A-Za-z0-9_-]*\).*$/\1/p')
test "${#token}" = 43
existing=$(pidof pickup-inbox-helper || true)
if [ -n "$existing" ]; then
    kill $existing
    sleep 1
fi
printf '%s\n' "$token" | CLASSPATH="$apk" nohup app_process /system/bin --nice-name=pickup-inbox-helper dev.codex.pickup.ShellHelper >/data/local/tmp/pickup-inbox.log 2>&1 &
sleep 1
pidof pickup-inbox-helper >/dev/null
echo 'Pickup Inbox is ready.'
'@

$process = [Diagnostics.Process]::new()
$process.StartInfo.FileName = $AdbPath
$process.StartInfo.Arguments = "-s $($targets[0]) shell sh -s"
$process.StartInfo.UseShellExecute = $false
$process.StartInfo.RedirectStandardInput = $true
[void]$process.Start()
$process.StandardInput.Write(($bootstrap -replace "`r`n", "`n") + "`n")
$process.StandardInput.Close()
if (!$process.WaitForExit(12000)) { throw 'Activation did not finish.' }
if ($process.ExitCode -ne 0) { throw 'Activation failed. Check USB debugging and try again.' }

if ($EnableAccessibility) {
    $target = $targets[0]
    $userId = (& $AdbPath -s $target shell am get-current-user).Trim()
    if ($LASTEXITCODE -ne 0 -or $userId -notmatch '^\d+$') { throw 'Could not identify the current Android user.' }
    $key = 'enabled_accessibility_services'
    $service = 'dev.codex.pickup/.ParcelAccess'
    $fullName = 'dev.codex.pickup/dev.codex.pickup.ParcelAccess'
    $current = (& $AdbPath -s $target shell settings --user $userId get secure $key)
    if ($LASTEXITCODE -ne 0) { throw 'Could not read accessibility settings.' }
    $services = @(([string]$current).Trim().Split(':') | Where-Object { $_ -and $_ -ne 'null' })
    if ($services -cnotcontains $service -and $services -cnotcontains $fullName) {
        $updated = ($services + $service) -join ':'
        # Preserve other components, including class names containing a dollar sign.
        if ($updated -notmatch '^[a-zA-Z0-9_./:$]+$') { throw 'Unrecognized accessibility component name. Use Android Settings.' }
        & $AdbPath -s $target shell settings --user $userId put secure $key "'$updated'"
        if ($LASTEXITCODE -ne 0) { throw 'Could not enable Tianji accessibility.' }
    }
    $readBack = & $AdbPath -s $target shell settings --user $userId get secure $key
    $verified = ([string]$readBack).Trim().Split(':')
    if ($LASTEXITCODE -ne 0 -or ($verified -cnotcontains $service -and $verified -cnotcontains $fullName)) {
        throw 'Android did not retain the accessibility setting. Enable Tianji in Android Settings.'
    }
    Write-Output 'Tianji accessibility is enabled.'
}
