"""UME 批量迁移同步（TDD-商户迁移同步与渠道关联 §8；Oscar 单户流程的批量版）。

逐个商户、逐步执行；每一步都是「检查 → （--apply 才）写入 → 回读验证」，结果写回数据库，重跑从未完成的步骤续跑。
步骤（前一步没 DONE，后面的不执行）：
  ENTITY            主体：apply-on-behalf（带 entityNo）→ accept → audit(approved)，主体转 ACTIVE（自然人）
  STORE_SYNC        门店同步到支付侧：POST /ops/stores/nearpay-sync，回读门店投影的主体
  PAY_MERCHANT      建支付商户：POST /ops/merchant/{entityNo}/pay-service/apply，回读门店投影与商户
  CHANNEL_ACCOUNTS  在支付商户下登记渠道账户（只登记标识；凭据、核验、产品、收款入口不在本脚本）
  STORE_BINDINGS    门店绑定渠道账户（账户未核验时接口会拒绝 → BLOCKED，等凭据核验后重跑）

只处理计划表里 eligible=1 且 ready_for_entity=1 的商户（deploy/ume/batch-sync/build-plan-tables.sql）。
状态写 nearpay_prod.mig_ume_run_20261117 / mig_ume_run_log_20261117（progress-tables.sql）。不存个人资料、证号、密钥。

用法（默认干跑：只调 GET、不写任何东西，也不写进度表）：
  NEARSHOP_BASE=https://nearshop.umeshop.ai NEARSHOP_TOKEN=... \\
    python3 -I deploy/ume/batch-sync/sync_batch.py --mysql "<mysql 客户端命令>" [--merchant ID,ID | --limit N] [--apply] [--report]

安全阀：连续 --max-failures 户出现 FAILED 即中止；BLOCKED（需要人决定）不计入，不会中止。
"""
import argparse
import json
import os
import shlex
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

STEPS = ['ENTITY', 'STORE_SYNC', 'PAY_MERCHANT', 'CHANNEL_ACCOUNTS', 'STORE_BINDINGS']
DONE, SKIPPED, BLOCKED, FAILED, PENDING, PLAN = 'DONE', 'SKIPPED', 'BLOCKED', 'FAILED', 'PENDING', 'PLAN'

# 已用别的路径迁完、批量里必须排除的来源商户（李昱達：专门的自然人主体 + 渠道账户转移）
DEFAULT_SKIP = {'88600253990002308'}

# 来源行业（MCC）→ nearshop 行业大类。**待用户确认**；对不上的商户 ENTITY 步骤 BLOCKED，不猜。
# 自然人受行业白名单限制（餐饮不放行，接口会拒绝并落 BLOCKED）。
DEFAULT_INDUSTRY_MAP = {
    '5399': 'RETAIL', '5699': 'RETAIL', '5977': 'RETAIL', '5499': 'RETAIL', '5094': 'RETAIL', '5992': 'RETAIL',
    '7298': 'LIFE_SERVICE', '8999': 'LIFE_SERVICE', '5812': 'CATERING',
}


class ApiError(Exception):
    def __init__(self, msg, status=None):
        super().__init__(msg)
        self.status = status

    @property
    def business_reject(self):
        """4xx = 对方明确拒绝，需要人看；5xx / 超时 / 网络 = 可重试的故障。"""
        return self.status is not None and 400 <= self.status < 500


