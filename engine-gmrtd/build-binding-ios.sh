#!/bin/sh
# Builds the gmrtd binding for iOS from go/facade with gomobile:
#   ios/Facade.xcframework   static framework, device (arm64) and simulator
# Needs Go, gomobile and gobind (go install golang.org/x/mobile/cmd/...),
# and Xcode.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
# Go records the directory of every local module in the build information of
# the binary, and -trimpath does not cover it. The binding is therefore built
# from a copy of go/ at a fixed path, so that no home directory ends up in it.
src=/tmp/nfc-document-reader-go
rm -rf "$src"
mkdir "$src"
trap 'rm -rf "$src"' EXIT
cp -R "$here/go/." "$src/"
cd "$src"
rm -rf "$here/ios/Facade.xcframework"
mkdir -p "$here/ios"
gomobile bind \
  -target=ios,iossimulator -iosversion=16.0 -prefix Gmrtd \
  -trimpath -ldflags="-s -w" \
  -o "$here/ios/Facade.xcframework" ./facade
# gomobile writes a placeholder (100.0) as the minimum OS version of each
# slice: state the one the code was built for.
find "$here/ios/Facade.xcframework" -path '*Facade.framework/Info.plist' \
  -exec plutil -replace MinimumOSVersion -string 16.0 {} \;
du -sh "$here/ios/Facade.xcframework"
"$here/update-binary-checksums.sh"

# The Gradle build tracks this folder: the next build translates the headers
# to Kotlin and links the framework again.
