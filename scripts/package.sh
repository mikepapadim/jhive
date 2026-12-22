#!/usr/bin/env bash
# Builds dist/jhive-<version>.zip and its checksum, the files scripts/Launch.java downloads.
set -euo pipefail
cd "$(dirname "$0")/.."
version=$(grep -m1 -oP '<version>\K[^<]+' pom.xml)
mvn -q -B clean package -DskipTests
mkdir -p dist
rm -f "dist/jhive-$version.zip" "dist/jhive-$version.zip.sha256"
cp LICENSE target/quarkus-app/
(cd target/quarkus-app && zip -qr "../../dist/jhive-$version.zip" . -x '*.aot')
(cd dist && sha256sum "jhive-$version.zip" > "jhive-$version.zip.sha256")
ls -lh dist
