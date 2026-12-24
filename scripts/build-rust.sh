#!/usr/bin/env bash
# Builds the Rust bindings and generates the Kotlin or Swift API.
#
#   scripts/build-rust.sh android   -> android/core/engine (jniLibs, Kotlin)
#   scripts/build-rust.sh ios       -> ios/Frameworks, ios/Generated (on a Mac)
#   scripts/build-rust.sh swift     -> ios/Generated only (any host)
#
# android needs cargo-ndk and ANDROID_NDK_HOME. ABIS picks the ABIs, PROFILE
# picks release (default) or dev.
set -euo pipefail

target="${1:?usage: build-rust.sh android|ios|swift}"
root="$(cd "$(dirname "$0")/.." && pwd)"
profile="${PROFILE:-release}"
cd "$root/rust"

# The API description is read from a host build of the same source.
generate() {
  local language="$1" out="$2" library
  cargo build --quiet --features bindgen
  for library in target/debug/{libboxpilot_ffi.so,libboxpilot_ffi.dylib,boxpilot_ffi.dll}; do
    [ -f "$library" ] && break
  done
  # The strings of the iOS app are generated into the same folder.
  mkdir -p "$out"
  cargo run --quiet --features bindgen --bin uniffi-bindgen -- \
    generate --library "$library" --language "$language" --no-format --out-dir "$out"
}

case "$target" in
  android)
    engine="$root/android/core/engine"
    args=()
    for abi in ${ABIS:-arm64-v8a armeabi-v7a x86_64}; do args+=(-t "$abi"); done
    # 29 is the app's minSdk.
    cargo ndk "${args[@]}" --platform 29 -o "$engine/src/main/jniLibs" build --lib --profile "$profile"
    generate kotlin "$engine/src/generated/kotlin"
    echo "Kotlin API and libraries -> android/core/engine"
    ;;
  swift)
    generate swift "$root/ios/Generated"
    echo "Swift API -> ios/Generated"
    ;;
  ios)
    generate swift "$root/ios/Generated"
    headers="$root/build/ffi-headers"
    rm -rf "$headers" && mkdir -p "$headers"
    cp "$root/ios/Generated/"*.h "$headers/"
    cat "$root/ios/Generated/"*.modulemap > "$headers/module.modulemap"
    # As in ios/project.yml. Without it, C code inside crates is built for the
    # newest iOS only.
    export IPHONEOS_DEPLOYMENT_TARGET=17.0
    libs=()
    for t in ${TARGETS:-aarch64-apple-ios aarch64-apple-ios-sim}; do
      cargo build --lib --profile "$profile" --target "$t"
      dir="$([ "$profile" = dev ] && echo debug || echo "$profile")"
      libs+=(-library "target/$t/$dir/libboxpilot_ffi.a" -headers "$headers")
    done
    mkdir -p "$root/ios/Frameworks"
    rm -rf "$root/ios/Frameworks/BoxPilotFFI.xcframework"
    xcodebuild -create-xcframework "${libs[@]}" -output "$root/ios/Frameworks/BoxPilotFFI.xcframework"
    echo "BoxPilotFFI.xcframework -> ios/Frameworks"
    ;;
  *)
    echo "unknown target: $target" >&2
    exit 1
    ;;
esac
