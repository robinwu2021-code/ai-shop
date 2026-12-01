#!/usr/bin/env python3
"""交易开发清单生成器：入口（B 端 / 运营端 / C 端 / 内部 × 零售 / 美业 / 餐饮）→ 服务 → 端口实现 → Mapper → 表。

依据：docs/technical/三业交易主干与分支嫁接-抽象与代码对齐.md（方案编号见 PLANS）。
只读源码与设计文件，不连库。输出到 docs/technical/交易开发清单/（tsv 机读 + md 按维度）。

    python3 backend/scripts/trade-dev-inventory.py          # 重新生成
    python3 backend/scripts/trade-dev-inventory.py --check  # 只比对，不一致退出码 1

每完成一个方案步骤后重跑，清单随代码变短。
"""
import csv
import os
import re
import sys
from collections import defaultdict, deque

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
OUT = os.path.join(ROOT, 'docs', 'technical', '交易开发清单')
SRC_ROOTS = ['backend', 'backend-plugins']
DDL_DIR = os.path.join(ROOT, 'docs', 'technical', 'design', 'schema', 'ddl')
MANIFEST = os.path.join(ROOT, 'docs', 'technical', 'design', 'schema', 'db-split-manifest.csv')
GAPS = os.path.join(ROOT, 'docs', 'technical', '零售域-缺表清单.tsv')

# ---------------------------------------------------------------- 方案编号（与对齐文档 §8 一致）
PLANS = {
    'T0': ('主干', '报价单一入口（A0）', '一套 ord_price_quote(_line/_allocation)；拆 CheckoutServiceImpl'),
    'T1': ('主干', '开单单一入口与订单行组装（A1）', '一个开单服务 + 一个订单行组装器；ord_item_component'),
    'T2': ('主干', '收款 ord_payment（A2）', 'ord_payment 实体与收款服务；后付走 WAIT_OFFLINE_PAY；耗卡资产抵扣'),
    'T3': ('主干', '履约与执行统一（A3）', 'ord_fulfillment(_unit) / ord_execution；服务执行并入履约推进'),
    'T4': ('主干', '售后统一（A4）', 'ord_after_sale(_item) / ord_refund_obligation；改应收并入售后「修改」'),
    'T5': ('主干', '事件回路与去回调（A5、M7）', '行业订阅订单事件；基座不再同步回调行业'),
    'T6': ('主干', '来源容器（M4、M5）', '到店单 ord_visit、预约单 ord_appointment 由基座提供，插件经端口'),
    'T7': ('主干', '状态机唯一入口（M1、L6）', '清旁路写；状态短值'),
    'T8': ('主干', '大类拆分（单类 ≤200 行）', '按业务能力拆 Service'),
    'H1': ('主干', '模块句柄改绑', 'Mapper 的句柄库与设计库不符（会员营销、评价、物流、打印等），按代码与81库对账 §六 改绑'),
    'P1': ('商品', '商品模型对齐 ADR-068（M2）', 'industry_code/ext、sku_kind、OPTION 列、6 张无实体表'),
    'R2b': ('零售', '收货地址', 'usr_address 设计缺口'),
    'R2c': ('零售', '结账报价落库', '见结账与报价-需求重整与清单'),
    'R2d': ('零售', '权益/改价/费用分摊', '→ ord_price_quote_allocation'),
    'R2e': ('零售', '计价定义', '→ ord_pricing_definition'),
    'R2f': ('零售', '退役与卡券', '库存同步表、旧券'),
    'R3': ('零售', 'S4 其余旧表', '收款、售后、来源并入设计表'),
    'R4': ('零售', 'S5 履约与执行旧表', '→ ord_fulfillment(_unit)/ord_execution'),
    'R5': ('零售', 'S7 预约与资源', 'mch_* → rsv_*'),
    'R6': ('零售', 'S6 渠道、S8 社区团购询价', '→ chn_* / cmt_* / rfq_*'),
    'B1': ('美业', '到店登记', 'ind_guest_registration'),
    'B2': ('美业', '预约资源写入与恢复', '预约单经基座端口（T6）+ rsv_booking'),
    'B3': ('美业', '服务执行', '并入 T3'),
    'B4': ('美业', '结账收款', '经 T0/T1/T2'),
    'F1': ('餐饮', '商品类 fnb_* 并入 prd_*', 'db-split-manifest 已裁定去向'),
    'F2': ('餐饮', '台账 → 到店单', 'fnb_check → ord_visit（T6）'),
    'F3': ('餐饮', '后付走 WAIT_OFFLINE_PAY', '删 acceptUnpaid 旁路（T2/T7）'),
    'F4': ('餐饮', '订单行明细 → ord_item_component', 'fnb_order_modifier/_component'),
    'F5': ('餐饮', '金额列登记为只读快照（M6）', 'fnb_settlement 等'),
}

