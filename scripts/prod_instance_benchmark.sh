#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT_DIR/scripts/isolated_prod_harness.sh"

reject_shared_workspace
(( $# <= 3 )) || fail "Usage: $0 [without-c2mef|with-c2mef] [timeout-seconds] [counts]"
MODE="${1:-without-c2mef}"
TIMEOUT_SECONDS="${2:-900}"
BENCHMARK_COUNTS="${3:-1,5,10,20}"
validate_timeout "$TIMEOUT_SECONDS"
validate_benchmark_counts "$BENCHMARK_COUNTS"
case "$MODE" in
  without-c2mef) WITH_C2MEF=false ;;
  with-c2mef) WITH_C2MEF=true ;;
  *) fail "Usage: $0 [without-c2mef|with-c2mef] [timeout-seconds] [counts]" ;;
esac

prepare_isolated_server "$WITH_C2MEF" true
OUTPUT_FILE="$SERVER_DIR/benchmark.json"
backup="$SERVER_DIR/original-user_jvm_args.txt"
cp -- "$SERVER_DIR/user_jvm_args.txt" "$backup"
JVM_ARGS_BACKUP="$backup"
install_harness_cleanup
cat >> "$SERVER_DIR/user_jvm_args.txt" <<EOF_ARGS

-Dinstanceddimensions.benchmark=true
-Dinstanceddimensions.benchmark.output=benchmark.json
-Dinstanceddimensions.benchmark.counts=$BENCHMARK_COUNTS
-Dinstanceddimensions.benchmark.steadyTicks=100
-Dinstanceddimensions.benchmark.template=overworld
EOF_ARGS

launch_isolated_server "instance-benchmark-$MODE.log"
complete() {
  [[ -s "$OUTPUT_FILE" ]] && benchmark_output_complete "$OUTPUT_FILE" "$BENCHMARK_COUNTS"
}
wait_for_harness_result "$TIMEOUT_SECONDS" "Benchmark did not produce valid results at $OUTPUT_FILE" complete
finish_isolated_server
complete || fail "Benchmark producer did not retain valid requested counts at $OUTPUT_FILE"
printf 'Benchmark completed: %s\n' "$OUTPUT_FILE"
