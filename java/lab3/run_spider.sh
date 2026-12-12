#!/usr/bin/env bash
# Run the Lab 3 spider. Compile first, then crawl the server.
# Usage: bash run_spider.sh [--port N] [--cap N]
set -euo pipefail
cd "$(dirname "$0")"

javac Lab3.java

java Lab3 "$@"
