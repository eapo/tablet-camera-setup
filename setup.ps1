# Offline wizard. Uses only the files shipped in this folder.
# No downloads, no package managers, no model calls.

param(
    [switch]$Yes,
    [switch]$Force,
    [string]$Serial = "",
    [string]$Ip = "",
    [string]$StreamPath = "",
    [int]$Port = 554,
    [string]$User = "",
    [string]$Password = ""
)

$ErrorActionPreference = "Continue"
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$Adb = Join-Path $Root "vendor\platform-tools\adb.exe"
$VlcApk = Join-Path $Root "vendor\vlc\org.videolan.vlc.apk"
$CameraApk = Join-Path $Root "app\Camera.apk"
$LocalIp = ""
$LocalStreamPath = ""
$LocalToken = ""
$defaultsFile = Join-Path $Root "local-defaults.ps1"
if (Test-Path -LiteralPath $defaultsFile) {
    . $defaultsFile
}
if (-not $PSBoundParameters.ContainsKey("Ip") -and $LocalIp) { $Ip = "$LocalIp".Trim() }
if (-not $PSBoundParameters.ContainsKey("StreamPath") -and $LocalStreamPath) { $StreamPath = "$LocalStreamPath".Trim() }
if ($LocalToken) { $LocalToken = "$LocalToken".Trim() }

function Fail([string]$Message) {
    Write-Host ""
    Write-Host "Setup failed: $Message"
    exit 1
}

function Ask-Value([string]$Prompt, [string]$Default) {
    if ($Yes) { return $Default }
    $entered = Read-Host "$Prompt [$Default]"
    if ([string]::IsNullOrWhiteSpace($entered)) { return $Default }
    return $entered.Trim()
}

function Ask-YesNo([string]$Prompt) {
    $entered = Read-Host "$Prompt [y/N]"
    return $entered -match '^(y|yes)$'
}

function Confirm-OrStop([string]$Reason) {
    Write-Host $Reason
    if ($Force) {
        Write-Host "Continuing because -Force was set."
        return
    }
    if ($Yes) {
        Fail "$Reason Re-run with -Force to continue anyway."
    }
    if (-not (Ask-YesNo "Continue anyway?")) {
        Fail "Stopped."
    }
}

function Adb-Lines {
    param([Parameter(Mandatory = $true)][object[]]$Cmd)
    $out = & $Adb @Cmd 2>&1
    $lines = New-Object System.Collections.Generic.List[string]
    foreach ($item in @($out)) {
        if ($null -ne $item) { $lines.Add("$item") }
    }
    # One array object, so a single line of adb output is not flattened away.
    return ,$lines.ToArray()
}

# adb disconnect and the first shell can sit forever when a wireless session
# is open beside USB, or when the adb server is stuck. $null means it timed out.
function Invoke-Adb {
    param([Parameter(Mandatory = $true)][object[]]$Cmd, [int]$TimeoutMs = 8000)
    $stamp = [guid]::NewGuid().ToString("n")
    $outFile = Join-Path $env:TEMP "adb-out-$stamp.txt"
    $errFile = Join-Path $env:TEMP "adb-err-$stamp.txt"
    $proc = Start-Process -FilePath $Adb -ArgumentList $Cmd -PassThru -WindowStyle Hidden -RedirectStandardOutput $outFile -RedirectStandardError $errFile
    # WaitForExit(milliseconds) ignores the limit in Windows PowerShell and waits forever.
    $deadline = (Get-Date).AddMilliseconds($TimeoutMs)
    while (-not $proc.HasExited -and (Get-Date) -lt $deadline) {
        Start-Sleep -Milliseconds 200
    }
    if (-not $proc.HasExited) {
        try { $proc.Kill() } catch {}
        $killDeadline = (Get-Date).AddSeconds(2)
        while (-not $proc.HasExited -and (Get-Date) -lt $killDeadline) {
            Start-Sleep -Milliseconds 100
        }
        Remove-Item -LiteralPath $outFile, $errFile -Force -ErrorAction SilentlyContinue
        return $null
    }
    $lines = New-Object System.Collections.Generic.List[string]
    foreach ($file in @($outFile, $errFile)) {
        if (-not (Test-Path -LiteralPath $file)) { continue }
        foreach ($line in @(Get-Content -LiteralPath $file -ErrorAction SilentlyContinue)) {
            if ($null -ne $line) { $lines.Add("$line") }
        }
        Remove-Item -LiteralPath $file -Force -ErrorAction SilentlyContinue
    }
    return ,$lines.ToArray()
}