# 明确点名的类（对齐文档 §3–§7、结账文档 §5.2）：类简名 → (方案, 目标)
CLASS_PLAN = {
    'CheckoutServiceImpl': ('T0,T8,R2c', '拆为 CheckoutQuote/Confirmation/PlacementServiceImpl 后删除'),
    'CheckoutService': ('T0', '拆为三个接口'),
    'CheckoutQuoteGuard': ('T0', '收窄为 policy.CheckoutPriceSeal'),
    'CounterOrderPlacementServiceImpl': ('T1', '并入 CheckoutPlacementServiceImpl'),
    'PricingQuoteServiceImpl': ('T0', '改名 PriceQuoteServiceImpl，报价唯一存取入口'),
    'PricingCheckoutServiceImpl': ('T0', '并入 CheckoutQuoteServiceImpl'),
    'PricingQuoteAssembler': ('T0', '与 CounterEconomicCodec 合并为一个报价装配器'),
    'CounterEconomicCodec': ('T0', '并入报价装配器'),
    'CheckoutPaymentServiceImpl': ('T2', '改写 ord_payment'),
    'IndustryCheckoutServiceImpl': ('T2', '收款部分并入收款服务'),
    'OfflineReceiptServiceImpl': ('T2', '并入收款服务'),
    'OrderServiceImpl': ('T1,T8', '开单并入统一开单服务；按能力拆查询/取消/关单/收货/改价'),
    'StoreOrderServiceImpl': ('T1', '走统一开单与订单行组装'),
    'IndustryOrderServiceImpl': ('T1,T5,T7,T8', '走统一开单；去 PricingSourceFactsPort 回调；删 acceptUnpaid 旁路写（F3）'),
    'IndustryChannelOrderCommitter': ('T1,R6', '走统一开单（来源=渠道单）'),
    'OrderStateMachine': ('T7', '旧入口只转发引擎'),
    'LegacyOrderStateCompatibility': ('T7', '状态图只由 OrderMachine 导出'),
    'AppointmentPostpaidOrderStore': ('T1,T7', '删除：手写 SQL 建单，改走统一开单'),
    'OrderCreationRecoveryServiceImpl': ('T1', '按报价与下单意图恢复，不读操作/确认表'),
    'IndustryFulfillmentServiceImpl': ('T3,T8', '统一履约服务'),
    'ServiceExecutionServiceImpl': ('T3,B3,T5', '并入履约推进；去 ServiceExecutionSourcePort 回调与 caller=BEAUTY'),
    'MerchantOrderServiceImpl': ('T3,T8', '履约部分并入履约服务'),
    'AfterSaleServiceImpl': ('T4,T8', '按申请/审核/退款执行拆'),
    'IndustryAfterSaleServiceImpl': ('T4', '并入售后服务'),
    'IndustryOrderAmendmentServiceImpl': ('T4,T8', '改应收并入售后「修改」类型'),
    'ManualServiceAdmissionServiceImpl': ('T0,T8,R4', '柜台转发改调新结账服务；受理归履约'),
    'ManualExecutionSourceReader': ('T0', '改读 ord_price_quote(_line)'),
    'LegacyCouponCheckoutJournalImpl': ('R2f', '退役'),
    'PricingSourceServiceImpl': ('T5', '删除回调：来源快照随报价请求带入'),
    'FoodPricingSourceFactsPortImpl': ('T5', '删除（回调实现）'),
    'ServiceExecutionSourcePortImpl': ('T5', '删除（回调实现）'),
    'FoodAmendmentSourcePortImpl': ('T5', '删除（回调实现）'),
    'DiningOrderServiceImpl': ('F3,F4,T8', '后付走 WAIT_OFFLINE_PAY；选配明细进 ord_item_component'),
    'DiningCheckoutServiceImpl': ('T2,F5', '收款经统一收款端口'),
    'CheckServiceImpl': ('F2,T8', '台账容器改用到店单'),
    'CheckCollaborationServiceImpl': ('F2', '结账冻结改用到店单 FROZEN'),
    'WorkOrderCoordinator': ('T6,B4', '工单容器改用到店单'),
    'ServiceSubmissionServiceImpl': ('B4,T5,T8', '结账走统一报价开单；轮询改订阅事件'),
    'WorkOrderBillServiceImpl': ('B4,T5', '账单读报价与收款'),
    'ServiceTaskExecutionServiceImpl': ('B3,T3', '经统一履约端口'),
}

# 表 → 方案（设计表按主干段；旧表按缺表清单「计划步骤」与拆库清单）
DESIGN_TABLE_PLAN = [
    (r'^ord_price_quote', 'T0'), (r'^ord_pricing_definition$', 'R2e'),
    (r'^ord_(order|sub_order|item|item_component)$', 'T1'), (r'^ord_cart', 'T1'),
    (r'^ord_(payment|split_plan|split_share|payment_redemption_item)$', 'T2'),
    (r'^ord_(fulfillment|fulfillment_unit|execution)$', 'T3'),
    (r'^ord_(after_sale|after_sale_item|refund_obligation)$', 'T4'),
    (r'^ord_(visit|visit_line|visit_attendee|appointment|appointment_item|appointment_revision|appointment_command)$', 'T6'),
    (r'^ord_(business_day|offline_draft)$', 'T1'),
    (r'^prd_', 'P1'), (r'^rsv_', 'R5'), (r'^chn_', 'R6'), (r'^(cmt|rfq)_', 'R6'),
    (r'^fnb_', 'F'), (r'^bty_', 'B'), (r'^ind_', 'B'),
]
FOOD_PRODUCT_TABLES = re.compile(r'^fnb_(dish|bundle|option_group|dish_option_group|modifier|menu|sales_|sku_station|recipe)')
FOOD_ORDER_LINE_TABLES = re.compile(r'^fnb_(order_line|order_modifier|order_component|check_cart_item)$')
FOOD_AMOUNT_TABLES = re.compile(r'^fnb_(settlement|settlement_item|core_line_allocation|close_balance|business_share_plan)$')
TRADE_SCOPE = re.compile(r'^(mbr_guest_registration|prd_|ord_|trd_|fnb_|bty_|rsv_|mch_(resource|schedule|personnel|booking|appointment|store_category)|chn_|ful_|cmt_|rfq_|ind_|inv_recipe|usr_address|pmt_(user_coupon|period)|mkt_(quote|request)|payment_collection)')

HANDLE_BY_MARKER = {
    'TradeTableMapper': 'trade', 'TradeSqlMapper': 'trade', 'ProductTableMapper': 'product',
    'MemberMarketingTableMapper': 'memberMarketing', 'CommonTableMapper': 'common',
    'PlatformTableMapper': 'platform', 'PlatformSqlMapper': 'platform',
    'IndustryTableMapper': 'industry', 'PayMerchantTableMapper': 'payMerchant',
}
# 独立部署的服务：自有数据源，不走 shop 的模块句柄
INDEPENDENT = {'inventory': 'n_inventory', 'pay': 'n_pay 等（支付服务自有）', 'logistics': 'n_service', 'secret': 'n_secret'}
HANDLE_DB_81 = {**INDEPENDENT, 
    'trade': 'n_trade_full', 'product': 'n_trade_full', 'industry': 'n_industry', 'memberMarketing': 'n_member',
    'common': 'n_common', 'platform': 'n_platform', 'main': 'n_platform', 'notification': 'n_service',
    'invoice': 'n_service', 'print': 'n_platform', 'payMerchant': 'n_pay_merchant', 'beautyTrade': 'n_trade_full',
}

