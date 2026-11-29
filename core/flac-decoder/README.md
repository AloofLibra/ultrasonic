# Media3 FLAC decoder

This local library builds the official Media3 software FLAC extractor/renderer and
its JNI library for Android 5.0+ (API 21). It provides FLAC playback on devices
whose MediaCodec inventory has no FLAC decoder. No prebuilt third-party AAR or
native binary is committed.

## Pinned sources and licenses

* Media3 [tag 1.1.1](https://github.com/androidx/media/tree/1.1.1/libraries/decoder_flac),
  commit `3f366109b7e5cbf7b7e5b46e8b923e167e9ae893`: all Java, JNI and JNI header
  files under `libraries/decoder_flac/src/main` retain their upstream copyright
  notices and Apache 2.0 license. The upstream instructions are saved in
  `upstream/README-media3.md`.
* [Xiph libFLAC 1.3.4 release archive](https://downloads.xiph.org/releases/flac/flac-1.3.4.tar.xz),
  SHA-256 `8ff0607e75a322dd7cd6ec48f4f225471404ae2730d0ea945127b1355155e737`.
  Vendored files are the C sources named by the unchanged official
  `flac_sources.mk`, libFLAC/public headers, required share headers, AUTHORS and
  COPYING.Xiph. The library is BSD licensed; CLI tools, Ogg sources, GPL/LGPL
  helpers and documentation are omitted.
* `src/androidTest/assets/bear.flac` comes from Media3 1.1.1
  `libraries/test_data/src/test/assets/media/flac/bear.flac`,
  SHA-256 `8929048a502b463041181daaa6c990d695e4a651e99b63d03b24cd16c5155be2`.

libFLAC 1.3.4 replaces the upstream recipe's 1.3.2 because it includes
[decoder security fixes](https://xiph.org/flac/changelog.html), including
CVE-2020-0499, while retaining the same library interface. The only native recipe
changes are PACKAGE_VERSION=1.3.4, APP_PLATFORM=android-21 and portable escaping
of the compiler defines for Windows/AGP's ndk-build parser. Java and C/C++
source behavior is unchanged. The manifest package is replaced by AGP's namespace.
License texts are included in the APK's `assets/licenses` so packaging exclusions
for META-INF/LICENSE do not discard them.

## Build

Use JDK 17, Android SDK 34 and NDK r21e (21.4.7075529), the r21 family used by the
upstream recipe. Gradle automatically builds and packages `libflacJNI.so` for
armeabi-v7a, arm64-v8a, x86 and x86_64; C++ runtime linkage is static.

From the repository root in PowerShell:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot'
& 'C:\Android\cmdline-tools\latest\bin\sdkmanager.bat' --sdk_root=C:\Android 'ndk;21.4.7075529'
.\gradlew.bat :core:flac-decoder:assembleDebug :ultrasonic:assembleDebug --no-configuration-cache
```

For a standalone native build, from this module's directory:

```powershell
& 'C:\Android\ndk\21.4.7075529\ndk-build.cmd' NDK_PROJECT_PATH=. APP_BUILD_SCRIPT=src/main/jni/Android.mk NDK_APPLICATION_MK=src/main/jni/Application.mk APP_ABI=all NDK_OUT=build/native-check/obj NDK_LIBS_OUT=build/native-check/libs -j4
```

## Verify on a device

```powershell
.\gradlew.bat :core:flac-decoder:connectedDebugAndroidTest --no-configuration-cache
```

The small instrumentation test checks native library loading, JNI metadata
callbacks, complete PCM output length and non-silent samples from the pinned
48 kHz/stereo/16-bit fixture. Run it on API 22 to check the legacy platform path;
running on one ABI does not execute the other ABI builds.

The application enables Media3 extension renderers and preserves the reflected
FLAC classes/JNI members in its shrinker rules.
