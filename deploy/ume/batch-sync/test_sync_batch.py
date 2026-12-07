"""批量同步脚本的测试：假 API + 内存进度表，不碰网络和数据库。运行：python3 -I -m unittest deploy/ume/batch-sync/test_sync_batch.py"""
import importlib.util
import os
import unittest

spec = importlib.util.spec_from_file_location('sync_batch', os.path.join(os.path.dirname(__file__), 'sync_batch.py'))
sb = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sb)


class FakeJournal:
    def __init__(self, dry=False):
        self.dry, self.rows, self.events = dry, {}, []

    def state(self, mid, step):
        return self.rows.get((mid, step))

    def flush(self):
        pass

    def save(self, mid, step, status, verified, ids, note, flush=False):
        if not self.dry:
            self.rows[(mid, step)] = {'status': status, 'verified': verified, 'ids': ids, 'note': note}

    def log(self, mid, step, event, detail=''):
        if not self.dry:
            self.events.append((mid, step, event, detail))


class FakeApi:
    """一个商户、一家门店的最小世界；写接口按真实后端的效果改状态，可注入故障。"""

    def __init__(self, entity_status='PENDING_LICENSE', audit_works=True, bind_reject=False):
        self.entity = {'status': entity_status, 'legalForm': None}
        self.projected, self.merchant, self.accounts, self.bindings = False, None, [], []
        self.audit_works, self.bind_reject = audit_works, bind_reject
        self.posts = []

    # GET
    def shop(self, path, **params):
        assert path == '/ops/merchants/MUMEM1', path
        return dict(self.entity)

    def pay(self, path, **params):
        if path == '/stores/STUME1':
            if not self.projected:
                raise sb.ApiError('GET %s -> HTTP 404' % path, 404)
            return {'record': {'store': {'entityNo': 'MUMEM1', 'merchantNo': self.merchant}}}
        if path == '/channel-accounts':
            return {'records': [dict(a) for a in self.accounts]}
        if path == '/stores/STUME1/bindings':
            return {'records': [{'record': dict(b)} for b in self.bindings]}
        raise AssertionError(path)

    # POST
    def shop_post(self, path, body=None):
        self.posts.append(('shop', path, body))
        if path == '/ops/merchants/apply-on-behalf':
            return {'applyNo': 'MA1', 'ownerUserNo': 'U1'}
        if path.endswith('/accept'):
            return None
        if path.endswith('/audit'):
            if self.audit_works:
                self.entity = {'status': 'ACTIVE', 'legalForm': 'NATURAL_PERSON'}
            return {}
        if path == '/ops/stores/nearpay-sync':
            self.projected = True
            return {'queued': len(body['storeNos'])}
        if path.endswith('/pay-service/apply'):
            self.merchant = 'PM1'
            return {}
        raise AssertionError(path)

    def pay_post(self, path, body):
        self.posts.append(('pay', path, body))
        if path == '/channel-accounts':
            self.accounts.append({'payMerchantNo': 'PA-' + body['payChannel'], 'payChannel': body['payChannel'],
                                  'channelMerchantId': '****' + body['channelMerchantId'][-4:]})
            return {}
        if path == '/stores/STUME1/bindings':
            if self.bind_reject:
                raise sb.ApiError('POST %s -> HTTP 409' % path, 409)
            self.bindings.append({'payMerchantNo': body['payMerchantNo'], 'status': 'ACTIVE'})
            return {}
        raise AssertionError(path)


def merchant(**over):
    m = {'mid': '1', 'entityNo': 'MUMEM1', 'kind': 'INDIVIDUAL', 'srcIndustry': '5399', 'name': '店', 'address': None,
         'email': 'a@b.c', 'stores': ['STUME1'],
         'channels': [{'id': 1, 'target': 'LINEPAY', 'providerId': '1234567890'}, {'id': 2, 'target': 'NEWEBPAY', 'providerId': 'TRL0000999'}]}
    m.update(over)
    return m


def ctx(api, journal=None, apply=True):
    return sb.Ctx(api, journal or FakeJournal(dry=not apply), apply, dict(sb.DEFAULT_INDUSTRY_MAP), sleep=0, poll=(1, 0))


