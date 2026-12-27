#!/usr/bin/env bash
# Sourced by the production-artifact smoke and instance benchmark entrypoints.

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

prepare_isolated_server() {
  local use_c2mef="$1" require_engine="$2"
  local forge_coord="${MINECRAFT_VERSION:-1.20.1}-${FORGE_VERSION:-47.4.29}"
  local font kff c2mef='' engine='' cross='' installer='' temp_root protected
  command -v setsid >/dev/null || fail 'This harness requires setsid to own the launched server process group.'
  temp_root=$(realpath -e -- "${TMPDIR:-/tmp}") || fail 'TMPDIR must be an existing directory.'
  [[ -d "$temp_root" ]] || fail 'TMPDIR must be an existing directory.'
  for protected in "$ROOT_DIR/prod-run" "$ROOT_DIR/run"; do
    protected=$(realpath -m -- "$protected")
    [[ "$temp_root" != "$protected" && "$temp_root" != "$protected/"* ]] ||
      fail 'Refusing to create a fixture inside the legacy server or development run directory.'
  done
  local cache="${HOME}/.gradle/caches/modules-2/files-2.1/curse.maven"
  [[ "$forge_coord" =~ ^[0-9]+\.[0-9]+\.[0-9]+-[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail 'Invalid Minecraft/Forge version.'
  font=$(resolve_jar "${FONT_JAR_PATH:-${ROOT_DIR}/build/libs/timed-dimensional-expeditions-1.0.0.jar}" 'staged Font JAR')
  kff=$(resolve_jar "${KFF_JAR_PATH:-${cache}/kotlin-for-forge-351264/4578885/8ee4cc16fa04a089f5386baae13137364c29a287/kotlin-for-forge-351264-4578885.jar}" 'Kotlin for Forge JAR')
  if [[ "$use_c2mef" == true ]]; then
    c2mef=$(resolve_jar "${C2MEF_JAR_PATH:-${cache}/concurrent-chunk-management-engine-for-forge-the-1484205/7746800/f70f85cfd8bfdc94bf608c7f527bb5f1fa8d1776/concurrent-chunk-management-engine-for-forge-the-1484205-7746800.jar}" 'C2MEF JAR')
  fi
  if [[ -n "${ENGINE_JAR_PATH:-}" ]]; then
    engine=$(resolve_jar "$ENGINE_JAR_PATH" 'Instanced Dimensions JAR')
  elif [[ "$require_engine" == true ]]; then
    fail 'Set ENGINE_JAR_PATH to a compatible Instanced Dimensions JAR that implements the benchmark protocol.'
  fi
  if [[ -n "${CROSS_MOD_FIXES_JAR_PATH:-}" ]]; then
    cross=$(resolve_jar "$CROSS_MOD_FIXES_JAR_PATH" 'Cross-Mod Fixes JAR')
  fi
  if [[ -n "${FORGE_INSTALLER_PATH:-}" ]]; then
    installer=$(resolve_jar "$FORGE_INSTALLER_PATH" 'Forge installer JAR')
  fi

  # No existing server, mod directory, output directory, or world is reused or removed.
  SERVER_DIR=$(mktemp -d "$temp_root/timed-expeditions-XXXXXXXX")
  printf 'Isolated server directory: %s\n' "$SERVER_DIR"
  MODS_DIR="$SERVER_DIR/mods"
  LOG_DIR="$SERVER_DIR/logs"
  STDIN_PIPE="$SERVER_DIR/server.stdin"
  mkdir -- "$MODS_DIR" "$LOG_DIR"
  if [[ -z "$installer" ]]; then
    installer="$SERVER_DIR/forge-installer.jar"
    curl --fail --location --output "$installer" \
      "https://maven.minecraftforge.net/net/minecraftforge/forge/${forge_coord}/forge-${forge_coord}-installer.jar"
  fi
  ( cd -- "$SERVER_DIR" && java -jar "$installer" --installServer )
  [[ -f "$SERVER_DIR/run.sh" ]] || fail 'Forge installer did not create run.sh.'
  cp -- "$font" "$MODS_DIR/timed-dimensional-expeditions.jar"
  cp -- "$kff" "$MODS_DIR/kotlin-for-forge.jar"
  if [[ -n "$c2mef" ]]; then cp -- "$c2mef" "$MODS_DIR/c2mef.jar"; fi
  if [[ -n "$engine" ]]; then cp -- "$engine" "$MODS_DIR/instanced-dimensions.jar"; fi
  if [[ -n "$cross" ]]; then cp -- "$cross" "$MODS_DIR/cross-mod-fixes.jar"; fi
  printf 'eula=true\n' > "$SERVER_DIR/eula.txt"
  # Both benchmark modes start from the same new seeded input, never from each other's save.
  printf '%s\n' 'server-ip=127.0.0.1' 'server-port=0' 'level-name=world' 'level-seed=1561638958' > "$SERVER_DIR/server.properties"
}

launch_isolated_server() {
  LOG_FILE="$LOG_DIR/$1"
  mkfifo -- "$STDIN_PIPE"
  exec {PIPE_FD}<>"$STDIN_PIPE"
  trap shutdown_isolated_server EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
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

shutdown_isolated_server() {
  local deadline
  if [[ -n "${PIPE_FD:-}" ]]; then
    printf 'stop\n' >&"$PIPE_FD" || true
    exec {PIPE_FD}>&-
  fi
  if [[ -n "${SERVER_PID:-}" ]]; then
    deadline=$((SECONDS + 15))
    while kill -0 -- "-$SERVER_PID" 2>/dev/null && (( SECONDS < deadline )); do sleep 0.1; done
    if kill -0 -- "-$SERVER_PID" 2>/dev/null; then
      kill -TERM -- "-$SERVER_PID" 2>/dev/null || true
      deadline=$((SECONDS + 5))
      while kill -0 -- "-$SERVER_PID" 2>/dev/null && (( SECONDS < deadline )); do sleep 0.1; done
      kill -KILL -- "-$SERVER_PID" 2>/dev/null || true
    fi
    wait "$SERVER_PID" || true
  fi
  # Keep all run artifacts; never remove Minecraft's files, including session.lock.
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
