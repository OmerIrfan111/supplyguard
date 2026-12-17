#!/bin/sh
# Resets the demo to a known state (Linux, macOS, Git Bash).
# Usage: sh scripts/reset-demo.sh [--build]
set -eu
cd "$(dirname "$0")/.."

if [ "${1:-}" = "--build" ] || [ ! -f target/supplyguard.jar ]; then
    echo "Building..."
    ./mvnw -q -DskipTests package
fi
rm -f data/demo.db data/demo.db-wal data/demo.db-shm
mkdir -p data

java -ea -jar target/supplyguard.jar policy validate policies/default.policy
echo "Demo reset: data/demo.db removed, policy valid. Reports and other databases are kept."
