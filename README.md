# HapticLab: complete project, ready for Antigravity

Online shoppers cannot feel the texture of fabrics or see how a garment looks on them through a screen.
HapticLab (Texture Touch) combines device haptics, friction sound, live waveform visualization, offline ML fabric detection, and AI virtual try-on so users can feel, hear, and preview clothes directly on their phone.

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

### Textures tab
1. On first launch, a tip dialog appears: for the best haptic feel, use Android 16 or above and remove your phone case. Tap **Got it** to continue.
2. Under **Fabrics & Method**, pick any built-in fabric (`Silk`, `Cotton`, `Denim`, `Corduroy`, `Wool`, `Linen`) and slide your finger slowly or quickly across the scratch pad to feel the vibration, hear the friction sound, and watch the live waveform graph.
3. Use **Demo Controls** to toggle **Sound: ON / OFF**, or tap **Auto demo** to cycle through all 6 fabrics automatically at 60 mm/s (tap **Stop demo** to end).
4. Tap **Upload** under **Cloth photo** to pick a photo from your phone. The offline ML model automatically identifies the fabric (or shows top-3 guesses as a fallback if confidence is low) and updates the pad's vibration, sound, and graph. Tap **Clear** to return to the built-in fabrics.
5. Under **Fabrics & Method**, try the method buttons (`Auto`, etc.) to compare vibration methods on the same phone.
6. Under **Blind Test**, tap **Start blind round**, slide on the hidden pad, and guess the fabric (6 fabrics, so guessing gets about 17% right; 40% or more means the textures are distinct).
7. Expand **Device info** at the bottom to view and screenshot the phone's haptic hardware report.

### Wardrobe tab
1. Switch to the **Wardrobe** tab in the bottom navigation bar.
2. In **Step 1: Your photo**, tap **Take photo** (camera) or **Upload** (gallery) to add a front-facing photo of yourself.
3. In **Step 2: Garment**, tap **Upload** to choose a garment image from your gallery.
4. Choose the **Garment type** (`Auto`, `Top`, `Bottom`, `Dress`) and **Quality** (`Fast` or `Better`).
5. Tap **Try it on** to generate the preview (tap **Cancel** anytime while it runs).
6. View the **Before** and **After** images side by side (tap either to pinch-zoom full screen), then **Save**, **Share**, or tap **Try another** to keep your photo and pick a new garment.