# ---------------------------------------------------------------- 源码解析
TYPE_DECL = re.compile(r'(?m)^(\s*)((?:@[\w.]+(?:\([^)]*\))?\s*)*)(?:public\s+|protected\s+|private\s+)?(?:static\s+)?(?:final\s+|abstract\s+|sealed\s+)*'
                       r'(class|interface|record|enum)\s+(\w+)(?:<[^>{]*>)?([^{]*)\{')
ANN = re.compile(r'@(\w+)')
TABLE_NAME = re.compile(r'@TableName\(\s*(?:value\s*=\s*)?"(\w+)"')
SQL_TABLE = re.compile(r'\b(?:FROM|JOIN|INTO|UPDATE)\s+`?(?:\w+\.)?([a-z][a-z0-9]*_[a-z0-9_]+)`?', re.I)
MAPPING = re.compile(r'@(Get|Post|Put|Delete|Patch|Request)Mapping\s*(?:\(\s*([^)]*)\))?')
CONST = re.compile(r'(?:static\s+final\s+)?String\s+([A-Z_][A-Z0-9_]*)\s*=\s*("(?:[^"\\]|\\.)*"(?:\s*\+\s*(?:"(?:[^"\\]|\\.)*"|[A-Z_][A-Z0-9_.]*))*)\s*;')
FIELD_DEP = re.compile(r'(?m)^\s*(?:@(?:Autowired|Resource|Lazy|Qualifier\([^)]*\))\s*(?:\([^)]*\))?\s*)*(?:private|protected|public)?\s*(?:final\s+)?([A-Z][\w.]*(?:<[^;=>]*>)?)\s+\w+\s*;')
INJECT_FIELD = re.compile(r'@(?:Autowired|Resource)(?:\([^)]*\))?\s+(?:private|protected|public)?\s*(?:final\s+)?([A-Z][\w.]*)(?:<[^;=]*>)?\s+\w+\s*;')
IMPORT = re.compile(r'(?m)^import\s+(?:static\s+)?([\w.]+)\s*;')
PKG = re.compile(r'(?m)^package\s+([\w.]+)\s*;')


class Type:
    __slots__ = ('fqn', 'simple', 'kind', 'file', 'module', 'anns', 'extends', 'implements', 'body', 'start', 'lines',
                 'imports', 'pkg', 'outer', 'extends_raw', 'table')

    def __repr__(self):
        return self.fqn


def module_of(path):
    parts = path.split(os.sep)
    if parts[0] == 'backend-plugins':
        return '/'.join(parts[1:3])
    return parts[1] if len(parts) > 1 else parts[0]


def industry_of_module(module):
    if 'shop-industry-beauty' in module:
        return '美业'
    if 'shop-industry-food' in module:
        return '餐饮'
    return '基座'


def java_files():
    for base in SRC_ROOTS:
        for dirpath, dirnames, filenames in os.walk(os.path.join(ROOT, base)):
            dirnames[:] = [d for d in dirnames if d not in ('target', 'node_modules', '.git', 'build')
                           and not d.endswith('-test') and d != 'test']
            for f in filenames:
                if f.endswith('.java'):
                    full = os.path.join(dirpath, f)
                    rel = os.path.relpath(full, ROOT)
                    if f'{os.sep}src{os.sep}main{os.sep}' in rel:
                        yield rel


def split_top(s):
    out, depth, cur = [], 0, ''
    for ch in s:
        if ch == '<':
            depth += 1
        elif ch == '>':
            depth -= 1
        if ch == ',' and depth == 0:
            out.append(cur.strip())
            cur = ''
        else:
            cur += ch
    if cur.strip():
        out.append(cur.strip())
    return out


def block_end(text, start):
    depth = 0
    i = start
    n = len(text)
    in_str = False
    while i < n:
        c = text[i]
        if in_str:
            if c == '\\':
                i += 2
                continue
            if c == '"':
                in_str = False
        elif c == '"':
            if text.startswith('"""', i):
                j = text.find('"""', i + 3)
                i = (j + 3) if j > 0 else n
                continue
            in_str = True
        elif c == '{':
            depth += 1
        elif c == '}':
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return n


def strip_comments(text):
    text = re.sub(r'/\*.*?\*/', lambda m: '\n' * m.group(0).count('\n'), text, flags=re.S)
    return re.sub(r'(?m)//[^\n]*', '', text)


def parse():
    types = {}
    consts = {}
    for rel in java_files():
        try:
            raw = open(os.path.join(ROOT, rel), encoding='utf-8').read()
        except UnicodeDecodeError:
            continue
        text = strip_comments(raw)
        pm = PKG.search(text)
        pkg = pm.group(1) if pm else ''
        imports = IMPORT.findall(text)
        module = module_of(rel)
        decls = []
        for m in TYPE_DECL.finditer(text):
            start = m.end() - 1
            end = block_end(text, start)
            decls.append((m, start, end))
        for m, start, end in decls:
            name = m.group(4)
            outer = [d for d in decls if d[1] < start and d[2] > end]
            outer_names = [d[0].group(4) for d in sorted(outer, key=lambda d: d[1])]
            fqn = '.'.join([pkg] + outer_names + [name]) if pkg else name
            t = Type()
            t.fqn, t.simple, t.kind, t.file, t.module = fqn, name, m.group(3), rel, module
            t.anns = set(ANN.findall(m.group(2) or ''))
            head = m.group(5) or ''
            ext = re.search(r'\bextends\s+(.+?)(?:\bimplements\b|\bpermits\b|$)', head, re.S)
            imp = re.search(r'\bimplements\s+(.+?)(?:\bpermits\b|$)', head, re.S)
            t.extends = [re.sub(r'<.*', '', x).split('.')[-1] for x in split_top(ext.group(1))] if ext else []
            t.implements = [re.sub(r'<.*', '', x).split('.')[-1] for x in split_top(imp.group(1))] if imp else []
            t.extends_raw = ext.group(1) if ext else ''
            body = text[start:end + 1]
            # 嵌套类型的内容从外层 body 中剔除，避免依赖算到外层头上
            inner = [d for d in decls if d[1] > start and d[2] < end]
            for d in sorted(inner, key=lambda d: -d[1]):
                body = body[:d[1] - start] + '{}' + body[d[2] + 1 - start:]
            t.body = body
            t.start = text[:m.start()].count('\n') + 1
            t.lines = raw.count('\n') + 1 if not outer_names else body.count('\n') + 1
            t.imports, t.pkg, t.outer = imports, pkg, '.'.join(outer_names)
            # @TableName 写在类声明前的注解区
            pre = text[max(0, m.start() - 600):m.end()]
            tn = TABLE_NAME.findall(pre[pre.rfind('\n\n') if '\n\n' in pre else 0:])
            t.table = tn[-1] if tn else None
            types[fqn] = t
            for cm in CONST.finditer(body):
                consts[(fqn, cm.group(1))] = cm.group(2)
                consts[(name, cm.group(1))] = cm.group(2)
    return types, consts


