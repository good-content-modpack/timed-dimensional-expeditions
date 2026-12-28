"""Unit checks of production harness helpers with synthetic inputs and inert shell children."""
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

LIBRARY = Path(__file__).resolve().with_name("isolated_prod_harness.sh")


class ProductionHarnessUnitTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory(prefix="prod-harness-unit-")
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.root.joinpath("legacy").mkdir()
        self.root.joinpath("legacy/font.jar").write_bytes(b"old")
        self.cross, self.engine = self.root / "cross.jar", self.root / "engine.jar"
        self.cross.write_bytes(b"cross")
        self.engine.write_bytes(b"benchmark")
        self.font = self.root / "build/libs/timed-dimensional-expeditions-1.0.0.jar"

    @staticmethod
    def digest(value):
        return hashlib.sha256(value).hexdigest()

    def shell(self, body, **overrides):
        env = {
            **os.environ,
            "ROOT_DIR": str(self.root),
            "HARNESS_LIBRARY": str(LIBRARY),
            "FONT_JAR_PATH": "",
            "FONT_JAR_SHA256": self.digest(b"exact"),
            "CROSS_MOD_FIXES_JAR_PATH": str(self.cross),
            "CROSS_MOD_FIXES_JAR_SHA256": self.digest(b"cross"),
            "ENGINE_JAR_PATH": str(self.engine),
            "ENGINE_JAR_SHA256": self.digest(b"benchmark"),
            "MINECRAFT_VERSION": "",
            "FORGE_VERSION": "",
            **overrides,
        }
        return subprocess.run(["bash", "-euc", 'source "$HARNESS_LIBRARY"\n' + body],
                              cwd=self.root, env=env, capture_output=True, text=True, timeout=7)

    def test_only_exact_staged_or_explicit_artifact_is_accepted(self):
        probe = 'resolve_production_inputs false; printf "%s" "$FONT_INPUT"'
        result = self.shell(probe)
        self.assertEqual(result.returncode, 1, result)
        self.assertIn(str(self.font), result.stderr)
        self.font.parent.mkdir(parents=True)
        self.font.write_bytes(b"wrong")
        result = self.shell(probe)
        self.assertEqual(result.returncode, 1, result)
        self.assertIn("SHA-256 mismatch", result.stderr)
        self.font.write_bytes(b"exact")
        result = self.shell(probe)
        self.assertEqual(result.returncode, 0, result)
        self.assertEqual(result.stdout, str(self.font))
        result = self.shell(probe, FONT_JAR_SHA256="")
        self.assertEqual(result.returncode, 1, result)
        self.assertIn("Set FONT_JAR_SHA256", result.stderr)
        result = self.shell(probe, FONT_JAR_PATH=str(self.cross), FONT_JAR_SHA256=self.digest(b"cross"))
        self.assertEqual(result.returncode, 0, result)
        self.assertEqual(result.stdout, str(self.cross))

    def test_legacy_engine_must_be_explicit_and_pinned(self):
        self.font.parent.mkdir(parents=True)
        self.font.write_bytes(b"exact")
        for supplied, digest, expected in (("", "", "Legacy benchmark"),
                                           (str(self.engine), "", "Set ENGINE_JAR_SHA256"),
                                           (str(self.engine), self.digest(b"wrong"), "SHA-256 mismatch")):
            with self.subTest(expected=expected):
                result = self.shell('resolve_production_inputs true', ENGINE_JAR_PATH=supplied,
                                    ENGINE_JAR_SHA256=digest)
                self.assertEqual(result.returncode, 1, result)
                self.assertIn(expected, result.stderr)
        self.assertEqual(self.shell('resolve_production_inputs true').returncode, 0)

    def test_coordinate_defaults_follow_current_config_and_explicit_overrides(self):
        self.root.joinpath('gradle.properties').write_text('minecraft_version=1.20.1\nforge_version=47.4.29\n')
        self.assertEqual(self.shell('forge_coordinate').stdout.strip(), '1.20.1-47.4.29')
        result = self.shell('forge_coordinate', FORGE_VERSION='47.4.35')
        self.assertEqual(result.returncode, 0, result)
        self.assertEqual(result.stdout.strip(), '1.20.1-47.4.35')
        self.assertEqual(self.shell('forge_coordinate', FORGE_VERSION='invalid').returncode, 1)

    def test_installer_mismatch_keeps_retained_output_and_only_matching_bytes_replace(self):
        destination = self.root / 'forge-installer.jar'
        destination.write_bytes(b'previous bytes')
        args = f'stage_forge_installer "$PWD/cross.jar" 1.20.1-47.4.29 "$PWD/forge-installer.jar"'
        failed = self.shell(args, FORGE_INSTALLER_SHA256=self.digest(b'bad'))
        self.assertEqual(failed.returncode, 1, failed)
        self.assertEqual(destination.read_bytes(), b'previous bytes')
        self.assertFalse(list(self.root.glob('*.partial.*')))
        passed = self.shell(args, FORGE_INSTALLER_SHA256=self.digest(b'cross'))
        self.assertEqual(passed.returncode, 0, passed)
        self.assertEqual(destination.read_bytes(), b'cross')

    def test_benchmark_counts_and_finished_output_are_checked_without_starting_a_server(self):
        previous = self.root.joinpath('legacy/benchmark.json')
        previous.write_bytes(b'previous results')
        malformed = self.shell('validate_benchmark_counts 1,x5')
        self.assertEqual(malformed.returncode, 1)
        self.assertEqual(previous.read_bytes(), b'previous results')
        output = self.root / 'capture.json'
        for payload, valid in ((b'', False), (b'{"counts": [1', False), (b'{"counts":[1]}', False),
                               (b'{"counts":[true,5]}', False), (b'{"counts":[1,5]}', True)):
            output.write_bytes(payload)
            result = self.shell('benchmark_output_complete "$PWD/capture.json" 1,5')
            self.assertEqual(result.returncode, 0 if valid else 1, result)

    def test_exit_after_done_keeps_launcher_failure_and_restores_jvm_args(self):
        result = self.shell(r'''
            SERVER_DIR="$PWD"
            printf 'temporary suite flags\n' > user_jvm_args.txt
            printf 'original settings\n' > original.txt
            JVM_ARGS_BACKUP="$PWD/original.txt"
            install_harness_cleanup
            setsid bash -c 'printf "Done (unit)\n"; exit 23' &
            SERVER_PID=$!
            finish_isolated_server
            echo 'unexpected success'
        ''')
        self.assertEqual(result.returncode, 23, result)
        self.assertIn("Done (unit)", result.stdout)
        self.assertNotIn("unexpected success", result.stdout)
        self.assertIn("status 23", result.stderr)
        self.assertEqual(self.root.joinpath("user_jvm_args.txt").read_text(), "original settings\n")

    def test_hung_child_is_killed_but_prior_failure_status_wins(self):
        result = self.shell(r'''
            setsid bash -c 'trap "" TERM; : > child-ready; exec sleep 60' &
            SERVER_PID=$!
            for _ in {1..25}; do [[ -f child-ready ]] && break; sleep 0.01; done
            [[ -f child-ready ]]
            pid=$SERVER_PID
            status=0
            stop_isolated_server 0 0 || status=$?
            [[ "$status" != 0 && -z "${SERVER_PID:-}" ]]
            ! kill -0 -- "-$pid" 2>/dev/null
            install_harness_cleanup
            exit 42
        ''')
        self.assertEqual(result.returncode, 42, result)
        self.assertIn("shutdown timed out", result.stderr)

    def test_exit_trap_restores_backup_before_any_child_exists(self):
        result = self.shell('''
            SERVER_DIR="$PWD"
            printf 'original' > backup
            JVM_ARGS_BACKUP="$PWD/backup"
            install_harness_cleanup
            printf 'modified' > user_jvm_args.txt
            exit 17
        ''')
        self.assertEqual(result.returncode, 17, result)
        self.assertEqual(self.root.joinpath("user_jvm_args.txt").read_text(), "original")
        self.assertFalse(self.root.joinpath("backup").exists())


if __name__ == "__main__":
    unittest.main()
