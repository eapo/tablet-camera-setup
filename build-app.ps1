# Rebuild app\Camera.apk. The setup wizard does not run this script.
# It needs a local Android SDK and a JDK whose javac accepts --release 8.

$ErrorActionPreference = "Continue"
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$Src = Join-Path $Root "app\src"
$Manifest = Join-Path $Root "app\AndroidManifest.xml"
$OutApk = Join-Path $Root "app\Camera.apk"
$Build = Join-Path $Root "build"
$Classes = Join-Path $Build "classes"
$Keystore = Join-Path $Root "app\debug.keystore"
$StorePass = "android"
$Alias = "androiddebugkey"

function Fail([string]$Message) {
    Write-Host ""
    Write-Host $Message
    exit 1
}

function Test-Tool([string]$Path) {
    return ($Path -and (Test-Path -LiteralPath $Path))
}

$javacCandidates = @()
if ($env:JAVA_HOME) {
    $javacCandidates += (Join-Path $env:JAVA_HOME "bin\javac.exe")
}
$javacCandidates += "C:\Program Files\Android\Android Studio\jbr\bin\javac.exe"
$javacCandidates += "C:\Program Files\Android\Android Studio\jre\bin\javac.exe"

$Javac = $null
foreach ($candidate in $javacCandidates) {
    if (-not (Test-Tool $candidate)) { continue }
    $help = & $candidate --help 2>&1 | Out-String
    if ($help -match "--release") {
        $Javac = $candidate
        break
    }
}
if (-not $Javac) {
    Fail "No javac with --release was found. Install Android Studio or set JAVA_HOME to a JDK that can compile --release 8. The prebuilt app\Camera.apk is what Setup.bat installs."
}

$sdkRoots = @()
if ($env:ANDROID_HOME) { $sdkRoots += $env:ANDROID_HOME }
if ($env:ANDROID_SDK_ROOT) { $sdkRoots += $env:ANDROID_SDK_ROOT }
$sdkRoots += (Join-Path $env:LOCALAPPDATA "Android\Sdk")

$Sdk = $null
foreach ($root in $sdkRoots) {
    if ($root -and (Test-Path -LiteralPath (Join-Path $root "platforms"))) {
        $Sdk = $root
        break
    }
}
if (-not $Sdk) {
    Fail "Android SDK not found. Set ANDROID_HOME. Setup.bat does not need the SDK when app\Camera.apk is already present."
}

$platform = Get-ChildItem -LiteralPath (Join-Path $Sdk "platforms") -Directory |
    Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName "android.jar") } |
    Sort-Object Name -Descending |
    Select-Object -First 1
if (-not $platform) { Fail "No platforms\android-*\android.jar under $Sdk." }
$AndroidJar = Join-Path $platform.FullName "android.jar"

$buildTools = Get-ChildItem -LiteralPath (Join-Path $Sdk "build-tools") -Directory |
    Sort-Object Name -Descending |
    Select-Object -First 1
if (-not $buildTools) { Fail "No build-tools directory under $Sdk." }
$Aapt = Join-Path $buildTools.FullName "aapt.exe"
$D8 = Join-Path $buildTools.FullName "d8.bat"
$Apksigner = Join-Path $buildTools.FullName "apksigner.bat"
$Keytool = Join-Path (Split-Path -Parent $Javac) "keytool.exe"
foreach ($tool in @($Aapt, $D8, $Apksigner, $Keytool)) {
    if (-not (Test-Tool $tool)) { Fail "Missing build tool: $tool" }
}

Write-Host "javac       $Javac"
Write-Host "sdk         $Sdk"
Write-Host "android.jar $AndroidJar"
Write-Host "build-tools $($buildTools.FullName)"

New-Item -ItemType Directory -Force -Path $Classes | Out-Null

$sources = @(
    (Join-Path $Src "cam\shortcut\Open.java"),
    (Join-Path $Src "cam\shortcut\Play.java"),
    (Join-Path $Src "cam\shortcut\Hold.java"),
    (Join-Path $Src "cam\shortcut\Listen.java"),
    (Join-Path $Src "cam\shortcut\Boot.java")
)
& $Javac --release 8 -classpath $AndroidJar -d $Classes @sources
if ($LASTEXITCODE -ne 0) { Fail "javac failed." }

$classFiles = @(Get-ChildItem -LiteralPath $Classes -Recurse -Filter *.class | ForEach-Object { $_.FullName })
if ($classFiles.Count -lt 2) { Fail "javac produced no class files." }
& $D8 --min-api 19 --lib $AndroidJar --output $Build @classFiles
if ($LASTEXITCODE -ne 0) { Fail "d8 failed." }
if (-not (Test-Path -LiteralPath (Join-Path $Build "classes.dex"))) { Fail "d8 did not write classes.dex." }

$unsigned = Join-Path $Build "unsigned.apk"
if (Test-Path -LiteralPath $unsigned) { Remove-Item -LiteralPath $unsigned -Force }
& $Aapt package -f -M $Manifest -I $AndroidJar -F $unsigned
if ($LASTEXITCODE -ne 0) { Fail "aapt package failed." }

Push-Location $Build
try {
    & $Aapt add -f "unsigned.apk" "classes.dex"
    if ($LASTEXITCODE -ne 0) { Fail "aapt add failed." }
} finally {
    Pop-Location
}

if (-not (Test-Path -LiteralPath $Keystore)) {
    & $Keytool -genkeypair -keystore $Keystore -storepass $StorePass -keypass $StorePass -alias $Alias -dname "CN=Camera" -keyalg RSA -keysize 2048 -validity 10000
    if ($LASTEXITCODE -ne 0) { Fail "keytool failed." }
}

# KitKat installs v1 (JAR) signatures only. A v2-only apk will not install.
& $Apksigner sign --v1-signing-enabled true --v2-signing-enabled false --v3-signing-enabled false --ks $Keystore --ks-pass "pass:$StorePass" --key-pass "pass:$StorePass" --out $OutApk $unsigned
if ($LASTEXITCODE -ne 0) { Fail "apksigner failed." }
& $Apksigner verify --min-sdk-version 19 $OutApk
if ($LASTEXITCODE -ne 0) { Fail "apksigner verify failed." }

Write-Host ""
Write-Host "Wrote $OutApk"
