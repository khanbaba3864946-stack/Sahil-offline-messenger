# Sahil Offline Messenger (Native Android)

Offline-first family messaging app built with **Kotlin**, **Jetpack Compose (Material 3)**, **Room SQLite**, and **Bluetooth Classic RFCOMM** — with zero Firebase, zero cloud backends, and zero `INTERNET` permission.

## Project Structure

- `app/src/main/AndroidManifest.xml` — Bluetooth permissions (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, `BLUETOOTH_ADVERTISE`) with no internet access.
- `app/src/main/java/com/sahil/offlinemessenger/data/local/` — Room entities, DAO, converters, and `AppDatabase` with initial family seed.
- `app/src/main/java/com/sahil/offlinemessenger/data/repository/` — `OfflineMessengerRepository` & `FamilyMessengerRules` (enforces 2–5 family members and honest `QUEUED_LOCAL_UNDELIVERED` status when offline).
- `app/src/main/java/com/sahil/offlinemessenger/bluetooth/` — `BluetoothTransport` & `AndroidBluetoothTransport` RFCOMM server/client architecture.
- `app/src/main/java/com/sahil/offlinemessenger/ui/` — Blue-and-white Material 3 theme, `HomeScreen`, `ChatScreen`, `BluetoothArchitectureScreen`, `SahilNavGraph`, and `MessengerViewModel`.

## How to Build the APK Without Android Studio

You can compile a debug or release `.apk` directly from the terminal using **JDK 17**, **Android Command-Line Tools**, and **Gradle 8.9**:

### 1. Install Prerequisites (macOS / Linux / Windows)
1. Install **Java JDK 17** (`java -version` should report 17.x).
2. Download **Android SDK Command-Line Tools** from developer.android.com/studio#command-line-tools-only.
3. Install the required SDK platform and build-tools:
   ```bash
   sdkmanager "platform-tools" "platforms;android-35" "build-tools;35.0.0"
   export ANDROID_HOME=$HOME/Android/Sdk
   ```
4. Install **Gradle 8.9** (e.g., `brew install gradle` on macOS, `sdk install gradle 8.9` via SDKMAN on Linux, or download from gradle.org).

### 2. Generate the Gradle Wrapper & Build the Debug APK
From inside the extracted `android/` project folder:

```bash
gradle wrapper --gradle-version 8.9
./gradlew assembleDebug
```

Your installable APK will be generated at:
`app/build/outputs/apk/debug/app-debug.apk`

### 3. Build a Release APK (Optional Signing)
```bash
./gradlew assembleRelease
```
Sign the unsigned release APK with `apksigner` from `$ANDROID_HOME/build-tools/35.0.0/apksigner`.

### 4. Install onto an Android Phone via USB
Enable **USB Debugging** on your Android phone and run:
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
