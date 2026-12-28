"""Run from the repository root with python3 deploy/ume/beauty-old-tables-cleanup/test-current.py."""
import unittest
from pathlib import Path
from prepare_current import render, TABLES


class CurrentBatchTest(unittest.TestCase):
    def test_batch(self):
        self.assertEqual(11, len(set(TABLES)))
        self.assertEqual(set(TABLES), set(Path(__file__).with_name('run.sh').read_text()
                         .split('OLD="')[1].split('"')[0].split()[:11]))
        self.assertNotIn('ord_manual_service_admission', TABLES)

    def test_scope(self):
        for bad in [[], ['x'] * 4, ['A1', 'A2', 'A3', "A4' OR TRUE"]]:
            with self.assertRaises(ValueError):
                render(bad)

    def test_guarded(self):
        files = render(['BTWO' + str(i) for i in range(4)])
        sql = files['apply.sql']
        self.assertIn('SERIALIZABLE', sql)
        self.assertIn("action='OPEN'", sql)
        self.assertIn("status='RECEIVED'", sql)
        self.assertIn('ord_fulfillment_unit', sql)
        self.assertIn('confirmed_qty', sql)
        self.assertNotIn('UPDATE n_industry.rsv_', sql)
        self.assertNotIn('DROP TABLE', sql)


if __name__ == '__main__':
    unittest.main()