# ---------------------------------------------------------------- 解析辅助
def build_index(types):
    by_simple = defaultdict(list)
    for t in types.values():
        by_simple[t.simple].append(t)
    return by_simple


def resolve(name, ctx, by_simple, types):
    name = re.sub(r'<.*', '', name).strip()
    if not name or not name[0].isupper() and '.' not in name:
        return None
    if name in types:
        return types[name]
    last = name.split('.')[-1]
    cands = by_simple.get(last, [])
    if not cands:
        return None
    if len(cands) == 1:
        return cands[0]
    first = name.split('.')[0]
    for imp in ctx.imports:
        if imp.endswith('.' + first) or imp.endswith('.' + last):
            for c in cands:
                if c.fqn == imp or c.fqn.startswith(imp + '.') or c.fqn.endswith(name):
                    return c
    same = [c for c in cands if c.pkg == ctx.pkg]
    if same:
        return same[0]
    same_mod = [c for c in cands if c.module == ctx.module]
    return (same_mod or cands)[0]


def eval_str(expr, owner, consts):
    if expr is None:
        return ''
    parts = [p.strip() for p in re.split(r'\+(?=(?:[^"]*"[^"]*")*[^"]*$)', expr)]
    out = ''
    for p in parts:
        if p.startswith('"'):
            out += p.strip('"')
        else:
            key = p.split('.')
            v = consts.get((owner, key[-1])) if len(key) == 1 else consts.get((key[-2], key[-1]))
            out += eval_str(v, owner, consts) if v else '{' + p + '}'
    return out


def mapping_paths(arg, owner, consts):
    if arg is None or not arg.strip():
        return ['']
    a = arg
    m = re.search(r'(?:value|path)\s*=\s*(\{[^}]*\}|[^,]+)', a)
    if m:
        a = m.group(1)
    elif '=' in a.split(',')[0] and not a.strip().startswith('"'):
        return ['']
    a = a.strip()
    if a.startswith('{'):
        return [eval_str(x.strip(), owner, consts) for x in split_top(a.strip('{}')) if x.strip()]
    first = split_top(a)[0] if a else ''
    return [eval_str(first, owner, consts)]


def classify(t):
    if t.anns & {'RestController', 'Controller'}:
        return 'Controller'
    if t.kind == 'interface' and (t.simple.endswith('Mapper') or any(
            e in HANDLE_BY_MARKER or e == 'BaseMapper' for e in t.extends) or 'Mapper' in t.anns):
        return 'Mapper'
    if t.anns & {'Service'}:
        return 'Service'
    if t.anns & {'Component', 'Repository'}:
        if t.simple.endswith('Job'):
            return 'Job'
        if t.simple.endswith(('Consumer', 'Listener', 'Handler')):
            return 'Consumer'
        if t.simple.endswith('PortImpl') or t.simple.endswith('Port') or t.simple.startswith('Remote'):
            return 'PortImpl'
        return 'Component'
    if t.anns & {'Configuration'}:
        return 'Config'
    if t.kind == 'interface':
        if t.simple.endswith('Port'):
            return 'Port'
        if t.simple.endswith('Service'):
            return 'ServiceAPI'
        return 'Interface'
    return 'Other'


def deps_of(t, by_simple, types):
    names = set(FIELD_DEP.findall(t.body)) | set(INJECT_FIELD.findall(t.body))
    for cm in re.finditer(r'(?:public|protected)?\s+' + re.escape(t.simple) + r'\s*\(([^)]*)\)\s*\{', t.body):
        for p in split_top(cm.group(1)):
            p = re.sub(r'@\w+(?:\([^)]*\))?\s*', '', p).strip()
            bits = p.split()
            if len(bits) >= 2:
                names.add(bits[-2])
    for sm in re.finditer(r'@Autowired[^;{]*?\bvoid\s+\w+\s*\(([^)]*)\)', t.body):
        for p in split_top(sm.group(1)):
            p = re.sub(r'@\w+(?:\([^)]*\))?\s*', '', p).strip()
            bits = p.split()
            if len(bits) >= 2:
                names.add(bits[-2])
    out = {}
    for n in sorted(names):
        r = resolve(n, t, by_simple, types)
        if r and r is not t and r.kind in ('class', 'interface'):
            out[r.fqn] = r
    return [out[k] for k in sorted(out)]


# ---------------------------------------------------------------- 表与设计
def load_design_tables():
    lib = {}
    for f in sorted(os.listdir(DDL_DIR)):
        if not f.endswith('.sql'):
            continue
        db = re.sub(r'^\d+-', '', f[:-4])
        for t in re.findall(r'CREATE TABLE `(\w+)`', open(os.path.join(DDL_DIR, f), encoding='utf-8').read()):
            lib.setdefault(t, db)
    return lib


def load_manifest():
    out = {}
    with open(MANIFEST, encoding='utf-8') as fh:
        for row in csv.DictReader(fh):
            target = row.get('清理后表名') or ''
            note = row.get('并入目标或说明') or ''
            out[row['表']] = (row.get('处置') or '', row.get('目标库') or '', target, note[:60])
    return out


