"""联查预算。保留动态 SQL 里能看见的表名，不能用未展开作为合规证据。"""
import re
from pathlib import Path

# 严格口径覆盖子查询与写入目标。自联用别名次数另报，不把多个 SELECT 分支当成一个 JOIN。
RELATION = re.compile(r'\b(FROM|JOIN|UPDATE|INTO)\s+(?:`?\w+`?\.)?`?([a-z][a-z0-9]*_\w+)', re.I)


def relations(sql):
    sql = re.sub(r"'(?:''|[^'])*'|/\*.*?\*/|-- [^\n]*", " ", sql, flags=re.S)
    tables = list(dict.fromkeys(t.lower() for _, t in RELATION.findall(sql)))
    blocks = re.split(r'\b(?:SELECT|UNION|UPDATE)\b', sql, flags=re.I)
    peak = max((sum(op.upper() == 'JOIN' for op, _ in RELATION.findall(b)) for b in blocks), default=0)
    return tables, peak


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


def review(path):
    yield ('方案', '类型', '文件', '位置', '展开', '整句不同表数', '片段JOIN峰值', '涉及表')
    for line in path.read_text().splitlines():
        file, name, _, resolution, sql = line.split('\t', 4)
        tables, peak = relations(sql)
        if len(tables) <= 3 and peak < 3:
            continue
        kind = '写入含联查' if re.search(r'^\s*(?:<script>\s*)?(?:UPDATE|INSERT|DELETE)\b', sql, re.I) else '读'
        yield (group(tables, file, name), kind, file, name, resolution, len(tables), peak, ' '.join(tables))
