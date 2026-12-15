#!/usr/bin/env python3
"""交易库 Mapper 清单（重写方案 M0 的设计输入）与 Service → Mapper 依赖。

读 docs/technical/design/schema/ddl/05-n_trade.sql（= .61 n_trade_full），按包规划给出每张表的
实体类、继承的基类、Mapper、句柄标记、唯一键与状态列；再用交易开发清单的现状数据
（04-Service/services.tsv、05-Mapper/mappers.tsv、30-清理/review.tsv）整理：
  1) 目标服务 → Mapper（重写后各能力服务直接依赖哪些 Mapper）；
  2) 现有服务 → 目标 Mapper（迁移依赖：现在碰哪些表，重写后要改用哪些 Mapper）。

    python3 backend/scripts/gen-trade-mapper-list.py          # 生成到 docs/technical/交易开发清单/41-Mapper清单/
    python3 backend/scripts/gen-trade-mapper-list.py --check
"""
import csv
import os
import re
import sys
from collections import defaultdict

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
DDL = os.path.join(ROOT, 'docs/technical/design/schema/ddl/05-n_trade.sql')
INV = os.path.join(ROOT, 'docs/technical/交易开发清单')
OUT = os.path.join(INV, '41-Mapper清单')
P = 'ai.neargo.shop.'

AUDIT = ['id', 'tenant_no', 'created_at', 'created_by', 'updated_at', 'updated_by', 'version', 'deleted']

# 包规划：(表名前缀或正则, 分组, 实体包, Mapper 集合类, 句柄标记, 扫描是否已覆盖)
LAYOUT = [
    (r'^prd_(goods|goods_revision|sku|sku_barcode|standard_goods|category|bundle_group|bundle_choice|service_definition|fulfillment_requirement)$',
     '商品', 'product.entity', 'product.mapper.GoodsMappers', 'ProductTableMapper', True),
    (r'^prd_(store_category|store_catalog|catalog_item|catalog_item_sku|catalog_schedule|store_sku|stock_lock|sales_quota|sellable_rule)$',
     '门店目录与可售', 'product.entity', 'product.mapper.CatalogMappers', 'ProductTableMapper', True),
    (r'^prd_spec_', '规格库', 'product.entity', 'product.mapper.SpecMappers', 'ProductTableMapper', True),
    (r'^ord_(cart|cart_item|pay_group|store_order|item|item_component|business_day|offline_draft)$',
     '购物车与订单', 'trade.entity', 'trade.mapper.OrderMappers', 'TradeTableMapper', True),
    (r'^ord_(pricing_definition|price_quote|price_quote_line|price_quote_allocation)$',
     '计价与报价', 'trade.entity', 'trade.mapper.QuoteMappers', 'TradeTableMapper', True),
    (r'^ord_(payment|split_plan|split_share|payment_redemption_item)$',
     '收款与分摊', 'trade.entity', 'trade.mapper.PaymentMappers', 'TradeTableMapper', True),
    # 门店收银指定终端刷卡（P3）：收款尝试与退款申请；实体在门店交易包，PaymentMappers 是 store 侧的同名集合类
    (r'^ord_terminal_(payment|refund)$',
     '终端刷卡收退款', 'store.entity', 'store.mapper.PaymentMappers', 'TradeTableMapper', True),
    (r'^ord_(after_sale|after_sale_item|refund_obligation)$',
     '售后与退款', 'trade.entity', 'trade.mapper.AfterSaleMappers', 'TradeTableMapper', True),
    (r'^ord_(fulfillment|fulfillment_unit|execution)$',
     '履约与执行', 'trade.entity', 'trade.mapper.FulfillmentMappers', 'TradeTableMapper', True),
    (r'^ord_(visit|visit_line|visit_attendee)$',
     '到店单', 'trade.entity', 'trade.mapper.VisitMappers', 'TradeTableMapper', True),
    (r'^ord_appointment', '预约单', 'trade.entity', 'trade.mapper.AppointmentMappers', 'TradeTableMapper', True),
    (r'^rsv_', '预约资源', 'merchant.booking.entity', 'merchant.booking.mapper.BookingMappers', 'TradeTableMapper', True),
    (r'^biz_print_fact$', '列印事实', 'store.entity', 'store.mapper.PrintFactMappers', 'TradeTableMapper', True),
    (r'^chn_', '渠道', 'commerce.entity', 'commerce.mapper.ChannelMappers', 'TradeTableMapper', False),
    (r'^cmt_', '社区团购', 'community.entity', 'community.mapper.CommunityMappers', 'TradeTableMapper', False),
    (r'^rfq_', '求购报价', 'marketing.group.entity', 'marketing.group.mapper.RfqMappers', 'TradeTableMapper', False),
]