def load_gaps():
    out = {}
    if os.path.exists(GAPS):
        with open(GAPS, encoding='utf-8') as fh:
            for row in csv.reader(fh, delimiter='\t'):
                if len(row) > 3 and row[0] != '子模块':
                    out[row[2]] = (row[1], row[3])
    return out


R2_SUB = [
    (r'^usr_address$', 'R2b'),
    (r'^ord_(checkout_|channel_quote|create_intent|channel_preparation)', 'R2c'),
    (r'^ord_(ent_(authorization|order_use|source_decision)|manual_price_adjustment|pricing_fee_(application|scope)|pricing_funding_source|pos_activity_line|points_(binding|placement))', 'R2d'),
    (r'^(ord_(pricing_template|pricing_template_revision|store_pricing_config|store_pricing_revision|pricing_fee_rule|pricing_fee_revision|manual_price_policy)|ful_freight_template)$', 'R2e'),
    (r'^(prd_(store_stock_sync|stock_sync_log|stock_sync_operation|stock_restore|stock_alignment_|execution_retention|spec_value_usage|topic)|ord_legacy_coupon_checkout|pmt_user_coupon|ord_food_stock_bridge_command)', 'R2f'),
    (r'^mbr_guest_registration$', 'B1'),
]


def table_plan(table, design, gaps):
    for pat, plan in R2_SUB:
        if re.match(pat, table):
            return plan
    if re.match(r'^ord_appointment', table):
        return 'B2'
    if table in gaps and table not in design:
        return gaps[table][0]
    if FOOD_PRODUCT_TABLES.match(table):
        return 'F1'
    if FOOD_ORDER_LINE_TABLES.match(table):
        return 'F4'
    if FOOD_AMOUNT_TABLES.match(table):
        return 'F5'
    if table == 'fnb_check' or table.startswith('fnb_check_'):
        return 'F2'
    for pat, plan in DESIGN_TABLE_PLAN:
        if re.match(pat, table):
            return plan if plan not in ('F', 'B') else ''
    return ''