function Reset-AdbServer {
    Write-Host "Restarting adb. Other programs using adb will disconnect until they start again."
    Invoke-Adb -Cmd @('kill-server') -TimeoutMs 5000 | Out-Null
    Get-Process -Name adb -ErrorAction SilentlyContinue | Where-Object {
        $_.Path -and ($_.Path -ieq $Adb)
    } | Stop-Process -Force -ErrorAction SilentlyContinue
    Start-Sleep -Seconds 1
    $started = Invoke-Adb -Cmd @('start-server') -TimeoutMs 8000
    if ($null -eq $started) { Fail "Could not restart adb." }
}

if ($PSVersionTable.PSVersion.Major -lt 5) {
    Fail "PowerShell 5 or newer is required."
}
foreach ($pair in @(
        @($Adb, "Bundled adb is missing"),
        @($VlcApk, "Bundled VLC is missing"),
        @($CameraApk, "Camera.apk is missing. On a PC with the Android SDK, run build-app.ps1, then copy app\Camera.apk here.")
    )) {
    if (-not (Test-Path -LiteralPath $pair[0])) {
        Fail "$($pair[1]): $($pair[0])"
    }
}

Write-Host "Tablet camera setup"
Write-Host "Uses only the files in this folder."
Write-Host ""

$start = Adb-Lines -Cmd @('start-server')
if ($LASTEXITCODE -ne 0) {
    Fail "Could not start the bundled adb server."
}

function Get-DeviceRows {
    $rows = New-Object System.Collections.Generic.List[object]
    $lines = Adb-Lines -Cmd @('devices')
    foreach ($line in $lines) {
        $trimmed = $line.Trim()
        if ($trimmed -match '^(\S+)\s+(device|unauthorized|offline)$') {
            $rows.Add([pscustomobject]@{ Serial = $Matches[1]; State = $Matches[2] })
        }
    }
    return $rows
}

$rows = @(Get-DeviceRows)
$readyNow = @($rows | Where-Object { $_.State -eq "device" })
$offlineNow = @($rows | Where-Object { $_.State -eq "offline" })
if ($readyNow.Count -eq 0 -and $offlineNow.Count -gt 0) {
    Write-Host "The tablet is offline to adb. Restarting the bundled adb server."
    Write-Host "Other programs using adb will disconnect until they start again."
    Adb-Lines -Cmd @('kill-server') | Out-Null
    Adb-Lines -Cmd @('start-server') | Out-Null
    if ($LASTEXITCODE -ne 0) { Fail "Could not restart adb." }
    Start-Sleep -Seconds 2
}

$deadline = (Get-Date).AddSeconds(40)
$ready = @()
while ($true) {
    $rows = @(Get-DeviceRows)
    $ready = @($rows | Where-Object { $_.State -eq "device" })
    $pending = @($rows | Where-Object { $_.State -eq "unauthorized" })
    if ($ready.Count -gt 0) { break }
    if ($pending.Count -gt 0) {
        Write-Host "On the tablet, tap Allow for USB debugging."
    } else {
        Write-Host "Waiting for a tablet with USB debugging turned on."
    }
    if ((Get-Date) -gt $deadline) {
        Fail "No tablet reached the device state. Plug it in, unlock it, and allow USB debugging."
    }
    Start-Sleep -Seconds 2
}

$chosen = $null
if ($Serial) {
    $chosen = $ready | Where-Object { $_.Serial -eq $Serial } | Select-Object -First 1
    if (-not $chosen) { Fail "Serial $Serial is not connected and authorized." }
} elseif ($ready.Count -eq 1) {
    $chosen = $ready[0]
} elseif ($Yes) {
    $usb = @($ready | Where-Object { $_.Serial -notmatch ':' })
    if ($usb.Count -eq 1) {
        $chosen = $usb[0]
        Write-Host "Using the USB connection. A wireless adb connection is also up."
    } else {
        $list = ($ready | ForEach-Object { $_.Serial }) -join ", "
        Fail "More than one tablet is connected ($list). Re-run with -Serial."
    }
} else {
    Write-Host "Connected tablets:"
    for ($i = 0; $i -lt $ready.Count; $i++) {
        Write-Host ("  {0}. {1}" -f ($i + 1), $ready[$i].Serial)
    }
    $pick = Read-Host "Number"
    $n = 0
    if (-not [int]::TryParse($pick, [ref]$n) -or $n -lt 1 -or $n -gt $ready.Count) {
        Fail "That was not a tablet number."
    }
    $chosen = $ready[$n - 1]
}
$serial = $chosen.Serial

