#!/bin/sh
# Writes binaries.sha256: the SHA-256 of every file the Go bindings are made
# of. build-binding.sh and build-binding-ios.sh run it; the Gradle task
# verifyGoBinaries (part of check, and run before a publication or an
# XCFramework is made) fails when a binary and this file disagree.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
cd "$here"
{
  echo libs/gmrtd-facade.jar
  find src/androidMain/jniLibs ios/Facade.xcframework -type f ! -name .DS_Store
} | LC_ALL=C sort | while IFS= read -r file; do
  shasum -a 256 "$file"
done > binaries.sha256
echo "binaries.sha256: $(wc -l < binaries.sha256 | tr -d ' ') files"
