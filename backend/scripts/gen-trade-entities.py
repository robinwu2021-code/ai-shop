#!/usr/bin/env python3
"""门店交易库（.61 n_trade_full）的实体与 Mapper 生成器（重构方案 M0，docs/technical/交易开发清单/40-重构方案.md）。

真源：docs/technical/design/schema/ddl/05-n_trade.sql（= n_trade_full，69 张）。
产物：backend/shop-store-mybatis/src/main/java/ai/neargo/shop/store/
    entity/<表驼峰>.java        一表一个实体，继承 BaseEntity（审计八列由基类承担），其余列全量映射
    mapper/<分组>Mappers.java   一表一个实体 Mapper；商品三组用 ProductTableMapper，其余用 TradeTableMapper
包根 ai.neargo.shop.store 不在现有任何扫描根之下：与旧实体（trade.entity.* 等）并存，按入口逐个切换（绞杀者），
旧代码删完后再按需挪回各业务域包（改本生成器的 PACKAGE 即可）。

    python3 backend/scripts/gen-trade-entities.py          # 生成
    python3 backend/scripts/gen-trade-entities.py --check  # 只核对产物是否最新（pre-push）

不要手改产物：表结构变了改设计 DDL（scripts/gen-retail-ddl.py）后重跑本脚本。
"""
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
DDL = os.path.join(ROOT, 'docs/technical/design/schema/ddl/05-n_trade.sql')
PACKAGE = 'ai.neargo.shop.store'
OUT = os.path.join(ROOT, 'backend/shop-store-mybatis/src/main/java', *PACKAGE.split('.'))

AUDIT = ['id', 'tenant_no', 'created_at', 'created_by', 'updated_at', 'updated_by', 'version', 'deleted']

# (表名正则, Mapper 集合类, 句柄标记, 分组说明)
GROUPS = [
    (r'^prd_(goods|goods_revision|sku|sku_barcode|standard_goods|category|bundle_group|bundle_choice|service_definition|fulfillment_requirement)$',
     'GoodsMappers', 'ProductTableMapper', '商品：类目、标准品、商品与修订、SKU 与条码、套餐、服务定义、交付要求'),
    (r'^prd_(store_category|store_catalog|catalog_item|catalog_item_sku|catalog_schedule|store_sku|stock_lock|sales_quota|sellable_rule)$',
     'CatalogMappers', 'ProductTableMapper', '门店目录与可售：门店分类、目录、条目、时段、门店 SKU、锁量、限量估清、可售规则'),
    (r'^prd_spec_', 'SpecMappers', 'ProductTableMapper', '规格库：维度、取值、使用范围'),
    (r'^prd_topic', 'TopicMappers', 'ProductTableMapper', '专题与运营位：专题、榜单、首页楼层，及其下的商品'),
    (r'^ord_(cart|cart_item|pay_group|store_order|item|item_component|business_day|offline_draft)$',
     'OrderMappers', 'TradeTableMapper', '购物车与订单：购物车、支付单、商家订单、订单行与组成、营业日、离线草稿'),
    (r'^ord_(pricing_definition|price_quote|price_quote_line|price_quote_allocation)$',
     'QuoteMappers', 'TradeTableMapper', '计价与报价：计价定义、报价、报价行、报价分摊'),
    (r'^ord_(payment|split_plan|split_share|payment_redemption_item|terminal_payment|terminal_refund)$',
     'PaymentMappers', 'TradeTableMapper', '收款与分摊：收款记录、外部凭证核销明细、分摊方案与份额、指定终端收款与退款尝试'),
    (r'^ord_(after_sale|after_sale_item|refund_obligation)$',
     'AfterSaleMappers', 'TradeTableMapper', '售后与退款：售后单、售后行、退款义务'),
    (r'^ord_(fulfillment|fulfillment_unit|execution)$',
     'FulfillmentMappers', 'TradeTableMapper', '履约与执行：履约单、履约单元、执行'),
    (r'^ord_(visit|visit_line|visit_attendee)$', 'VisitMappers', 'TradeTableMapper', '到店单：到店单、行归属、同行人'),
    (r'^ord_appointment', 'AppointmentMappers', 'TradeTableMapper', '预约单：预约、内容、修订、资源命令'),
    (r'^rsv_', 'BookingMappers', 'TradeTableMapper', '预约资源：资源、班表、服务资格、时段容量、占用与单元、分段'),
    (r'^chn_', 'ChannelMappers', 'TradeTableMapper', '渠道：连接、资源映射、同步范围、账号、渠道订单'),
    (r'^cmt_', 'CommunityMappers', 'TradeTableMapper', '社区团购：自提点、团期、到货批次'),
    (r'^rfq_', 'RfqMappers', 'TradeTableMapper', '求购报价：求购、意向、报价、报价修订'),
    # 打印事实与业务同事务冻结（Pocket《05-打印模块需求与设计》D6/F，2026-12-08）
    (r'^biz_print_fact$', 'PrintFactMappers', 'TradeTableMapper', '营业日与凭证：打印事实'),
]
PREFIXES = ('ord_', 'prd_', 'rsv_', 'chn_', 'cmt_', 'rfq_', 'biz_')