# 重写后的目标服务（交易开发清单 §3）→ 直接依赖的 Mapper（表）
TARGET_SERVICES = [
    ('P1', 'product.service.impl.GoodsServiceImpl', '商品读写、提交审核、修订', ['prd_goods', 'prd_goods_revision', 'prd_sku', 'prd_sku_barcode', 'prd_bundle_group', 'prd_bundle_choice', 'prd_service_definition', 'prd_fulfillment_requirement']),
    ('P1', 'product.service.impl.CategoryServiceImpl', '平台类目、标准品', ['prd_category', 'prd_standard_goods']),
    ('P1', 'product.service.impl.SpecLibraryServiceImpl', '规格库', ['prd_spec_dim', 'prd_spec_value', 'prd_spec_usage']),
    ('P1', 'product.service.impl.StoreCatalogServiceImpl', '门店分类、目录、上下架、门店价', ['prd_store_category', 'prd_store_catalog', 'prd_catalog_item', 'prd_catalog_item_sku', 'prd_catalog_schedule', 'prd_store_sku']),
    ('P1', 'product.service.impl.SellableServiceImpl', '可售量、锁量、限量估清', ['prd_store_sku', 'prd_stock_lock', 'prd_sales_quota', 'prd_sellable_rule']),
    ('T1', 'trade.service.impl.CartServiceImpl', '购物车', ['ord_cart', 'ord_cart_item']),
    ('T0', 'trade.service.impl.PricingDefinitionServiceImpl', '计价定义（模板、门店配置、费用、运费、改价权限）', ['ord_pricing_definition']),
    ('T0', 'trade.service.impl.PriceQuoteServiceImpl', '报价唯一存取：存、取、取代、确认、消费', ['ord_price_quote', 'ord_price_quote_line', 'ord_price_quote_allocation']),
    ('T1', 'trade.service.impl.OrderPlacementServiceImpl', '统一开单（经 OrderLineAssembler 组装行）', ['ord_pay_group', 'ord_store_order', 'ord_item', 'ord_item_component', 'ord_business_day']),
    ('T1', 'trade.service.impl.OfflineDraftServiceImpl', '离线草稿转正', ['ord_offline_draft']),
    ('T7', 'trade.service.impl.OrderStateServiceImpl', '主单/子单状态迁移唯一入口（经 OrderMachine）', ['ord_pay_group', 'ord_store_order']),
    ('T1', 'trade.service.impl.OrderQueryServiceImpl', '订单读（列表、详情）', ['ord_pay_group', 'ord_store_order', 'ord_item', 'ord_item_component']),
    ('T2', 'trade.service.impl.PaymentServiceImpl', '收款：发起、回执、线下确认、结清、冲正', ['ord_payment', 'ord_payment_redemption_item']),
    ('T2', 'trade.service.impl.SplitPaymentServiceImpl', '分摊（AA）', ['ord_split_plan', 'ord_split_share']),
    ('T4', 'trade.service.impl.AfterSaleApplyServiceImpl', '售后申请与审核', ['ord_after_sale', 'ord_after_sale_item']),
    ('T4', 'trade.service.impl.RefundExecutionServiceImpl', '退款义务执行与重试', ['ord_refund_obligation', 'ord_after_sale']),
    ('T3', 'trade.service.impl.FulfillmentServiceImpl', '履约单与单元：发货、自提、堂食、服务', ['ord_fulfillment', 'ord_fulfillment_unit']),
    ('T3', 'trade.service.impl.ExecutionServiceImpl', '执行记录（谁何时做了哪一份）', ['ord_execution', 'ord_fulfillment_unit']),
    ('T6', 'trade.service.impl.VisitServiceImpl', '到店单：开台/接待、并台拆台、冻结、结清', ['ord_visit', 'ord_visit_line', 'ord_visit_attendee']),
    ('P3', 'trade.service.impl.StoreTerminalPaymentServiceImpl', '门店单指定终端收款：发起、结果入账、补偿', ['ord_terminal_payment']),
    ('P3', 'trade.service.impl.StoreTerminalRefundServiceImpl', '终端退款申请：预建、回查入账、补偿', ['ord_terminal_refund', 'ord_terminal_payment']),
    ('T8', 'trade.order.printing.service.impl.OrderPrintFactServiceImpl', '订单列印事实：冻结、读回、执行守卫', ['biz_print_fact']),
    ('T8', 'trade.order.printing.service.impl.BusinessPrintFactServiceImpl', '退款 / 储值列印事实', ['biz_print_fact']),
    # 预约单与资源预约（原 T6 AppointmentServiceImpl、R5 两行）已按 ADR-068 修订三移到行业库、归美业，不在交易库清单里
    ('R6', 'commerce.service.impl.ChannelConnectionServiceImpl', '渠道账号、连接、映射、同步范围', ['chn_account', 'chn_connection', 'chn_resource_mapping', 'chn_catalog_scope']),
    ('R6', 'commerce.service.impl.ChannelOrderServiceImpl', '渠道订单导入与履约同步', ['chn_order']),
    ('R6', 'community.service.impl.CommunityGroupServiceImpl', '社区团购：自提点、团期、到货批次', ['cmt_pickup_point', 'cmt_period', 'cmt_arrival_batch']),
    ('R6', 'marketing.group.service.impl.RfqServiceImpl', '求购与报价', ['rfq_request', 'rfq_request_interest', 'rfq_quote']),
]


