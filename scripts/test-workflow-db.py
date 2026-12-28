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
    def test_budget_includes_sql_inside_beauty_routines(self):
        joins = module('workflow_joins.py')
        sql = """CREATE PROCEDURE bty_sample()
BEGIN
  SELECT a.id INTO local_ids FROM table_a a JOIN table_b b ON b.id=a.id JOIN table_c c USING(id);
  SELECT * FROM table_a WHERE id IN (SELECT id FROM table_b JOIN table_c JOIN table_d);
END$$
"""
        statements = list(joins.routine_statements(sql))
        self.assertEqual(len(statements), 2)
        self.assertEqual(joins.relations(statements[0][1])[0], ['table_a','table_b','table_c'])
        self.assertEqual(len(joins.relations(statements[1][1])[0]), 4)
        self.assertNotIn('CREATE PROCEDURE', module('review-workflow-db.py').without_beauty_triggers(sql))

    def test_beauty_triggers_are_installed_once_from_migrations(self):
        review = module('review-workflow-db.py')
        design = """DELIMITER $$
CREATE TRIGGER bty_scope BEFORE INSERT ON rsv_booking FOR EACH ROW
BEGIN
  SET NEW.deleted=0;
END$$
CREATE TRIGGER fnb_scope BEFORE INSERT ON fnb_example FOR EACH ROW
BEGIN
  SET NEW.deleted=0;
END$$
DELIMITER ;
"""
        common = review.without_beauty_triggers(design)
        self.assertNotIn('bty_scope', common)
        self.assertIn('CREATE TRIGGER fnb_scope', common)
        self.assertEqual(1, common.count('END$$'))

    def test_no_retired_banquet_in_design(self):
        fixtures = ddl.ROOT.glob('backend-plugins/shop-industry-*/*-core/src/test/resources/db/n_industry/V1__industry_design.sql')
        self.assertNotIn('ALTER TABLE `fnb_banquet_plan`', (FOOD / 'test/resources/db/n_industry/V2__industry_supplement.sql').read_text())
        for path in [ddl.DDL_DIR / '06-n_industry.sql', ddl.DDL_DIR.parent / 'retail-ddl/food-industry-tables.sql', *fixtures]:
            self.assertNotIn('CREATE TABLE `fnb_banquet_plan`', path.read_text(), str(path))

    def test_topics_only_removed_from_empty_legacy_member(self):
        server = ddl.Server(None, None)
        self.addCleanup(server.close)
        seq = ddl.migrations(ddl.ROOT / 'backend/shop-core/src/main/resources/db/n_member')
        tables = {'prd_topic', 'prd_topic_goods'}
        server.run('CREATE DATABASE member')
        for version, path in seq:
            if version <= (16,):
                server.run(path.read_text(), 'member')
        cases = ('header', 'detail', 'mixed', 'partial', 'repurposed', 'changed_key', 'trade_marker')
        for db in cases:
            server.run('CREATE DATABASE ' + db)
            for table in tables | {'mbr_member'}:
                server.run(f'CREATE TABLE {table} LIKE member.{table}', db)
        server.run("INSERT INTO prd_topic(topic_no,title,deleted) VALUES('T','test',1)", 'header')
        server.run("INSERT INTO prd_topic_goods(topic_no,goods_no,entity_no) VALUES('T','G','E')", 'detail')
        server.run("ALTER TABLE prd_topic ADD archived_at datetime(3)", 'mixed')
        server.run("DROP TABLE prd_topic_goods", 'partial')
        server.run("ALTER TABLE prd_topic_goods RENAME COLUMN sku_no TO external_sku", 'repurposed')
        server.run("ALTER TABLE prd_topic_goods DROP INDEX uk_prd_topic_goods", 'changed_key')
        server.run("CREATE TABLE ord_store_order (id bigint)", 'trade_marker')
        for db in ('member', *cases):
            before = set(ddl.schema(server, db))
            for _ in range(2):
                for version, path in seq:
                    if version == (17,):
                        server.run(path.read_text(), db)
                self.assertEqual(before - tables if db == 'member' else before, set(ddl.schema(server, db)))

    def test_beauty_upgrade_preserves_revision_and_accepts_full_order_no(self):
        server = ddl.Server(None, None)
        self.addCleanup(server.close)
        server.run('CREATE DATABASE beauty CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci')
        seq = ddl.migrations(ddl.ROOT / 'backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty')
        for version, path in seq:
            if version <= (15,):
                server.run(path.read_text(), 'beauty')
        server.run("""INSERT INTO bty_item_proposal
            (entity_no,store_no,proposal_no,work_order_no,appointment_no,sku_no,goods_no,
             price_minor,currency,added_minutes,planned_end_at,status,open_key,expires_at,request_key_hash,request_hash)
            VALUES ('E','S','P','W','A','SKU','G',100,'CNY',30,'2026-12-27 14:00:00',
                    'PENDING','W','2026-12-27 13:45:00','KEY','HASH')""", 'beauty')
        for _ in range(2):
            for version, path in seq:
                if version == (16,):
                    server.run(path.read_text(), 'beauty')
        row = server.run("""SELECT version,planned_end_at FROM bty_item_proposal""", 'beauty')[1].strip()
        self.assertEqual('1\t2026-12-27 14:00:00.000', row)
        server.run("""UPDATE bty_item_proposal SET work_order_no=REPEAT('W',64),
            open_key=REPEAT('W',64),start_at='2026-12-27 13:30:00.123'""", 'beauty')
        self.assertEqual('64\t64\t123000', server.run("""SELECT LENGTH(work_order_no),LENGTH(open_key),
            MICROSECOND(start_at) FROM bty_item_proposal""", 'beauty')[1].strip())

    def test_trade_removes_only_equivalent_pickup_index(self):
        server = ddl.Server(None, None)
        self.addCleanup(server.close)
        seq = ddl.migrations(ddl.ROOT / 'backend/shop-core/src/main/resources/db/n_trade')
        server.run('CREATE DATABASE trade_db CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci')
        for version, path in seq:
            if version <= (25,):
                server.run(path.read_text(), 'trade_db')
        for db in ('no_unique', 'drift'):
            server.run('CREATE DATABASE ' + db)
            server.run('CREATE TABLE ord_store_order LIKE trade_db.ord_store_order', db)
        server.run('ALTER TABLE ord_store_order DROP INDEX uk_ord_sub_order_pickup_no_verify_code', 'no_unique')
        server.run('ALTER TABLE ord_store_order DROP INDEX idx_pickup_code, ADD INDEX idx_pickup_code(verify_code,pickup_no)', 'drift')
        def indexes(db):
            return set(server.run("""SELECT DISTINCT index_name FROM information_schema.statistics
                     WHERE table_schema=DATABASE() AND table_name='ord_store_order'""", db)[1].splitlines())
        for db in ('trade_db', 'no_unique', 'drift'):
            before = indexes(db)
            self.assertIn('idx_pickup_code', before)
            for _ in range(2):
                for version, path in seq:
                    if version == (26,):
                        server.run(path.read_text(), db)
                self.assertEqual(before - {'idx_pickup_code'} if db == 'trade_db' else before, indexes(db))

    def test_snapshot_procedure_counts_probe_and_both_branches(self):
        joins = module('workflow_joins.py')
        snapshot = ddl.ROOT / 'backend/shop-core/src/main/resources/db/n_trade/V32__snapshot_by_key.sql'
        tables = [set(joins.relations(sql)[0]) for _, sql in joins.routine_statements(snapshot.read_text())]
        self.assertEqual([{'prd_store_sku'}, {'prd_sku', 'prd_goods', 'prd_category'},
                          {'prd_sku', 'prd_goods', 'prd_store_sku'}], tables)

    def test_read_indexes_and_order_keys(self):
        server = ddl.Server(None, None)
        self.addCleanup(server.close)
        beauty = FOOD.parents[2] / 'shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty'
        trade = ddl.ROOT / 'backend/shop-core/src/main/resources/db/n_trade'
        server.run('CREATE DATABASE beauty; CREATE DATABASE trade_db; CREATE DATABASE drift')
        server.run('\n'.join(file.read_text() for _, file in ddl.migrations(beauty)), 'beauty')
        server.run('\n'.join(f.read_text() for v, f in ddl.migrations(trade) if v <= (30,)), 'trade_db')
        # 遗留库如果没有全局核销码唯一键，不能删除组合唯一键。
        server.run('CREATE TABLE ord_store_order LIKE trade_db.ord_store_order;'
                   'ALTER TABLE ord_store_order DROP KEY uk_verify_code', 'drift')
        for db in ('drift', 'trade_db'):
            server.run((trade / 'V31__trim_order_indexes.sql').read_text(), db)
        self.assertEqual('2', server.run("""SELECT COUNT(*) FROM information_schema.statistics
            WHERE table_schema=DATABASE() AND table_name='ord_store_order' AND non_unique=0
            AND index_name='uk_ord_sub_order_pickup_no_verify_code'""", 'drift')[1].strip())
        verify = ddl.ROOT / 'deploy/ume/beauty-industry-cutover/08-verify-v20.sql'
        self.assertEqual(['9', '0', '0'], server.run(verify.read_text(), 'beauty')[1].splitlines())
        usage = verify.with_name('09-verify-v21.sql')
        self.assertEqual(['4', '0'], server.run(usage.read_text(), 'beauty')[1].splitlines())
        invisible = server.run("""SELECT is_visible,GROUP_CONCAT(column_name ORDER BY seq_in_index)
            FROM information_schema.statistics WHERE table_schema=DATABASE()
            AND table_name='rsv_booking_segment' AND index_name='idx_rcs_overdue' GROUP BY is_visible""",
            'beauty')[1].strip()
        self.assertEqual('NO\ttenant_no,deleted,actual_end_at,expected_end_at,id,entity_no,'
                         'source_appointment_no,resource_personnel_no,source_group_ref', invisible)
        keys = set(server.run("""SELECT DISTINCT index_name FROM information_schema.statistics
            WHERE table_schema=DATABASE() AND table_name='ord_store_order'""", 'trade_db')[1].splitlines())
        self.assertFalse({'idx_entity_status','uk_ord_sub_order_pickup_no_verify_code'} & keys)
        self.assertTrue({'idx_sub_order_entity_recv','uk_verify_code','idx_sub_pickup_status'} <= keys)
        server.run("""INSERT INTO ord_store_order(store_order_no,pickup_no,verify_code)
            VALUES ('A','P','1'),('B','P',NULL),('C','P',NULL)""", 'trade_db')
        server.run("""INSERT IGNORE INTO ord_store_order(store_order_no,pickup_no,verify_code)
            VALUES ('D','OTHER','1')""", 'trade_db')
        self.assertEqual('3', server.run('SELECT COUNT(*) FROM ord_store_order', 'trade_db')[1].strip())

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

    def test_incomplete_constant_does_not_hide_join(self):
        scan = module('check-mapper-schema.py')
        raw = [('A.java', 'ROWS', '"SELECT * FROM ord_item JOIN ord_payment ON " + Enum.UNKNOWN;', 0),
               ('A.java', 'PAGE', 'ROWS + " JOIN ord_after_sale JOIN ord_store_order";', 0)]
        local, qualified = scan.partial_sql(raw, {'A.java': {}}, {}, {'A': 1})
        self.assertFalse(scan.expr('PAGE)', 0, {})[2])
        self.assertIn('ord_payment', local['A.java']['PAGE'])
        self.assertIn('ord_store_order', qualified['A.PAGE'])
        self.assertNotIn('PAGE', qualified)
        self.assertFalse(scan.expr('Other.PAGE)', 0, qualified)[2])

    def test_missing_trade_tables_have_traceable_origins(self):
        pending = (module('review-workflow-db.py').OUT / '08-Mapper待核.tsv').read_text().splitlines()
        self.assertIn('历史建表来源', pending[0])
        for line in pending[1:]:
            cells = line.split('\t')
            if cells[4] == 'n_trade_full':
                for source in cells[7].split():
                    self.assertTrue((ddl.ROOT / source).is_file(), line)
                    self.assertIn(cells[5], (ddl.ROOT / source).read_text())
            self.assertNotEqual(cells[8], '—', line)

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
        self.assertIn('时间后缀', check('modified', 'datetime(3)', '', 'NO', ''))
        self.assertIn('币种类型', check('currency', 'varchar(3)', '', 'NO', ''))
        self.assertIn('时间类型', check('modified', 'timestamp', '', 'NO', ''))
        self.assertIn('公共列类型', check('id', 'varchar(64)', '', 'NO', ''))
        self.assertFalse(check('qty', 'decimal(18,6)', '', 'NO', ''))


if __name__ == '__main__':
    unittest.main()
