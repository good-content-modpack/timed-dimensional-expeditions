#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT_DIR/scripts/isolated_prod_harness.sh"

reject_shared_workspace
(( $# <= 1 )) || fail "Usage: $0 [timeout-seconds]"
TIMEOUT_SECONDS="${1:-180}"
validate_timeout "$TIMEOUT_SECONDS"
prepare_isolated_server true false
launch_isolated_server prod-server.log
started() { grep -q 'Done (' "$LOG_FILE" 2>/dev/null; }
wait_for_harness_result "$TIMEOUT_SECONDS" 'Production-artifact smoke server did not start' started
finish_isolated_server
printf 'Production-artifact smoke server started and stopped cleanly with staged mods. Log: %s\n' "$LOG_FILE"
