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
ANN_ARGS = r'(?:\((?:[^()"]|"(?:[^"\\]|\\.)*"|\([^()]*\))*\))?'
TYPE_DECL = re.compile(r'(?m)^(\s*)((?:@[\w.]+' + ANN_ARGS + r'\s*)*)(?:public\s+|protected\s+|private\s+)?(?:static\s+)?(?:final\s+|abstract\s+|sealed\s+)*'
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
        v = gaps[table][0]
        return v if re.match(r'^[A-Z]+\d', v) else ''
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



# ---------------------------------------------------------------- Pocket（Android 手持收银）
POCKET = os.path.abspath(os.path.join(ROOT, '..', 'pocket', 'android'))


def api_key(verb, path):
    p = path.split('?')[0]
    p = re.sub(r'\$\{[^}]*\}|\$\w+|\{[^}]*\}|:\w+', '{}', p)
    p = re.sub(r'/+', '/', p).rstrip('/') or '/'
    return f'{verb.upper()} {p}'


def parse_pocket():
    calls, screens = [], []
    if not os.path.isdir(POCKET):
        return None, None
    for base in ('core', 'feature', 'app'):
        for dirpath, dirnames, filenames in os.walk(os.path.join(POCKET, base)):
            dirnames[:] = [d for d in dirnames if d not in ('build', 'test', 'androidTest', '.gradle')]
            for fn in filenames:
                if not fn.endswith('.kt'):
                    continue
                full = os.path.join(dirpath, fn)
                rel = os.path.relpath(full, POCKET)
                if f'{os.sep}src{os.sep}main{os.sep}' not in rel:
                    continue
                text = open(full, encoding='utf-8').read()
                parts = rel.split(os.sep)
                module = f'{parts[0]}/{parts[1]}'
                consts = dict(re.findall(r'(?:const\s+)?va[lr]\s+(\w+)\s*(?::\s*String)?\s*=\s*"([^"$]*)"', text))
                wrappers = {}
                funs = [(m.start(), m.group(1)) for m in re.finditer(r'\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?(\w+)\s*\(', text)]
                for m in re.finditer(r'@Composable[^\n]*\n(?:\s*@\w+[^\n]*\n)*\s*(?:internal\s+|private\s+)?fun\s+(\w+Screen)\s*\(', text):
                    screens.append((module, m.group(1), f'{rel}:{text[:m.start()].count(chr(10)) + 2}'))
                for m in re.finditer(r'ApiRequest(?:<[^>]*>)?\(', text):
                    i, depth = m.end(), 1
                    while i < len(text) and depth:
                        depth += {'(': 1, ')': -1}.get(text[i], 0)
                        i += 1
                    args = text[m.end():i - 1]
                    first = re.match(r'\s*("(?:[^"\\]|\\.)*"|[\w.]+)', args)
                    if not first:
                        continue
                    raw = first.group(1)
                    func = next((n for pos, n in reversed(funs) if pos < m.start()), '')
                    if raw.startswith('"'):
                        path = raw[1:-1]
                        path = re.sub(r'\$\{?(\w+)\}?', lambda c: consts.get(c.group(1), '${' + c.group(1) + '}'), re.sub(r'\$\{[^}]*[.(][^}]*\}', '{}', path))
                    elif raw.split('.')[-1] in consts:
                        path = consts[raw.split('.')[-1]]
                    else:
                        # 辅助函数：路径是参数，真实路径在调用它的地方
                        wrappers[func] = (re.search(r'\bmethod\s*=\s*"([A-Z]+)"', args) or [None, 'GET'])[1]
                        continue
                    verb = (re.search(r'\bmethod\s*=\s*"([A-Z]+)"', args) or [None, 'GET'])[1]
                    tm = re.search(r'\btemplate\s*=\s*"([^"]*)"', args)
                    tmpl = tm.group(1) if tm else path
                    line = text[:m.start()].count('\n') + 1
                    calls.append({'module': module, 'file': f'{rel}:{line}', 'func': func, 'verb': verb, 'path': tmpl,
                                  'key': api_key(verb, tmpl) if not tmpl.startswith('<') else f'{verb} {tmpl}'})
                for w, wverb in wrappers.items():
                    if not w:
                        continue
                    for cm in re.finditer(r'(?<![\w.])' + re.escape(w) + r'(?:<[^>()]*>)?\(\s*"((?:[^"\\]|\\.)*)"', text):
                        path = re.sub(r'\$\{?(\w+)\}?', lambda c: consts.get(c.group(1), '${' + c.group(1) + '}'), re.sub(r'\$\{[^}]*[.(][^}]*\}', '{}', cm.group(1)))
                        tail = text[cm.end():cm.end() + 300]
                        vm = re.match(r'[^)]*?\bmethod\s*=\s*"([A-Z]+)"', tail)
                        verb = vm.group(1) if vm else wverb
                        caller = next((n for pos, n in reversed(funs) if pos < cm.start()), '')
                        line = text[:cm.start()].count('\n') + 1
                        calls.append({'module': module, 'file': f'{rel}:{line}', 'func': caller, 'verb': verb, 'path': path,
                                      'key': api_key(verb, path)})
    return calls, screens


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

    pocket_calls, pocket_screens = parse_pocket()
    pocket_keys = defaultdict(list)
    for c in (pocket_calls or []):
        pocket_keys[c['key']].append(c)
    controllers, all_eps, epmeth = [], [], {}
    METH = re.compile(r'(?:\s*@[\w.]+' + ANN_ARGS + r')*\s*(?:public|protected|private)?\s*(?:static\s+)?[\w<>\[\],.? ]+?\s+(\w+)\s*\(')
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
            mn = METH.match(t.body, mm.end())
            mname = mn.group(1) if mn else ''
            for cp in cls_paths:
                for mp in mapping_paths(mm.group(2), t.simple, consts):
                    path = ('/' + cp.strip('/') + '/' + mp.strip('/')).replace('//', '/').rstrip('/') or '/'
                    eps.append((verb, path))
                    epmeth[(t.fqn, verb, path)] = mname
                    all_eps.append((t, verb, path, mname))
        if not eps:
            continue
        seen, ms = closure(f)
        tables = set()
        for m in ms:
            tables |= set(mappers[m][1])
        used = any(pocket_keys.get(api_key(v, p)) or (v == 'ANY' and any(pocket_keys.get(api_key(x, p)) for x in ('GET', 'POST', 'PUT', 'DELETE'))) for v, p in eps)
        if not any(TRADE_SCOPE.match(x) for x in tables) and not used:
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
              f'> 生成：`python3 backend/scripts/trade-dev-inventory.py`。方案编号见 [README](../README.md)。'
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
    rows = [['设计表', '设计库', '现有Mapper（(SQL)=手写SQL读写）', '现有句柄', '目标实体', '目标Mapper', '目标句柄', '状态', '方案', '已生成（M0，store 包）']]
    for tb, db in sorted(design.items()):
        if db not in ('n_trade', 'n_industry'):
            continue
        gen = sorted(m for m in used_tables.get(tb, set()) if m.startswith('ai.neargo.shop.store.'))
        cur = sorted(m for m in used_tables.get(tb, set()) if not m.startswith('ai.neargo.shop.store.'))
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
        if not cur and gen:
            state = '已完成（只剩生成 Mapper）'
        elif owners and tb.startswith('ord_') and all(industry_of_module(types[m].module) != '基座' for m in owners):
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
                     tgt_mapper, tgt_handle, state, plan, ' '.join(types[m].fqn.replace('ai.neargo.shop.', '') for m in gen)])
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

    # ================================================================ 分层输出（00-整理策略）
    in_scope = {t.fqn for t, *_ in controllers}
    ep_plan = {(r[2], r[3], r[4]): r[7] for r in outputs['endpoints.tsv'][1:]}
    ep_tables = {(r[2], r[3], r[4]): r[6] for r in outputs['endpoints.tsv'][1:]}
    short = lambda f: f.replace('ai.neargo.shop.', '')
    backend_by_key = defaultdict(list)
    for t, verb, path, mname in all_eps:
        backend_by_key[api_key(verb if verb != 'ANY' else 'GET', path)].append((t, verb, path, mname))
        if verb == 'ANY':
            for v in ('POST', 'PUT', 'DELETE'):
                backend_by_key[api_key(v, path)].append((t, verb, path, mname))

    # 01-页面
    pc = pocket_calls or []
    rows = [['模块', '位置', '函数', '方法', '路径模板', '键', '服务端 Controller#方法', '端', '行业', '方案']]
    missing = []
    # 路径不放编号的新路径由网关别名改写到现有端点（TDD-pocket接口路径对齐）：按别名表解析
    aliases = {}
    alias_file = os.path.join(ROOT, 'backend/shop-gateway/src/main/resources/gateway/biz-noid-aliases.tsv')
    if os.path.exists(alias_file):
        for line in open(alias_file, encoding='utf-8'):
            cols = line.rstrip('\n').split('\t')
            if len(cols) in (3, 4) and not line.startswith('#'):
                aliases[api_key(cols[0], cols[1])] = api_key(cols[3] if len(cols) == 4 else cols[0], cols[2])
    for c in sorted(pc, key=lambda c: (c['module'], c['file'])):
        hits = backend_by_key.get(c['key'], [])
        note = ''
        if not hits and c['key'] in aliases:
            hits, note = backend_by_key.get(aliases[c['key']], []), '（网关别名）'
        if not hits and ' {}/' in c['key']:
            # 路径前缀是运行时变量：按后缀唯一匹配
            verb_, suffix = c['key'].split(' ', 1)
            cand = [h for k, hs in backend_by_key.items() if k.startswith(verb_ + ' ') and k.endswith(suffix[2:]) for h in hs]
            if len({(h[0].fqn, h[2]) for h in cand}) == 1:
                hits, note = cand, '（按后缀匹配）'
        if hits:
            t, verb, path, mname = hits[0]
            ctl = f'{short(t.fqn)}#{mname}{note}'
            side, ind = endpoint_side(path), endpoint_industry(t, path)
            plan = ep_plan.get((short(t.fqn), verb, path), '')
        else:
            ctl, side, ind, plan = '缺失', '', '', ''
            missing.append(c)
        rows.append([c['module'], c['file'], c['func'], c['verb'], c['path'], c['key'], ctl, side, ind, plan])
    outputs['01-页面/app-api.tsv'] = rows
    calls_by_module = defaultdict(int)
    for c in pc:
        calls_by_module[c['module']] += 1
    rows = [['模块', 'Screen', '位置', '模块内接口调用点']]
    for m_, sc, loc in sorted(pocket_screens or []):
        rows.append([m_, sc, loc, calls_by_module.get(m_, 0)])
    outputs['01-页面/screens.tsv'] = rows

    # 02-API
    rows = [['端', '行业', '方法', '路径', '键', 'Controller#方法', '交易域', 'Pocket 调用点', 'Pocket 调用方', '可达交易表', '方案']]
    seen_ep = set()
    pocket_used_eps = 0
    for t, verb, path, mname in sorted(all_eps, key=lambda e: (e[2], e[1], e[0].fqn)):
        k = (t.fqn, verb, path)
        if k in seen_ep:
            continue
        seen_ep.add(k)
        key = api_key(verb if verb != 'ANY' else 'GET', path)
        callers = pocket_keys.get(key, []) + ([c for v in ('POST', 'PUT', 'DELETE') for c in pocket_keys.get(api_key(v, path), [])] if verb == 'ANY' else [])
        if callers:
            pocket_used_eps += 1
        rows.append([endpoint_side(path), endpoint_industry(t, path), verb, path, key, f'{short(t.fqn)}#{mname}',
                     '是' if t.fqn in in_scope else '否', len(callers),
                     ' '.join(sorted({f"{c['module'].split('/')[-1]}.{c['func']}" for c in callers})),
                     ep_tables.get((short(t.fqn), verb, path), ''), ep_plan.get((short(t.fqn), verb, path), '')])
    outputs['02-API/api.tsv'] = rows
    api_rows = rows

    # 03-Controller
    by_ctl = defaultdict(list)
    for t, verb, path, mname in all_eps:
        by_ctl[t.fqn].append((verb, path))
    rows = [['Controller', '模块', '行业', '行数', '端点数', '资源数', '直接 Mapper', '依赖服务/端口', 'Pocket 在用端点', '交易域', '方案']]
    for f in sorted(by_ctl):
        t = types[f]
        eps_ = sorted(set(by_ctl[f]))
        res = {'/'.join([x for x in p.split('/') if x and not x.startswith('{')][1:3]) for _, p in eps_}
        deps = graph.get(f, [])
        dm = [d.simple for d in deps if kind.get(d.fqn) == 'Mapper']
        used = sum(1 for v, p in eps_ if pocket_keys.get(api_key(v if v != 'ANY' else 'GET', p)))
        ps = set()
        for v, p in eps_:
            ps |= set(filter(None, ep_plan.get((short(f), v, p), '').split(',')))
        if t.lines > 200:
            ps.add('T8')
        rows.append([short(f), t.module, industry_of_module(t.module), t.lines, len(eps_), len(res), ' '.join(sorted(dm)),
                     ' '.join(sorted(d.simple for d in deps if kind.get(d.fqn) != 'Mapper')), used,
                     '是' if f in in_scope else '否', ','.join(sorted(ps))])
    outputs['03-Controller/controllers.tsv'] = rows
    ctl_rows = rows

    # 统计辅助
    def dist(vals, edges):
        out, prev = [], 0
        for e in edges:
            out.append(sum(1 for v in vals if prev < v <= e))
            prev = e
        out.append(sum(1 for v in vals if v > edges[-1]))
        return out

    def pct(vals, q):
        v = sorted(vals)
        return v[min(len(v) - 1, int(len(v) * q))] if v else 0

    hdr = lambda title: [f'# {title}', '', '> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。', '']

    # 01-页面 README
    mods = sorted(calls_by_module)
    scr_by_mod = defaultdict(int)
    for m_, *_ in (pocket_screens or []):
        scr_by_mod[m_] += 1
    md = hdr('01 页面层 · Pocket')
    if pocket_calls is None:
        md += ['本机没有 `../pocket/android`，本层未生成。']
    else:
        keys = {c['key'] for c in pc}
        md += [f'- Screen {len(pocket_screens)} 个；`ApiRequest` 调用点 {len(pc)} 处，去重接口 {len(keys)} 个；'
               f'服务端对不上的调用点 {len(missing)} 处（{len({c["key"] for c in missing})} 个接口）。',
               '- 每个页面首屏发哪些请求、串并行与 N+1，静态解析判不准，见专题 [商品服务菜品](../10-关联/商品服务菜品.md) 与 [审查](../20-审查/页面与API.md)。', '',
               '| 模块 | Screen | 调用点 | 去重接口 | 对不上 |', '|---|---:|---:|---:|---:|']
        for m_ in sorted(set(mods) | set(scr_by_mod)):
            ks = {c['key'] for c in pc if c['module'] == m_}
            mi = {c['key'] for c in missing if c['module'] == m_}
            md.append(f'| {m_} | {scr_by_mod.get(m_, 0)} | {calls_by_module.get(m_, 0)} | {len(ks)} | {len(mi)} |')
        md += ['', '**服务端对不上的接口**（前端调了、服务端按路径模板找不到；可能是路径参数写法或已下线）', '']
        for k in sorted({c['key'] for c in missing}):
            who = sorted({f"{c['module'].split('/')[-1]}.{c['func']}" for c in missing if c['key'] == k})
            md.append(f'- `{k}` ← {", ".join(who)}')
        md += ['', '明细：[screens.tsv](screens.tsv)（页面）、[app-api.tsv](app-api.tsv)（调用点 → 服务端）。']
    outputs['01-页面/README.md'] = md

    # 02-API README
    sides = defaultdict(lambda: defaultdict(int))
    for r in api_rows[1:]:
        sides[r[0]][r[1]] += 1
    used_rows = [r for r in api_rows[1:] if int(r[7]) > 0]
    md = hdr('02 API 层 · 服务端端点')
    md += [f'- 端点 {len(api_rows) - 1} 个（交易域 {sum(1 for r in api_rows[1:] if r[6] == "是")} 个）；Pocket 在用 {len(used_rows)} 个；'
           f'Pocket 调了但服务端找不到 {len({c["key"] for c in missing})} 个（见 [页面层](../01-页面/README.md)）。', '',
           '| 端 \\ 行业 | 零售 | 美业 | 餐饮 | 合计 |', '|---|---:|---:|---:|---:|']
    for sd in ('B端', '运营端', 'C端', '内部', '支付', '其他'):
        if sd in sides:
            r = sides[sd]
            md.append(f'| {sd} | {r.get("零售", 0)} | {r.get("美业", 0)} | {r.get("餐饮", 0)} | {sum(r.values())} |')
    by_mod_used = defaultdict(int)
    for r in used_rows:
        by_mod_used[r[0]] += 1
    md += ['', f'**Pocket 在用端点按端**：' + '；'.join(f'{k} {v}' for k, v in sorted(by_mod_used.items())), '',
           '**Pocket 调用点最多的端点**（同一端点被多处调用，优先看是否可合并或缓存）', '', '| 端点 | 调用点 | 调用方 |', '|---|---:|---|']
    for r in sorted(used_rows, key=lambda r: -int(r[7]))[:15]:
        md.append(f'| `{r[2]} {r[3]}` | {r[7]} | {r[8][:120]} |')
    md += ['', '明细：[api.tsv](api.tsv)。']
    outputs['02-API/README.md'] = md

    # 03-Controller README
    lines_ = [int(r[3]) for r in ctl_rows[1:]]
    md = hdr('03 Controller 层')
    md += [f'- Controller {len(ctl_rows) - 1} 个（交易域 {sum(1 for r in ctl_rows[1:] if r[9] == "是")} 个、Pocket 在用 {sum(1 for r in ctl_rows[1:] if int(r[8]) > 0)} 个）。',
           f'- 行数分布 ≤200 / 200–500 / 500–1000 / >1000：{" / ".join(map(str, dist(lines_, [200, 500, 1000])))}；'
           f'跨 ≥3 个资源的 {sum(1 for r in ctl_rows[1:] if int(r[5]) >= 3)} 个；直接注入 Mapper（越层）{sum(1 for r in ctl_rows[1:] if r[6])} 个。', '',
           '**直接注入 Mapper 的 Controller**', '']
    for r in ctl_rows[1:]:
        if r[6]:
            md.append(f'- `{r[0]}` → {r[6]}')
    md += ['', '**资源最多的 Controller**（规范 §七：按业务资源一个 Controller）', '', '| Controller | 资源数 | 端点数 | 行数 |', '|---|---:|---:|---:|']
    for r in sorted(ctl_rows[1:], key=lambda r: -int(r[5]))[:12]:
        md.append(f'| `{r[0]}` | {r[5]} | {r[4]} | {r[3]} |')
    md += ['', '明细：[controllers.tsv](controllers.tsv)。']
    outputs['03-Controller/README.md'] = md

    # 04-Service README
    svc_rows = outputs['classes.tsv']
    sl = [int(r[4]) for r in svc_rows[1:]]
    cross = [r for r in svc_rows[1:] if r[6] and any(m and not m.startswith(tuple()) for m in r[6].split())]
    md = hdr('04 Service 层')
    md += [f'- 入口可达的服务层类 {len(svc_rows) - 1} 个；行数 ≤200 / 200–1000 / >1000：{" / ".join(map(str, dist(sl, [200, 1000])))}'
           f'（规范：单类 ≤200 行）。', '', '**>1000 行**', '', '| 类 | 行数 | 方案 |', '|---|---:|---|']
    for r in sorted(svc_rows[1:], key=lambda r: -int(r[4])):
        if int(r[4]) > 1000:
            md.append(f'| `{r[0]}` | {r[4]} | {r[8]} |')
    md += ['', '明细：[services.tsv](services.tsv)。']
    outputs['04-Service/README.md'] = md

    # 05-Mapper README
    mrows = outputs['mappers.tsv']
    hd = defaultdict(int)
    for r in mrows[1:]:
        hd[r[3]] += 1
    tm = outputs['target-mappers.tsv']
    tst = defaultdict(int)
    for r in tm[1:]:
        tst[re.sub(r'^\d+ 个', 'N 个', r[7].split('（')[0])] += 1
    md = hdr('05 Mapper 层')
    md += [f'- Mapper {len(mrows) - 1} 个；句柄分布：' + '；'.join(f'{k} {v}' for k, v in sorted(hd.items(), key=lambda x: -x[1])),
           f'- 碰非设计表的 {sum(1 for r in mrows[1:] if r[6])} 个；句柄库 ≠ 设计库 {sum(1 for r in mrows[1:] if "≠" in r[8])} 个（方案 H1）。',
           f'- 设计表 → 目标 Mapper（n_trade + n_industry {len(tm) - 1} 张，阶段验收表）：' + '；'.join(f'{k} {v}' for k, v in sorted(tst.items())), '',
           '明细：[mappers.tsv](mappers.tsv)（现有 Mapper → 表 → 句柄 → 库）、[target-mappers.tsv](target-mappers.tsv)（设计表 → 目标实体与 Mapper）。']
    outputs['05-Mapper/README.md'] = md

    # 06-数据库 README
    trows = outputs['tables.tsv']
    lib = defaultdict(lambda: [0, 0])
    for r in trows[1:]:
        lib[r[2] or '（非设计）'][0 if r[3] == '是' else 1] += 1
    md = hdr('06 数据库层')
    md += [f'- 代码在用的交易域表 {len(trows) - 1} 张：设计表 {sum(1 for r in trows[1:] if r[3] == "是")}、非设计表 {sum(1 for r in trows[1:] if r[3] == "否")}。', '',
           '| 设计库 | 设计表 | 非设计表 |', '|---|---:|---:|']
    for k, (a, b) in sorted(lib.items()):
        md.append(f'| {k} | {a} | {b} |')
    multi = sorted(trows[1:], key=lambda r: -len(r[8].split()))[:12]
    md += ['', '**被最多 Mapper 碰的表**（一表多写，收口对象）', '', '| 表 | Mapper 数 | 方案 |', '|---|---:|---|']
    for r in multi:
        md.append(f'| `{r[0]}` | {len(r[8].split())} | {r[7]} |')
    md += ['', '明细：[tables.tsv](tables.tsv)。']
    outputs['06-数据库/README.md'] = md

    # ---------------------------------------------------------------- 方法级链路（端点 → 服务方法 → Mapper → 表）
    FIELD_DECL = re.compile(r'(?m)^\s*(?:@\w+(?:\([^)]*\))?\s*)*(?:private|protected|public)?\s*(?:final\s+)?([A-Z][\w.]*)(?:<\s*([\w.]+)[^;=]*>)?\s+(\w+)\s*(?:=[^;]*)?;')
    WRAP = {'ObjectProvider', 'Provider', 'Optional', 'Supplier', 'List', 'Set', 'Collection'}

    def fields_of(t):
        out = {}
        for tn, inner, fname in FIELD_DECL.findall(t.body):
            name = inner if tn.split('.')[-1] in WRAP and inner else tn
            r = resolve(name, t, by_simple, types)
            if r:
                out[fname] = r
        return out

    def method_body(t, mname):
        for mm in re.finditer(r'(?m)^\s*(?:@\w+' + ANN_ARGS + r'\s*)*(?:public|protected|private)?\s*(?:static\s+)?(?:final\s+)?(?:<[^>]*>\s*)?[\w<>\[\],.? ]+\s+' + re.escape(mname) + r'\s*\([^;{]*\)\s*(?:throws[^{]*)?\{', t.body):
            st = mm.end() - 1
            return t.body[st:block_end(t.body, st) + 1]
        return ''

    def calls_in(t, body):
        fs = fields_of(t)
        out = []
        body = re.sub(r'\b(\w+)\s*\.\s*(?:getObject|getIfAvailable|getIfUnique|get|orElseThrow)\s*\(\s*\)\s*\.', r'\1.', body)
        for fname, meth in re.findall(r'\b(\w+)\s*\.\s*(\w+)\s*\(', body):
            if fname in fs:
                out.append((fs[fname], meth))
        return out

    chain_cache = {}

    def method_chain(fqn, mname, depth=0, seen=None):
        """→ [(层级, 类简名, 方法, 行数, [(Mapper简名, 表, 句柄)])]"""
        key = (fqn, mname, depth)
        if key in chain_cache:
            return chain_cache[key]
        seen = seen or set()
        if (fqn, mname) in seen or depth > 3:
            return []
        seen.add((fqn, mname))
        t = types.get(fqn)
        if not t:
            return []
        body = method_body(t, mname) or ''
        # 本类内部调用的方法一并展开（私有辅助方法里常常才是读写库的地方）
        own, frontier = {mname}, [body]
        for _ in range(2):
            nxt = []
            for b in frontier:
                for callee in sorted(set(re.findall(r'(?<![\w.])(?:this\s*\.\s*)?([a-z]\w*)\s*\(', b))):
                    if callee not in own and callee not in ('if', 'for', 'while', 'switch', 'return', 'catch', 'synchronized', 'super', 'this'):
                        cb = method_body(t, callee)
                        if cb:
                            own.add(callee)
                            nxt.append(cb)
            body += ''.join(nxt)
            frontier = nxt
        out = []
        maps = []
        for dep, meth in calls_in(t, body):
            if kind.get(dep.fqn) == 'Mapper':
                h, tb = mappers[dep.fqn]
                maps.append((dep.simple, ','.join(tb), h))
        out.append((depth, t.simple, mname, t.lines, sorted(set(maps))))
        for dep, meth in calls_in(t, body):
            if kind.get(dep.fqn) == 'Mapper':
                continue
            for im in (expand(dep) or [dep]):
                if im.fqn in types and kind.get(im.fqn) != 'Config' and (kind.get(im.fqn) != 'Other' or graph.get(im.fqn)) \
                        and not im.simple.startswith('Remote'):
                    out += method_chain(im.fqn, meth, depth + 1, seen)
        chain_cache[key] = out
        return out

    # ---------------------------------------------------------------- 专题：商品服务菜品（Pocket 页面 → … → 表）
    topic_dir = os.path.join(OUT, '10-关联')
    pages_tsv = os.path.join(topic_dir, '商品服务菜品-页面接口.tsv')
    comp_tsv = os.path.join(topic_dir, '复合加载.tsv')
    if os.path.exists(pages_tsv):
        prow = list(csv.DictReader(open(pages_tsv, encoding='utf-8'), delimiter='\t'))
        comp = defaultdict(list)
        if os.path.exists(comp_tsv):
            for r in csv.DictReader(open(comp_tsv, encoding='utf-8'), delimiter='\t'):
                comp[r['名称']].append(r)

        def backend_of(verb, path):
            hits = backend_by_key.get(api_key(verb, path), [])
            return hits[0] if hits else None

        def chain_rows(verb, path):
            hit = backend_of(verb, path)
            if not hit:
                return None
            t, v, pth, mname = hit
            return t, mname, method_chain(t.fqn, mname)

        md = ['# 专题 · 商品 / 服务 / 菜品：Pocket 页面 → API → Controller → Service → Mapper → 表', '',
              '> 生成：`python3 backend/scripts/trade-dev-inventory.py`。页面到接口的人工核对写在 [商品服务菜品-页面接口.tsv](商品服务菜品-页面接口.tsv)，'
              '复合加载（如美业 `board()`）的组成写在 [复合加载.tsv](复合加载.tsv)；服务端链路由生成器按**方法级**解析（Controller 方法体里调用的服务方法 → 该方法用到的 Mapper）。'
              '性能结论见 [审查 · 页面与 API](../20-审查/页面与API.md)。', '']
        # 页面汇总
        pages = defaultdict(list)
        for r in prow:
            pages[(r['行业'], r['页面'])].append(r)
        md += ['## 1 页面汇总', '', '| 行业 | 页面 | Screen | 首屏请求（固定 + N；`catalog` 只在冷启动、内存已有时为 0） | 首屏串行段 | N+1 | 操作接口 |', '|---|---|---|---|---:|---|---:|']
        for (ind, pg), rs in sorted(pages.items()):
            fixed, nplus, serial, ops = 0, [], 0, 0
            for r in rs:
                if r['时机'] == '首屏':
                    if r['方法'] == 'BOARD':
                        for c in comp.get(r['路径模板'], []):
                            if c['方法'] in ('—',):
                                continue
                            if c['N+1']:
                                nplus.append(f"{c['路径模板']}×（{c['N+1']}）")
                            elif not c['条件'] and c['方法'] != 'CATALOG':
                                fixed += 1
                    else:
                        if r['N+1']:
                            nplus.append(f"{r['路径模板']}×（{r['N+1']}）")
                        else:
                            fixed += 1
                    if r['时序'].startswith('串行'):
                        serial += 1
                elif r['方法'] not in ('—',):
                    ops += 1
            n = f'{fixed}' + (f' + {len(nplus)} 组 N' if nplus else '')
            md.append(f"| {ind} | {pg} | `{rs[0]['Screen']}` | {n} | {serial} | {'；'.join(nplus) or '—'} | {ops} |")
        # 页面明细
        md += ['', '## 2 页面 → 接口', '']
        for (ind, pg), rs in sorted(pages.items()):
            md += [f"### {ind} · {pg}（`{rs[0]['Screen']}`，{rs[0]['位置']}）", '', '| 时机 | # | 接口 | 时序 | N+1 | 来源 | 备注 |', '|---|---:|---|---|---|---|---|']
            for r in rs:
                api = f"`{r['方法']} {r['路径模板']}`" if r['方法'] not in ('BOARD', '—') else (f"复合 `{r['路径模板']}`" if r['方法'] == 'BOARD' else f"（{r['路径模板']}）")
                md.append(f"| {r['时机']} | {r['顺序']} | {api} | {r['时序']} | {r['N+1'] or ''} | {r['来源函数']} | {r['备注']} |")
            md.append('')
        if comp:
            md += ['### 复合加载的组成', '', '| 名称 | # | 接口 | 时序 | N+1 | 条件 | 来源 |', '|---|---:|---|---|---|---|---|']
            for name, rs in comp.items():
                for c in rs:
                    md.append(f"| {name} | {c['顺序']} | `{c['方法']} {c['路径模板']}` | {c['时序']} | {c['N+1']} | {c['条件']} | {c['来源']} |")
            md.append('')
        # 接口 → 服务端链路
        apis = []
        for r in prow:
            if r['方法'] == 'BOARD':
                for c in comp.get(r['路径模板'], []):
                    if c['方法'] in ('GET', 'POST', 'PUT', 'DELETE'):
                        apis.append((c['方法'], c['路径模板']))
            elif r['方法'] in ('GET', 'POST', 'PUT', 'DELETE'):
                apis.append((r['方法'], r['路径模板']))
        md += ['## 3 接口 → Controller → Service → Mapper → 表', '',
               '每个接口一张表：「层」0 是 Controller 方法，1、2… 是它逐层调用的服务方法；「Mapper → 表」只列该方法体里直接用到的。', '']
        topic_tables = defaultdict(set)
        for verb, path in sorted(set(apis)):
            res = chain_rows(verb, path)
            md.append(f'### `{verb} {path}`')
            md.append('')
            if not res:
                md += ['服务端**没有**匹配的端点。', '']
                continue
            t, mname, ch = res
            md += [f'Controller：`{short(t.fqn)}#{mname}`（{t.lines} 行）', '', '| 层 | 类#方法 | 类行数 | Mapper → 表（句柄） |', '|---:|---|---:|---|']
            for d, cls, mn, ln, ms_ in ch:
                mtxt = '；'.join(f'`{a}` → {b}（{c}）' for a, b, c in ms_) or ''
                md.append(f'| {d} | `{cls}#{mn}` | {ln} | {mtxt} |')
                for a, b, c in ms_:
                    for tb in b.split(','):
                        if tb:
                            topic_tables[tb].add(f'{verb} {path}')
            md.append('')
        # 表汇总
        md += ['## 4 涉及的表', '', '| 表 | 设计库 | 设计表 | 方案 | 被哪些接口读写 |', '|---|---|---|---|---|']
        for tb in sorted(topic_tables):
            md.append(f"| `{tb}` | {design.get(tb, '')} | {'是' if tb in design else '否'} | {table_plan(tb, design, gaps)} | {'；'.join(sorted(topic_tables[tb]))} |")
        outputs['10-关联/商品服务菜品.md'] = md

    # 改名入层目录
    for old_, new_ in (('tables.tsv', '06-数据库/tables.tsv'), ('mappers.tsv', '05-Mapper/mappers.tsv'),
                       ('target-mappers.tsv', '05-Mapper/target-mappers.tsv'), ('classes.tsv', '04-Service/services.tsv'),
                       ('endpoints.tsv', '10-关联/交易链路.tsv')):
        outputs[new_] = outputs.pop(old_)
    for name in [k for k in outputs if k.endswith('.md') and '/' not in k]:
        outputs['10-关联/' + name] = outputs.pop(name)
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
                os.makedirs(os.path.dirname(path), exist_ok=True)
                with open(path, 'w', encoding='utf-8') as fh:
                    fh.write(content)
    if check:
        print('✗ 清单与代码不一致：' + ', '.join(diff) if diff else '✓ 清单与代码一致')
        sys.exit(1 if diff else 0)
    print(f'wrote {len(files)} files to {os.path.relpath(OUT, ROOT)}' + (f' (changed: {", ".join(diff)})' if diff else ''))
