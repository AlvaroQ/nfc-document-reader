#!/bin/sh
# Builds the gmrtd binding for Android from go/facade with gomobile and
# unpacks it where the Gradle module picks it up:
#   libs/gmrtd-facade.jar            the generated Java classes
#   src/androidMain/jniLibs/<abi>/   libgojni.so, 16 KB aligned on 64-bit
# Needs Go, gomobile and gobind (go install golang.org/x/mobile/cmd/...),
# and an Android NDK: ANDROID_HOME and ANDROID_NDK_HOME must be set.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
: "${ANDROID_HOME:?set ANDROID_HOME}" "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
work=$(mktemp -d)
# Go records the directory of every local module in the build information of
# the binary, and -trimpath does not cover it. The binding is therefore built
# from a copy of go/ at a fixed path, so that no home directory ends up in it.
src=/tmp/nfc-document-reader-go
rm -rf "$src"
mkdir "$src"
trap 'rm -rf "$work" "$src"' EXIT
cp -R "$here/go/." "$src/"
cd "$src"
gomobile bind \
  -target=android/arm,android/arm64,android/amd64 -androidapi=24 \
  -javapkg io.github.alvaroq.nfcdocumentreader.gmrtd.binding \
  -trimpath -ldflags="-X=runtime.godebugDefault=asyncpreemptoff=1 -R=16384 -s -w" \
  -o "$work/facade.aar" ./facade
unzip -q "$work/facade.aar" -d "$work/aar"
mkdir -p "$here/libs" "$here/src/androidMain/jniLibs"
cp "$work/aar/classes.jar" "$here/libs/gmrtd-facade.jar"
rm -rf "$here/src/androidMain/jniLibs"
cp -R "$work/aar/jni" "$here/src/androidMain/jniLibs"
find "$here/src/androidMain/jniLibs" -name '*.so' -exec ls -l {} \;
"$here/update-binary-checksums.sh"