# ---------------------------------------------------------------- 主流程
def main():
    types, consts = parse()
    by_simple = build_index(types)
    design = load_design_tables()
    manifest = load_manifest()
    gaps = load_gaps()

    kind = {f: classify(t) for f, t in types.items()}
    impls = defaultdict(list)
    for t in types.values():
        for i in t.implements:
            r = resolve(i, t, by_simple, types)
            if r:
                impls[r.fqn].append(t)
        if t.kind == 'interface':
            for e in t.extends:
                r = resolve(e, t, by_simple, types)
                if r and r.kind == 'interface' and kind.get(r.fqn) in ('Port', 'ServiceAPI', 'Interface'):
                    impls[r.fqn].extend([])

    # Mapper → 表 / 句柄
    mappers = {}
    entity_table = {}
    for f, t in types.items():
        if kind[f] != 'Mapper':
            continue
        marker = next((e for e in t.extends if e in HANDLE_BY_MARKER), None)
        handle = HANDLE_BY_MARKER.get(marker, '')
        if not handle:
            if '.message.mapper' in t.pkg:
                handle = 'notification'
            elif '.invoice.mapper' in t.pkg:
                handle = 'invoice'
            elif '.printing' in t.pkg:
                handle = 'print'
            elif t.module in INDEPENDENT:
                handle = t.module
            elif 'shop-industry-beauty' in t.module:
                handle = 'beautyTrade' if re.search(r'Appointment|Trade', t.simple) else 'industry?'
            else:
                handle = 'main'
        tables = set()
        gm = re.search(r'<\s*([\w.]+)\s*>', t.extends_raw or '')
        if gm:
            et = resolve(gm.group(1), t, by_simple, types)
            if et is not None and et.table:
                tables.add(et.table)
                entity_table[f] = et.table
        tables |= {x.lower() for x in SQL_TABLE.findall(t.body) if not x.lower().startswith(('information_schema', 'dual'))}
        mappers[f] = (handle, sorted(tables))

    # 依赖图
    graph = {}
    for f, t in types.items():
        if t.kind == 'class' and kind[f] not in ('Mapper', 'Config'):
            graph[f] = deps_of(t, by_simple, types)
    # 插件用 @Bean 注册、不带注解的类：有注入依赖的按组件处理
    for f, ds in graph.items():
        if kind[f] == 'Other' and any(kind.get(d.fqn) not in ('Other', None) or d.fqn in graph and graph[d.fqn] for d in ds):
            t = types[f]
            kind[f] = ('Service' if t.simple.endswith('ServiceImpl') else
                       'PortImpl' if t.simple.endswith('PortImpl') or t.simple.startswith('Remote') else
                       'Job' if t.simple.endswith('Job') else
                       'Consumer' if t.simple.endswith(('Consumer', 'Listener')) else 'Component')

    def expand(dep):
        """接口 → 实现；保留接口本身作为边"""
        k = kind.get(dep.fqn)
        if k in ('Port', 'ServiceAPI', 'Interface'):
            return sorted(impls.get(dep.fqn, []), key=lambda x: x.fqn)
        return [dep]

    def closure(start, max_depth=4):
        seen, ms = set(), set()
        q = deque([(start, 0)])
        while q:
            f, d = q.popleft()
            if f in seen:
                continue
            seen.add(f)
            if kind.get(f) == 'Mapper':
                ms.add(f)
                continue
            if d >= max_depth:
                continue
            for dep in graph.get(f, []):
                if kind.get(dep.fqn) == 'Mapper':
                    q.append((dep.fqn, d + 1))
                    continue
                for im in expand(dep):
                    q.append((im.fqn, d + 1))
        return seen, ms

    # 入口
    def endpoint_side(path):
        p = path.lstrip('/')
        if 'PayOps' in p or p.startswith('pay-ops'):
            return '运营端'
        if 'PayBiz' in p:
            return 'B端'
        if p.startswith(('api/inventory', 'internal')):
            return '内部'
        if p.startswith(('open/pay', 'terminal/pay', 'checkout/v1')):
            return '支付'
        for pre, side in (('biz', 'B端'), ('ops', '运营端'), ('mp', 'C端'), ('internal', '内部'), ('pay', '支付'),
                          ('api/biz', 'B端'), ('api/ops', '运营端'), ('api/mp', 'C端')):
            if p.startswith(pre + '/') or p == pre:
                return side
        return '其他'

    def endpoint_industry(t, path):
        ind = industry_of_module(t.module)
        if ind != '基座':
            return ind
        if '/x/beauty' in path or 'service-orders' in path or '/beauty' in path:
            return '美业'
        if '/x/food' in path or '/food' in path:
            return '餐饮'
        return '零售'

    controllers = []
    for f, t in types.items():
        if kind[f] != 'Controller':
            continue
        cls_paths = ['']
        cm = re.search(r'@RequestMapping\s*\(([^)]*)\)\s*(?:@\w+(?:\([^)]*\))?\s*)*(?:public\s+)?(?:final\s+)?class\s+' + t.simple,
                       open(os.path.join(ROOT, t.file), encoding='utf-8').read())
        if cm:
            cls_paths = mapping_paths(cm.group(1), t.simple, consts)
        eps = []
        for mm in MAPPING.finditer(t.body):
            if mm.group(1) == 'Request' and mm.start() < 5:
                continue
            verb = mm.group(1).upper() if mm.group(1) != 'Request' else 'ANY'
            for cp in cls_paths:
                for mp in mapping_paths(mm.group(2), t.simple, consts):
                    eps.append((verb, ('/' + cp.strip('/') + '/' + mp.strip('/')).replace('//', '/').rstrip('/') or '/'))
        if not eps:
            continue
        seen, ms = closure(f)
        tables = set()
        for m in ms:
            tables |= set(mappers[m][1])
        if not any(TRADE_SCOPE.match(x) for x in tables):
            continue
        controllers.append((t, eps, seen, ms, tables))

    # 类的方案
    def plans_for(f, tables):
        t = types[f]
        ps = set()
        if t.simple in CLASS_PLAN:
            ps |= set(CLASS_PLAN[t.simple][0].split(','))
        for tb in tables:
            p = table_plan(tb, design, gaps)
            if p:
                ps.add(p)
                if p == 'B2':
                    ps.add('T6')
        if kind.get(f) in ('Service', 'Component', 'PortImpl', 'Controller') and t.lines > 200:
            ps.add('T8')
        return ps

    os.makedirs(OUT, exist_ok=True)
    outputs = {}

    # tables.tsv
    used_tables = defaultdict(set)
    for m, (h, tbs) in mappers.items():
        for tb in tbs:
            used_tables[tb].add(m)
    rows = [['表', '代码句柄(.81库)', '设计库', '是否设计表', '拆库处置', '目标库', '目标表/并入', '方案', 'Mapper']]
    for tb in sorted(used_tables):
        if not TRADE_SCOPE.match(tb):
            continue
        hs = sorted({mappers[m][0] for m in used_tables[tb]})
        mf = manifest.get(tb, ('', '', '', ''))
        rows.append([tb, ','.join(f'{h}({HANDLE_DB_81.get(h, "?")})' for h in hs), design.get(tb, ''),
                     '是' if tb in design else '否', mf[0], mf[1], mf[2] or mf[3] or (gaps.get(tb, ('', ''))[1]),
                     table_plan(tb, design, gaps), ' '.join(sorted(types[m].fqn.replace('ai.neargo.shop.', '') for m in used_tables[tb]))])
    outputs['tables.tsv'] = rows

    # mappers.tsv
    rows = [['Mapper', '模块', '行业', '句柄', '.81库', '表', '非设计表', '方案', '目标']]
    in_scope_mappers = set()
    for t, eps, seen, ms, tables in controllers:
        in_scope_mappers |= ms
    for f in sorted(mappers):
        h, tbs = mappers[f]
        if not any(TRADE_SCOPE.match(x) for x in tbs) and f not in in_scope_mappers:
            continue
        t = types[f]
        non = [x for x in tbs if x not in design]
        ps = sorted({table_plan(x, design, gaps) for x in tbs} - {''})
        tgt = '; '.join(f'{x}→{(manifest.get(x, ("", "", "", ""))[2] or gaps.get(x, ("", ""))[1] or "?")}' for x in non)
        wrong = ''
        if tbs and all(x in design for x in tbs):
            libs = {design[x] for x in tbs}
            if h not in INDEPENDENT and HANDLE_DB_81.get(h, '?') not in libs and not (h in ('trade', 'product', 'beautyTrade') and 'n_trade' in libs):
                wrong = f'句柄库 {HANDLE_DB_81.get(h, "?")} ≠ 设计库 {",".join(sorted(libs))}'
        if wrong:
            ps = sorted(set(ps) | {'H1'})
        rows.append([f.replace('ai.neargo.shop.', ''), t.module, industry_of_module(t.module), h, HANDLE_DB_81.get(h, '?'),
                     ','.join(tbs), ','.join(non), ','.join(ps), '; '.join(x for x in (tgt, wrong) if x)])
    outputs['mappers.tsv'] = rows

    # classes.tsv（入口可达的服务层类）
    reach = set()
    for t, eps, seen, ms, tables in controllers:
        reach |= {x for x in seen if kind.get(x) in ('Service', 'Component', 'PortImpl', 'Job', 'Consumer')}
    for f in list(types):
        if kind.get(f) in ('Job', 'Consumer'):
            s, ms = closure(f, 3)
            tb = set()
            for m in ms:
                tb |= set(mappers[m][1])
            if any(TRADE_SCOPE.match(x) for x in tb):
                reach.add(f)
    for f, t in types.items():
        if t.simple in CLASS_PLAN and t.kind in ('class', 'interface'):
            reach.add(f)
    rows = [['类', '种类', '模块', '行业', '行数', '依赖服务/端口', '直接Mapper', '可达表', '方案', '目标']]
    class_tables = {}
    for f in sorted(reach):
        t = types[f]
        direct = [d for d in graph.get(f, []) if kind.get(d.fqn) == 'Mapper']
        svc = [d for d in graph.get(f, []) if kind.get(d.fqn) != 'Mapper']
        _, ms = closure(f, 2)
        tb = set()
        for m in ms:
            tb |= set(mappers[m][1])
        class_tables[f] = tb
        ps = plans_for(f, {x for d in direct for x in mappers[d.fqn][1]})
        rows.append([f.replace('ai.neargo.shop.', ''), kind[f], t.module, industry_of_module(t.module), t.lines,
                     ' '.join(sorted(d.simple for d in svc)), ' '.join(sorted(d.simple for d in direct)),
                     ','.join(sorted(x for x in tb if TRADE_SCOPE.match(x))), ','.join(sorted(ps)),
                     CLASS_PLAN.get(t.simple, ('', ''))[1]])
    outputs['classes.tsv'] = rows

    # endpoints.tsv
    rows = [['端', '行业', 'Controller', '方法', '路径', '直接依赖', '可达表', '方案']]
    for t, eps, seen, ms, tables in sorted(controllers, key=lambda c: c[0].fqn):
        direct = graph.get(t.fqn, [])
        ps = set()
        near, near_ms = closure(t.fqn, 2)
        for x in near:
            if kind.get(x) in ('Service', 'Component', 'PortImpl') and types[x].simple in CLASS_PLAN:
                ps |= set(CLASS_PLAN[types[x].simple][0].split(','))
        near_tables = set()
        for m in near_ms:
            near_tables |= set(mappers[m][1])
        for tb in near_tables:
            p = table_plan(tb, design, gaps)
            if p:
                ps.add(p)
        for verb, path in eps:
            rows.append([endpoint_side(path), endpoint_industry(t, path), t.fqn.replace('ai.neargo.shop.', ''), verb, path,
                         ' '.join(sorted(d.simple for d in direct)), ','.join(sorted(x for x in tables if TRADE_SCOPE.match(x))),
                         ','.join(sorted(ps))])
    outputs['endpoints.tsv'] = rows

    # 维度视图
    views = defaultdict(list)
    for t, eps, seen, ms, tables in sorted(controllers, key=lambda c: c[0].fqn):
        sides = sorted({endpoint_side(p) for _, p in eps})
        inds = sorted({endpoint_industry(t, p) for _, p in eps})
        for s in sides:
            if s in ('B端', '运营端'):
                views[s].append((t, eps, seen, ms, tables, inds))
        for i in inds:
            views[i].append((t, eps, seen, ms, tables, sides))

    def chain_md(t, eps, seen, ms, tables, tags):
        direct = [d for d in graph.get(t.fqn, [])]
        lines = [f'### `{t.fqn.replace("ai.neargo.shop.", "")}`（{len(eps)} 个端点；{"、".join(tags)}）', '']
        shown = eps[:12]
        lines.append('端点：' + '；'.join(f'`{v} {p}`' for v, p in shown) + (f' … 共 {len(eps)} 个' if len(eps) > 12 else ''))
        lines.append('')
        lines.append('| 层 | 类 | 行数 | 方案 | 读写表（句柄） |')
        lines.append('|---|---|---:|---|---|')
        layer1 = []
        for d in direct:
            for im in (expand(d) or [d]):
                layer1.append((d, im))
        for d, im in layer1:
            if kind.get(im.fqn) == 'Mapper':
                h, tb = mappers[im.fqn]
                lines.append(f'| Mapper | `{im.simple}` | | {",".join(sorted({table_plan(x, design, gaps) for x in tb} - {""}))} | {", ".join(tb)}（{h}） |')
                continue
            if im.fqn not in types:
                continue
            ps = plans_for(im.fqn, set())
            dm = [x for x in graph.get(im.fqn, []) if kind.get(x.fqn) == 'Mapper']
            tb = sorted({f'{x}' for m in dm for x in mappers[m.fqn][1]})
            ps |= {table_plan(x, design, gaps) for x in tb} - {''}
            via = f'`{d.simple}` → ' if d is not im else ''
            remote = '（远程）' if im.simple.startswith('Remote') or im.simple.startswith('Core') and industry_of_module(im.module) != '基座' else ''
            lines.append(f'| 服务 | {via}`{im.simple}`{remote} | {im.lines} | {",".join(sorted(ps))} | '
                         f'{", ".join(f"{x}" for x in tb)}{"" if not dm else "（" + ",".join(sorted({mappers[m.fqn][0] for m in dm})) + "）"} |')
        far = sorted(x for x in tables if TRADE_SCOPE.match(x))
        lines.append('')
        lines.append(f'可达交易域表（4 层内）：{", ".join(far) if far else "—"}')
        lines.append('')
        return lines

    for name, items in views.items():
        md = [f'# 交易开发清单 · {name}', '',
              f'> 生成：`python3 backend/scripts/trade-dev-inventory.py`。方案编号见 [README](README.md)。'
              f'每个入口列：端点 → 直接依赖的服务/端口实现（行数、方案、该类直接读写的表与句柄）→ 4 层内可达的交易域表。', '',
              f'共 {len(items)} 个 Controller、{sum(len(i[1]) for i in items)} 个端点。', '']
        for it in items:
            md += chain_md(*it)
        outputs[f'{name}.md'] = md

    # target-mappers.tsv：设计表 → 目标实体 / Mapper / 句柄（Mapper 层最终一表一 Mapper）
    COLL = [('ord_', 'trade.mapper.TradeMappers', 'TradeTableMapper'), ('prd_', 'product.mapper.ProductMappers', 'ProductTableMapper'),
            ('rsv_', 'merchant.booking.mapper.BookingMappers', 'TradeTableMapper'), ('chn_', 'trade.mapper.ChannelMappers', 'TradeTableMapper'),
            ('cmt_', 'marketing.group.mapper.GroupMappers', 'TradeTableMapper'), ('rfq_', 'marketing.group.mapper.GroupMappers', 'TradeTableMapper'),
            ('fnb_', 'food.mapper.FoodMappers', 'IndustryTableMapper'), ('bty_', 'beauty.mapper.BeautyMappers', 'IndustryTableMapper'),
            ('ind_', 'industry.mapper.IndustryMappers', 'IndustryTableMapper')]
    camel = lambda t: ''.join(x.capitalize() for x in t.split('_'))
    rows = [['设计表', '设计库', '现有Mapper（(SQL)=手写SQL读写）', '现有句柄', '目标实体', '目标Mapper', '目标句柄', '状态', '方案']]
    for tb, db in sorted(design.items()):
        if db not in ('n_trade', 'n_industry'):
            continue
        cur = sorted(used_tables.get(tb, set()))
        coll = next((c for c in COLL if tb.startswith(c[0])), None)
        obj = camel(tb[len(coll[0]):]) if coll else camel(tb)
        tgt_mapper = f'{coll[1]}.{obj}Mapper' if coll else ''
        tgt_handle = coll[2] if coll else ''
        hs = sorted({mappers[m][0] for m in cur})
        owners = [m for m in cur if entity_table.get(m) == tb]
        sql = [m for m in cur if m not in owners]
        oh = {mappers[m][0] for m in owners}
        want = {'TradeTableMapper': {'trade', 'beautyTrade'}, 'ProductTableMapper': {'product', 'trade'},
                'IndustryTableMapper': {'industry', 'industry?'}}.get(tgt_handle, set())
        if owners and tb.startswith('ord_') and all(industry_of_module(types[m].module) != '基座' for m in owners):
            state = '实体Mapper在行业插件，移到基座（L1、T6）'
        elif not owners:
            state = '待建实体Mapper' + ('（现仅手写SQL读写）' if sql else '')
        elif not (oh & want):
            state = '有实体Mapper但句柄不对'
        elif len(owners) > 1:
            state = f'{len(owners)} 个实体Mapper共表，收为一个'
        else:
            state = '已有'
        cur = owners + sql
        plan = table_plan(tb, design, gaps)
        if plan == 'B2':
            plan = 'T6,B2'
        rows.append([tb, db, ' '.join(types[m].fqn.replace('ai.neargo.shop.', '') + ('' if m in owners else '(SQL)') for m in cur), ','.join(hs), camel(tb),
                     tgt_mapper, tgt_handle, state, plan])
    outputs['target-mappers.tsv'] = rows

    # 汇总给 README
    summary = defaultdict(lambda: defaultdict(int))
    for row in outputs['endpoints.tsv'][1:]:
        summary[row[0]][row[1]] += 1
    plan_count = defaultdict(lambda: [0, 0, 0])
    for row in outputs['classes.tsv'][1:]:
        for p in row[8].split(','):
            if p:
                plan_count[p][0] += 1
    for row in outputs['mappers.tsv'][1:]:
        for p in row[7].split(','):
            if p:
                plan_count[p][1] += 1
    for row in outputs['endpoints.tsv'][1:]:
        for p in row[7].split(','):
            if p:
                plan_count[p][2] += 1
    stat = ['| 端 \\ 行业 | 零售 | 美业 | 餐饮 |', '|---|---:|---:|---:|']
    for s in ('B端', '运营端', 'C端', '内部', '支付', '其他'):
        if s in summary:
            stat.append(f'| {s} | {summary[s].get("零售", 0)} | {summary[s].get("美业", 0)} | {summary[s].get("餐饮", 0)} |')
    plans = ['| 方案 | 分组 | 名称 | 内容 | 涉及类 | 涉及 Mapper | 涉及端点 |', '|---|---|---|---|---:|---:|---:|']
    for k, (g, n, d) in PLANS.items():
        c = plan_count.get(k, [0, 0, 0])
        plans.append(f'| {k} | {g} | {n} | {d} | {c[0]} | {c[1]} | {c[2]} |')
    nondesign = sum(1 for r in outputs['tables.tsv'][1:] if r[3] == '否')
    wrong = sum(1 for r in outputs['mappers.tsv'][1:] if '≠' in r[8])
    tm = outputs['target-mappers.tsv'][1:]
    tm_stat = defaultdict(int)
    for r in tm:
        tm_stat[re.sub(r'^\d+ 个', 'N 个', r[7].split('（')[0])] += 1
    stat += ['', f'**设计表 → Mapper**（n_trade + n_industry 共 {len(tm)} 张）：' + '；'.join(f'{k} {v}' for k, v in sorted(tm_stat.items()))]
    outputs['_summary'] = (stat, plans, len(outputs['tables.tsv']) - 1, nondesign, len(outputs['mappers.tsv']) - 1, wrong,
                           len(outputs['classes.tsv']) - 1, len(controllers), len(outputs['endpoints.tsv']) - 1)
    return outputs


