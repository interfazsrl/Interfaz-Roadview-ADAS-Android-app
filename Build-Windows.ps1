[CmdletBinding()]
param([switch]$HostTest,[switch]$SkipNative,[switch]$Lint,[switch]$Release,[switch]$PlayBundle)
$ErrorActionPreference='Stop'
if($HostTest -and ($Release -or $PlayBundle)){throw 'HostTest is a debug-only emulator build.'}
if($PlayBundle -and $Release){throw 'Build direct APKs and Play bundles separately. Each uses a different signing key.'}
if($PlayBundle -and (!$env:ROADVIEW_UPLOAD_KEYSTORE -or !$env:ROADVIEW_UPLOAD_STORE_PASSWORD)){
    throw 'Set ROADVIEW_UPLOAD_KEYSTORE and ROADVIEW_UPLOAD_STORE_PASSWORD for a signed Play bundle.'
}
$oldJava=$env:JAVA_HOME
$oldAndroid=$env:ANDROID_HOME
Push-Location $PSScriptRoot
try {
    if(-not $env:JAVA_HOME){$env:JAVA_HOME='C:\Program Files\Android\Android Studio\jbr'}
    if(-not $env:ANDROID_HOME){$env:ANDROID_HOME=Join-Path $env:LOCALAPPDATA 'Android\Sdk'}
    if(-not(Test-Path -LiteralPath "$env:JAVA_HOME\bin\java.exe")){throw 'Set JAVA_HOME to JDK 21.'}
    if(-not(Test-Path -LiteralPath "$env:ANDROID_HOME\platforms\android-36\android.jar")){throw 'Install Android SDK platform 36 and build-tools.'}
    [IO.File]::WriteAllText((Join-Path $PSScriptRoot 'local.properties'),
        'sdk.dir='+$env:ANDROID_HOME.Replace('\','/').Replace(':','\:')+"`n",[Text.Encoding]::ASCII)
    $abi=if($HostTest){'x86_64'}else{'arm64-v8a'}
    if($SkipNative){& .\build-native.ps1 -Abi $abi -VerifyOnly}
    else {& .\build-native.ps1 -Abi $abi}
    $buildArgs=@('--max-workers=1','--no-daemon')
    if($HostTest){$buildArgs+='-PhostTest'}
    $variant=if($Release -or $PlayBundle){'Release'}else{'Debug'}
    if($PlayBundle){$buildArgs+=@('-PplayUpload',':app:bundleRelease')}
    else {$buildArgs+=":app:assemble$variant"}
    if($Lint){$buildArgs+=":app:lint$variant"}
    & .\gradlew.cmd @buildArgs
    if($LASTEXITCODE -ne 0){throw "Gradle failed: $LASTEXITCODE"}
    if($Release -and -not $env:ROADVIEW_KEYSTORE){Write-Output 'Release APK is unsigned. Use your own signing credentials; publisher keys are not distributed.'}
} finally {
    $env:JAVA_HOME=$oldJava
    $env:ANDROID_HOME=$oldAndroid
    Pop-Location
}