# A wireless adb session beside USB makes shell commands on this tablet hang.
$stuck = $false
foreach ($extra in @($ready | Where-Object { $_.Serial -ne $serial -and $_.Serial -match ':' })) {
    $gone = Invoke-Adb -Cmd @('disconnect', $extra.Serial) -TimeoutMs 5000
    if ($null -eq $gone) {
        $stuck = $true
        break
    }
}
if ($stuck) { Reset-AdbServer }

function Test-Shell {
    $probe = Invoke-Adb -Cmd @('-s', $serial, 'shell', 'echo', 'ok') -TimeoutMs 8000
    if ($null -eq $probe) { return $false }
    return (($probe -join "`n") -match '(?m)^ok\s*$')
}

if (-not (Test-Shell)) {
    if (-not $stuck) { Reset-AdbServer }
    $back = (Get-Date).AddSeconds(15)
    while ((Get-Date) -lt $back) {
        $again = @(Get-DeviceRows | Where-Object { $_.Serial -eq $serial -and $_.State -eq "device" })
        if ($again.Count -eq 1) { break }
        Start-Sleep -Seconds 1
    }
    if (-not (Test-Shell)) {
        Fail "The tablet did not answer adb. Unplug it, plug it back in, and run setup again."
    }
}

function Prop([string]$Name) {
    $lines = Adb-Lines -Cmd @('-s', $serial, 'shell', 'getprop', $Name)
    $text = @($lines | Where-Object {
        $t = "$_".Trim()
        $t -and $t -notmatch '^\* daemon'
    } | Select-Object -Last 1)
    return ("$text").Trim()
}

$model = Prop "ro.product.model"
$release = Prop "ro.build.version.release"
$sdkText = Prop "ro.build.version.sdk"
$abi = Prop "ro.product.cpu.abi"
$sdk = 0
[void][int]::TryParse($sdkText, [ref]$sdk)

Write-Host ""
Write-Host "Tablet"
Write-Host "  serial   $serial"
Write-Host "  model    $model"
Write-Host "  android  $release (sdk $sdkText)"
Write-Host "  abi      $abi"
Write-Host ""

if ($abi -ne "armeabi-v7a") {
    Confirm-OrStop "The VLC build in this folder is armeabi-v7a. This tablet reports $abi."
}
if ($sdk -gt 0 -and $sdk -lt 19) {
    Confirm-OrStop "Camera.apk needs Android 4.4 (API 19) or newer. This tablet reports API $sdk."
}

$Ip = Ask-Value "Camera IP address" $Ip
$StreamPath = Ask-Value "RTSP path" $StreamPath
$User = Ask-Value "Camera user name, or leave empty for an open stream" $User
if ($User -and -not $Yes) {
    $Password = Ask-Value "Camera password" $Password
}

$Ip = $Ip.Trim()
$StreamPath = $StreamPath.Trim()
if ([string]::IsNullOrWhiteSpace($StreamPath)) {
    Fail "Enter the RTSP path."
}
if ($Ip -notmatch '^[A-Za-z0-9.\-]+$') {
    Fail "Enter the camera address as a hostname or an IPv4 address."
}
if ($Port -lt 1 -or $Port -gt 65535) {
    Fail "Port must be from 1 to 65535."
}
if ($StreamPath -notmatch '^/') { $StreamPath = "/$StreamPath" }
if ($StreamPath -match '[\s@]') {
    Fail "The stream path cannot contain spaces or @."
}

$auth = ""
if ($User) {
    $auth = ([uri]::EscapeDataString($User)) + ":" + ([uri]::EscapeDataString($Password)) + "@"
}
$url = "rtsp://$auth${Ip}:$Port$StreamPath"