class Api:
    """ai-shop 运营（/ops-shop）与 near-pay 运营（/oms-api/pay-ops/v2）的 JSON 客户端。"""

    def __init__(self, base, token, shop_prefix='/ops-shop', pay_prefix='/oms-api/pay-ops/v2', timeout=30):
        self.base, self.token, self.timeout = base.rstrip('/'), token, timeout
        self.shop_prefix, self.pay_prefix = shop_prefix, pay_prefix

    def shop(self, path, **params): return self._call('GET', self.shop_prefix + path, params, None)
    def pay(self, path, **params): return self._call('GET', self.pay_prefix + path, params, None)
    def shop_post(self, path, body=None): return self._call('POST', self.shop_prefix + path, {}, body if body is not None else {})
    def pay_post(self, path, body): return self._call('POST', self.pay_prefix + path, {}, body)

    def _call(self, method, path, params, body):
        query = urllib.parse.urlencode({k: v for k, v in params.items() if v is not None})
        url = self.base + path + ('?' + query if query else '')
        headers = {'Authorization': 'Bearer ' + self.token, 'Accept': 'application/json'}
        data = None
        if body is not None:
            headers['Content-Type'] = 'application/json'
            data = json.dumps(body).encode('utf-8')
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                raw = resp.read().decode('utf-8')
        except urllib.error.HTTPError as e:
            raise ApiError('%s %s -> HTTP %s' % (method, path, e.code), e.code)
        except (urllib.error.URLError, OSError) as e:
            raise ApiError('%s %s -> %s' % (method, path, type(e).__name__))
        try:
            return unwrap(json.loads(raw) if raw else None, method, path)
        except ValueError:
            raise ApiError('%s %s -> 非 JSON 响应' % (method, path))


def unwrap(body, method='', path=''):
    if isinstance(body, dict) and 'data' in body:
        code = body.get('code')
        if body.get('success') is False or (code is not None and str(code) not in ('0', '200', 'OK', 'SUCCESS')):
            # 业务码失败（HTTP 200 里的 code≠0）按「对方拒绝」处理，状态记 400
            raise ApiError('%s %s -> code %s %s' % (method, path, code, str(body.get('msg') or body.get('message') or '')[:160]), 400)
        return body['data']
    return body


def records(data):
    if isinstance(data, list):
        return data
    if isinstance(data, dict) and isinstance(data.get('records'), list):
        return data['records']
    return []


def record(data):
    """near-pay Detail<T> 取 record。"""
    return data.get('record', data) if isinstance(data, dict) else {}


def rows_of(data):
    """列表条目：records 里每条可能带 record 外壳。"""
    return [record(x) for x in records(data)]


# ----------------------------------------------------------------------------- 数据库

def lit(v):
    if v is None:
        return 'NULL'
    s = str(v).replace('\\', '\\\\').replace("'", "''")
    return "'" + ''.join(ch for ch in s if ch >= ' ' or ch in '\t') + "'"


class Db:
    """经 mysql 客户端命令（如 ssh 到 db61 的 root socket 包装脚本）读写；SQL 从 stdin 进，输出 -N -B。"""

    def __init__(self, command):
        self.argv = shlex.split(command) + ['--default-character-set=utf8mb4', '-N', '-B', '--raw']

    def run(self, sql):
        p = subprocess.run(self.argv, input=sql, capture_output=True, text=True, timeout=180)
        if p.returncode != 0:
            raise RuntimeError('mysql 失败：' + ' '.join(l for l in p.stderr.splitlines() if 'post-quantum' not in l and 'store now' not in l
                                                       and 'openssh.com' not in l and 'vulnerable' not in l)[:300])
        return [l for l in p.stdout.splitlines() if l]


PLAN_SQL = """
SELECT JSON_OBJECT(
  'mid', g.source_merchant_id, 'entityNo', g.entity_no, 'kind', g.entity_kind,
  'srcIndustry', JSON_UNQUOTE(JSON_EXTRACT(m.entity_data, '$.industry_id')),
  'name', JSON_UNQUOTE(JSON_EXTRACT(m.entity_data, '$.mer_name')),
  'address', NULLIF(JSON_UNQUOTE(JSON_EXTRACT(m.entity_data, '$.mer_regaddress')), ''),
  'email', (SELECT MAX(s.merchant_email) FROM ai_shop_ume.stg_ume_active_stores_20261113 s WHERE s.merchant_id = g.source_merchant_id),
  'stores', (SELECT JSON_ARRAYAGG(p.store_no) FROM ai_shop_ume.mig_ume_store_20261117 p WHERE p.source_merchant_id = g.source_merchant_id),
  'channels', (SELECT JSON_ARRAYAGG(JSON_OBJECT('id', c.id, 'target', c.target_channel, 'providerId', c.provider_merchant_id))
               FROM nearpay_prod.mig_ume_channel_20261117 c WHERE c.source_merchant_id = g.source_merchant_id AND c.ready = 1))
FROM nearpay_prod.mig_ume_merchant_20261117 g
JOIN nearpay_prod.stg_ume_active_payment_merchants_20261112 m ON m.merchant_id = g.source_merchant_id
WHERE g.eligible = 1 AND g.ready_for_entity = 1 {where}
ORDER BY g.source_merchant_id {limit}
"""


