[CmdletBinding()]
param([switch]$ShowWindow,[switch]$TestCamera)
$ErrorActionPreference='Stop'
$sdk=Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$avdName='InterfazRoadViewLab33'
$avdHome=Join-Path $env:USERPROFILE '.android\avd'
$avd=Join-Path $avdHome "$avdName.avd"
$image=Join-Path $sdk 'system-images\android-33\google_apis\x86_64'
if(-not(Test-Path -LiteralPath "$image\system.img")){throw 'Android 33 Google APIs x86_64 image is required.'}
if(-not(Test-Path -LiteralPath $avd)){
    New-Item -ItemType Directory -Path $avd -Force | Out-Null
    @"
avd.ini.encoding=UTF-8
path=$avd
path.rel=avd\$avdName.avd
target=android-33
"@ | Set-Content -LiteralPath (Join-Path $avdHome "$avdName.ini") -Encoding ascii
    @"
AvdId=$avdName
avd.ini.displayname=Interfaz RoadView Local Lab
abi.type=x86_64
hw.cpu.arch=x86_64
hw.cpu.ncore=2
hw.ramSize=3072
hw.lcd.width=1280
hw.lcd.height=720
hw.lcd.density=160
hw.gpu.enabled=yes
hw.gpu.mode=host
hw.keyboard=yes
hw.gps=no
hw.audioInput=no
hw.battery=yes
hw.mainKeys=no
hw.camera.back=none
hw.camera.front=none
disk.dataPartition.size=6442450944
image.sysdir.1=$image\
tag.id=google_apis
tag.display=Google APIs
PlayStore.enabled=false
showDeviceFrame=no
"@ | Set-Content -LiteralPath (Join-Path $avd 'config.ini') -Encoding ascii
}
$devices=& "$sdk\platform-tools\adb.exe" devices
if($devices -match '^emulator-5564\s+device'){
    $running=& "$sdk\platform-tools\adb.exe" -s emulator-5564 emu avd name
    if($running -notcontains $avdName){throw 'Port 5564 belongs to a different emulator. Leave it untouched.'}
    'RoadView emulator already running at emulator-5564';return
}
if($devices -match '^emulator-5564\s+') {throw 'The emulator on port 5564 is not ready yet. Wait for its current boot.'}
$logs=Join-Path $PSScriptRoot 'build\windows\emulator'
New-Item -ItemType Directory -Force -Path $logs | Out-Null
$args=@('-avd',$avdName,'-port','5564','-gpu','host','-no-snapshot','-no-audio','-no-boot-anim')
if($TestCamera){$args+=@('-camera-back','emulated','-camera-front','emulated')}
if(-not $ShowWindow){$args+='-no-window'}
$process=Start-Process -FilePath "$sdk\emulator\emulator.exe" -ArgumentList $args -PassThru -WindowStyle Hidden `
    -RedirectStandardOutput (Join-Path $logs 'stdout.log') -RedirectStandardError (Join-Path $logs 'stderr.log')
@{pid=$process.Id;avd=$avdName;serial='emulator-5564';started=(Get-Date).ToString('o')} | ConvertTo-Json | Set-Content (Join-Path $logs 'session.json')
Write-Output "Started $avdName (PID $($process.Id)), serial emulator-5564."