MYSQL_RESERVED = set('''
accessible add all alter analyze and as asc asensitive before between bigint binary blob both by call cascade case change char
character check collate column condition constraint continue convert create cross cube cume_dist current_date current_time
current_timestamp current_user cursor database databases day_hour day_microsecond day_minute day_second dec decimal declare default
delayed delete dense_rank desc describe deterministic distinct distinctrow div double drop dual each else elseif empty enclosed
escaped except exists exit explain false fetch first_value float float4 float8 for force foreign from fulltext function generated
get grant group grouping groups having high_priority hour_microsecond hour_minute hour_second if ignore in index infile inner inout
insensitive insert int int1 int2 int3 int4 int8 integer intersect interval into is iterate join json_table key keys kill lag
last_value lateral lead leading leave left like limit linear lines load localtime localtimestamp lock long longblob longtext loop
low_priority match maxvalue mediumblob mediumint mediumtext middleint minute_microsecond minute_second mod modifies natural not
no_write_to_binlog nth_value ntile null numeric of on optimize option optionally or order out outer outfile over partition
percent_rank precision primary procedure purge range rank read reads read_write real recursive references regexp release rename
repeat replace require resignal restrict return revoke right rlike row row_number rows schema schemas second_microsecond select
sensitive separator set show signal smallint spatial specific sql sqlexception sqlstate sqlwarning ssl starting stored
straight_join system table terminated then tinyblob tinyint tinytext to trailing trigger true undo union unique unlock unsigned
update usage use using utc_date utc_time utc_timestamp values varbinary varchar varcharacter varying virtual when where while
window with write xor year_month zerofill'''.split())
# 字段更新策略（旧实体上的约定，换生成实体时不能丢）：
# NEVER  —— 只由专门的写法维护，整行 updateById 不回写读出时的旧值；
# ALWAYS —— 契约允许「清空」，updateById 默认跳过 null 会让删掉的值自己回来。
FIELD_STRATEGY = {
    ('prd_goods', 'duration_min'): ('NEVER', '只由服务定义发布镜像写入，整行更新不回写'),
    # 门店库存的数量只由 StockPort 的实现写（TDD-商品域对数量只读）
    **{key: ('NEVER', '只由库存端口写，整行更新不回写')
       for key in (('prd_sku', 'sold_count'), ('prd_store_sku', 'sellable_qty'), ('prd_store_sku', 'locked_qty'))},
    **{('prd_sku', c): ('ALWAYS', '允许清空：置 null 也要写进库')
       for c in ('barcode', 'merchant_sku_code', 'sale_unit', 'origin_price', 'cost_price', 'nominal_gram')},
}

