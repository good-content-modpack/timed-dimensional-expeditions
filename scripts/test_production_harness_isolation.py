import hashlib
import json
import os
from pathlib import Path
import shutil
import stat
import subprocess
import tempfile
import unittest
from concurrent.futures import ThreadPoolExecutor


SCRIPTS = Path(__file__).resolve().parent
LAUNCHES = (
    ("prod_server_harness.sh", "10"),
    ("prod_instance_benchmark.sh", "without-c2mef", "10"),
    ("prod_instance_benchmark.sh", "with-c2mef", "10"),
)


class ProductionHarnessIsolationTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory(prefix="expeditions-guard-")
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.scripts = self.root / "scripts"
        self.scripts.mkdir()
        for script in {*(args[0] for args in LAUNCHES), "isolated_prod_harness.sh"}:
            shutil.copyfile(SCRIPTS / script, self.scripts / script)
        shutil.copyfile(SCRIPTS.parent / "gradle.properties", self.root / "gradle.properties")
        self.runs = self.root / "runs"
        self.runs.mkdir()
        self.server = self.root / "prod-run/server"
        self.sentinels = {
            "prod-run/server/world/session.lock": b"synthetic lock sentinel",
            "prod-run/server/mods/retained.jar": b"mod sentinel",
            "prod-run/server/logs/prod-server.log": b"log sentinel",
            "prod-run/benchmarks/instance-benchmark-no-c2mef-1-5-10-20.json": b"benchmark sentinel",
        }
        for path, data in self.sentinels.items():
            (self.root / path).parent.mkdir(parents=True, exist_ok=True)
            (self.root / path).write_bytes(data)
        self.fifo = self.server / "server.stdin"
        os.mkfifo(self.fifo)
        self.inodes = {p: p.stat().st_ino for p in [*(self.root / p for p in self.sentinels), self.fifo]}

        env = {**os.environ, "HOME": str(self.root), "TMPDIR": str(self.runs)}
        for name in ("BASH_ENV", "ENV", "SERVER_DIR", "MODS_DIR", "LOG_DIR", "STDIN_PIPE", "BENCH_DIR", "OUTPUT_FILE"):
            env.pop(name, None)
        self.env = env
        self.bash = shutil.which("bash")
        self.assertIsNotNone(self.bash)
        self.bin_dir = self.root / "bin"
        self.bin_dir.mkdir()
        self.env["PATH"] = os.pathsep.join((str(self.bin_dir), os.defpath))
        for file in ("FORGE_INSTALLER_PATH", "FONT_JAR_PATH", "KFF_JAR_PATH", "C2MEF_JAR_PATH",
                     "ENGINE_JAR_PATH", "CROSS_MOD_FIXES_JAR_PATH"):
            path = self.root / file
            path.write_text(file, encoding="utf-8")
            self.env[file] = str(path)
            if file in {"FONT_JAR_PATH", "CROSS_MOD_FIXES_JAR_PATH", "ENGINE_JAR_PATH", "FORGE_INSTALLER_PATH"}:
                self.env[file.replace("_PATH", "_SHA256")] = hashlib.sha256(path.read_bytes()).hexdigest()
        self.stub("curl", "exit 97\n")
        self.stub("java", "exit 98\n")

    def stub(self, name, body):
        path = self.bin_dir / name
        path.write_text("#!/bin/bash\nset -eu\n" + body, encoding="utf-8")
        path.chmod(0o700)

    def launch(self, args, **overrides):
        return subprocess.run([self.bash, self.scripts / args[0], *args[1:]], cwd=self.root,
                              env={**self.env, **overrides}, capture_output=True, text=True, timeout=25)

    def assert_legacy_untouched(self):
        for path, data in self.sentinels.items():
            self.assertEqual((self.root / path).read_bytes(), data, path)
        for path, inode in self.inodes.items():
            self.assertEqual(path.stat().st_ino, inode, path)
        self.assertTrue(stat.S_ISFIFO(self.fifo.stat().st_mode))

    def test_all_legacy_shared_path_overrides_fail_before_touching_any_files(self):
        for variable in ("SERVER_DIR", "MODS_DIR", "LOG_DIR", "STDIN_PIPE", "BENCH_DIR", "OUTPUT_FILE"):
            with self.subTest(variable=variable), ThreadPoolExecutor(max_workers=len(LAUNCHES)) as pool:
                for result in pool.map(lambda args: self.launch(args, **{variable: str(self.server)}), LAUNCHES):
                    self.assertEqual(result.returncode, 1, result)
                    self.assertIn("Refusing a caller-supplied", result.stderr)
        self.assertEqual(list(self.runs.iterdir()), [])
        self.assert_legacy_untouched()

    def test_redirected_temp_root_into_legacy_server_is_rejected(self):
        redirected = self.root / "redirected-tmp"
        redirected.symlink_to(self.server, target_is_directory=True)
        for args in LAUNCHES:
            result = self.launch(args, TMPDIR=str(redirected))
            self.assertEqual(result.returncode, 1, result)
            self.assertIn("Refusing to create a fixture inside", result.stderr)
        self.assertFalse(list(self.server.glob("timed-expeditions-*")))
        self.assert_legacy_untouched()

    def test_missing_engine_and_invalid_arguments_never_start_installer(self):
        missing = self.launch(LAUNCHES[1], ENGINE_JAR_PATH="")
        self.assertEqual(missing.returncode, 1)
        self.assertIn("Set ENGINE_JAR_PATH", missing.stderr)
        invalid = self.launch(("prod_instance_benchmark.sh", "with-c2mef", "10", "1,-2"))
        self.assertEqual(invalid.returncode, 1)
        self.assertIn("positive integers", invalid.stderr)
        self.assertEqual(list(self.runs.iterdir()), [])
        self.assert_legacy_untouched()

    def install_console_stub(self):
        self.stub("java", r'''
[[ "$#" = 3 && "$1" = -jar && "$2" = "$PWD/forge-installer.jar" && "$3" = --installServer ]]
cmp -- "$2" "$FORGE_INSTALLER_PATH"
[[ "$PWD" = "$TMPDIR"/timed-expeditions-* && ! -e world ]]
printf 'fresh installer\n' > user_jvm_args.txt
cat > run.sh <<'STUB'
#!/bin/bash
set -eu
[[ "$#" = 1 && "$1" = nogui && ! -e world ]]
mkdir world
printf 'owned synthetic lock\n' > world/session.lock
printf 'Done (stub)\n'
if grep -q 'instanceddimensions.benchmark=true' user_jvm_args.txt && [[ -z "${SKIP_BENCHMARK:-}" ]]; then
  grep -q '^\-Dinstanceddimensions.benchmark.counts=1,5,10,20$' user_jvm_args.txt
  printf '{"stub":true,"counts":[1,5,10,20]}\n' > benchmark.json
fi
read -r command
[[ "$command" = stop ]]
printf 'Stopped only this fixture\n'
STUB
''')

    def test_stubbed_launches_keep_startup_benchmark_and_shutdown_isolated(self):
        self.install_console_stub()
        with ThreadPoolExecutor(max_workers=len(LAUNCHES)) as pool:
            results = list(pool.map(self.launch, LAUNCHES))
        run_directories = set()
        for launched, result in zip(LAUNCHES, results):
            self.assertEqual(result.returncode, 0, result)
            marker = next(s for s in result.stdout.splitlines() if s.startswith("Isolated server directory: "))
            run = Path(marker.removeprefix("Isolated server directory: "))
            self.assertEqual(run.parent, self.runs)
            self.assertNotIn(run, run_directories)
            run_directories.add(run)
            self.assertEqual((run / "world/session.lock").read_text(), "owned synthetic lock\n")
            logs = list((run / "logs").glob("*.log"))
            self.assertEqual(len(logs), 1)
            self.assertIn("Stopped only this fixture", logs[0].read_text())
            self.assertEqual((run / "mods/timed-dimensional-expeditions.jar").read_text(), "FONT_JAR_PATH")
            self.assertEqual((run / "mods/c2mef.jar").exists(), launched[1] != "without-c2mef")
            if launched[0] == "prod_instance_benchmark.sh":
                self.assertEqual(json.loads((run / "benchmark.json").read_text()), {"stub": True, "counts": [1, 5, 10, 20]})
                self.assertIn(str(run / "benchmark.json"), result.stdout)
                self.assertEqual((run / "user_jvm_args.txt").read_text(), "fresh installer\n")
            else:
                self.assertFalse((run / "benchmark.json").exists())
        self.assertEqual(len(run_directories), len(LAUNCHES))
        properties = {(run / "server.properties").read_text() for run in run_directories}
        self.assertEqual(properties, {"server-ip=127.0.0.1\nserver-port=0\nlevel-name=world\nlevel-seed=1561638958\n"})
        self.assert_legacy_untouched()

    def test_timed_out_stub_benchmark_requests_stop_without_erasing_artifacts(self):
        self.install_console_stub()
        result = self.launch(("prod_instance_benchmark.sh", "without-c2mef", "1"), SKIP_BENCHMARK="1")
        self.assertEqual(result.returncode, 1, result)
        self.assertIn("did not produce valid results", result.stderr)
        run, = self.runs.iterdir()
        self.assertIn("Stopped only this fixture", (run / "logs/instance-benchmark-without-c2mef.log").read_text())
        self.assertTrue((run / "world/session.lock").is_file())
        self.assert_legacy_untouched()


if __name__ == "__main__":
    unittest.main()
