#!/bin/bash
# Archives the release XCFramework for the Swift package and handles its checksum.
# Uploads nothing and needs no network.
#
#   package-release.sh archive [XCFRAMEWORK_DIR]   zip it and write the checksum into Package.swift
#   package-release.sh verify  [XCFRAMEWORK_DIR]   zip it and fail unless the checksum in Package.swift matches
#
# XCFRAMEWORK_DIR defaults to the one built by
#   ./gradlew :nfc-document-reader-gmrtd:assembleNfcDocumentReaderReleaseXCFramework
#
# The archive goes to build/swift-package/NfcDocumentReader.xcframework.zip, with
# the .xcframework folder at the top, as SwiftPM expects. Entries are sorted and
# timestamps fixed, so the same XCFramework always gives the same archive and
# checksum. The Go part of the XCFramework is not reproducible bit by bit: the
# checksum only holds for the archive that gets uploaded, so build once, archive,
# tag, and upload that same file (CONTRIBUTING.md, "Publishing").
set -euo pipefail

mode="${1:-}"
root="$(cd "$(dirname "$0")/../.." && pwd)"
source_dir="${2:-$root/engine-gmrtd/build/XCFrameworks/release/NfcDocumentReader.xcframework}"
manifest="$root/Package.swift"
out_dir="$root/build/swift-package"
archive="$out_dir/NfcDocumentReader.xcframework.zip"

case "$mode" in archive | verify) ;; *)
    echo "usage: $0 archive|verify [XCFRAMEWORK_DIR]" >&2
    exit 2
    ;;
esac
if [ ! -d "$source_dir" ] || [ "$(basename "$source_dir")" != "NfcDocumentReader.xcframework" ]; then
    echo "NfcDocumentReader.xcframework not found at $source_dir" >&2
    echo "Build it first with: ./gradlew :nfc-document-reader-gmrtd:assembleNfcDocumentReaderReleaseXCFramework" >&2
    exit 1
fi

# Stage a copy so that the timestamps of the build output stay untouched.
stage="$(mktemp -d "${TMPDIR:-/tmp}/nfc-xcframework.XXXXXX")"
trap 'rm -rf "$stage"' EXIT
cp -R "$source_dir" "$stage/"
export TZ=UTC
(cd "$stage" && find NfcDocumentReader.xcframework -print0 | xargs -0 touch -h -t 198001010000)

mkdir -p "$out_dir"
rm -f "$archive"
# -X: no extra attributes, -y: keep symlinks, -@: entries read from stdin in sorted order.
(cd "$stage" && find NfcDocumentReader.xcframework | LC_ALL=C sort | zip -q -X -y -@ "$archive")

checksum="$(cd "$out_dir" && swift package compute-checksum "$archive")"
echo "archive:  $archive"
echo "checksum: $checksum"

current="$(sed -n 's/^let checksum = "\(.*\)"$/\1/p' "$manifest")"
if [ -z "$current" ]; then
    echo "Package.swift has no line of the form: let checksum = \"...\"" >&2
    exit 1
fi

if [ "$mode" = "archive" ]; then
    tmp="$(mktemp "${TMPDIR:-/tmp}/Package.swift.XXXXXX")"
    sed "s/^let checksum = \".*\"$/let checksum = \"$checksum\"/" "$manifest" >"$tmp"
    cat "$tmp" >"$manifest"
    rm -f "$tmp"
    echo "Package.swift now holds this checksum."
elif [ "$current" != "$checksum" ]; then
    echo "The checksum in Package.swift ($current) is not the one of the archive just built ($checksum)." >&2
    echo "Run ./gradlew archiveSwiftPackage and upload that archive." >&2
    exit 1
else
    echo "The checksum in Package.swift matches the archive."
fi
