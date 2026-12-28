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


    def test_platform_migrations_own_the_four_columns(self):
        sql = check['platform_baseline'](ROOT / libs['n_base']['baseline'])
        self.assertNotIn('ADD COLUMN `invoice_usage`', sql)
        self.assertNotIn('ADD COLUMN `public_phone`', sql)
        self.assertNotIn('`amount_minor` bigint', sql)
        self.assertNotIn('ADD COLUMN `pay_merchant_no`', sql)
        self.assertIn('`pay_merchant_no` varchar(32)', sql)  # 门店同名字段必须保留

    def test_current_allowlist_is_empty(self):
        self.assertEqual(check['read_allowlist'](), {})

    def test_missing_table_key_and_failed_migration(self):
        import os
        import tempfile
        if not os.environ.get('DDL_MYSQL_BIN'):
            self.skipTest('设置 DDL_MYSQL_BIN 以运行隔离 MySQL 负例')
        server = check['Server'](os.environ['DDL_MYSQL_BIN'], None)
        self.addCleanup(server.close)
        with tempfile.TemporaryDirectory() as tmp:
            design = Path(tmp) / 'design.sql'
            design.write_text('CREATE TABLE orders (id INT PRIMARY KEY, ref INT UNIQUE);')
            migration = Path(tmp) / 'V1__orders.sql'
            spec = {'ddl': str(design), 'sequences': [tmp]}
            for sql, reason in [
                ('SELECT 1;', '设计独有表'),
                ('CREATE TABLE orders (id INT PRIMARY KEY, ref INT, KEY (ref));', '唯一性不同'),
                ('SELECT * FROM missing_table;', '执行失败'),
            ]:
                with self.subTest(reason=reason):
                    migration.write_text(sql)
                    errors = check['compare']('fixture', spec, server, 'test')
                    self.assertIn(reason, [row[1] for row in errors])


if __name__ == '__main__':
    unittest.main()
