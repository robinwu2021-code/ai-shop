"""回归 04d8e12dd3 的映射与字段清单。"""
import csv
import unittest

import workflow_joins
from importlib import util
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'docs/technical/design/数据库设计/数据库v2'
CORE = ROOT / 'backend/shop-core/src/main/java/ai/neargo/shop'


def rows(file):
    with (OUT / file).open() as stream:
        return list(csv.DictReader(stream, delimiter='\t'))


class DispositionTest(unittest.TestCase):
    def test_duplicate_bindings(self):
        self.assertNotIn('interface StatusLogMapper ', (CORE / 'trade/mapper/TradeMappers.java').read_text())
        self.assertFalse((CORE / 'fulfillment/entity/FulBatch.java').exists())
        self.assertIn('CommunityMappers.ArrivalBatchMapper',
                      (CORE / 'fulfillment/service/impl/DispatchServiceImpl.java').read_text())

    def test_unused_statements_and_catalog_limit(self):
        self.assertNotIn('insertIfAbsent(', (CORE / 'trade/mapper/EntitlementServiceOrderMapper.java').read_text())
        self.assertNotIn('refundWork(', (CORE / 'trade/order/mapper/RefundLedgerMapper.java').read_text())
        mapper = next((ROOT / 'backend-plugins/shop-commerce-integration').rglob('CommerceMappers.java'))
        for statement in mapper.read_text().split('@Select(')[1:]:
            self.assertLessEqual(statement.split('""")')[0].count(' JOIN '), 2)

    def test_corrected_owners(self):
        pending = rows('08-Mapper待核.tsv')
        self.assertFalse([r['位置'] for r in pending if r['表'].startswith(('cim_', 'pmt_brand_cost_', 'ful_batch'))
                          or r['问题'] == '实体缺必填列'])

    def test_ledger(self):
        for file, count, key in [('09-Mapper逐项处置.tsv', 75, ('文件', '位置', '表', '列')),
                                 ('10-字段分类.tsv', 4008, ('库', '表', '列')),
                                 ('13-联查逐项整改.tsv', 52, ('文件', '位置'))]:
            items = rows(file)
            self.assertEqual(list(range(1, count + 1)), [int(r['序号']) for r in items])
            self.assertEqual(count, len({tuple(r[k] for k in key) for r in items}))
            self.assertTrue(all(r['处置'] and r['依据'] for r in items))

    def test_overlapping_signals_remain_visible(self):
        fields = rows('10-字段分类.tsv')
        flagged = {(r['库'], r['表'], r['列']): r['复核项'] for r in rows('06-字段审查.tsv')}
        # 10 保留首轮 4008 列的处置。逆用合并差异逐项还原原始集合，未知增删仍须报错。
        delta = rows('18-V2合并字段变更.tsv')
        self.assertEqual(len(delta), len({(r['库'], r['表'], r['列']) for r in delta}))
        for r in delta:
            key = (r['库'], r['表'], r['列'])
            self.assertNotEqual(r['原复核项'], r['现复核项'], key)
            self.assertEqual(flagged.pop(key, '—'), r['现复核项'], key)
            if r['原复核项'] != '—':
                flagged[key] = r['原复核项']
        for r in fields:
            key = (r['库'], r['表'], r['列'])
            checks = dict(pair.split('=') for pair in r['逐项结论'].split('、'))
            self.assertEqual(r['原复核项'].split('、'), list(checks), key)
            self.assertEqual(flagged.pop(key, '').split('、') if key in flagged else [],
                             [k for k, v in checks.items() if v != '已改'], key)
            todo = [k for k, v in checks.items() if v not in ('已改', '例外')]
            self.assertEqual('、'.join(todo) or '—', r['后续项'], key)
            self.assertEqual(bool(todo), r['处置'] in ('待迁', '设计待核'), key)
        self.assertFalse(flagged)

    def test_all_remaining_bindings_are_registered(self):
        def key(r):
            return (r['文件'], r['位置'], r['表'], r['列'])
        self.assertEqual({key(r) for r in rows('08-Mapper待核.tsv')},
                         {key(r) for r in rows('09-Mapper逐项处置.tsv') if r['处置'] == '保留·V2缺表'})

    def test_choose_checks_all_known_branches(self):
        tables, peak = workflow_joins.combined_relations(
            'SELECT * FROM ord_item',
            'SELECT * FROM ord_item <choose><when> JOIN ord_payment </when><otherwise>'
            ' JOIN ord_store_order JOIN ord_after_sale JOIN ord_after_sale_item</otherwise></choose>')
        self.assertIn('ord_after_sale_item', tables)
        self.assertGreaterEqual(peak, 3)

    def test_budget_blocks_new_or_modified_overages(self):
        def snapshot(where, sql):
            return ('F2 账单归属', '读', 'Food.java', where, '静态', 4, 3, 'a_t b_t c_t d_t', sql)

        baseline = [snapshot('行10', 'old')]
        self.assertFalse(workflow_joins.new_overages(baseline, [snapshot('行11', 'old')]))
        self.assertTrue(workflow_joins.new_overages(baseline, [snapshot('行10', 'changed')]))
        self.assertTrue(workflow_joins.new_overages(baseline, baseline * 2))

    def test_join_budget(self):
        self.assertEqual((['ord_item', 'ord_payment'], 1), workflow_joins.relations(
            "SELECT 'JOIN fake_source' FROM ord_item i JOIN ord_payment p ON i.id=p.id"))
        self.assertEqual(3, workflow_joins.relations(
            "SELECT * FROM ord_item a JOIN ord_item b JOIN ord_item c JOIN ord_item d")[1])
        self.assertEqual([], rows('11-联查超限.tsv'))
        self.assertIn('scripts/workflow_joins.py --strict', (ROOT / '.githooks/pre-push').read_text())
        for item in rows('13-联查逐项整改.tsv'):
            self.assertTrue((ROOT / item['文件']).is_file())
            self.assertNotEqual('新增未归类', item['方案'])

    def test_replay_does_not_shrink_or_lose_existing_values(self):
        spec = util.spec_from_file_location('ddl', ROOT / 'scripts/check-ddl-vs-flyway.py')
        ddl = util.module_from_spec(spec)
        spec.loader.exec_module(ddl)
        server = ddl.Server(None, None)
        try:
            server.run('CREATE DATABASE fixture')
            server.run("""
                CREATE TABLE ent_grant (
                    status varchar(10) COLLATE utf8mb4_bin NOT NULL DEFAULT 'OPEN' COMMENT '原状态',
                    created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    created_by varchar(32), updated_by varchar(100)) DEFAULT CHARSET=utf8mb4;
                INSERT INTO ent_grant VALUES ('ACTIVE','2026-04-05 12:34:56','old',REPEAT('x',99));
                CREATE TABLE cmt_arrival_batch(status varchar(10));
                INSERT INTO cmt_arrival_batch VALUES ('DISPATCHED');
            """, 'fixture')
            for lib, version in [('n_member', 18), ('n_trade', 27)]:
                sql = next((ROOT / 'backend/shop-core/src/main/resources/db' / lib).glob(f'V{version}__*.sql')).read_text()
                for _ in range(2):
                    server.run(sql, 'fixture')
            self.assertEqual('ACTIVE\t2026-04-05 12:34:56.000\told\t99', server.run(
                'SELECT status,created_at,created_by,LENGTH(updated_by) FROM ent_grant', 'fixture')[1].strip())
            server.run("INSERT INTO ent_grant(created_at,created_by) VALUES ('2026-01-01 00:00:00.123',REPEAT('a',64))",
                       'fixture')
            self.assertEqual('OPEN\t123000', server.run(
                "SELECT status,MICROSECOND(created_at) FROM ent_grant WHERE LENGTH(created_by)=64",
                'fixture')[1].strip())
            self.assertEqual('utf8mb4_bin\t原状态', server.run(
                "SELECT collation_name,column_comment FROM information_schema.columns "
                "WHERE table_schema=DATABASE() AND table_name='ent_grant' AND column_name='status'",
                'fixture')[1].strip())
            self.assertEqual('DISPATCHED', server.run('SELECT status FROM cmt_arrival_batch', 'fixture')[1].strip())
        finally:
            server.close()

    def test_widened(self):
        for row in rows('06-字段审查.tsv'):
            if row['库'] in ('n_trade_full', 'n_member'):
                self.assertNotEqual('datetime', row['现状'], row)
                if row['列'] in ('created_by', 'updated_by') or '状态宽度' in row['复核项']:
                    self.assertNotIn(row['现状'], ('varchar(10)', 'varchar(12)', 'varchar(16)', 'varchar(20)'))


if __name__ == '__main__':
    unittest.main()