class BatchSyncTest(unittest.TestCase):
    def test_dry_run_reads_only_and_stops_at_the_first_unfinished_step(self):
        api = FakeApi()
        c = ctx(api, apply=False)
        out = sb.sync_merchant(c, merchant())
        self.assertEqual(list(out), ['ENTITY'])
        self.assertEqual(out['ENTITY'].status, sb.PLAN)
        self.assertEqual(api.posts, [])
        self.assertEqual(c.journal.rows, {})

    def test_apply_runs_every_step_verifies_and_records_it(self):
        api = FakeApi()
        c = ctx(api)
        out = sb.sync_merchant(c, merchant())
        self.assertEqual({k: v.status for k, v in out.items()}, {s: sb.DONE for s in sb.STEPS})
        self.assertTrue(all(v.verified for v in out.values()))
        self.assertEqual([a['payChannel'] for a in api.accounts], ['LINEPAY', 'NEWEBPAY'])
        self.assertEqual(len(api.bindings), 2)
        self.assertEqual(c.journal.rows[('1', 'PAY_MERCHANT')]['ids'], {'payMerchantNo': 'PM1'})
        self.assertEqual(c.journal.rows[('1', 'CHANNEL_ACCOUNTS')]['ids']['accounts'], {'LINEPAY': 'PA-LINEPAY', 'NEWEBPAY': 'PA-NEWEBPAY'})
        body = [p for p in api.posts if p[1] == '/ops/merchants/apply-on-behalf'][0][2]
        self.assertEqual((body['subject'], body['industry'], body['entityNo'], body['market']), ('NATURAL_PERSON', 'RETAIL', 'MUMEM1', 'TW'))
        # requestNo 稳定且带来源商户号：重跑沿用
        self.assertEqual([p[2]['requestNo'] for p in api.posts if p[1] == '/channel-accounts'], ['umesync-1-acct-LINEPAY', 'umesync-1-acct-NEWEBPAY'])

    def test_rerun_after_completion_writes_nothing(self):
        api, journal = FakeApi(), FakeJournal()
        sb.sync_merchant(ctx(api, journal), merchant())
        before = len(api.posts)
        out = sb.sync_merchant(ctx(api, journal), merchant())
        self.assertEqual(len(api.posts), before)
        self.assertTrue(all(v.status == sb.DONE for v in out.values()))

    def test_already_existing_objects_are_reused_not_recreated(self):
        api = FakeApi(entity_status='ACTIVE')
        api.entity['legalForm'] = 'NATURAL_PERSON'
        api.projected, api.merchant = True, 'PM1'
        api.accounts = [{'payMerchantNo': 'PA-LINEPAY', 'payChannel': 'LINEPAY', 'channelMerchantId': '****7890'}]
        c = ctx(api)
        c.journal.rows[('1', 'PAY_MERCHANT')] = {'status': sb.DONE, 'verified': True, 'ids': {'payMerchantNo': 'PM1'}}
        out = sb.sync_merchant(c, merchant(channels=[{'id': 1, 'target': 'LINEPAY', 'providerId': '1234567890'}]))
        self.assertEqual(out['CHANNEL_ACCOUNTS'].status, sb.DONE)
        self.assertEqual([p for p in api.posts if p[1] == '/channel-accounts'], [])

    def test_verification_failure_is_failed_and_stops_later_steps(self):
        api = FakeApi(audit_works=False)
        out = sb.sync_merchant(ctx(api), merchant())
        self.assertEqual(out['ENTITY'].status, sb.FAILED)
        self.assertEqual(list(out), ['ENTITY'])
        self.assertEqual(api.posts[-1][1], '/ops/merchant/apply/MA1/audit')

    def test_crash_between_apply_and_audit_resumes_without_a_second_application(self):
        api, journal = FakeApi(audit_works=False), FakeJournal()
        sb.sync_merchant(ctx(api, journal), merchant())
        self.assertEqual(journal.rows[('1', 'ENTITY')]['ids']['applyNo'], 'MA1')
        applies = lambda: len([p for p in api.posts if p[1] == '/ops/merchants/apply-on-behalf'])
        self.assertEqual(applies(), 1)
        api.audit_works = True
        out = sb.sync_merchant(ctx(api, journal), merchant())
        self.assertEqual(applies(), 1)
        self.assertEqual(out['ENTITY'].status, sb.DONE)

    def test_rejected_binding_is_blocked_not_failed(self):
        api = FakeApi(bind_reject=True)
        out = sb.sync_merchant(ctx(api), merchant())
        self.assertEqual(out['STORE_BINDINGS'].status, sb.BLOCKED)
        self.assertIn('未核验', out['STORE_BINDINGS'].note)
        self.assertEqual(out['CHANNEL_ACCOUNTS'].status, sb.DONE)

    def test_companies_and_unmapped_industries_are_blocked_without_writing(self):
        api = FakeApi()
        self.assertEqual(sb.sync_merchant(ctx(api), merchant(kind='COMPANY'))['ENTITY'].status, sb.BLOCKED)
        self.assertEqual(sb.sync_merchant(ctx(api), merchant(srcIndustry='9999'))['ENTITY'].status, sb.BLOCKED)
        self.assertEqual(api.posts, [])

    def test_two_provider_ids_for_one_channel_need_a_human(self):
        api = FakeApi(entity_status='ACTIVE')
        api.entity['legalForm'] = 'NATURAL_PERSON'
        api.projected, api.merchant = True, 'PM1'
        j = FakeJournal()
        j.rows[('1', 'PAY_MERCHANT')] = {'status': sb.DONE, 'verified': True, 'ids': {'payMerchantNo': 'PM1'}}
        out = sb.sync_merchant(ctx(api, j), merchant(channels=[{'id': 1, 'target': 'LINEPAY', 'providerId': '111'}, {'id': 2, 'target': 'LINEPAY', 'providerId': '222'}]))
        self.assertEqual(out['CHANNEL_ACCOUNTS'].status, sb.BLOCKED)
        self.assertEqual([p for p in api.posts if p[1] == '/channel-accounts'], [])

    def test_no_ready_channel_is_skipped_and_bindings_follow(self):
        api = FakeApi()
        out = sb.sync_merchant(ctx(api), merchant(channels=[]))
        self.assertEqual((out['CHANNEL_ACCOUNTS'].status, out['STORE_BINDINGS'].status), (sb.SKIPPED, sb.SKIPPED))

    def test_circuit_breaker_aborts_after_consecutive_failures(self):
        apis = {}
        plan = [merchant(mid=str(i), entityNo='MUMEM1') for i in range(1, 6)]
        c = ctx(FakeApi(audit_works=False))
        summary, aborted = sb.run_all(c, plan, max_failures=3)
        self.assertTrue(aborted)
        self.assertEqual(len(summary), 3)
        self.assertEqual(c.journal.events[-1][2], 'ABORT')

    def test_blocked_merchants_do_not_trip_the_breaker(self):
        plan = [merchant(mid=str(i), kind='COMPANY') for i in range(1, 6)]
        summary, aborted = sb.run_all(ctx(FakeApi()), plan, max_failures=2)
        self.assertFalse(aborted)
        self.assertEqual(len(summary), 5)


class PlanLoadingTest(unittest.TestCase):
    class Db:
        def __init__(self): self.sql = ''
        def run(self, sql):
            self.sql = sql
            return ['{"mid": "1", "entityNo": "MUME1", "kind": "INDIVIDUAL", "stores": null, "channels": null}']

    def test_skip_list_and_selection_are_in_the_query_and_nulls_become_lists(self):
        db = self.Db()
        plan = sb.load_plan(db, ['1', "2'3"], 5, skip=sb.DEFAULT_SKIP)
        self.assertIn("g.source_merchant_id IN ('1','2''3')", db.sql)
        self.assertIn("NOT IN ('88600253990002308')", db.sql)
        self.assertIn('LIMIT 5', db.sql)
        self.assertEqual((plan[0]['stores'], plan[0]['channels']), ([], []))

    def test_literals_escape_quotes_and_backslashes(self):
        self.assertEqual(sb.lit("a'b\\c"), "'a''b\\\\c'")
        self.assertEqual(sb.lit(None), 'NULL')


if __name__ == '__main__':
    unittest.main()
