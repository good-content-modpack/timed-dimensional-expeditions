"""Observation cleanup policy only; no client, server, or X display is started."""
from pathlib import Path
import runpy
import signal
from unittest import TestCase, main
from unittest.mock import Mock, patch

HELPERS = runpy.run_path(str(Path(__file__).with_name('celestial-visual-harness.py')))


class CelestialVisualUnitTest(TestCase):
    def test_graceful_first_exit_does_not_abort_second_quit(self):
        processes = [('client-FontA', Mock(poll=Mock(return_value=0)), None),
                     ('client-FontB', Mock(poll=Mock(return_value=None)), None),
                     ('server', Mock(poll=Mock(return_value=None)), None)]
        self.assertEqual([], HELPERS['unexpected_exits'](processes, {'client-FontA'}))
        self.assertEqual([('client-FontA', 0)], HELPERS['unexpected_exits'](processes))
        processes[0][1].poll.return_value = 4
        self.assertEqual([('client-FontA', 4)], HELPERS['unexpected_exits'](processes, {'client-FontA'}))

    def test_missing_group_during_signal_is_already_stopped(self):
        with patch('os.killpg', side_effect=ProcessLookupError()) as kill:
            HELPERS['signal_owned_group'](Mock(pid=321), signal.SIGTERM)
        kill.assert_called_once_with(321, signal.SIGTERM)

    def test_missing_artifact_does_not_mask_original_or_skip_other_checks(self):
        summary = {'status': 'failed', 'error': 'original launch failure'}
        read = Mock(side_effect=[FileNotFoundError('removed'), 'different hash'])
        HELPERS['verify_final_digests'](summary, {'font.jar': 'a', 'provider.jar': 'b'}, read)
        self.assertEqual('original launch failure', summary['error'])
        self.assertEqual(2, len(summary['cleanup_errors']))
        self.assertEqual(2, read.call_count)

    def test_teardown_defers_repeated_interrupts_then_restores_previous_handlers(self):
        previous = {signal.SIGTERM: object(), signal.SIGINT: object(), signal.SIGALRM: object()}
        with patch('signal.signal') as configure, patch('signal.alarm') as alarm:
            with self.assertRaisesRegex(ValueError, 'cleanup sentinel'):
                with HELPERS['cleanup_signals'](previous):
                    self.assertEqual([(sig, signal.SIG_IGN) for sig in previous], [call.args for call in configure.call_args_list])
                    alarm.assert_called_once_with(0)
                    raise ValueError('cleanup sentinel')
            self.assertEqual(list(previous.items()), [call.args for call in configure.call_args_list][3:])


if __name__ == '__main__':
    main()