def load_plan(db, merchants=None, limit=None, skip=()):
    where = ''
    if merchants:
        where += ' AND g.source_merchant_id IN (%s)' % ','.join(lit(x) for x in merchants)
    if skip:
        where += ' AND g.source_merchant_id NOT IN (%s)' % ','.join(lit(x) for x in skip)
    rows = [json.loads(l) for l in db.run(PLAN_SQL.format(where=where, limit=('LIMIT %d' % limit) if limit else ''))]
    for r in rows:
        r['stores'] = r.get('stores') or []
        r['channels'] = r.get('channels') or []
    return rows


class Journal:
    """进度表读写。启动时一次读入全部进度（每次 ssh 一趟太慢）；写入先攒着，按步骤一次提交。
    dry=True 时不写（读取仍可用，干跑也能看到已有进度）。"""

    def __init__(self, db, run_id, dry):
        self.db, self.run_id, self.dry = db, run_id, dry
        self.cache, self.buffer = {}, []

    def preload(self, mids=None):
        where = (" WHERE source_merchant_id IN (%s)" % ','.join(lit(x) for x in mids)) if mids else ''
        for row in self.db.run("SELECT source_merchant_id, step, status, verified, IFNULL(ids_json,'{}') "
                               "FROM nearpay_prod.mig_ume_run_20261117" + where):
            mid, step, status, verified, ids = row.split('\t', 4)
            self.cache[(mid, step)] = {'status': status, 'verified': verified == '1', 'ids': json.loads(ids)}

    def state(self, mid, step):
        return self.cache.get((mid, step))

    def save(self, mid, step, status, verified, ids, note, flush=False):
        self.cache[(mid, step)] = {'status': status, 'verified': verified, 'ids': ids}
        if self.dry:
            return
        self.buffer.append("INSERT INTO nearpay_prod.mig_ume_run_20261117 (source_merchant_id, step, status, verified, attempts, ids_json, note, run_id) "
                           "VALUES (%s,%s,%s,%d,1,%s,%s,%s) ON DUPLICATE KEY UPDATE status=VALUES(status), verified=VALUES(verified), "
                           "attempts=attempts+1, ids_json=VALUES(ids_json), note=VALUES(note), run_id=VALUES(run_id)"
                           % (lit(mid), lit(step), lit(status), 1 if verified else 0, lit(json.dumps(ids, ensure_ascii=False)),
                              lit(note[:500]), lit(self.run_id)))
        if flush:
            self.flush()

    def log(self, mid, step, event, detail=''):
        if self.dry:
            return
        self.buffer.append("INSERT INTO nearpay_prod.mig_ume_run_log_20261117 (run_id, source_merchant_id, step, event, detail) VALUES (%s,%s,%s,%s,%s)"
                           % (lit(self.run_id), lit(mid), lit(step), lit(event), lit(detail[:500])))

    def flush(self):
        if self.buffer:
            self.db.run(';\n'.join(self.buffer) + ';')
            self.buffer = []


# ----------------------------------------------------------------------------- 步骤

class Result:
    def __init__(self, status, ids=None, note='', verified=False):
        self.status, self.ids, self.note, self.verified = status, ids or {}, note, verified


