# Build on Windows

Install Android Studio or its command-line SDK, Android platform 36 and build-tools, and JDK 21. Set `JAVA_HOME` and `ANDROID_HOME` if they differ from the usual Android Studio locations. Allow several GB for the native dependencies and build cache.

```powershell
.\Setup-Native-Windows.ps1
.\Build-Windows.ps1 -Lint
```

The setup script downloads checksum-verified NDK r30, ncnn 20261020 Android Vulkan and OpenCV 4.14.0. Run setup again after upgrading OpenCV and rebuild the target architecture before using `-SkipNative`.

Both native build scripts use headers and libraries extracted together under `tooling/opencv-4.14.0/`. The setup script pins the [Maven Central AAR checksum](https://repo.maven.apache.org/maven2/org/opencv/opencv/4.14.0/opencv-4.14.0.aar.sha256). On Windows, `.\build-native.ps1 -VerifyOnly` checks the staged ARM64 OpenCV binary and 16 KB ELF alignment without rebuilding. Use `-Abi x86_64` to check the emulator libraries.

The default build is a debug ARM64 APK at `app/build/outputs/apk/debug/app-debug.apk`. Model assets are included in this repository. No server or proprietary firmware is needed.

A debug APK cannot update an official release signed with a different certificate. Use a separate test device or preserve existing data before choosing your own installation strategy; the build scripts do not uninstall applications.

## Emulator

Install Android Emulator and the Android 33 Google APIs x86_64 system image through SDK Manager, then:

```powershell
.\Build-Windows.ps1 -HostTest
.\Start-Local-Emulator.ps1 -ShowWindow
```

The dedicated `InterfazRoadViewLab33` AVD uses two cores, 3 GB RAM and host GPU at serial `emulator-5564`. Install the debug APK explicitly on that serial and open a local video. `Stop-Local-Emulator.ps1` verifies the AVD name before stopping it.

For automated video replay, the debug-only `.ReplayTest` activity reads `files/clip.mp4` inside the app's private directory. Push a test clip to `/data/local/tmp`, copy it with `adb -s emulator-5564 shell run-as com.interfaz.roadview`, then start the activity. Do not copy private footage into release assets.

Use the GPU backend for x86_64 tests. The packaged ncnn CPU path has a known emulator instruction-set compatibility issue. Emulator throughput does not predict physical-device performance.

### Camera recovery

Start the dedicated AVD with a synthetic rear camera. If it is already running, stop it first. Install the host debug build, grant camera access on this AVD, then run each fault separately.

```powershell
.\Start-Local-Emulator.ps1 -TestCamera
adb -s emulator-5564 install -r -t app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5564 shell pm grant com.interfaz.roadview android.permission.CAMERA
adb -s emulator-5564 shell am start -S -n com.interfaz.roadview/.RecoveryTest --es deviceModel CC4PRO --es fault green
```

Use `green` for blank green frames, `duplicate` for repeated pixels with advancing timestamps and `stall` to stop all camera callbacks. The debug activity interrupts the stream after seven seconds. Watch the RoadView log for a new camera session, a successful recovery and continuing frames. Confirm that the orientation stays the same and that no invalid green frame appears. Use `--ez continuous true` to run without injecting a fault.

The native test `qa/preview_test.cpp` covers invalid chroma, neutral black, green padding, repeated images and visible sign placement. Check the physical camera separately before reporting hardware results.

## Native tests

```powershell
.\build-native.ps1 -Abi x86_64 -TestSource qa\sign_image_probe.cpp
```

This writes an Android executable under `build/windows/qa`. Copy it, `libopencv_java4.so`, `libc++_shared.so` and any required models to a dedicated emulator directory; set `LD_LIBRARY_PATH` to that directory. The sign-image probe accepts `MODEL_DIR MANIFEST MODE`, where manifest lines contain `group_id image_id image_path` and mode is `isolated` or `series`.

Other native tests cover curved geometry, temporal paint style, departure pulses and sign state. Test binaries are not Windows programs.

## Release signing

`Build-Windows.ps1 -Release` produces an unsigned release unless the following environment variables are set: `ROADVIEW_KEYSTORE`, `ROADVIEW_KEY_ALIAS`, `ROADVIEW_STORE_PASSWORD`, and optionally `ROADVIEW_KEY_PASSWORD`. Use a private key store outside the checkout. Never put passwords in command arguments, source files or build logs. Official signing material is not distributed.

## Google Play bundle

For 0.5.0, keep the minimum API at 29 and target API 36. Run `./Build-Windows.ps1 -PlayBundle` with `ROADVIEW_UPLOAD_KEYSTORE` and `ROADVIEW_UPLOAD_STORE_PASSWORD` set in a private environment. The default alias is `upload`. Override it with `ROADVIEW_UPLOAD_KEY_ALIAS` or set a separate key password via `ROADVIEW_UPLOAD_KEY_PASSWORD`. The output is `app/build/outputs/bundle/release/app-release.aab`.

Use the upload key only for Play submissions. Keep the existing app signing certificate in Play App Signing for compatibility with direct updates and Virtual Cockpit. The `-Release` command still produces the direct APK. Run `bundletool validate` and check generated APK splits for uncompressed model assets, 16 KB alignment and the expected ARM64 ABI. Test both a clean install and an update.

The offline policy in `app/src/main/res/raw/privacy.txt` is available under **Menu → Privacy**. Keep the public policy in sync when changing any data flows or contact details.

## Windows Lane Lab

Source is under `training/laptop-lab/package`. The release ZIP also contains teacher models and locked Python wheels. Read `GUIDE.md` inside that folder. Its native scanner can be rebuilt with a MinGW-w64 C++17 compiler from `native/adapter.cpp` using `-O2 -shared -static -static-libgcc -static-libstdc++ -Wl,--no-insert-timestamp -ldxgi -lole32 -luuid -o lane_scan.dll` (place the link libraries after the source argument). This adapter includes a small local image representation and does not link to an external OpenCV DLL. Preserve the GCC/MinGW notices.
