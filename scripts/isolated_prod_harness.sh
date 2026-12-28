#!/usr/bin/env bash
# Sourced by the production-artifact smoke and instance benchmark entrypoints.

# These are ownership receipts, never input from the environment.
unset SERVER_PID PIPE_FD JVM_ARGS_BACKUP

fail() { printf '%s\n' "$*" >&2; exit 1; }

reject_shared_workspace() {
  [[ -z "${SERVER_DIR:-}${MODS_DIR:-}${LOG_DIR:-}${STDIN_PIPE:-}${BENCH_DIR:-}${OUTPUT_FILE:-}" ]] ||
    fail 'Refusing a caller-supplied server, mod, log, FIFO, or output path. This harness owns a fresh run directory.'
}

resolve_jar() {
  local path="$1" label="$2"
  [[ -f "$path" && -r "$path" ]] || fail "Missing $label: $path"
  realpath -- "$path"
}

verify_artifact_hash() {
  local path="$1" expected="${2,,}" pin="$3" actual
  [[ "$expected" =~ ^[0-9a-f]{64}$ ]] || fail "Set $pin to the approved SHA-256 of $path."
  actual=$(sha256sum < "$path") || fail "Cannot hash $path."
  [[ "${actual%% *}" == "$expected" ]] || fail "SHA-256 mismatch for $path ($pin)."
}

resolve_production_inputs() {
  local require_engine="$1"
  if [[ "$require_engine" == true && -z "${ENGINE_JAR_PATH:-}" ]]; then
    fail 'Legacy benchmark: Set ENGINE_JAR_PATH and ENGINE_JAR_SHA256 to a verified versioned benchmark producer; none is built here.'
  fi
  FONT_INPUT=$(resolve_jar "${FONT_JAR_PATH:-${ROOT_DIR}/build/libs/timed-dimensional-expeditions-1.0.0.jar}" 'staged Font JAR')
  verify_artifact_hash "$FONT_INPUT" "${FONT_JAR_SHA256:-}" FONT_JAR_SHA256
  [[ -n "${CROSS_MOD_FIXES_JAR_PATH:-}" ]] || fail 'Set CROSS_MOD_FIXES_JAR_PATH to the required Cross-Mod Fixes provider.'
  CROSS_INPUT=$(resolve_jar "$CROSS_MOD_FIXES_JAR_PATH" 'Cross-Mod Fixes JAR')
  verify_artifact_hash "$CROSS_INPUT" "${CROSS_MOD_FIXES_JAR_SHA256:-}" CROSS_MOD_FIXES_JAR_SHA256
  ENGINE_INPUT=''
  if [[ "$require_engine" == true ]]; then
    ENGINE_INPUT=$(resolve_jar "$ENGINE_JAR_PATH" 'Instanced Dimensions benchmark provider JAR')
    verify_artifact_hash "$ENGINE_INPUT" "${ENGINE_JAR_SHA256:-}" ENGINE_JAR_SHA256
  fi
}

copy_pinned_artifact() {
  local source="$1" destination="$2" expected="$3" pin="$4"
  cp -- "$source" "$destination"
  verify_artifact_hash "$destination" "$expected" "$pin"
}

gradle_fixture_property() {
  awk -F= -v key="$1" '$1 == key { value = $2; count++ } END { if (count != 1 || value == "") exit 1; print value }' "$ROOT_DIR/gradle.properties"
}