class Ctx:
    def __init__(self, api, journal, apply, industry_map, sleep=0.3, poll=(6, 3.0)):
        self.api, self.journal, self.apply = api, journal, apply
        self.industry_map, self.sleep, self.poll_n, self.poll_s = industry_map, sleep, poll[0], poll[1]

    def rq(self, mid, *parts):
        return '-'.join(('umesync', mid) + parts)[:64]

    def wait(self, fn):
        """异步落地的回读：最多 poll_n 次，每次间隔 poll_s。"""
        for i in range(self.poll_n):
            v = fn()
            if v:
                return v
            if i + 1 < self.poll_n:
                time.sleep(self.poll_s)
        return None

    def projection(self, store_no):
        try:
            return record(self.api.pay('/stores/%s' % store_no)).get('store') or None
        except ApiError as e:
            if e.status == 404:
                return None
            raise


def step_entity(c, m):
    en, mid = m['entityNo'], m['mid']
    if m['kind'] != 'INDIVIDUAL':
        return Result(BLOCKED, note='公司主体需要营业执照影像等资料，本脚本不代填')
    subject = 'NATURAL_PERSON'
    cur = c.api.shop('/ops/merchants/%s' % en)
    status = cur.get('status')
    if status == 'ACTIVE':
        form = cur.get('legalForm') or cur.get('subject')
        if form in (None, subject):
            return Result(DONE, {'entityNo': en}, verified=True)
        return Result(BLOCKED, {'entityNo': en}, '主体已 ACTIVE 但类型为 %s，非本脚本所建' % form)
    if status != 'PENDING_LICENSE':
        return Result(BLOCKED, {'entityNo': en}, '主体状态 %s，不是待补证照' % status)
    industry = c.industry_map.get(str(m.get('srcIndustry') or ''))
    if not industry:
        return Result(BLOCKED, note='来源行业 %s 没有对应的 nearshop 行业，需先定映射' % m.get('srcIndustry'))
    if not m.get('name') or not m.get('email'):
        return Result(BLOCKED, note='来源缺名称或属主邮箱')
    prev = c.journal.state(mid, 'ENTITY') or {}
    apply_no = (prev.get('ids') or {}).get('applyNo')
    if not c.apply:
        return Result(PLAN, note='将代填并审核通过：自然人 / %s%s' % (industry, '（沿用申请单 %s）' % apply_no if apply_no else ''))
    ids = {'entityNo': en}
    if not apply_no:
        body = {'name': m['name'], 'subject': subject, 'industry': industry, 'market': 'TW', 'ownerEmail': m['email'], 'entityNo': en}
        created = c.api.shop_post('/ops/merchants/apply-on-behalf', body)
        apply_no = created.get('applyNo') if isinstance(created, dict) else None
        if not apply_no:
            return Result(FAILED, ids, '代填未返回申请单号')
        ids['applyNo'] = apply_no
        c.journal.save(mid, 'ENTITY', PENDING, False, ids, '已代填，待受理与审核', flush=True)  # 先落盘申请单号，崩溃后不重复代填
    ids['applyNo'] = apply_no
    c.journal.log(mid, 'ENTITY', 'WRITE', 'apply-on-behalf %s' % apply_no)
    c.api.shop_post('/ops/merchant/apply/%s/accept' % apply_no)
    c.api.shop_post('/ops/merchant/apply/%s/audit' % apply_no,
                    {'approved': True, 'reason': 'UME 来源已审核（audit_status=2），批量迁移', 'serviceScope': 'PLATFORM'})
    after = c.api.shop('/ops/merchants/%s' % en)
    form = after.get('legalForm') or after.get('subject')
    if after.get('status') == 'ACTIVE' and form in (None, subject):
        return Result(DONE, ids, verified=True)
    return Result(FAILED, ids, '审核后主体状态 %s / 类型 %s，与预期不符' % (after.get('status'), form))


