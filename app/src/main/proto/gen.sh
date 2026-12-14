#!/bin/bash
# Regenerates the committed protobuf Java from the .proto files in this directory.
# Use protoc 25.1 (the version CI verifies against in the source-checks job):
#   PROTOC=/path/to/protoc-25.1 ./gen.sh
set -euo pipefail
cd "$(dirname "$0")"

PROTOC="${PROTOC:-protoc}"
for f in *.proto; do
    "$PROTOC" "$f" --java_out=../java/
done