def render(outputs):
    files = {}
    for name, data in outputs.items():
        if name.startswith('_'):
            continue
        if name.endswith('.tsv'):
            files[name] = '\n'.join('\t'.join(str(c).replace('\t', ' ').replace('\n', ' ') for c in r) for r in data) + '\n'
        else:
            files[name] = '\n'.join(data) + '\n'
    stat, plans, nt, nd, nm, wrong, nc, nctl, nep = outputs['_summary']
    files['_generated.md'] = '\n'.join([
        '<!-- 由 trade-dev-inventory.py 生成，README 引用本段 -->',
        f'- 交易域表 {nt} 张（非设计表 {nd} 张）；Mapper {nm} 个（句柄库与设计库不符 {wrong} 个）；'
        f'服务层类 {nc} 个；入口 Controller {nctl} 个、端点 {nep} 个。', '',
        '**端点分布（端 × 行业）**', ''] + stat + ['', '**方案覆盖**（按类、Mapper、端点计数；一个对象可属多个方案）', ''] + plans) + '\n'
    return files


if __name__ == '__main__':
    check = '--check' in sys.argv
    files = render(main())
    diff = []
    for name, content in files.items():
        path = os.path.join(OUT, name)
        old = open(path, encoding='utf-8').read() if os.path.exists(path) else None
        if old != content:
            diff.append(name)
            if not check:
                with open(path, 'w', encoding='utf-8') as fh:
                    fh.write(content)
    if check:
        print('✗ 清单与代码不一致：' + ', '.join(diff) if diff else '✓ 清单与代码一致')
        sys.exit(1 if diff else 0)
    print(f'wrote {len(files)} files to {os.path.relpath(OUT, ROOT)}' + (f' (changed: {", ".join(diff)})' if diff else ''))