def step_store_sync(c, m):
    en, mid = m['entityNo'], m['mid']
    if not m['stores']:
        return Result(BLOCKED, note='计划里没有门店')
    missing, ids = [], {}
    for sn in m['stores']:
        p = c.projection(sn)
        if p is None:
            missing.append(sn)
        elif p.get('entityNo') != en:
            return Result(BLOCKED, {'storeNo': sn}, '门店投影挂在其他主体 %s' % p.get('entityNo'))
        else:
            ids[sn] = p.get('merchantNo')
    if not missing:
        return Result(DONE, {'stores': m['stores']}, verified=True)
    if not c.apply:
        return Result(PLAN, note='将同步 %d 家门店到支付侧' % len(missing))
    c.api.shop_post('/ops/stores/nearpay-sync', {'storeNos': missing})
    c.journal.log(mid, 'STORE_SYNC', 'WRITE', 'nearpay-sync %d' % len(missing))
    ok = c.wait(lambda: all((c.projection(s) or {}).get('entityNo') == en for s in missing))
    return Result(DONE, {'stores': m['stores']}, verified=True) if ok else Result(FAILED, {'stores': missing}, '同步后门店投影未在预期时间内出现')


def step_pay_merchant(c, m):
    en, mid = m['entityNo'], m['mid']
    p = c.projection(m['stores'][0])
    if p is None or p.get('entityNo') != en:
        return Result(BLOCKED, note='门店投影未就绪')
    if p.get('merchantNo'):
        return Result(DONE, {'payMerchantNo': p['merchantNo']}, verified=True)
    if not c.apply:
        return Result(PLAN, note='将建支付商户（登记号取来源商户号）')
    body = {'legalName': m['name'], 'registrationNo': mid, 'requestNo': c.rq(mid, 'paymerchant')}
    if m.get('address'):
        body['registeredAddress'] = m['address']
    c.api.shop_post('/ops/merchant/%s/pay-service/apply' % en, body)
    c.journal.log(mid, 'PAY_MERCHANT', 'WRITE', 'pay-service/apply')
    got = c.wait(lambda: (c.projection(m['stores'][0]) or {}).get('merchantNo'))
    return Result(DONE, {'payMerchantNo': got}, verified=True) if got else Result(FAILED, note='建商户后门店投影没有出现支付商户')


def _accounts(c, pay_merchant_no):
    return rows_of(c.api.pay('/channel-accounts', merchantNo=pay_merchant_no, size=100))


def step_channel_accounts(c, m):
    mid = m['mid']
    pm = ((c.journal.state(mid, 'PAY_MERCHANT') or {}).get('ids') or {}).get('payMerchantNo')
    if not pm:
        return Result(BLOCKED, note='缺支付商户号')
    wants = m['channels']
    if not wants:
        return Result(SKIPPED, {'payMerchantNo': pm}, '没有可创建的渠道（无对应通道 / 来源停用 / 缺号 / 重复）')
    per_channel = {}
    for w in wants:
        per_channel.setdefault(w['target'], set()).add(str(w['providerId']))
    multi = sorted(t for t, v in per_channel.items() if len(v) > 1)
    if multi:
        return Result(BLOCKED, {'payMerchantNo': pm}, '%s 在来源有多个渠道商户号，需人工决定登记哪个' % ','.join(multi))
    wants = list({w['target']: w for w in wants}.values())  # 同号重复记录合并
    have = _accounts(c, pm)
    ids = {'payMerchantNo': pm, 'accounts': {}}
    todo = []
    for w in wants:
        same = [a for a in have if a.get('payChannel') == w['target']]
        tail = str(w['providerId'])[-4:]
        if len(same) == 1 and str(same[0].get('channelMerchantId', ''))[-4:] == tail:
            ids['accounts'][w['target']] = same[0].get('payMerchantNo')
        elif same:
            return Result(BLOCKED, ids, '%s 已有渠道账户但商户号不一致，需人工确认' % w['target'])
        else:
            todo.append(w)
    if not todo:
        return Result(DONE, ids, verified=True)
    if not c.apply:
        return Result(PLAN, ids, '将登记 %s' % ','.join(w['target'] for w in todo))
    for w in todo:
        c.api.pay_post('/channel-accounts', {
            'requestNo': c.rq(mid, 'acct', w['target']), 'ownerType': 'MERCHANT', 'merchantNo': pm, 'payChannel': w['target'],
            'channelMerchantId': w['providerId'], 'accountMode': 'MERCHANT_OWN', 'fundsPath': 'DIRECT',
            'evidenceRef': 'migration:UME:%s' % mid, 'reason': 'UME 批量迁移登记渠道账户（待凭据核验）'})
        c.journal.log(mid, 'CHANNEL_ACCOUNTS', 'WRITE', 'register %s' % w['target'])
    after = _accounts(c, pm)
    for w in wants:
        hit = [a for a in after if a.get('payChannel') == w['target'] and str(a.get('channelMerchantId', ''))[-4:] == str(w['providerId'])[-4:]]
        if len(hit) != 1:
            return Result(FAILED, ids, '%s 登记后回读不到唯一账户' % w['target'])
        ids['accounts'][w['target']] = hit[0].get('payMerchantNo')
    return Result(DONE, ids, verified=True)