def camel(t):
    return ''.join(x.capitalize() for x in t.split('_'))


def load_ddl():
    ddl = open(DDL, encoding='utf-8').read()
    out = {}
    for m in re.finditer(r"CREATE TABLE `(\w+)` \((.*?)\) ENGINE=[^;]*?COMMENT='([^']*)';", ddl, re.S):
        body = m.group(2)
        cols = re.findall(r"^\s*`(\w+)`\s+([a-z]+(?:\(\d+(?:,\d+)?\))?)", body, re.M)
        uks = [(n, c.replace('`', '').replace(' ', '')) for n, c in re.findall(r'UNIQUE KEY `(\w+)` \(([^)]*)\)', body)]
        status = [c for c, t in cols if c == 'status' or c.endswith('_status')]
        js = [c for c, t in cols if t.startswith('json')]
        out[m.group(1)] = {'cols': [c for c, _ in cols], 'uks': uks, 'status': status, 'json': js, 'comment': m.group(3)}
    return out


def tsv(path):
    return list(csv.reader(open(path, encoding='utf-8'), delimiter='\t')) if os.path.exists(path) else []


def main():
    tables = load_ddl()
    # 现状
    target_map = {r[0]: r for r in tsv(os.path.join(INV, '05-Mapper/target-mappers.tsv'))[1:]}
    mapper_rows = tsv(os.path.join(INV, '05-Mapper/mappers.tsv'))[1:]
    review = {r[0]: r for r in tsv(os.path.join(INV, '30-清理/review.tsv'))[1:]}
    services = tsv(os.path.join(INV, '04-Service/services.tsv'))[1:]
    mapper_tables = defaultdict(set)  # simple name -> tables
    for r in mapper_rows:
        mapper_tables[r[0].split('.')[-1]] |= set(filter(None, r[5].split(',')))

    out = {}
    # ---------------------------------------------------------------- 1 Mapper 清单
    plan_of = {}
    for pl, svc, _, tbs in TARGET_SERVICES:
        for t in tbs:
            plan_of.setdefault(t, pl)
    rows = [['分组', '表', '实体类', '实体基类', 'Mapper', 'Mapper 继承', '句柄（.81 库）', '业务列数', '唯一键', '状态列', 'JSON 列',
             '现有实体/Mapper', '现有处置', '方案', '用途']]
    mapper_of = {}
    missing_audit = []
    for t in sorted(tables, key=lambda x: (next(i for i, l in enumerate(LAYOUT) if re.match(l[0], x)), x)):
        g, epkg, coll, marker, scanned = next((l[1], l[2], l[3], l[4], l[5]) for l in LAYOUT if re.match(l[0], t))
        info = tables[t]
        lack = [c for c in AUDIT if c not in info['cols']]
        base = 'BaseEntity' if not lack else f'BaseEntity（缺 {",".join(lack)}，需定制）'
        if lack:
            missing_audit.append((t, lack))
        prefix = {'ord_': 'ord_', 'prd_': 'prd_', 'rsv_': 'rsv_', 'chn_': 'chn_', 'cmt_': 'cmt_', 'rfq_': 'rfq_', 'biz_': 'biz_'}[t[:4]]
        obj = camel(t[len(prefix):])
        entity = f'{epkg}.{camel(t)}'
        mapper = f'{coll}.{obj}Mapper'
        mapper_of[t] = mapper
        cur = target_map.get(t)
        state = cur[7] if cur else ''
        disp = ('已完成' if state.startswith('已完成') else '新建' if state.startswith('待建') else '移到基座并替换' if '行业插件' in state
                else '替换（收为一个）' if '共表' in state else '替换为生成版' if state else '新建')
        rows.append([g, t, P + entity, base, P + mapper, f'{marker}<{camel(t)}> → BaseMapper<{camel(t)}>',
                     f'{"product" if marker == "ProductTableMapper" else "trade"}（n_trade_full）' + ('' if scanned else '；需登记扫描'),
                     len([c for c in info['cols'] if c not in AUDIT]), '；'.join(f'{n}({c})' for n, c in info['uks']),
                     ','.join(info['status']), ','.join(info['json']), (cur[2] if cur else ''), disp, plan_of.get(t, ''), info['comment'][:50]])
    out['mappers.tsv'] = rows

    # ---------------------------------------------------------------- 2 目标服务 → Mapper
    rows = [['方案', '目标服务', '职责', '依赖 Mapper', '表']]
    for pl, svc, duty, tbs in TARGET_SERVICES:
        rows.append([pl, P + svc, duty, ' '.join(mapper_of[t].split('.')[-2] + '.' + mapper_of[t].split('.')[-1] for t in tbs), ','.join(tbs)])
    out['target-service-mapper.tsv'] = rows
    covered = {t for _, _, _, tbs in TARGET_SERVICES for t in tbs}

    # ---------------------------------------------------------------- 3 现有服务 → 目标 Mapper（迁移依赖）
    def target_of(tb):
        if tb in tables:
            return tb, '设计表'
        r = review.get(tb)
        if not r:
            return None, ''
        if r[4] in tables:
            return r[4], '并入'
        return None, r[1][:1] + ' ' + (r[3] or r[2][:20])

    rows = [['现有服务', '模块', '行业', '行数', '直接 Mapper', '碰的表', '重写后依赖的目标 Mapper', '来自旧表（并入）', '移出交易库的表', '方案']]
    per_mapper = defaultdict(set)
    for s in services:
        direct = s[6].split()
        tbs = set()
        for m in direct:
            tbs |= mapper_tables.get(m, set())
        trade_tbs = {t for t in tbs if t in tables or t in review}
        if not trade_tbs:
            continue
        tgt, merged, moved = set(), [], []
        for t in sorted(trade_tbs):
            tt, how = target_of(t)
            if tt:
                tgt.add(tt)
                if how == '并入':
                    merged.append(f'{t}→{tt}')
            else:
                moved.append(f'{t}（{how}）')
        for tt in tgt:
            per_mapper[tt].add(s[0])
        rows.append([s[0], s[2], s[3], s[4], ' '.join(direct), ','.join(sorted(trade_tbs)),
                     ' '.join(sorted('.'.join(mapper_of[t].split('.')[-2:]) for t in tgt)), '；'.join(merged), '；'.join(moved), s[8]])
    rows[1:] = sorted(rows[1:], key=lambda r: (-len(r[6].split()), r[0]))
    out['service-migration.tsv'] = rows

    # ---------------------------------------------------------------- README
    mrows = out['mappers.tsv'][1:]
    by_group = defaultdict(list)
    for r in mrows:
        by_group[r[0]].append(r)
    disp_count = defaultdict(int)
    for r in mrows:
        disp_count[r[12]] += 1
    srows = out['service-migration.tsv'][1:]
    md = ['# 41 Mapper 清单（重写方案 M0）与 Service → Mapper 依赖', '',
          '> 生成：`python3 backend/scripts/gen-trade-mapper-list.py`；输入：`05-n_trade.sql`（= .61 `n_trade_full`）与交易开发清单现状数据。方案见 [40-重构方案](../40-重构方案.md)。', '',
          '## 1 继承结构', '', '```',
          '实体：  <表驼峰>  extends  ai.neargo.shop.common.BaseEntity',
          '        BaseEntity = id(@TableId AUTO) · tenantNo · createdAt/By(@TableField INSERT 自动填) · updatedAt/By(INSERT_UPDATE) · version(@Version 乐观锁) · deleted(@TableLogic 逻辑删)',
          'Mapper：<集合>.<对象>Mapper  extends  TradeTableMapper<实体> | ProductTableMapper<实体>  extends  com.baomidou.mybatisplus.core.mapper.BaseMapper<实体>',
          '        句柄标记决定数据源：TradeTableMapper → tradeSqlSessionFactory；ProductTableMapper → productSqlSessionFactory（.81 都是 n_trade_full）',
          '跨表读：<集合>.<名>Mapper  extends  TradeSqlMapper（只写 @Select，只联 n_trade_full 内的表；由 TradeMapperPrepareNativeTest 预编译验证）',
          '```', '',
          f'- 69 张表全部带齐 8 个审计列（`{"`、`".join(AUDIT)}`），统一继承 `BaseEntity`；' + (f'例外 {len(missing_audit)} 张：' + '；'.join(f'`{t}` 缺 {",".join(l)}' for t, l in missing_audit) if missing_audit else '无例外。'),
          ('- **缺审计列的表不能直接继承 `BaseEntity`**（MyBatis-Plus 会按基类字段拼列，缺列即报错）。两种处理：① 改 DDL 补齐（设计约定每表都有审计四列 + 乐观锁 + 逻辑删，这几张属 DDL 缺陷，改 .61 需批准）；② 这几张实体不继承 `BaseEntity`，按实有列声明字段。建议 ①。' if missing_audit else ''),
          '- 一表一个实体 Mapper；集合类按子域分（`OrderMappers`、`QuoteMappers`…），集合内去掉表前缀（规范 §七）。',
          '- 不在 MapperScan 现有扫描包里的三组（渠道 `commerce.mapper`、社区团购 `community.mapper`、求购 `marketing.group.mapper`）要在 `ModuleMapperScanConfig` 的交易扫描里登记。', '',
          '## 2 Mapper 清单（69）', '',
          '处置：' + '；'.join(f'{k} {v}' for k, v in sorted(disp_count.items())) + '。明细（实体全名、继承、唯一键、状态列、JSON 列、现有类）：[mappers.tsv](mappers.tsv)。', '']
    for g, rs in by_group.items():
        md += [f'### {g}（{len(rs)}）', '', '| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |', '|---|---|---|---|---:|---|---|']
        for r in rs:
            uk = r[8].split('；')[0].split('(')[0] + (f' 等 {len(r[8].split("；"))} 个' if '；' in r[8] else '') if r[8] else '—'
            md.append(f"| `{r[1]}` | `{r[2].split('.')[-1]}` | `{'.'.join(r[4].split('.')[-2:])}` | {r[6].split('（')[0]} | {r[7]} | {uk} | {r[12]} |")
        md.append('')
    md += ['## 3 目标服务 → Mapper', '', '重写后每个能力服务只直接依赖本组 Mapper；跨组经服务或端口调用。明细：[target-service-mapper.tsv](target-service-mapper.tsv)。', '',
           '| 方案 | 目标服务 | 职责 | 依赖 Mapper |', '|---|---|---|---|']
    for r in out['target-service-mapper.tsv'][1:]:
        md.append(f"| {r[0]} | `{r[1].replace(P, '')}` | {r[2]} | {r[3]} |")
    nc = sorted(set(tables) - covered)
    md += ['', f'69 张表中由目标服务覆盖 {len(covered)} 张' + (f'；未覆盖：{", ".join(nc)}' if nc else '，全部覆盖') + '。', '',
           '## 4 现有服务 → 目标 Mapper（迁移依赖）', '',
           f'现有服务里直接碰交易表的 {len(srows)} 个；重写时它们要改用的目标 Mapper 与要搬走的旧表见 [service-migration.tsv](service-migration.tsv)。按目标 Mapper 看（被多少个现有服务依赖，即迁移面）：', '',
           '| 目标 Mapper | 表 | 依赖它的现有服务数 | 其中最大的 |', '|---|---|---:|---|']
    lines_of = {s[0]: int(s[4]) for s in services}
    for t, svcs in sorted(per_mapper.items(), key=lambda x: (-len(x[1]), x[0])):
        top = sorted(svcs, key=lambda x: (-lines_of.get(x, 0), x))[:3]
        md.append(f"| `{'.'.join(mapper_of[t].split('.')[-2:])}` | `{t}` | {len(svcs)} | {'、'.join('`' + x.split('.')[-1] + '`(' + str(lines_of.get(x, 0)) + ')' for x in top)} |")
    unused = sorted(set(tables) - set(per_mapper))
    md += ['', f'没有现有服务碰的设计表 {len(unused)} 张（重写后由目标服务新建使用）：{", ".join(unused)}。', '',
           '**改动最大的现有服务**（重写后要依赖的目标 Mapper 最多）', '', '| 现有服务 | 行数 | 目标 Mapper 数 | 并入的旧表数 | 移出的表数 |', '|---|---:|---:|---:|---:|']
    for r in srows[:15]:
        md.append(f"| `{r[0]}` | {r[3]} | {len(r[6].split())} | {len(r[7].split('；')) if r[7] else 0} | {len(r[8].split('；')) if r[8] else 0} |")
    out['README.md'] = md
    return out


def render(out):
    files = {}
    for k, v in out.items():
        files[k] = ('\n'.join('\t'.join(str(c).replace('\t', ' ') for c in r) for r in v) if k.endswith('.tsv') else '\n'.join(v)) + '\n'
    return files


if __name__ == '__main__':
    check = '--check' in sys.argv
    files = render(main())
    diff = []
    for k, c in files.items():
        p = os.path.join(OUT, k)
        old = open(p, encoding='utf-8').read() if os.path.exists(p) else None
        if old != c:
            diff.append(k)
            if not check:
                os.makedirs(OUT, exist_ok=True)
                open(p, 'w', encoding='utf-8').write(c)
    if check:
        print('✗ 不一致：' + ', '.join(diff) if diff else '✓ 一致')
        sys.exit(1 if diff else 0)
    print(f'wrote {len(files)} files' + (f' (changed: {", ".join(diff)})' if diff else ''))
