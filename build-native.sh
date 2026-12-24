#!/bin/bash
set -eu
cd "$(dirname "$0")"
abi=${1:-arm64-v8a}
case "$abi" in
  arm64-v8a) target=aarch64-linux-android ;;
  x86_64) target=x86_64-linux-android ;;
  *) exit 2 ;;
esac
ndk=tooling/android-ndk-r30/toolchains/llvm/prebuilt/linux-x86_64
nc=tooling/ncnn-20261020-android-vulkan/$abi
opencv=tooling/opencv-4.14.0
out=app/src/main/jniLibs/$abi
mkdir -p "$out"
cp "$opencv/jni/$abi/libopencv_java4.so" "$out/"
cp "$ndk/sysroot/usr/lib/$target/libc++_shared.so" "$out/"
"$ndk/bin/${target}29-clang++" -std=c++17 -fno-rtti -O3 -fvisibility=hidden -ffunction-sections -fdata-sections \
  -Wall -Wextra -Wno-unused-parameter -fopenmp -static-openmp -shared -fPIC -Wl,-z,max-page-size=16384 \
  -I"$nc/include/ncnn" -isystem "$opencv/prefab/modules/opencv_java4/include" \
  app/src/main/cpp/roadview.cpp -L"$nc/lib" -L"$out" -Wl,--start-group \
  -lncnn -lglslang -lSPIRV -lMachineIndependent -lGenericCodeGen -lOSDependent \
  -Wl,--end-group -lopencv_java4 -landroid -ljnigraphics -llog -ldl -Wl,--no-undefined -Wl,--gc-sections \
  -o "$out/libroadview.so"
"$ndk/bin/llvm-strip" --strip-unneeded "$out/libroadview.so" "$out/libc++_shared.so"
"$ndk/bin/llvm-readelf" -d "$out/libroadview.so" | grep NEEDED