def _bound(c, store_no):
    return {b.get('payMerchantNo') for b in rows_of(c.api.pay('/stores/%s/bindings' % store_no, size=100)) if b.get('status') == 'ACTIVE'}


def step_store_bindings(c, m):
    mid = m['mid']
    accounts = (((c.journal.state(mid, 'CHANNEL_ACCOUNTS') or {}).get('ids') or {}).get('accounts')) or {}
    if not accounts:
        return Result(SKIPPED, note='没有渠道账户，无需绑定')
    ids, todo = {'bound': []}, []
    for sn in m['stores']:
        bound = _bound(c, sn)
        for ch, no in accounts.items():
            (ids['bound'].append('%s:%s' % (sn, ch)) if no in bound else todo.append((sn, ch, no)))
    if not todo:
        return Result(DONE, ids, verified=True)
    if not c.apply:
        return Result(PLAN, ids, '将绑定 %d 条' % len(todo))
    for sn, ch, no in todo:
        try:
            c.api.pay_post('/stores/%s/bindings' % sn, {'requestNo': c.rq(mid, 'bind', sn, ch)[:64], 'payChannel': ch, 'payMerchantNo': no,
                                                         'reason': 'UME 批量迁移关联门店与渠道账户'})
        except ApiError as e:
            if e.business_reject:
                return Result(BLOCKED, ids, '绑定被拒（账户多半未核验，等凭据核验后重跑）：%s' % e)
            raise
        c.journal.log(mid, 'STORE_BINDINGS', 'WRITE', 'bind %s %s' % (sn, ch))
    for sn, ch, no in todo:
        if no not in _bound(c, sn):
            return Result(FAILED, ids, '绑定后回读不到 ACTIVE 绑定 %s %s' % (sn, ch))
        ids['bound'].append('%s:%s' % (sn, ch))
    return Result(DONE, ids, verified=True)


STEP_FUNCS = {'ENTITY': step_entity, 'STORE_SYNC': step_store_sync, 'PAY_MERCHANT': step_pay_merchant,
              'CHANNEL_ACCOUNTS': step_channel_accounts, 'STORE_BINDINGS': step_store_bindings}


def sync_merchant(c, m):
    """按序执行；返回 {step: Result}。一步不是 DONE/SKIPPED，后面的步骤不执行。"""
    out = {}
    for name in STEPS:
        prev = c.journal.state(m['mid'], name)
        if prev and prev['status'] in (DONE, SKIPPED) and (prev['verified'] or prev['status'] == SKIPPED):
            out[name] = Result(prev['status'], prev['ids'], '已完成（沿用）', True)
            continue
        c.journal.log(m['mid'], name, 'CHECK')
        try:
            res = STEP_FUNCS[name](c, m)
        except ApiError as e:
            res = Result(BLOCKED if e.business_reject else FAILED, note=str(e))
        except Exception as e:  # 脚本自身错误也要落库，不能吞
            res = Result(FAILED, note='%s: %s' % (type(e).__name__, e))
        out[name] = res
        if res.status != PLAN:
            c.journal.save(m['mid'], name, res.status, res.verified, res.ids, res.note)
            c.journal.log(m['mid'], name, 'RESULT', '%s %s' % (res.status, res.note))
            c.journal.flush()
        if res.status not in (DONE, SKIPPED):
            break
        time.sleep(c.sleep)
    return out


