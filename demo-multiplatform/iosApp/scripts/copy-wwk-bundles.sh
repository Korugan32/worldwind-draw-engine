#!/bin/bash
# Run by Xcode after the app is built. WorldWind's data files (the geoid, the stars, the atmosphere...) are moko-resources bundles inside its klibs
# (the main one and worldwind-assets); in a project with the moko Gradle plugin they are copied into the app for you, here they are not, so this does
# it: each bundle becomes <identifier>.bundle in the app, flat as iOS wants it (the klib has the macOS layout). The same thing
# scripts/ios-sim-run.sh does for the simulator-only build.
set -e
case "$PLATFORM_NAME" in
    iphoneos) ARCH_NAME=iosArm64 ;;
    iphonesimulator) ARCH_NAME=iosSimulatorArm64 ;;
    *) echo "unknown platform: $PLATFORM_NAME" >&2; exit 1 ;;
esac
ROOT="$SRCROOT/../.."
WWK_VERSION=$(sed -n 's/^worldwind = "\(.*\)"/\1/p' "$ROOT/gradle/libs.versions.toml")
APP="$TARGET_BUILD_DIR/$UNLOCALIZED_RESOURCES_FOLDER_PATH"
CACHE="$HOME/.gradle/caches/modules-2"
KLIBS=$(find "$CACHE" -name "worldwind-${ARCH_NAME}Main-$WWK_VERSION.klib"; find "$CACHE" -name "worldwind-assets-${ARCH_NAME}Main-*.klib" | sort | tail -1)
if [ -z "$KLIBS" ]; then echo "error: WorldWind klibs for $ARCH_NAME not found in the Gradle cache ($CACHE): build once with Gradle first" >&2; exit 1; fi
WORK=$(mktemp -d)
i=0
for KLIB in $KLIBS; do
    i=$((i + 1))
    mkdir -p "$WORK/$i"
    unzip -q "$KLIB" 'default/resources/*' -d "$WORK/$i" || true
    for BUNDLE in "$WORK/$i"/default/resources/*.bundle; do
        [ -d "$BUNDLE" ] || continue
        ID=$(plutil -extract CFBundleIdentifier raw "$BUNDLE/Contents/Info.plist")
        mkdir -p "$APP/$ID.bundle"
        cp -R "$BUNDLE/Contents/Resources/." "$APP/$ID.bundle/"
        cp "$BUNDLE/Contents/Info.plist" "$APP/$ID.bundle/Info.plist"
    done
done
rm -rf "$WORK"
echo "copied: $(ls -d "$APP"/*.bundle 2>/dev/null | wc -l | tr -d ' ') WorldWind bundle(s) into $APP"
