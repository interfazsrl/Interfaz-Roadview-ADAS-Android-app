[CmdletBinding()]
param()
$ErrorActionPreference='Stop'
$root=Join-Path $PSScriptRoot 'tooling'
$downloads=Join-Path $root 'downloads'
New-Item -ItemType Directory -Force -Path $downloads | Out-Null
function Get-VerifiedArchive([string]$Url,[string]$Name,[string]$Hash) {
    $path=Join-Path $downloads $Name
    if(-not(Test-Path -LiteralPath $path)) {
        Write-Host "Downloading $Name"
        Invoke-WebRequest -Uri $Url -OutFile $path -UseBasicParsing
    }
    if((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $Hash) {
        throw "Checksum mismatch for $Name. File preserved for inspection."
    }
    return $path
}
if(-not(Test-Path -LiteralPath (Join-Path $root 'android-ndk-r30\toolchains\llvm\prebuilt\windows-x86_64\bin\clang++.exe'))) {
    $ndk=Get-VerifiedArchive 'https://dl.google.com/android/repository/android-ndk-r30-windows.zip' 'android-ndk-r30-windows.zip' 'b830098aaf18b67a42eb831c404e15e5f2990a474f054ac145b0bc957ac6d729'
    Expand-Archive -LiteralPath $ndk -DestinationPath $root -Force
}
if(-not(Test-Path -LiteralPath (Join-Path $root 'ncnn-20261020-android-vulkan\arm64-v8a\lib\libncnn.a'))) {
    $ncnn=Get-VerifiedArchive 'https://github.com/Tencent/ncnn/releases/download/20261020/ncnn-20261020-android-vulkan.zip' 'ncnn-20261020-android-vulkan.zip' '6e0c5f9b397faf32b923de2ef6210af9bf375851869dceff06a8005331981086'
    Expand-Archive -LiteralPath $ncnn -DestinationPath $root -Force
}
if(-not(Test-Path -LiteralPath (Join-Path $root 'jni\arm64-v8a\libopencv_java4.so'))) {
    $opencv=Get-VerifiedArchive 'https://repo.maven.apache.org/maven2/org/opencv/opencv/4.10.0/opencv-4.10.0.aar' 'opencv-4.10.0.zip' 'eb2bdae229c761769d459bd42c991bdcecb4da04f7b54dcb2aa9e2cb1dc68ec0'
    $expanded=Join-Path $root 'opencv-4.10.0'
    Expand-Archive -LiteralPath $opencv -DestinationPath $expanded -Force
    Copy-Item -LiteralPath (Join-Path $expanded 'jni') -Destination $root -Recurse -Force
    Copy-Item -LiteralPath (Join-Path $expanded 'prefab') -Destination $root -Recurse -Force
}
Write-Output 'Native dependencies are ready. Keep their license notices with redistributed binaries.'
