#!/usr/bin/env python3
"""号码前缀注册表闸门（22 号 D1 §2.5）：前缀全局唯一、格式合法，单据号服务（DocumentType）的前缀都已登记。

    python3 scripts/check-number-prefixes.py          # 校验，不通过退出码 1
注册表：backend/shop-base/src/main/resources/numbering/prefix-registry.tsv（三端共用）。
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REG = ROOT / 'backend/shop-base/src/main/resources/numbering/prefix-registry.tsv'
DOC_TYPE = ROOT / 'backend/shop-base/src/main/java/ai/neargo/shop/numbering/DocumentType.java'

errors = []
seen = {}
for n, raw in enumerate(REG.read_text(encoding='utf-8').splitlines(), 1):
    line = raw.strip()
    if not line or line.startswith('#'):
        continue
    cols = raw.split('\t')
    if len(cols) != 6:
        errors.append(f'第 {n} 行应有 6 列（Tab 分隔）')
        continue
    prefix, system, fmt, step, offline, _ = [c.strip() for c in cols]
    if not re.fullmatch(r'[A-Z]{1,3}', prefix):
        errors.append(f'第 {n} 行前缀不合法：{prefix}')
    if fmt not in ('SEQ6', 'LEGACY', 'PLANNED', 'RESERVED'):
        errors.append(f'第 {n} 行 format 只能是 SEQ6 / LEGACY / PLANNED / RESERVED')
    if not step.isdigit() or not 1 <= int(step) <= 1000:
        errors.append(f'第 {n} 行 step 须在 1..1000')
    if offline not in ('Y', 'N') or (offline == 'Y' and fmt != 'SEQ6'):
        errors.append(f'第 {n} 行 offline 只能是 Y / N，且 Y 只给 SEQ6')
    if prefix in seen:
        errors.append(f'前缀重复：{prefix}（第 {seen[prefix]} 行与第 {n} 行）')
    seen.setdefault(prefix, n)

for prefix in re.findall(r'[A-Z_]+\("([A-Z]{2,3})",\s*DocumentOwner', DOC_TYPE.read_text(encoding='utf-8')):
    if prefix not in seen:
        errors.append(f'DocumentType 前缀 {prefix} 没在注册表登记')

if errors:
    print('号码前缀注册表不通过（' + str(REG.relative_to(ROOT)) + '）：')
    for e in errors:
        print('  ' + e)
    sys.exit(1)
print(f'✓ 号码前缀注册表 {len(seen)} 个前缀，无重复')