Write-Host ""
Write-Host "Stream"
Write-Host "  $url"
Write-Host ""
Write-Host "Checking that the tablet can reach $Ip ..."
$pingLines = Adb-Lines -Cmd @('-s', $serial, 'shell', 'ping', '-c', '1', '-W', '2', $Ip)
$pingOut = ($pingLines -join "`n")
Write-Host $pingOut
$received = $null
if ($pingOut -match '(\d+)\s+packets\s+received') {
    $received = [int]$Matches[1]
} elseif ($pingOut -match '(\d+)\s+received') {
    $received = [int]$Matches[1]
}
if ($received -ne 1) {
    Confirm-OrStop "The tablet did not get a ping reply from $Ip."
}

$vlcLines = Adb-Lines -Cmd @('-s', $serial, 'shell', 'pm', 'path', 'org.videolan.vlc')
$vlcPath = (($vlcLines | Where-Object { $_ -match '^package:' } | Select-Object -First 1) + "").Trim()
if ([string]::IsNullOrWhiteSpace($vlcPath)) {
    Write-Host "Installing VLC from vendor\vlc. This can take a minute."
    $installVlc = Adb-Lines -Cmd @('-s', $serial, 'install', '-r', '--no-streaming', $VlcApk)
    $installVlc | ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -ne 0) { Fail "VLC install failed." }
} else {
    Write-Host "VLC is already installed ($vlcPath). Leaving that copy in place."
}

Write-Host "Installing the Camera shortcut."
$installCam = Adb-Lines -Cmd @('-s', $serial, 'install', '-r', '--no-streaming', $CameraApk)
$installCam | ForEach-Object { Write-Host $_ }
if ($LASTEXITCODE -ne 0) {
    Fail "Camera install failed. If an older copy was signed with a different key, uninstall that copy on the tablet and run setup again."
}

$noteDir = Join-Path $Root "devices\$serial"
New-Item -ItemType Directory -Force -Path $noteDir | Out-Null
$localStream = Join-Path $noteDir "stream.txt"
$utf8 = New-Object System.Text.UTF8Encoding $false
[System.IO.File]::WriteAllText($localStream, $url + "`n", $utf8)
$deviceTxt = "serial=$serial`r`nmodel=$model`r`nandroid=$release`r`nsdk=$sdkText`r`nabi=$abi`r`nstream=$url`r`n"
[System.IO.File]::WriteAllText((Join-Path $noteDir "device.txt"), $deviceTxt, $utf8)

if (-not $LocalToken) {
    $alphabet = ([char[]]([char]'a'..[char]'z')) + ([char[]]([char]'0'..[char]'9'))
    $chars = @()
    for ($n = 0; $n -lt 24; $n++) {
        $chars += $alphabet | Get-Random
    }
    $LocalToken = -join $chars
    $tokenLine = '$LocalToken = "' + $LocalToken + '"'
    if (-not (Test-Path -LiteralPath $defaultsFile)) {
        [System.IO.File]::WriteAllText($defaultsFile, $tokenLine + "`r`n", $utf8)
    } else {
        [System.IO.File]::AppendAllText($defaultsFile, "`r`n" + $tokenLine + "`r`n", $utf8)
    }
}
$localTokenFile = Join-Path $noteDir "token.txt"
[System.IO.File]::WriteAllText($localTokenFile, $LocalToken + "`n", $utf8)

Adb-Lines -Cmd @('-s', $serial, 'shell', 'mkdir', '/sdcard/camera') | Out-Null
$push = Adb-Lines -Cmd @('-s', $serial, 'push', $localStream, '/sdcard/camera/stream.txt')
$push | ForEach-Object { Write-Host $_ }
if ($LASTEXITCODE -ne 0) { Fail "Could not copy the stream address onto the tablet." }
$pushToken = Adb-Lines -Cmd @('-s', $serial, 'push', $localTokenFile, '/sdcard/camera/token.txt')
$pushToken | ForEach-Object { Write-Host $_ }
if ($LASTEXITCODE -ne 0) { Fail "Could not copy the wake token onto the tablet." }

Adb-Lines -Cmd @('-s', $serial, 'shell', 'settings', 'put', 'global', 'wifi_sleep_policy', '2') | Out-Null

