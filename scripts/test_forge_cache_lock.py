"""Signal/lock-holder policy tests; no child process or Forge invocation."""
from pathlib import Path
import os
import runpy
import tempfile
import signal
import subprocess
import unittest
from unittest.mock import Mock, patch

HELPERS = runpy.run_path(str(Path(__file__).with_name('forge-cache-lock.py')))
RUN = HELPERS['run_command']


class ForgeCacheLockTest(unittest.TestCase):
    def test_missing_command_exits_before_accessing_shared_lock_or_temp_directory(self):
        with patch('pathlib.Path.home') as home, patch('pathlib.Path.cwd') as cwd, patch('subprocess.Popen') as popen:
            with self.assertRaisesRegex(SystemExit, 'Usage: forge-cache-lock.py command'):
                HELPERS['main']([])
        home.assert_not_called()
        cwd.assert_not_called()
        popen.assert_not_called()

    def test_hotspot_receives_the_complete_spaced_temp_path(self):
        with tempfile.TemporaryDirectory(prefix='Font work space ') as directory:
            env = dict(os.environ, JAVA_TOOL_OPTIONS=HELPERS['java_tmp_option'](directory))
            java = subprocess.run(['java', '-XshowSettings:properties', '-version'], env=env,
                                  capture_output=True, text=True, timeout=10)
            self.assertEqual(java.returncode, 0, java.stderr)
            self.assertIn('java.io.tmpdir = ' + directory, java.stderr)

    @patch('subprocess.Popen')
    def test_runs_in_a_new_group_and_returns_natural_exit_status(self, popen):
        popen.return_value.wait.return_value = 7
        self.assertEqual(RUN(['mock-command'], {'TMPDIR': '/fixture'}), 7)
        popen.assert_called_once_with(['mock-command'], env={'TMPDIR': '/fixture'}, start_new_session=True)

    def test_parent_term_retains_control_until_child_group_is_gone(self):
        handlers = {}
        original = object()
        def install(sig, callback):
            previous = handlers.get(sig, original)
            handlers[sig] = callback
            return previous

        child = Mock(pid=821)
        def wait(timeout=None):
            if timeout is not None:
                handlers[signal.SIGTERM](signal.SIGTERM, None)
                raise subprocess.TimeoutExpired(['mock-command'], timeout)
            return 0
        child.wait.side_effect = wait
        with patch('signal.signal', side_effect=install), patch('subprocess.Popen', return_value=child), \
                patch('os.killpg', side_effect=[None, None, ProcessLookupError()]) as signals, patch('time.sleep'):
            self.assertEqual(RUN(['mock-command'], {}), 128 + signal.SIGTERM)
        self.assertEqual([args.args for args in signals.call_args_list], [(821, signal.SIGTERM), (821, 0), (821, 0)])
        child.poll.assert_called_once()
        child.wait.assert_called_with()
        self.assertTrue(all(value is original for value in handlers.values()))


if __name__ == '__main__':
    unittest.main()
