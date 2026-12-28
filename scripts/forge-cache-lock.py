#!/usr/bin/env python3
"""Serialize the entire command, including native runtime, with all workspace Forge users."""
import fcntl
import os
from pathlib import Path
import signal
import subprocess
import sys
import time


def signal_group(group, signum):
    try:
        os.killpg(group, signum)
        return True
    except ProcessLookupError:
        return False


def run_command(command, env, grace=10.0):
    # POSIX record locks belong to this parent. Keep it alive while the child
    # group shuts down, including subprocesses that outlive their launcher.
    caught = None

    def remember(signum, _frame):
        nonlocal caught
        if caught is None:
            caught = signum

    previous = {sig: signal.signal(sig, remember) for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP)}
    try:
        if caught is not None:
            return 128 + caught
        child = subprocess.Popen(command, env=env, start_new_session=True)
        while caught is None:
            try:
                code = child.wait(timeout=0.2)
            except subprocess.TimeoutExpired:
                continue
            if caught is None:
                return code if code >= 0 else 128 - code
        signum = caught
        signal_group(child.pid, signum)
        deadline = time.monotonic() + grace
        while signal_group(child.pid, 0):
            child.poll()  # reap the launcher so its own zombie cannot keep the group visible
            if time.monotonic() >= deadline:
                signal_group(child.pid, signal.SIGKILL)
                break
            time.sleep(0.05)
        child.wait()
        return 128 + signum
    finally:
        for sig, handler in previous.items():
            signal.signal(sig, handler)


def java_tmp_option(path):
    value = str(path)
    if '\n' in value or '\r' in value or '\0' in value:
        raise ValueError('Unsupported control character in JVM temporary directory')
    for quote in ('"', "'"):
        if quote not in value:
            return f'-Djava.io.tmpdir={quote}{value}{quote}'
    raise ValueError('JVM temporary directory cannot contain both quote styles')


def main(command):
    if not command:
        raise SystemExit("Usage: forge-cache-lock.py command [args ...]")
    lock = Path.home() / ".worklane" / "forge-cache.lock"
    lock.parent.mkdir(parents=True, exist_ok=True)
    with lock.open("a+") as handle:
        fcntl.lockf(handle, fcntl.LOCK_EX)
        temporary = Path.cwd() / ".gradle" / "native-tmp"
        temporary.mkdir(parents=True, exist_ok=True)
        env = dict(os.environ, TMPDIR=str(temporary), TMP=str(temporary), TEMP=str(temporary))
        env["JAVA_TOOL_OPTIONS"] = (env.get("JAVA_TOOL_OPTIONS", "") + " " + java_tmp_option(temporary)).strip()
        return run_command(command, env)


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
