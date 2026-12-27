"""Run with python3 scripts/test-workflow-db.py. Uses a private, socket-only MySQL 9."""
import importlib.util
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path


def module(filename):
    spec = importlib.util.spec_from_file_location('review', Path(__file__).with_name(filename))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


ddl = module('check-ddl-vs-flyway.py')
FOOD = ddl.ROOT / 'backend-plugins/shop-industry-food/food-core/src'


class WorkflowTest(unittest.TestCase):
    def test_no_retired_banquet_in_design(self):
        self.assertNotIn('CREATE TABLE `fnb_banquet_plan`', ddl.design_sql(ddl.DDL_DIR / '06-n_industry.sql'),
                         '行业设计仍在建已退役的宴会方案表')

    def test_topics_only_removed_from_empty_legacy_member(self):
        server = ddl.Server(None, None)
        self.addCleanup(server.close)
        seq = ddl.migrations(ddl.ROOT / 'backend/shop-core/src/main/resources/db/n_member')
        tables = {'prd_topic', 'prd_topic_goods'}
        server.run('CREATE DATABASE member')
        for version, path in seq:
            if version <= (16,):
                server.run(path.read_text(), 'member')
        for db in ('header', 'detail', 'mixed', 'partial'):
            server.run('CREATE DATABASE ' + db)
            for table in tables | {'mbr_member'}:
                server.run(f'CREATE TABLE {table} LIKE member.{table}', db)
        server.run("INSERT INTO prd_topic(topic_no,title,deleted) VALUES('T','test',1)", 'header')
        server.run("INSERT INTO prd_topic_goods(topic_no,goods_no,entity_no) VALUES('T','G','E')", 'detail')
        server.run("ALTER TABLE prd_topic ADD archived_at datetime(3)", 'mixed')
        server.run("DROP TABLE prd_topic_goods", 'partial')
        for db in ('member', 'header', 'detail', 'mixed', 'partial'):
            before = set(ddl.schema(server, db))
            for _ in range(2):
                for version, path in seq:
                    if version == (17,):
                        server.run(path.read_text(), db)
                self.assertEqual(before - tables if db == 'member' else before, set(ddl.schema(server, db)))

    def test_private_upgrade(self):
        server = ddl.Server(None, None)
        self.addCleanup(server.close)
        server.run("CREATE DATABASE legacy")
        seq = ddl.migrations(FOOD / 'main/resources/db/industry/food')
        for version, file in seq:
            if version > (52,):
                break
            server.run(file.read_text(), 'legacy')
        sql = (FOOD / 'main/resources/db/industry/food/V53__retire_empty_food_tables.sql').read_text()
        candidates = set(re.findall(r"'(fnb_\w+)'", sql))
        self.assertEqual(69, len(candidates))
        before = set(ddl.schema(server, 'legacy'))
        self.assertTrue(candidates <= before)
        for _ in range(2):
            server.run(sql, 'legacy')
            self.assertEqual(before - candidates, set(ddl.schema(server, 'legacy')))

    def test_optional_channel_fixture(self):
        self.assertEqual((ddl.ROOT / 'deploy/ume/food-tables/02-n_industry-later.sql').read_text(),
                         (FOOD / 'test/resources/db/n_industry/V13__delivery_and_channel.sql').read_text())

    def test_sql_constant_owner(self):
        expr = module('check-mapper-schema.py').expr
        constants = {'OWNER': 'wrong', 'DishOwnership.OWNER': 'c.check_no'}
        self.assertEqual(('c.check_no', True), expr('DishOwnership.OWNER)', 0, constants)[::2])
        self.assertFalse(expr('Other.OWNER)', 0, constants)[2])

    def test_diagram_and_review(self):
        folder = module('review-workflow-db.py').OUT
        labels = ''.join(ET.parse(folder / 'workflow-db.svg').getroot().itertext())
        steps = lambda text: set(re.findall(r'\b[BSFR]\d+\b', text))
        guide = (folder / '04-三业态工作流.md').read_text()
        self.assertEqual(steps(labels), steps('\n'.join(line for line in guide.splitlines() if line.startswith('| '))))
        self.assertEqual(19, len(steps(labels)))
        pending = (folder / '08-Mapper待核.tsv').read_text()
        self.assertNotIn('ord_refund_execution', pending)
        self.assertNotIn('fnb_channel_party', pending)

    def test_field_review(self):
        self.assertTrue(Path(__file__).with_name('review-workflow-db.py').exists())
        check = module('review-workflow-db.py').issues
        self.assertIn('时间类型', check('paid_at', 'bigint', '', 'YES', ''))
        self.assertIn('金额后缀', check('paid_minor', 'bigint', '', 'YES', ''))
        self.assertIn('编号排序', check('store_no', 'varchar(32)', 'utf8mb4_0900_ai_ci', 'NO', ''))
        self.assertIn('唯一键可空', check('appointment_no', 'varchar(64)', 'utf8mb4_bin', 'YES', 'uk_order'))
        self.assertIn('数量类型', check('quantity', 'decimal(20,6)', '', 'NO', ''))
        self.assertIn('时间类型', check('modified', 'timestamp', '', 'NO', ''))
        self.assertIn('公共列类型', check('id', 'varchar(64)', '', 'NO', ''))
        self.assertFalse(check('qty', 'decimal(18,6)', '', 'NO', ''))


if __name__ == '__main__':
    unittest.main()
