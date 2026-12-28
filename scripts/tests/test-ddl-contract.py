import json
import runpy
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
check = runpy.run_path(str(ROOT / 'scripts/check-ddl-vs-flyway.py'))
libs = json.loads(check['MAP_FILE'].read_text())['libs']


class Contract(unittest.TestCase):
    def test_channel_has_design(self):
        self.assertTrue(libs['cim']['ddl'])

    def test_invoice_effects(self):
        validate = check['invoice_effects']
        self.assertTrue(validate('2\t1\t2\n'))
        for data in ('1\t1\t2', '2\t0\t2', '2\t1\t1'):
            self.assertFalse(validate(data))


if __name__ == '__main__':
    unittest.main()