forge_coordinate() {
  local minecraft="${MINECRAFT_VERSION:-}" forge="${FORGE_VERSION:-}"
  if [[ -z "$minecraft" ]]; then minecraft=$(gradle_fixture_property minecraft_version) || fail 'Cannot read pinned Minecraft version.'; fi
  if [[ -z "$forge" ]]; then forge=$(gradle_fixture_property forge_version) || fail 'Cannot read pinned Forge version.'; fi
  local coordinate="$minecraft-$forge"
  [[ "$coordinate" =~ ^[0-9]+\.[0-9]+\.[0-9]+-[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail 'Invalid Minecraft/Forge version.'
  printf '%s\n' "$coordinate"
}

stage_forge_installer() {
  local source="$1" coordinate="$2" destination="$3" partial
  partial=$(mktemp -- "${destination}.partial.XXXXXXXX")
  if [[ -n "$source" ]]; then
    if ! cp -- "$source" "$partial"; then rm -- "$partial"; fail 'Could not copy the pinned local Forge installer.'; fi
  elif ! curl --fail --location --proto '=https' --proto-redir '=https' --output "$partial" \
      "https://maven.minecraftforge.net/net/minecraftforge/forge/${coordinate}/forge-${coordinate}-installer.jar"; then
    rm -- "$partial"
    fail 'Forge installer download failed.'
  fi
  if ! (verify_artifact_hash "$partial" "$FORGE_INSTALLER_SHA256" FORGE_INSTALLER_SHA256); then
    rm -- "$partial"
    fail 'Refusing unverified Forge installer.'
  fi
  mv -- "$partial" "$destination"
}

prepare_isolated_server() {
  local use_c2mef="$1" require_engine="$2"
  local forge_coord kff c2mef='' installer='' temp_root protected
  forge_coord=$(forge_coordinate)
  command -v setsid >/dev/null || fail 'This harness requires setsid to own the launched server process group.'
  temp_root=$(realpath -e -- "${TMPDIR:-/tmp}") || fail 'TMPDIR must be an existing directory.'
  [[ -d "$temp_root" ]] || fail 'TMPDIR must be an existing directory.'
  for protected in "$ROOT_DIR/prod-run" "$ROOT_DIR/run"; do
    protected=$(realpath -m -- "$protected")
    [[ "$temp_root" != "$protected" && "$temp_root" != "$protected/"* ]] ||
      fail 'Refusing to create a fixture inside the legacy server or development run directory.'
  done
  local cache="${HOME}/.gradle/caches/modules-2/files-2.1/curse.maven"
  resolve_production_inputs "$require_engine"
  kff=$(resolve_jar "${KFF_JAR_PATH:-${cache}/kotlin-for-forge-351264/4578885/8ee4cc16fa04a089f5386baae13137364c29a287/kotlin-for-forge-351264-4578885.jar}" 'Kotlin for Forge JAR')
  if [[ "$use_c2mef" == true ]]; then
    c2mef=$(resolve_jar "${C2MEF_JAR_PATH:-${cache}/concurrent-chunk-management-engine-for-forge-the-1484205/7746800/f70f85cfd8bfdc94bf608c7f527bb5f1fa8d1776/concurrent-chunk-management-engine-for-forge-the-1484205-7746800.jar}" 'C2MEF JAR')
  fi
  [[ "${FORGE_INSTALLER_SHA256:-}" =~ ^[0-9A-Fa-f]{64}$ ]] || fail 'Set FORGE_INSTALLER_SHA256 to the trusted digest of the selected Forge installer.'
  if [[ -n "${FORGE_INSTALLER_PATH:-}" ]]; then
    installer=$(resolve_jar "$FORGE_INSTALLER_PATH" 'Forge installer JAR')
    verify_artifact_hash "$installer" "$FORGE_INSTALLER_SHA256" FORGE_INSTALLER_SHA256
  fi

  # No existing server, mod directory, output directory, or world is reused or removed.
  SERVER_DIR=$(mktemp -d "$temp_root/timed-expeditions-XXXXXXXX")
  printf 'Isolated server directory: %s\n' "$SERVER_DIR"
  MODS_DIR="$SERVER_DIR/mods"
  LOG_DIR="$SERVER_DIR/logs"
  STDIN_PIPE="$SERVER_DIR/server.stdin"
  mkdir -- "$MODS_DIR" "$LOG_DIR"
  copy_pinned_artifact "$FONT_INPUT" "$MODS_DIR/timed-dimensional-expeditions.jar" "$FONT_JAR_SHA256" FONT_JAR_SHA256
  copy_pinned_artifact "$CROSS_INPUT" "$MODS_DIR/cross-mod-fixes.jar" "$CROSS_MOD_FIXES_JAR_SHA256" CROSS_MOD_FIXES_JAR_SHA256
  if [[ -n "$ENGINE_INPUT" ]]; then
    copy_pinned_artifact "$ENGINE_INPUT" "$MODS_DIR/instanced-dimensions.jar" "$ENGINE_JAR_SHA256" ENGINE_JAR_SHA256
  fi
  stage_forge_installer "$installer" "$forge_coord" "$SERVER_DIR/forge-installer.jar"
  ( cd -- "$SERVER_DIR" && java -jar "$SERVER_DIR/forge-installer.jar" --installServer )
  [[ -f "$SERVER_DIR/run.sh" ]] || fail 'Forge installer did not create run.sh.'
  cp -- "$kff" "$MODS_DIR/kotlin-for-forge.jar"
  if [[ -n "$c2mef" ]]; then cp -- "$c2mef" "$MODS_DIR/c2mef.jar"; fi
  printf 'eula=true\n' > "$SERVER_DIR/eula.txt"
  # Both benchmark modes start from the same new seeded input, never from each other's save.
  printf '%s\n' 'server-ip=127.0.0.1' 'server-port=0' 'level-name=world' 'level-seed=1561638958' > "$SERVER_DIR/server.properties"
}

install_harness_cleanup() {
  trap 'harness_exit "$?"' EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
}

launch_isolated_server() {
  LOG_FILE="$LOG_DIR/$1"
  install_harness_cleanup
  mkfifo -- "$STDIN_PIPE"
  exec {PIPE_FD}<>"$STDIN_PIPE"
  # Without job control this child isn't a process-group leader; setsid puts the
  # Forge wrapper and its Java child in a new group we can stop on timeout.
  set +m
  (
    cd -- "$SERVER_DIR"
    exec 0<&"$PIPE_FD" {PIPE_FD}>&-
    exec setsid bash ./run.sh nogui > "$LOG_FILE" 2>&1
  ) &
  SERVER_PID=$!
}

server_processes_alive() {
  kill -0 -- "-$SERVER_PID" 2>/dev/null || kill -0 -- "$SERVER_PID" 2>/dev/null
}

wait_for_server_exit() {
  local deadline=$((SECONDS + $1))
  while server_processes_alive; do
    (( SECONDS < deadline )) || return 1
    sleep 0.1
  done
}

signal_owned_server() {
  # The child may still be between fork and setsid; try its PID if the group
  # doesn't exist yet, then recheck the group in case setsid won that race.
  if ! kill "-$1" -- "-$SERVER_PID" 2>/dev/null; then
    kill "-$1" -- "$SERVER_PID" 2>/dev/null || true
    kill "-$1" -- "-$SERVER_PID" 2>/dev/null || true
  fi
}

stop_isolated_server() {
  local graceful_wait="${1:-15}" term_wait="${2:-5}" status=0 forced=false
  if [[ -n "${PIPE_FD:-}" ]]; then
    printf 'stop\n' >&"$PIPE_FD" || status=1
    exec {PIPE_FD}>&-
    unset PIPE_FD
  fi
  if [[ -n "${SERVER_PID:-}" ]]; then
    if ! wait_for_server_exit "$graceful_wait"; then
      forced=true
      printf 'Graceful server shutdown timed out; terminating owned process group.\n' >&2
      signal_owned_server TERM
      if ! wait_for_server_exit "$term_wait"; then
        signal_owned_server KILL
        if ! wait_for_server_exit 2; then
          printf 'Owned server process group did not exit promptly after KILL.\n' >&2
        fi
      fi
    fi
    local child_status=0
    if ! kill -0 -- "$SERVER_PID" 2>/dev/null; then
      wait "$SERVER_PID" || child_status=$?
    else
      # Never let a non-reapable process defeat the shutdown bound.
      child_status=1
    fi
    unset SERVER_PID
    if (( child_status != 0 )); then
      printf 'Server launcher exited with status %s.\n' "$child_status" >&2
      status=$child_status
    elif [[ "$forced" == true ]]; then
      status=1
    fi
  fi
  return "$status"
}

finish_isolated_server() {
  local cleanup_status=0
  stop_isolated_server || cleanup_status=$?
  if [[ -n "${JVM_ARGS_BACKUP:-}" ]]; then
    if mv -- "$JVM_ARGS_BACKUP" "$SERVER_DIR/user_jvm_args.txt"; then
      unset JVM_ARGS_BACKUP
    elif (( cleanup_status == 0 )); then
      cleanup_status=1
    fi
  fi
  # Keep all run artifacts; never remove Minecraft's files, including session.lock.
  return "$cleanup_status"
}

harness_exit() {
  local original_status="$1" cleanup_status=0
  trap - EXIT
  trap '' INT TERM
  finish_isolated_server || cleanup_status=$?
  if (( original_status != 0 )); then exit "$original_status"; fi
  exit "$cleanup_status"
}

wait_for_harness_result() {
  local timeout_seconds="$1" message="$2" probe="$3"
  local deadline=$((SECONDS + timeout_seconds))
  until "$probe"; do
    if ! kill -0 "$SERVER_PID" 2>/dev/null || (( SECONDS >= deadline )); then
      tail -n 100 -- "$LOG_FILE" >&2 || true
      fail "$message (log: $LOG_FILE)"
    fi
    sleep 0.2
  done
}

validate_timeout() {
  [[ "$1" =~ ^[1-9][0-9]{0,5}$ ]] || fail 'Timeout must be a positive integer in seconds.'
}

validate_benchmark_counts() {
  [[ "$1" =~ ^[1-9][0-9]{0,8}(,[1-9][0-9]{0,8})*$ ]] || fail 'Counts must be a comma-separated list of positive integers.'
}

benchmark_output_complete() {
  python3 - "$1" "$2" <<'PY_RESULT'
import json
import sys
try:
    with open(sys.argv[1], 'rb') as output:
        limit = 16 * 1024 * 1024
        payload = output.read(limit + 1)
    result = json.loads(payload) if len(payload) <= limit else None
except (OSError, ValueError, RecursionError):
    result = None
requested = [int(count) for count in sys.argv[2].split(',')]
counts = result.get('counts') if isinstance(result, dict) else None
sys.exit(not (isinstance(counts, list) and all(type(value) is int for value in counts) and counts == requested))
PY_RESULT
}