JAVA_KEYWORDS = set('''abstract assert boolean break byte case catch char class const continue default do double else enum extends
final finally float for goto if implements import instanceof int interface long native new package private protected public return
short static strictfp super switch synchronized this throw throws transient try void volatile while record var yield'''.split())

TYPE_MAP = [
    (r'^(bigint)', 'Long', None), (r'^(int|integer|smallint|mediumint|tinyint)', 'Integer', None),
    (r'^(decimal|numeric)', 'BigDecimal', 'java.math.BigDecimal'),
    (r'^(datetime|timestamp)', 'LocalDateTime', 'java.time.LocalDateTime'), (r'^date$', 'LocalDate', 'java.time.LocalDate'),
    (r'^time$', 'LocalTime', 'java.time.LocalTime'), (r'^(double|float)', 'Double', None),
    (r'^(varbinary|binary|blob|longblob|mediumblob)', 'byte[]', None),
    (r'^(varchar|char|text|longtext|mediumtext|tinytext|json|enum|set)', 'String', None),
]


def camel(s, upper=False):
    parts = s.split('_')
    out = parts[0] + ''.join(p.capitalize() for p in parts[1:])
    return out[0].upper() + out[1:] if upper else out


def java_doc(text):
    return text.replace('*/', '*&#47;').replace('@', '{@literal @}')


def parse():
    ddl = open(DDL, encoding='utf-8').read()
    tables = []
    for m in re.finditer(r"CREATE TABLE `(\w+)` \((.*?)\n\)[^;]*?COMMENT='([^']*)';", ddl, re.S):
        cols = []
        for line in m.group(2).split('\n'):
            cm = re.match(r"\s*`(\w+)`\s+([a-z]+)(?:\(([^)]*)\))?(.*?)(?:,)?$", line)
            if not cm:
                continue
            name, typ, rest = cm.group(1), cm.group(2), cm.group(4)
            comment = re.search(r"COMMENT '((?:[^'\\]|\\.)*)'", rest)
            cols.append({'name': name, 'type': typ, 'generated': 'GENERATED ALWAYS' in rest,
                         'comment': comment.group(1) if comment else ''})
        tables.append((m.group(1), cols, m.group(3)))
    return tables


def group_of(table):
    for pat, coll, marker, desc in GROUPS:
        if re.match(pat, table):
            return coll, marker, desc
    raise SystemExit('no group for ' + table)


def entity_source(table, cols, comment):
    imports = {'ai.neargo.shop.common.BaseEntity', 'com.baomidou.mybatisplus.annotation.TableName', 'lombok.Getter', 'lombok.Setter'}
    missing = [a for a in AUDIT if a not in {c['name'] for c in cols}]
    if missing:
        raise SystemExit(f'{table} 缺审计列 {missing}：先补设计 DDL（gen-retail-ddl.py ensure_audit）')
    fields = []
    for c in cols:
        if c['name'] in AUDIT:
            continue
        jtype = next((t for pat, t, imp in TYPE_MAP if re.match(pat, c['type'])), None)
        if jtype is None:
            raise SystemExit(f'{table}.{c["name"]}: 未知类型 {c["type"]}')
        imp = next((i for pat, t, i in TYPE_MAP if re.match(pat, c['type'])), None)
        if imp:
            imports.add(imp)
        fname = camel(c['name'])
        if fname in JAVA_KEYWORDS:
            fname += 'Value'
        anns = []
        need_name = c['name'] in MYSQL_RESERVED or camel(c['name']) != fname
        strategy = FIELD_STRATEGY.get((table, c['name']))
        if c['generated'] or need_name or strategy:
            imports.add('com.baomidou.mybatisplus.annotation.TableField')
            args = []
            if need_name:
                args.append('value = "`%s`"' % c['name'] if c['name'] in MYSQL_RESERVED else 'value = "%s"' % c['name'])
            if c['generated']:
                imports.add('com.baomidou.mybatisplus.annotation.FieldStrategy')
                args += ['insertStrategy = FieldStrategy.NEVER', 'updateStrategy = FieldStrategy.NEVER']
            elif strategy:
                imports.add('com.baomidou.mybatisplus.annotation.FieldStrategy')
                args.append('updateStrategy = FieldStrategy.%s' % strategy[0])
            anns.append('@TableField(%s)' % ', '.join(args))
        doc = java_doc(c['comment']) + ('（生成列，只读）' if c['generated'] else '') \
            + ('（%s）' % strategy[1] if strategy and not c['generated'] else '')
        fields.append((doc, anns, jtype, fname))
    cls = camel(table, True)
    out = ['package %s.entity;' % PACKAGE, '']
    out += ['import %s;' % i for i in sorted(imports)]
    out += ['', '/**', ' * %s' % java_doc(comment), ' *',
            ' * <p>表 {@code %s}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。' % table,
            ' */', '@Getter', '@Setter', '@TableName("%s")' % table, 'public class %s extends BaseEntity {' % cls]
    for doc, anns, jtype, fname in fields:
        out += ['', '    /** %s */' % doc] + ['    ' + a for a in anns] + ['    private %s %s;' % (jtype, fname)]
    out += ['}', '']
    return cls, '\n'.join(out)


