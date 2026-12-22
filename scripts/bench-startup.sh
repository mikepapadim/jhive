#!/usr/bin/env bash
# Measures start-up with and without the Leyden AOT cache and writes docs/startup.json.
# Learning and the LLM are off, so that every run does the same work.
# Usage: scripts/bench-startup.sh [runs]   (after mvn package)
set -euo pipefail
cd "$(dirname "$0")/.."
runs=${1:-10}
root=$PWD
java=${JAVA_HOME:?set JAVA_HOME to a JDK 25}/bin/java
port=18473
work=$(mktemp -d)
trap 'kill "${pid:-}" 2>/dev/null || true; rm -rf "$work"' EXIT
cd target/quarkus-app
flags=(--enable-native-access=ALL-UNNAMED --add-modules jdk.incubator.vector -XX:+UseCompactObjectHeaders -Dquarkus.http.port=$port
       -Djhive.learn.enabled=false -Djhive.llm.enabled=false)

# Starts jHive with the given extra flags; sets $http and $frame to milliseconds since launch.
launch() {
  local start; start=$(date +%s%N)
  "$java" "${flags[@]}" "$@" -jar quarkus-run.jar > "$work/log" 2>&1 & pid=$!
  until curl -s -o /dev/null "localhost:$port/q/health/live"; do sleep 0.005; done
  http=$(( ($(date +%s%N) - start) / 1000000 ))
  until frame=$(grep -oP '\d+(?= ms after JVM start)' "$work/log"); do sleep 0.02; done
}
stop() { kill $pid; wait $pid 2>/dev/null || true; }

launch -XX:AOTCacheOutput="$work/jhive.aot"; sleep 2; stop
[ -s "$work/jhive.aot" ] || { echo "No AOT cache was written:"; tail "$work/log"; exit 1; }
declare -A https frames
for _ in $(seq "$runs"); do
  launch; stop
  https[plain]+="$http " frames[plain]+="$frame "
  launch -XX:AOTCache="$work/jhive.aot" -XX:AOTMode=on; stop
  https[aot]+="$http " frames[aot]+="$frame "
done
list() { echo "$1" | xargs | tr ' ' ','; }
median() { echo "$1" | xargs -n1 | sort -n | awk '{a[NR]=$1} END {print (NR%2 ? a[(NR+1)/2] : (a[NR/2]+a[NR/2+1])/2)}'; }
cat > "$root/docs/startup.json" <<J
{
  "date": "$(date -I)",
  "jdk": "$("$java" -version 2>&1 | sed -n 2p | sed 's/"//g')",
  "cpu": "$(grep -m1 'model name' /proc/cpuinfo | cut -d: -f2 | xargs)",
  "gpu": "$(nvidia-smi --query-gpu=name --format=csv,noheader 2>/dev/null | head -1)",
  "gpuUtilisationBefore": "$(nvidia-smi --query-gpu=utilization.gpu --format=csv,noheader 2>/dev/null | head -1)",
  "httpReadyMs": {
    "plain": {"median": $(median "${https[plain]}"), "runs": [$(list "${https[plain]}")]},
    "aot": {"median": $(median "${https[aot]}"), "runs": [$(list "${https[aot]}")]}
  },
  "firstFrameMs": {
    "plain": {"median": $(median "${frames[plain]}"), "runs": [$(list "${frames[plain]}")]},
    "aot": {"median": $(median "${frames[aot]}"), "runs": [$(list "${frames[aot]}")]}
  }
}
J
cat "$root/docs/startup.json"
