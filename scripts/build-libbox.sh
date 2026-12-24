#!/usr/bin/env bash
# Builds sing-box's libbox, the core both apps run.
#
#   scripts/build-libbox.sh android   -> android/core/libbox/libbox.aar
#   scripts/build-libbox.sh ios       -> ios/Frameworks/Libbox.xcframework (on a Mac)
#
# Needs Go and, for Android, ANDROID_HOME with an NDK. The SagerNet fork of
# gomobile is installed when it is missing. TARGETS picks the platforms.
set -euo pipefail

SING_BOX_VERSION="${SING_BOX_VERSION:-v1.14.4}"
GOMOBILE_VERSION="v0.1.12"

target="${1:?usage: build-libbox.sh android|ios}"
root="$(cd "$(dirname "$0")/.." && pwd)"
work="${LIBBOX_WORK:-$root/build/libbox}"
source="$work/sing-box-$SING_BOX_VERSION"

if [ ! -d "$source" ]; then
  mkdir -p "$work"
  git clone --depth 1 --branch "$SING_BOX_VERSION" https://github.com/SagerNet/sing-box.git "$source"
fi

export PATH="$(go env GOPATH)/bin:$PATH"
if ! command -v gobind >/dev/null; then
  go install "github.com/sagernet/gomobile/cmd/gomobile@$GOMOBILE_VERSION" \
             "github.com/sagernet/gomobile/cmd/gobind@$GOMOBILE_VERSION"
fi

# The official apps' tags without naive, which links Chromium's network stack
# (11 MB for every ABI). The engine leaves naive nodes out on phones.
tags="with_gvisor,with_quic,with_wireguard,with_utls,with_clash_api,badlinkname,tfogo_checklinkname0"
ldflags="-X github.com/sagernet/sing-box/constant.Version=${SING_BOX_VERSION#v}"
ldflags+=" -X runtime.godebugDefault=multipathtcp=0,tlssha1=1 -checklinkname=0 -s -w -buildid="

cd "$source"
case "$target" in
  android)
    gomobile bind -v -o "$work/libbox.aar" \
      -target "${TARGETS:-android/arm64,android/arm,android/amd64}" \
      -androidapi 24 -javapkg=io.nekohasekai -libname=box \
      -trimpath -buildvcs=false -ldflags "$ldflags" -tags "$tags" ./experimental/libbox
    cp "$work/libbox.aar" "$root/android/core/libbox/libbox.aar"
    echo "libbox.aar -> android/core/libbox"
    ;;
  ios)
    gomobile bind -v -o "$work/Libbox.xcframework" \
      -target "${TARGETS:-ios,iossimulator}" -libname=box \
      -tags-not-macos=with_low_memory -iosversion=17.0 \
      -trimpath -buildvcs=false -ldflags "$ldflags" -tags "$tags,with_dhcp,grpcnotrace" ./experimental/libbox
    mkdir -p "$root/ios/Frameworks"
    rm -rf "$root/ios/Frameworks/Libbox.xcframework"
    mv "$work/Libbox.xcframework" "$root/ios/Frameworks/"
    echo "Libbox.xcframework -> ios/Frameworks"
    ;;
  *)
    echo "unknown target: $target" >&2
    exit 1
    ;;
esac
