"""Run with python3 scripts/test_table_inventory.py from any directory."""
import unittest
from table_inventory import ROOT, collect, java_references, labels


class InventoryTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rows, cls.excluded = collect()

    def test_routes(self):
        for db, names in {
            'n_base': 'mch_store sys_grant usr_address usr_session sys_document_number cim_order_link',
            'n_trade_full': 'ord_store_order prd_topic prd_topic_goods fnb_settlement',
            'n_industry': 'fnb_table fnb_kitchen_event bty_appointment rsv_booking',
            'n_service': 'risk_banned_word lgs_waybill rt_inbox prn_job',
            'n_member': 'mbr_member',
            'n_secret': 'sec_key',
            'n_mall': 'mall_order',
        }.items():
            for name in names.split():
                self.assertIn(name, self.rows[db], name)

    def test_commerce_plugin_uses_primary_session(self):
        plugin = {name for name in self.rows['n_base'] if name.startswith('cim_')}
        self.assertTrue({'cim_account', 'cim_order_link', 'cim_catalog_snapshot'} <= plugin)
        self.assertFalse([name for db, tables in self.rows.items() if db != 'n_base'
                          for name in tables if name.startswith('cim_')])

    def test_retired_and_optional(self):
        current = set().union(*self.rows.values())
        self.assertFalse(current.intersection(self.excluded))
        self.assertFalse({'sys_role_member', 'sys_banned_word', 'ord_refund_execution',
                          'fnb_dish', 'fnb_bottle_custody', 'fnb_stock_balance',
                          'sandbox_sku_sale', 'ord_sub_order'} & current)
        self.assertNotIn('prd_topic', self.rows['n_member'])
        self.assertNotIn('mall_order', self.rows['n_base'])

    def test_evidence(self):
        titles = labels()
        for db, tables in self.rows.items():
            self.assertTrue(tables, db)
            for name, (_, ref, source) in tables.items():
                self.assertTrue(titles.get(name), name)
                self.assertTrue(source, name)
                for path in filter(None, (ref, source)):
                    self.assertTrue((ROOT / path.split('#')[0]).is_file(), path)

    def test_service_routing(self):
        self.assertIn('LogisticsMappers.java', self.rows['n_service']['lgs_waybill'][1])
        self.assertIn('NotifyDeliveryStore.java', self.rows['n_service']['notify_delivery'][1])
        for name in ('geo_place', 'geo_poi_cache', 'lgs_carrier', 'lgs_push_event'):
            self.assertIn(name, self.excluded)
        self.assertIn('检查表是否存在', self.excluded['lgs_push_event'][0])

    def test_retired_and_reserved(self):
        from table_inventory import history, RETIRED, RESERVED
        active = set().union(*self.rows.values())
        extra = history(self.rows, self.excluded)
        self.assertEqual(len(RETIRED), 9)
        self.assertEqual(len(RESERVED), 12)
        self.assertTrue(RETIRED.keys() <= extra.keys())
        self.assertTrue(RESERVED.keys() <= active)
        self.assertFalse(RETIRED.keys() & active)
        for name, replacement in RETIRED.items():
            self.assertTrue(set(replacement.split()) <= active, name)
            self.assertIn('已替代', extra[name][1])
        self.assertTrue(all(extra[t][0] in ('n_member', 'n_service') for t in RETIRED))
        for name, reason in RESERVED.items():
            for word in reason.split():
                if word.startswith(('cim_', 'ord_')):
                    self.assertIn(word.split('，')[0], active, name)
        self.assertIn('ord_cart_item', active)
        self.assertIn('ivc_invoice_application_revision', active)
        self.assertIn('ivc_transmission_attempt', active)

    def test_usage(self):
        from table_inventory import usage, history
        calls = usage()
        self.assertIn('ord_store_order', calls)
        self.assertIn('ops_session', calls)
        self.assertNotIn('mall_order', calls)
        extra = history(self.rows, self.excluded)
        self.assertIn('ind_commission_rule', extra)
        self.assertIn('mch_trusted_device', extra)
        self.assertFalse(set(extra) & set().union(*self.rows.values()))
        self.assertFalse(set(extra) - labels().keys())

    def test_mall_ownership(self):
        from table_inventory import status
        inbox = 'commerce_event_inbox'
        self.assertIn(inbox, self.rows['n_base'])
        self.assertIn(inbox, self.rows['n_mall'])
        calls = {inbox: ('SQL', 'HostStoreCreationAuthority.java')}
        self.assertEqual(status('n_base', inbox, '', calls)[0], '有调用')
        self.assertEqual(status('n_mall', inbox, '', calls)[0], '外仓待核')
        self.assertFalse(self.rows['n_mall'][inbox][1])
        self.assertIn('sys_dict_item', self.rows['n_base'])
        self.assertIn('sys_dict_item', self.rows['n_mall'])
        self.assertFalse(self.rows['n_mall']['sys_dict_item'][1])

    def test_deployed_structure(self):
        from table_inventory import STRUCTURE, deployed_doc, format_structure, read
        export = ['n_base\tx\tBASE TABLE\tid\tbigint unsigned\tNO\tPRI',
                  'n_base\tx\tBASE TABLE\ttitle\tvarchar(32)\tYES\t']
        self.assertIn('id bigint unsigned PK, title varchar(32)?', format_structure(export))
        with self.assertRaisesRegex(ValueError, '七库'):
            deployed_doc(self.rows, {}, {}, format_structure(export))
        structure = read(STRUCTURE)
        with self.assertRaisesRegex(ValueError, '退役表重新出现'):
            deployed_doc(self.rows, {}, {}, structure + 'n_base\tmall_store_writer\tBASE TABLE\tid int\n')
        with self.assertRaisesRegex(ValueError, '请复核清单外表'):
            deployed_doc(self.rows, {}, {}, structure + 'n_base\tnew_table\tBASE TABLE\tid int\n')

    def test_cleanup_scope(self):
        from table_inventory import retired_objects, check_retired
        objects = retired_objects()
        self.assertIn(('n_base', 'mall_order'), objects)
        self.assertNotIn(('n_mall', 'mall_order'), objects)
        self.assertIn(('n_member', 'prd_topic'), objects)
        self.assertNotIn(('n_trade_full', 'prd_topic'), objects)
        self.assertFalse(any(name == 'commerce_event_inbox' for _, name in objects))
        for name in ('mall_store_writer', 'mall_store_writer_change', 'mall_store_writer_ticket'):
            self.assertIn(('n_base', name), objects)
            self.assertNotIn(('n_mall', name), objects)
        self.assertIn(('n_member', 'pmt_preset_template'), objects)
        self.assertEqual(6, sum(db == 'n_base' and name.startswith('nf_bak_')
                               for db, name in objects))
        check_retired(self.rows, objects)
        with self.assertRaisesRegex(ValueError, 'n_base.mall_order'):
            check_retired({'n_base': {'mall_order': None}}, objects)

    def test_sql(self):
        source = '// FROM gone_table\nString q = "INSERT INTO real_table VALUES(1) ON DUPLICATE KEY UPDATE some_col = 2";'
        self.assertEqual(set(java_references(source)), {'real_table'})


if __name__ == '__main__':
    unittest.main()
