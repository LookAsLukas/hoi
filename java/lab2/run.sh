#!/usr/bin/env bash
# Run Lab 2: java Lab2 [custom|lib] [threadCount] [--delay N]
# Usage: bash run.sh [custom|lib] [threadCount] [--delay N]
set -euo pipefail
cd "$(dirname "$0")"

javac *.java

java Lab2 "$@"
