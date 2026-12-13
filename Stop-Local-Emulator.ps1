$ErrorActionPreference='Stop'
$adb=Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
$devices=& $adb devices
if(-not($devices -match '^emulator-5564\s+device')){'RoadView emulator is not online.';return}
$name=& $adb -s emulator-5564 emu avd name
if($name -notcontains 'InterfazRoadViewLab33'){throw 'Port 5564 belongs to another emulator. It was left running.'}
& $adb -s emulator-5564 emu kill
if($LASTEXITCODE -ne 0){throw 'The emulator did not accept the shutdown request.'}
