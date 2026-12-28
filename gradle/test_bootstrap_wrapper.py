"""Unit tests for the wrapper property pins; never bootstrap or launch Gradle."""
import runpy
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parent
validate = runpy.run_path(str(ROOT / 'bootstrap-wrapper.py'))['pinned_distribution']
PROPERTIES = (ROOT / 'wrapper/gradle-wrapper.properties').read_text(encoding='ascii')


class WrapperPropertiesTest(unittest.TestCase):
    def test_checked_in_pins(self):
        self.assertEqual(validate(PROPERTIES), '8.8')

    def test_rejects_duplicate_pins(self):
        for line in ('distributionUrl', 'distributionSha256Sum'):
            with self.subTest(line=line), self.assertRaises(RuntimeError):
                validate(PROPERTIES + '\n' + line + '=changed\n')

    def test_rejects_property_alias_syntax(self):
        for line in (r'distribution\u0055rl=changed', ' distributionUrl:changed',
                     'distributionUrl changed', 'distribution\\\nUrl=changed'):
            with self.subTest(line=line), self.assertRaises(RuntimeError):
                validate(PROPERTIES + '\n' + line + '\n')

    def test_rejects_valid_url_with_wrong_hash(self):
        rows = ['distributionSha256Sum=' + '0' * 64 if line.startswith('distributionSha256Sum=') else line
                for line in PROPERTIES.splitlines()]
        with self.assertRaises(RuntimeError):
            validate('\n'.join(rows))


if __name__ == '__main__':
    unittest.main()
