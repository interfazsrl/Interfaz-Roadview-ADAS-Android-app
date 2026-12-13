[CmdletBinding()]
param(
    [ValidateSet('arm64-v8a','x86_64')][string]$Abi='arm64-v8a',
    [string]$TestSource=''
)
$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
try {
    $ndk=Join-Path $PSScriptRoot 'tooling\android-ndk-r30\toolchains\llvm\prebuilt\windows-x86_64'
    $nc=Join-Path $PSScriptRoot "tooling\ncnn-20261020-android-vulkan\$Abi"
    $out=Join-Path $PSScriptRoot "app\src\main\jniLibs\$Abi"
    $triple=if($Abi -eq 'arm64-v8a'){'aarch64-linux-android'}else{'x86_64-linux-android'}
    if(-not(Test-Path -LiteralPath "$ndk\bin\clang++.exe")){throw 'Install the verified Windows Android NDK r30 first.'}
    New-Item -ItemType Directory -Force -Path $out | Out-Null
    Copy-Item -LiteralPath "tooling\jni\$Abi\libopencv_java4.so" -Destination $out
    Copy-Item -LiteralPath "$ndk\sysroot\usr\lib\$triple\libc++_shared.so" -Destination $out
    $arguments=@("--target=${triple}29",'-std=c++17','-fno-rtti','-O3','-fvisibility=hidden',
        '-ffunction-sections','-fdata-sections','-Wall','-Wextra','-Wno-unused-parameter',
        '-fopenmp','-static-openmp','-Wl,-z,max-page-size=16384',
        "-I$nc\include\ncnn",'-Iapp\src\main\cpp','-isystem','tooling\prefab\modules\opencv_java4\include')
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
    & "$ndk\bin\llvm-readelf.exe" -d $output | Select-String 'NEEDED'
    Write-Output "Built $output"
}finally{Pop-Location}
