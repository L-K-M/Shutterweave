# Validation record

2026-12-03: JDK 21.0.13, Android SDK 36, Gradle wrapper 9.7.1, Android Gradle Plugin 9.5.2. No device appeared in `adb devices -l`. Host checks cover only initial linear averaging and signed dark residual arithmetic. No Huawei, emulator, capture, export, timing, or photographic qualification has been performed. All modes remain unavailable.

To begin handset validation, connect and authorize the Huawei, run `adb devices -l`, install the debug APK with `adb install -r app/build/outputs/apk/debug/app-debug.apk`, grant camera permission, and open Diagnostics. Record model, API, ABIs, inventory and whether preview opens. This preliminary inventory does not implement the matching, stream, response, timing, or endurance protocol; implement those before attempting qualification. Follow the full protocol in device-validation.md, including predefined budgets and the warm 60-second run. No mode can be enabled on preview evidence alone.