def mapper_source(coll, marker, desc, members):
    out = ['package %s.mapper;' % PACKAGE, '',
           'import ai.neargo.shop.common.config.%s;' % marker]
    out += ['import %s.entity.%s;' % (PACKAGE, cls) for _, cls, _ in members]
    out += ['', '/**', ' * %s。' % desc, ' *',
            ' * <p>一表一个实体 Mapper，句柄标记 {@link %s}（.81 指向 n_trade_full）。' % marker,
            ' * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。',
            ' */', 'public final class %s {' % coll, '', '    private %s() {' % coll, '    }']
    for table, cls, obj in members:
        out += ['', '    /** {@code %s} */' % table, '    public interface %sMapper extends %s<%s> {' % (obj, marker, cls), '    }']
    out += ['}', '']
    return '\n'.join(out)


def build():
    files = {}
    groups = {}
    for table, cols, comment in parse():
        cls, src = entity_source(table, cols, comment)
        files['entity/%s.java' % cls] = src
        coll, marker, desc = group_of(table)
        prefix = next(p for p in PREFIXES if table.startswith(p))
        groups.setdefault((coll, marker, desc), []).append((table, cls, camel(table[len(prefix):], True)))
    for (coll, marker, desc), members in groups.items():
        files['mapper/%s.java' % coll] = mapper_source(coll, marker, desc, members)
    return files


def main():
    files = build()
    check = '--check' in sys.argv
    stale = []
    existing = set()
    for sub in ('entity', 'mapper'):
        d = os.path.join(OUT, sub)
        if os.path.isdir(d):
            existing |= {'%s/%s' % (sub, f) for f in os.listdir(d) if f.endswith('.java')}
    for rel, src in files.items():
        p = os.path.join(OUT, rel)
        old = open(p, encoding='utf-8').read() if os.path.exists(p) else None
        if old != src:
            stale.append(rel)
            if not check:
                os.makedirs(os.path.dirname(p), exist_ok=True)
                open(p, 'w', encoding='utf-8').write(src)
    extra = sorted(existing - set(files))
    if check:
        if stale or extra:
            raise SystemExit('✗ 门店交易库实体/Mapper 与设计 DDL 不一致：%s' % ', '.join(stale + ['多余 ' + e for e in extra]))
        print('✓ 门店交易库实体/Mapper 与设计 DDL 一致（%d 个文件）' % len(files))
        return
    for e in extra:
        os.remove(os.path.join(OUT, e))
    print('生成 %d 个文件（实体 %d、Mapper 集合 %d）%s' % (
        len(files), sum(1 for f in files if f.startswith('entity/')), sum(1 for f in files if f.startswith('mapper/')),
        '；变化 %d' % len(stale) if stale else ''))


if __name__ == '__main__':
    main()
