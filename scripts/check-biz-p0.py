"""P0 隔离库发布核对。--sql 输出只读查询，默认读取 mysql -BN 的结果。"""
import argparse
from collections import Counter
from pathlib import Path
import re
import sys

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--sql", action="store_true")
args = parser.parse_args()
if args.sql:
    print("""
START TRANSACTION READ ONLY;
SELECT 'API', r.method, r.pattern, r.handler, r.access, a.selector, a.match_value, a.perm_code,
       IF(r.source='SCAN' AND r.location='LOCAL' AND r.status='ENABLED' AND r.stale=0
          AND r.adjusted_access IS NULL AND a.status='ENABLED' AND f.id IS NOT NULL,
          p.backend_status,'INVALID')
FROM sys_api_resource r JOIN sys_api_action_rule a ON a.resource_id=r.id
LEFT JOIN sys_function_point p ON p.point_code=a.perm_code AND p.perm_code=a.perm_code
    AND p.tenant_no='MAIN' AND p.deleted=0
LEFT JOIN sys_function f ON f.function_code=p.function_code AND f.tenant_no=p.tenant_no
    AND f.end_code='BIZ' AND f.enabled=1 AND f.deleted=0
WHERE r.end_code='biz';
SELECT 'ROLE', m.role_code, m.perm_code, IF(f.id IS NOT NULL,p.backend_status,'INVALID')
FROM mch_role_point m JOIN mch_role r ON r.tenant_no=m.tenant_no AND r.entity_no=m.entity_no
    AND r.role_code=m.role_code AND r.deleted=0 AND r.builtin=1
LEFT JOIN sys_function_point p ON p.perm_code=m.perm_code AND p.point_code=m.perm_code
    AND p.tenant_no=m.tenant_no AND p.deleted=0
LEFT JOIN sys_function f ON f.function_code=p.function_code AND f.tenant_no=p.tenant_no
    AND f.end_code='BIZ' AND f.enabled=1 AND f.deleted=0
WHERE m.tenant_no='MAIN' AND m.entity_no='*' AND m.role_code<>'OWNER';
COMMIT;""")
    sys.exit()

legacy = root / "backend/shop-gateway/src/main/resources/gateway/biz-p0-legacy.tsv"
expected = Counter()
managed = set()


def action(method, path, handler, access, selector, value, code):
    managed.add((method, path))
    expected["API", method, path, handler, access, selector, value, code, "IMPLEMENTED"] += 1


for line in legacy.read_text().splitlines():
    verb, pattern, target, expr = line.split("\t")
    mode = "ANY" if "canAnyBiz" in expr else "ALL" if expr.count("canBiz(") > 1 else "STATIC"
    scope = "DEFER" if "memberOfSelectedStore" in expr else "POINT"
    for perm in re.findall("'([^']+)'", expr):
        action(verb, pattern, target, scope, mode, perm, perm)
for payment in ("CASH", "BANK_TRANSFER", "EXTERNAL_POS", "OTHER"):
    action("POST", "/biz/payment/offline-records", "ai.neargo.shop.trade.api.biz.BizOfflineRecordController#record",
           "DEFER", "PAYMENT_METHOD", payment, "pay:cash:receive" if payment == "CASH" else "mch:pay:offline:record")
seed = (root / "deploy/ume/n-base-four-domains/18-role-p0.sql").read_text()
pairs = re.findall(r"\('([A-Z_]+)','([^']+)'\)", seed.split("INSERT INTO p0_point VALUES")[1].split(";")[0])
for role, code in pairs:
    expected["ROLE", role, code, "PENDING" if code == "biz:delivery:self" else "IMPLEMENTED"] += 1
if len(managed) != 82 or sum(expected.values()) != 100 or len(pairs) != 11:
    parser.error("P0 基线异常，请核对冻结策略和岗位脚本")
actual = Counter()
for line in sys.stdin:
    row = tuple(line.rstrip("\n").split("\t"))
    if row[0] == "ROLE" or (row[0] == "API" and row[1:3] in managed):
        actual[row] += 1
if actual != expected:
    for label, diff in (("缺失", expected - actual), ("额外或失效", actual - expected)):
        for row, count in diff.items():
            print(label, count, *row, file=sys.stderr)
    sys.exit(1)
print("P0 对账通过，82 条路由、89 条动作规则、7 岗 11 项映射。本人配送仍为 PENDING。")
