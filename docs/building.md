# Building

BoxPilot for phones is one Rust library, one Android app and one iOS app. The
engine is [boxpilot-core](https://github.com/BillBlueInnit/boxpilot), fetched by
Cargo at the commit pinned in `rust/Cargo.toml`.

## Requirements

| For | You need |
| --- | --- |
| Everything | Rust (stable), Python 3.10+, Go 1.25+ |
| Android | JDK 21, Android SDK with NDK 28.2.13676358, `cargo install cargo-ndk`, `rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android` |
| iOS | macOS with Xcode 26, `brew install xcodegen`, `rustup target add aarch64-apple-ios aarch64-apple-ios-sim` |

## Android

Set `ANDROID_HOME`, and `ANDROID_NDK_HOME` to the NDK folder inside it.

```bash
bash scripts/build-libbox.sh android   # sing-box as libbox.aar, once per version
bash scripts/build-rust.sh android     # the engine and its Kotlin API
python scripts/gen-strings.py          # string resources
cd android && ./gradlew :app:assembleDebug
```

`ABIS=x86_64` builds the engine for an emulator only. The debug app installs
beside a released one, with data of its own.

For a release, put `storeFile`, `storePassword`, `keyAlias` and `keyPassword`
into `android/key.properties` and run `./gradlew :app:assembleRelease`. Without
them the APK is signed with the debug key and cannot update a released app.

## iOS

```bash
bash scripts/build-libbox.sh ios
bash scripts/build-rust.sh ios
DEVELOPMENT_TEAM=<your team> bash scripts/generate-ios.sh
open ios/BoxPilot.xcodeproj
```

The VPN needs a paid developer team: the *Network Extensions* capability is not
available to free ones. The simulator runs the app but no packet tunnel.

## Tests

```bash
cd rust && cargo test
cd android && ./gradlew testDebugUnitTest :app:connectedDebugAndroidTest
```

The connected tests start the real VPN on a running emulator. The iOS tests run
from Xcode, or with `xcodebuild test`.

## Working on the engine

To build against a checkout of the desktop repository, create
`.cargo/config.toml` here (Git ignores it):

```toml
[patch."https://github.com/BillBlueInnit/boxpilot"]
boxpilot-core = { path = "/path/to/boxpilot/crates/core" }
```

## Layout

| Folder | Contents |
| --- | --- |
| `rust/` | Typed bindings over the engine, and what phones need on top of it |
| `android/` | The Android app, in modules |
| `ios/` | The iOS app and its packet tunnel extension |
| `shared/` | Strings in four languages, the version, licences |
| `scripts/` | Builds, generators and checks |
