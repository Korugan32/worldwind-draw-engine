# iOS app for a real iPhone

The iOS demo is a thin SwiftUI shell (`DrawEngineCheck/`) around the Kotlin framework `DemoKit` that Gradle builds. [XcodeGen](https://github.com/yonaskolb/XcodeGen) makes the Xcode project from `project.yml` (the `.xcodeproj` is not checked in).

## Once
1. `brew install xcodegen`
2. Xcode > Settings > Accounts: add your Apple ID (a free one is enough; it makes a "Personal Team").
3. On the iPhone: connect it by cable, unlock it, tap **Trust**; Settings > Privacy & Security > **Developer Mode** on (it restarts).

## Run
```bash
cd demo-multiplatform/iosApp
xcodegen
open DrawEngineCheck.xcodeproj
```
In Xcode: the target > Signing & Capabilities > Team: your Personal Team (if the bundle id is taken, change it to your own). Pick the iPhone at the top and press Run.
For frame rates choose **Release**: Product > Scheme > Edit Scheme > Run > Build Configuration > Release (a debug Kotlin/Native build is far slower). The first build takes ten minutes or more (Gradle builds the Kotlin framework).
On the iPhone, the first time: Settings > General > VPN & Device Management > the developer app > **Trust**. A free profile lasts 7 days.

## What is measured
The counter at the top left of the screen: `gl N` is how many frames WorldWind really draws a second (the number that matters); the first number is Compose's own (it stays high while the globe is still). The atmosphere layer is off by default (`Atm off` button).

## If it does not build
- `No such module 'DemoKit'`: the first build script (Gradle) failed: open the build log (Report navigator) and read its error.
- `error: WorldWind klibs ... not found`: run `./gradlew :demo-multiplatform:linkDebugFrameworkIosArm64` once so Gradle downloads them.
- Out of memory while linking: `org.gradle.jvmargs` in `gradle.properties`.