$tabletIp = Prop "dhcp.wlan0.ipaddress"
if ($serial -notmatch ':' -and $tabletIp) {
    Write-Host "Turning on wireless adb. It drops after the tablet reboots."
    # tcpip restarts the device adb server and sometimes does not return.
    # Process.WaitForExit(milliseconds) does not honor the timeout in Windows PowerShell.
    $tcp = Start-Process -FilePath $Adb -ArgumentList @('-s', $serial, 'tcpip', '5555') -PassThru -WindowStyle Hidden
    $tcpDeadline = (Get-Date).AddSeconds(8)
    while (-not $tcp.HasExited -and (Get-Date) -lt $tcpDeadline) {
        Start-Sleep -Milliseconds 250
    }
    if (-not $tcp.HasExited) {
        try { $tcp.Kill() } catch {}
        $killDeadline = (Get-Date).AddSeconds(2)
        while (-not $tcp.HasExited -and (Get-Date) -lt $killDeadline) {
            Start-Sleep -Milliseconds 100
        }
    }
    Start-Sleep -Seconds 2
    $wifiSerial = "${tabletIp}:5555"
    $connectOut = Invoke-Adb -Cmd @('connect', $wifiSerial) -TimeoutMs 8000
    if ($null -eq $connectOut) {
        Write-Host "Wireless adb did not connect. Continuing on USB."
    } else {
        $connectOut | ForEach-Object { Write-Host $_ }
        if (($connectOut -join "`n") -match 'connected to') {
            # USB shell commands hang once wireless adb is also connected.
            $serial = $wifiSerial
        }
    }
}
$trigger = "wake=http://${tabletIp}:8766/$LocalToken`r`nadb-connect=adb connect ${tabletIp}:5555`r`n"
[System.IO.File]::WriteAllText((Join-Path $noteDir "trigger.txt"), $trigger, $utf8)

Write-Host "Opening the stream."
Adb-Lines -Cmd @('-s', $serial, 'shell', 'am', 'force-stop', 'org.videolan.vlc') | Out-Null
$launch = Adb-Lines -Cmd @('-s', $serial, 'shell', 'am', 'start', '-n', 'cam.shortcut/.Open')
$launch | ForEach-Object { Write-Host $_ }
if ($LASTEXITCODE -ne 0) { Fail "Could not start the Camera app." }

$playing = $false
$focusText = ""
$probeCmd = 'dumpsys activity activities | grep mResumedActivity; dumpsys power | grep cam:screen'
for ($i = 0; $i -lt 8; $i++) {
    Start-Sleep -Seconds 2
    $probe = Adb-Lines -Cmd @('-s', $serial, 'shell', $probeCmd)
    $focusLine = $probe | Where-Object { $_ -match 'mResumedActivity' } | Select-Object -First 1
    $focusText = "$focusLine".Trim()
    $lockLine = $probe | Where-Object { $_ -match 'cam:screen' } | Select-Object -First 1
    $shortcutFront = $focusText -match 'cam\.shortcut/\.Open'
    $vlcFront = $focusText -match 'org\.videolan\.vlc'
    # A locked screen draws the stream in the shortcut. An unlocked screen hands it to VLC.
    if ($shortcutFront -or ($vlcFront -and $lockLine)) {
        $playing = $true
        break
    }
}

if (-not $playing) {
    Fail "The camera picture did not stay in front. Front activity: $focusText. On the tablet, tap the Camera icon. Address: $url"
}

Write-Host ""
Write-Host "The camera is on screen."
Write-Host "  $url"
Write-Host "The screen stays awake while that picture is in front."
Write-Host "Home or Back releases it, and the tablet uses its normal sleep timer again."
Write-Host "Next time, tap the Camera icon. Run this wizard again when the address changes."
if ($tabletIp -and $LocalToken) {
    Write-Host ""
    Write-Host "From the other phone, Automation action Trigger a URL:"
    Write-Host "  Method: GET"
    Write-Host "  URL to trigger: http://${tabletIp}:8766/$LocalToken"
    Write-Host "  Leave the user, the password, and every parameter row empty."
    Write-Host "  POST does not wake the tablet. Run script does not either."
    Write-Host "That address is also in $noteDir\trigger.txt on this PC."
    Write-Host "Wireless adb, until the tablet reboots:"
    Write-Host "  adb connect ${tabletIp}:5555"
}
exit 0
