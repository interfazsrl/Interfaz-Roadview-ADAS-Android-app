[CmdletBinding()]
param(
    [ValidateSet('arm64-v8a','x86_64')][string]$Abi='arm64-v8a',
    [string]$TestSource='',
    [switch]$VerifyOnly
)
$ErrorActionPreference='Stop'
function Assert-RoadViewElf([string]$Path) {
    $segments=@(& "$ndk\bin\llvm-readelf.exe" -lW $Path | Where-Object {$_ -match '^\s*LOAD\s'})
    if($LASTEXITCODE -ne 0 -or !$segments.Count){throw "Missing or unreadable ELF load segments in $Path"}
    foreach($line in $segments){
        $fields=-split $line
        $offset=[Convert]::ToInt64($fields[1],16)
        $address=[Convert]::ToInt64($fields[2],16)
        $alignment=[Convert]::ToInt64($fields[-1],16)
        if($alignment -lt 16384 -or ($address-$offset)%16384 -ne 0){
            throw "Incompatible 16 KB ELF alignment in $Path"
        }
    }
}
Push-Location $PSScriptRoot
try {
    $ndk=Join-Path $PSScriptRoot 'tooling\android-ndk-r30\toolchains\llvm\prebuilt\windows-x86_64'
    $nc=Join-Path $PSScriptRoot "tooling\ncnn-20261020-android-vulkan\$Abi"
    $opencv=Join-Path $PSScriptRoot 'tooling\opencv-4.14.0'
    $opencvHashes=@{
        'arm64-v8a'='b5c79265a2634aee120d78fd0aebf39b53906d12bb9b87fa5e2d61818ca98af7'
        'x86_64'='672945874e20bdffcf5b0bf88fe6546bf528a54277912feb102a14ab1a4a6cfc'
    }
    $out=Join-Path $PSScriptRoot "app\src\main\jniLibs\$Abi"
    $triple=if($Abi -eq 'arm64-v8a'){'aarch64-linux-android'}else{'x86_64-linux-android'}
    if(-not(Test-Path -LiteralPath "$ndk\bin\clang++.exe")){throw 'Install the verified Windows Android NDK r30 first.'}
    if(!$VerifyOnly){
        if(-not(Test-Path -LiteralPath "$opencv\jni\$Abi\libopencv_java4.so")){throw 'Run Setup-Native-Windows.ps1 to install OpenCV 4.14.0.'}
        New-Item -ItemType Directory -Force -Path $out | Out-Null
        Copy-Item -LiteralPath "$opencv\jni\$Abi\libopencv_java4.so" -Destination $out
        Copy-Item -LiteralPath "$ndk\sysroot\usr\lib\$triple\libc++_shared.so" -Destination $out
    }
    if((Get-FileHash -LiteralPath "$out\libopencv_java4.so" -Algorithm SHA256).Hash -ne $opencvHashes[$Abi]){
        throw 'Unexpected OpenCV binary. Run Setup-Native-Windows.ps1 and rebuild without -SkipNative.'
    }
    Assert-RoadViewElf "$out\libopencv_java4.so"
    Assert-RoadViewElf "$out\libc++_shared.so"
    if($VerifyOnly){
        Assert-RoadViewElf "$out\libroadview.so"
        Write-Output "Verified OpenCV and 16 KB ELF alignment for $Abi."
        return
    }
    $arguments=@("--target=${triple}29",'-std=c++17','-fno-rtti','-O3','-fvisibility=hidden',
        '-ffunction-sections','-fdata-sections','-Wall','-Wextra','-Wno-unused-parameter',
        '-fopenmp','-static-openmp','-Wl,-z,max-page-size=16384',
        # Keep compiler diagnostics such as OpenCV's __FILE__ independent of the build machine.
        "-ffile-prefix-map=$PSScriptRoot=.",
        "-Itooling\ncnn-20261020-android-vulkan\$Abi\include\ncnn",'-Iapp\src\main\cpp',
        '-isystem','tooling\opencv-4.14.0\prefab\modules\opencv_java4\include')
    # The local graphics test uses the emulator's host GPU. ARM64 release behavior
    # is unchanged. x86 CPU inference needs a separately compatible ncnn build.
    if($Abi -eq 'x86_64'){$arguments+='-DROADVIEW_EMULATOR_GPU=1'}
    if($TestSource){
        $source=(Resolve-Path -LiteralPath $TestSource).Path
        if(-not $source.StartsWith($PSScriptRoot+[IO.Path]::DirectorySeparatorChar)){throw 'Test source must be in this project.'}
        $testDir=Join-Path $PSScriptRoot 'build\windows\qa'
        New-Item -ItemType Directory -Force -Path $testDir | Out-Null
        $output=Join-Path $testDir ([IO.Path]::GetFileNameWithoutExtension($source)+"-$Abi")
        $arguments+=@('-fPIE','-pie',$source)
    }else{
        $output=Join-Path $out 'libroadview.so'
        $arguments+=@('-shared','-fPIC','app\src\main\cpp\roadview.cpp')
    }
    $arguments+=@("-L$nc\lib","-L$out",'-Wl,--start-group','-lncnn','-lglslang','-lSPIRV',
        '-lMachineIndependent','-lGenericCodeGen','-lOSDependent','-Wl,--end-group',
        '-lopencv_java4','-landroid','-ljnigraphics','-llog','-ldl','-Wl,--no-undefined','-Wl,--gc-sections','-o',$output)
    & "$ndk\bin\clang++.exe" @arguments
    if($LASTEXITCODE -ne 0){throw "Native compiler failed: $LASTEXITCODE"}
    & "$ndk\bin\llvm-strip.exe" --strip-unneeded $output
    if($LASTEXITCODE -ne 0){throw 'Native strip failed.'}
    Assert-RoadViewElf $output
    & "$ndk\bin\llvm-readelf.exe" -d $output | Select-String 'NEEDED'
    Write-Output "Built $output"
}finally{Pop-Location}
