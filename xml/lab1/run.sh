#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

INPUT="${1:-people.xml}"
OUTPUT="${2:-people-out.xml}"

mkdir -p build
javac -d build PeopleProcessor.java
java -cp build PeopleProcessor "$INPUT" "$OUTPUT"
