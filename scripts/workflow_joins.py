"""联查预算。保留动态 SQL 里能看见的表名，不能用未展开作为合规证据。"""
import argparse
import csv
import hashlib
import re
import subprocess
import sys
import tempfile
from collections import Counter
from pathlib import Path

# 严格口径覆盖子查询与写入目标。自联用别名次数另报，不把多个 SELECT 分支当成一个 JOIN。
RELATION = re.compile(r'\b(FROM|JOIN|UPDATE|INTO)\s+(?:`?\w+`?\.)?`?([a-z][a-z0-9]*_\w+)', re.I)


def relations(sql):
    sql = re.sub(r"'(?:''|[^'])*'|/\*.*?\*/|-- [^\n]*", " ", sql, flags=re.S)
    tables = list(dict.fromkeys(t.lower() for _, t in RELATION.findall(sql)))
    blocks = re.split(r'\b(?:SELECT|UNION|UPDATE)\b', sql, flags=re.I)
    peak = max((sum(op.upper() == 'JOIN' for op, _ in RELATION.findall(b)) for b in blocks), default=0)
    return tables, peak


def combined_relations(sql, fragment):
    # PREPARE 只取 choose 的首支，审查还需覆盖原文中其余分支（可能互斥）。
    expanded, compiled_peak = relations(sql)
    raw, raw_peak = relations(fragment)
    return list(dict.fromkeys(expanded + raw)), max(compiled_peak, raw_peak)


def group(tables, file, name):
    stem = Path(file).stem
    if 'fnb_operation_receipt' in tables and 'fnb_kitchen_task' in tables:
        return 'F4 出品扣料'
    if any(t.startswith('fnb_') for t in tables):
        return 'F2 账单归属'
    if stem == 'BookingMappers':
        return 'B1 时段'
    if stem == 'BeautyMappers':
        if name.startswith(('WorkOrderMapper.', 'ServiceTaskMapper.', 'ServiceStepMapper.')):
            return 'B3 履约原子写'
        return 'B4 B5 结算与重查'
    if stem == 'StoreSnapshotSqlMapper':
        return 'R1 可售快照'
    if stem == 'ReachMatchMapper':
        return 'S1 履约范围'
    if stem in ('MerchantMappers', 'StoreRoleGrants', 'JdbcResourceStore', 'MemberOperatingScopePortImpl'):
        return 'S1 授权'
    if stem == 'StoreRelinkHostFactsPortImpl':
        return 'S1 迁店'
    if stem == 'StatusCasMapper':
        return 'S5 接单原子写'
    if stem == 'DineBatchMapper':
        return 'F3 结账'
    if stem in ('PosActivitySaleMapper', 'StoreRefundListMapper'):
        return 'S6 退款与分摊'
    return '新增未归类'


def routine_statements(sql):
    """逐句计数，JSON_TABLE 也按一张表。排除 SELECT INTO 的局部变量。"""
    for name, body in re.findall(r'^CREATE PROCEDURE ((?:bty|prd)_\w+)\(.*?^BEGIN\s*(.*?)^END\$\$', sql, re.M | re.S):
        for statement in body.split(';'):
            if not re.search(r'\b(?:FROM|JOIN)\s+', statement, re.I):
                continue
            yield name, re.sub(r'\bINTO\s+\w+(?:\s*,\s*\w+)*\s+(?=FROM\b)', '', statement, flags=re.I)


def routine_overages():
    paths = (
        ('B5 结算复查', 'backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/'
         'industry/beauty/V19__reduce_booking_writes.sql', {'bty_current_binding', 'bty_due'}),
        ('R1 可售快照', 'backend/shop-core/src/main/resources/db/n_trade/V32__snapshot_by_key.sql',
         {'prd_snapshot_by_key'}),
    )
    for domain, path, expected in paths:
        sql = (Path(__file__).resolve().parents[1] / path).read_text()
        statements = list(routine_statements(sql))
        if {name for name, _ in statements} != expected:
            raise ValueError(f'{path} 未解析到预期的存储过程')
        for name, statement in statements:
            tables, peak = relations(statement)
            if len(tables) > 3 or peak >= 3:
                fingerprint = hashlib.sha256(statement.encode()).hexdigest()[:20]
                yield (domain, '读', path, name, '过程', len(tables), peak, ' '.join(tables), fingerprint)


def review(path):
    yield ('方案', '类型', '文件', '位置', '展开', '整句不同表数', '片段JOIN峰值', '涉及表', '语句指纹')
    yield from routine_overages()
    for line in path.read_text().splitlines():
        file, name, _, resolution, sql, fragment = line.split('\t', 5)
        tables, peak = combined_relations(sql, fragment)
        if len(tables) <= 3 and peak < 3:
            continue
        kind = '写入含联查' if re.search(r'^\s*(?:<script>\s*)?(?:UPDATE|INSERT|DELETE)\b', sql or fragment, re.I) else '读'
        fingerprint = hashlib.sha256((sql + '\n' + fragment).encode()).hexdigest()[:20]
        yield (group(tables, file, name), kind, file, name, resolution, len(tables), peak, ' '.join(tables), fingerprint)


def new_overages(baseline, observed):
    def identity(row):
        # JDBC 行号随 import 漂移。内容、调用方和重复次数必须一致。
        return row[2], re.sub(r'^行\d+$', 'JDBC', row[3]), row[-1]

    allowed = Counter(map(identity, baseline))
    added = []
    for row in observed:
        key = identity(row)
        if allowed[key] == 0:
            added.append(row)
        else:
            allowed[key] -= 1
    return added


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--strict', action='store_true', help='连同历史存量一起报错')
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    manifest = root / 'docs/technical/design/数据库设计/数据库v2/11-联查超限.tsv'
    with manifest.open() as stream:
        baseline = list(csv.reader(stream, delimiter='\t'))[1:]
    with tempfile.TemporaryDirectory() as scratch:
        tmp = Path(scratch)
        empty = tmp / 'columns.tsv'
        empty.touch()
        subprocess.run([sys.executable, str(root / 'scripts/check-mapper-schema.py'),
                        '--columns', str(empty), '--out', scratch], check=True, stdout=subprocess.DEVNULL)
        statements = tmp / 'statements.tsv'
        if not statements.stat().st_size:
            raise SystemExit('未扫描到 SQL，检查仓库工作树与后端模块')
        observed = list(review(statements))[1:]
    errors = observed if args.strict else new_overages(baseline, observed)
    for row in errors:
        print(f'{row[2]} {row[3]}  {row[7]}')
    print(f'三表上限检查，存量及候选 {len(observed)}，本次阻断 {len(errors)}')
    return int(bool(errors))


if __name__ == '__main__':
    sys.exit(main())
