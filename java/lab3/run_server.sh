#!/usr/bin/env bash
# Run the Lab 3 server (student_id = GlorpGlorp, default port 8080).
# Usage: bash run_server.sh [student_id] [port]
set -euo pipefail
cd "$(dirname "$0")"

STUDENT_ID="${1:-GlorpGlorp}"

if [ "${2:-}" != "" ]; then
  echo "Warning: the provided Task_J3-server.jar crashes when a port argument is passed (server-side bug); starting on default 8080 instead."
fi

java -jar Task_J3-server.jar "$STUDENT_ID"
