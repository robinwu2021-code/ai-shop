"""oscar@umeshop.ai 首批同步：步驟 1 門店 → 步驟 2 商戶（migrate+核驗）→ 補商戶成員。令牌只在進程內，不打印。
用法：python3 -I oscar_sync.py [stores|merchants|members|all]
需要隧道：127.0.0.1:28081→81:18190，127.0.0.1:28093→166:18083。"""
import json, os, sys
REPO = '/Users/neargo2026/work/ai/ai-shop'
sys.path.insert(0, REPO + '/scripts/automation')
sys.path.insert(0, REPO + '/deploy/ume/sync-check')
import _ticket as t  # noqa: E402
import migrate as mg  # noqa: E402

STORES = ['ST2611210W463ZZ12A', 'STUME12517541085359112192', 'STUME12811472160039108608', 'ST2611247EB2YDAA8E']
ENTITIES = ['MUME88600253990002308', 'MUME02380159443150569472']
OSCAR = 'UUMEU518897318557253632'
OPS, PAY = 'http://127.0.0.1:28081', 'http://127.0.0.1:28093'


def short(r):
    if not isinstance(r, dict):
        return r
    return {k: r.get(k) for k in ('code', 'msg', 'message', 'data') if k in r}


class TokenOps(mg.Ops):
    """用運營端網頁登入得到的令牌（OPS_TOKEN_FILE，0600，只讀不打印），不走自動化票據。"""
    def __init__(self, ops_base, pay_base, path):
        self.ops_base, self.pay_base = ops_base, pay_base
        tok = open(os.path.expanduser(path), encoding='utf-8').read().strip()
        self.tok = tok[7:] if tok.lower().startswith('bearer ') else tok


def main(phase):
    tf = os.environ.get('OPS_TOKEN_FILE')
    api = TokenOps(OPS, PAY, tf) if tf else mg.Ops(OPS, PAY, os.environ.get('AUTOMATION_SUB', 'ST-UME-CONFIG'))
    st, r = api.shop('GET', '/ops/auth/me')
    if st != 200:
        raise SystemExit('運營會話無效：/ops/auth/me HTTP %s' % st)
    out = {}
    if phase in ('stores', 'all'):
        st, r = api.shop('POST', '/ops/stores/nearpay-sync', {'storeNos': STORES})
        out['stores'] = {'http': st, 'resp': short(r)}
        print('stores', json.dumps(out['stores'], ensure_ascii=False))
        if st != 200:
            return out
    if phase in ('merchants', 'all'):
        res = [mg.one(api, e) for e in ENTITIES]
        out['merchants'] = res
        print('merchants', json.dumps(res, ensure_ascii=False))
    if phase in ('members', 'all'):
        mem = []
        for m in out.get('merchants') or json.load(open(sys.argv[2]))['merchants']:
            mno = m.get('merchant')
            if not mno:
                mem.append({'entity': m.get('entity'), 'skip': 'no merchant'})
                continue
            st, r = api.pay('POST', '/pay-ops/v2/merchant-members',
                            {'requestNo': ('oscar-admin-' + mno)[:64], 'merchantNo': mno, 'subjectType': 'USER',
                             'subjectRef': OSCAR, 'reason': 'oscar@umeshop.ai 為主體 owner，首批支付聯調（2026-12-04）'})
            mem.append({'merchant': mno, 'http': st, 'resp': short(r)})
        out['members'] = mem
        print('members', json.dumps(mem, ensure_ascii=False))
    return out


if __name__ == '__main__':
    res = main(sys.argv[1] if len(sys.argv) > 1 else 'all')
    json.dump(res, open(os.environ.get('OUT', '/tmp/oscar-sync-result.json'), 'w'),
              ensure_ascii=False, indent=1)