def run_all(c, plan, max_failures=3):
    summary, consecutive, aborted = [], 0, False
    for m in plan:
        out = sync_merchant(c, m)
        last = list(out.items())[-1]
        failed = any(r.status == FAILED for r in out.values())
        consecutive = consecutive + 1 if failed else 0
        summary.append((m['mid'], last[0], last[1].status, last[1].note))
        print('%-20s %-17s %-8s %s' % (m['mid'], last[0], last[1].status, last[1].note[:90]), flush=True)
        if consecutive >= max_failures:
            c.journal.log(m['mid'], last[0], 'ABORT', '连续 %d 户 FAILED，中止' % consecutive)
            c.journal.flush()
            aborted = True
            break
    return summary, aborted


REPORT_SQL = """SELECT step, status, COUNT(*) n, SUM(verified) verified FROM nearpay_prod.mig_ume_run_20261117 GROUP BY step, status
ORDER BY FIELD(step,'ENTITY','STORE_SYNC','PAY_MERCHANT','CHANNEL_ACCOUNTS','STORE_BINDINGS'), status"""


def main(argv):
    ap = argparse.ArgumentParser(description='UME 批量迁移同步')
    ap.add_argument('--mysql', required=True, help='mysql 客户端命令（读计划表与读写进度表）')
    ap.add_argument('--merchant', help='只处理这些来源商户号，逗号分隔')
    ap.add_argument('--limit', type=int)
    ap.add_argument('--skip', default='', help='额外排除的来源商户号，逗号分隔')
    ap.add_argument('--apply', action='store_true', help='真正写入；缺省干跑')
    ap.add_argument('--industry-map', help='JSON 文件：来源行业码 → nearshop 行业')
    ap.add_argument('--max-failures', type=int, default=3)
    ap.add_argument('--sleep', type=float, default=0.3)
    ap.add_argument('--report', action='store_true', help='只汇总进度表')
    a = ap.parse_args(argv)
    db = Db(a.mysql)
    if a.report:
        print('\n'.join(db.run(REPORT_SQL)) or '（进度表为空）')
        return 0
    base, token = os.environ.get('NEARSHOP_BASE'), os.environ.get('NEARSHOP_TOKEN')
    if not base or not token:
        print('需要环境变量 NEARSHOP_BASE 与 NEARSHOP_TOKEN', file=sys.stderr)
        return 2
    imap = dict(DEFAULT_INDUSTRY_MAP)
    if a.industry_map:
        with open(a.industry_map, encoding='utf-8') as f:
            imap = json.load(f)
    skip = DEFAULT_SKIP | {x for x in a.skip.split(',') if x}
    plan = load_plan(db, [x for x in (a.merchant or '').split(',') if x] or None, a.limit, skip)
    run_id = time.strftime('R%Y%m%d%H%M%S', time.gmtime())
    print('运行 %s · %s · %d 户' % (run_id, '写入' if a.apply else '干跑（只读）', len(plan)))
    journal = Journal(db, run_id, dry=not a.apply)
    journal.preload([m['mid'] for m in plan])
    c = Ctx(Api(base, token), journal, a.apply, imap, sleep=a.sleep)
    summary, aborted = run_all(c, plan, a.max_failures)
    tally = {}
    for _, step_name, status, _n in summary:
        tally[(step_name, status)] = tally.get((step_name, status), 0) + 1
    print('\n汇总（每户停在的步骤与状态）：')
    for (s, st), n in sorted(tally.items()):
        print('  %-17s %-8s %d' % (s, st, n))
    if aborted:
        print('已中止：连续失败达到上限，先看事件日志（mig_ume_run_log_20261117）', file=sys.stderr)
    return 1 if aborted or any(st == FAILED for _, _, st, _ in summary) else 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
