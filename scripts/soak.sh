#!/bin/sh
# Long-running soak test (T8.10) for Linux and macOS; the same run as soak.ps1.
# Runs from a copy of the jar, so rebuilding the project during the run cannot break it.
# Usage: sh scripts/soak.sh [events] [rate] [sample seconds] [port]   (default 100000 20 60 8090)
# Output: data/soak/memory.csv (seconds, resident memory MB) and data/soak/run.log.
set -eu
cd "$(dirname "$0")/.."
events=${1:-100000} rate=${2:-20} sample=${3:-60} port=${4:-8090}
[ -f target/supplyguard.jar ] || { echo "Build first: ./mvnw -DskipTests package" >&2; exit 1; }

dir=data/soak
mkdir -p "$dir"
rm -f "$dir"/soak.db* "$dir/memory.csv" "$dir/run.log" "$dir/run.err.log"
cp target/supplyguard.jar "$dir/supplyguard.jar"

java -ea -Xmx512m -jar "$dir/supplyguard.jar" simulate --seed 7 --events "$events" \
    --rate "$rate" --workers 4 --db "$dir/soak.db" --dashboard "$port" \
    > "$dir/run.log" 2> "$dir/run.err.log" &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT INT TERM
echo "time,resident_mb" > "$dir/memory.csv"
start=$(date +%s)
while kill -0 "$pid" 2>/dev/null; do
    rss=$(ps -o rss= -p "$pid" | tr -d ' ' || true)
    [ -z "$rss" ] || echo "$(($(date +%s) - start)),$((rss / 1024))" >> "$dir/memory.csv"
    # The simulator keeps serving the dashboard after the run; stop once the summary is printed.
    if grep -q "The run is over" "$dir/run.log"; then break; fi
    sleep "$sample"
done
errors=$(cat "$dir/run.err.log" "$dir/run.log" | grep -cE "Exception|ERROR" || true)
echo "Soak finished after $((($(date +%s) - start) / 60)) minutes; error lines: $errors"
echo "Memory samples: $dir/memory.csv"
