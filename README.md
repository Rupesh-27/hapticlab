# HapticLab: complete project, ready for Antigravity

This folder is a full Android project. You do not need Android Studio's New Project wizard.
Keep it in its own folder, separate from any other project.

## Steps (Windows commands; on Mac use ./gradlew instead of .\gradlew)

1. Unzip this folder somewhere, for example `Documents\HapticLab`.
2. In Antigravity: File > Open Folder > HapticLab (use a new window).
3. Tell the project where your Android SDK is:
   - Copy `local.properties.example` to a new file named `local.properties`.
   - Change the path to your SDK. In Android Studio you can see it under
     Settings > Languages & Frameworks > Android SDK > "Android SDK Location".
4. Java: Gradle needs JDK 17 or newer. Android Studio includes one. In Antigravity's terminal:
   - Windows (PowerShell): `$env:JAVA_HOME="C:\Program Files\Android\Android Studio\jbr"`
   - Mac: `export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"`
5. SDK Platform 36: in Android Studio's SDK Manager, make sure "Android 16 (API 36)" is installed.
6. Phone: Settings > About phone > tap Build number 7 times. Then Developer options > USB debugging ON.
   Connect with USB, tap Allow on the phone, then check: `adb devices`
   (adb is in your SDK folder under `platform-tools`; add that folder to PATH if `adb` is not found.)
7. Build and install:
   ```
   .\gradlew installDebug
   ```
   The first build downloads Gradle and libraries, so it can take several minutes.
8. Open the app:
   ```
   adb shell am start -n com.noema.hapticlab/.MainActivity
   ```
9. If the app crashes: `adb logcat -s AndroidRuntime` and send the error.

## If the build fails
- "SDK location not found": step 3 was missed or the path is wrong.
- "Unsupported class file major version" or a Java error: step 4 (JAVA_HOME).
- A plugin or library version cannot be found: open `build.gradle.kts` (project root) and
  `app/build.gradle.kts`, and ask the Antigravity agent to update the Android Gradle Plugin,
  Kotlin and Compose BOM to current compatible versions.
- An Android 16 API name in `HapticEngine.kt` does not compile: check the name in the
  Android reference for `android.os.Vibrator`, and fix that one line.

## Using the app
1. Screenshot the report at the top.
2. Slide on the grey pad for each fabric, slowly and quickly.
3. Try the method buttons to compare vibration methods on the same phone.
4. Blind test: 6 fabrics, so guessing gets about 17% right. 40% or more means the textures are distinct.
