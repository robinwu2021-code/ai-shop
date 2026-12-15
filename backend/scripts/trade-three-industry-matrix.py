#!/usr/bin/env python3
"""三业态 × 环节矩阵（交易开发清单/10-关联/商品到订单-三业态.tsv）。

只读：合成 05-Mapper/mappers.tsv（Mapper→表→句柄→.81库）、06-数据库/tables.tsv（表→处置/去向/方案）、
设计 DDL（design/schema/ddl 下全部库）与 .61 表清单快照（代码与81库对账/db61-tables-20261201.tsv）。
用法：python3 backend/scripts/trade-three-industry-matrix.py > docs/technical/交易开发清单/10-关联/商品到订单-三业态.tsv
（先跑 trade-dev-inventory.py 刷新两份输入）。"""
import csv, re, sys, collections, pathlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
D = ROOT / "docs/technical/交易开发清单"
DDL = ROOT / "docs/technical/design/schema/ddl"


def ddl_tables(name):
    return set(re.findall(r"CREATE TABLE (?:IF NOT EXISTS )?`?([a-z0-9_]+)", (DDL / name).read_text()))


trade = ddl_tables("05-n_trade.sql")
ind = ddl_tables("06-n_industry.sql")
design = {t: re.sub(r"^\d+-|\.sql$", "", f.name) for f in sorted(DDL.glob("*.sql")) for t in ddl_tables(f.name)}

STAGES = [
    ("1 商品/SKU/价格", r"^(prd_|fnb_(dish|bundle|menu|modifier|option|combo|recipe|station_req|sold_out|item)|bty_(service_item|project|package|card_template))"),
    ("2 购物车", r"^(ord_cart|trd_cart|fnb_check_cart|fnb_cart)"),
    ("3 报价/结账", r"^(ord_price_quote|ord_pricing|ord_checkout_(?!payment)|ord_channel_quote|ord_ent_|ord_manual_price|ord_pos_activity|ord_legacy_coupon|ord_create_intent)"),
    ("4 下单/容器", r"^(ord_pay_group|ord_store_order|ord_item|ord_business_day|ord_offline_draft|ord_visit|ord_appointment|ord_industry_order|ord_store_order|fnb_check$|fnb_check_|fnb_order|fnb_table|fnb_seat|fnb_core_order|bty_work_order|bty_appointment|ord_request_receipt)"),
    ("5 收款", r"^(ord_payment|ord_offline_record|ord_store_collection|ord_split|ord_checkout_payment|stl_payment|ord_ent_payment|fnb_settlement|fnb_charge|fnb_core_line_alloc|fnb_close|fnb_business_share|bty_checkout|bty_payment)"),
    ("6 子单/履约/执行", r"^(ord_fulfillment|ord_execution|ord_assignment|ord_industry_fulfillment|ful_|ord_shipment|ord_service_execution|ord_manual_service|fnb_(kitchen|production|ticket|kds|station|pass|serve|dining_service|custody|handover)|bty_(service|step|technician|execution)|ind_|rsv_|mch_resource|mch_booking|mch_schedule|chn_|ord_channel_(?!quote|after)|cmt_|rfq_)"),
    ("7 售后", r"^(ord_after_sale|ord_refund|ord_channel_after_sale|ord_industry_amendment|ord_points_refund|fnb_(refund|void|return))"),
    ("8 开票", r"^(ord_invoice|ivc_|ord_industry_order_source)"),
]

def stage(t):
    for name, rx in STAGES:
        if re.match(rx, t):
            return name
    return None

snap = {}
for line in open(ROOT / "deploy/ume/v2-166-release/代码与81库对账/db61-tables-20261201.tsv"):
    db, t, kind, n = (line.rstrip("\n").split("\t") + ["", "", "", ""])[:4]
    snap[(db, t)] = int(n or 0)
tables = {}
with open(D / "06-数据库/tables.tsv") as f:
    for r in csv.DictReader(f, delimiter="\t"):
        tables[r["表"]] = r

rows = collections.defaultdict(lambda: {"ind": set(), "handle": set(), "db": set(), "mappers": set()})
with open(D / "05-Mapper/mappers.tsv") as f:
    for r in csv.DictReader(f, delimiter="\t"):
        for t in filter(None, r["表"].split(",")):
            if not stage(t):
                continue
            x = rows[t]
            x["ind"].add({"基座": "基座"}.get(r["行业"], r["行业"]))
            x["handle"].add(r["句柄"])
            x["db"].add(r[".81库"])
            x["mappers"].add(r["Mapper"].rsplit(".", 2)[-2] + "." + r["Mapper"].rsplit(".", 1)[-1] if r["Mapper"].count(".") > 1 else r["Mapper"])
for t, r in tables.items():  # tables.tsv 里有、mappers.tsv 里没有（JDBC/插件）的也列上
    if stage(t) and t not in rows:
        rows[t]["handle"].add(re.sub(r"\(.*", "", r["代码句柄(.81库)"]) or "?")
        rows[t]["db"].add(re.sub(r".*\((.*)\)", r"\1", r["代码句柄(.81库)"]) or "?")


def status(t, x):
    if t in trade:
        hs = x["handle"] - {"trade", "product", "beautyTrade"}
        return "设计表·交易句柄" if not hs else "设计表·有挂错句柄(" + ",".join(sorted(hs)) + ")"
    if t in ind:
        return "设计表·行业库" if x["handle"] <= {"industry"} else "设计表·行业库·有挂错句柄"
    if t in design:
        return "设计表·" + design[t]
    if x["handle"] == {"pay"}:
        return "支付服务自有"
    if t.startswith("trd_"):
        return "旧表·trd_"
    if t.startswith("fnb_"):
        return "餐饮私有·非设计"
    if t.startswith("bty_"):
        return "美业私有·非设计"
    return "旧表·非设计"


def bizz(t, x):
    s = set(x["ind"])
    if t.startswith("fnb_"):
        s.add("餐饮")
    if t.startswith("bty_"):
        s.add("美业")
    if not s:
        s.add("基座")
    return "、".join(sorted(s, key=["基座", "餐饮", "美业"].index))

def cnt(db, t):
    return str(snap[(db, t)]) if (db, t) in snap else "无表"


def have(t, x):
    res = []
    for db in sorted(x["db"]):
        if "支付服务" in db or db in ("?", ""):
            continue
        res.append(db + ("✓" if (db, t) in snap else "✗"))
    return ",".join(res) or "—"

out = csv.writer(sys.stdout, delimiter="\t", lineterminator="\n")
out.writerow(["环节", "表", "业态(使用方)", "设计归属", "状态", "句柄", ".81库", "拆库处置", "目标表/并入", "方案", ".81所连库有表", "n_trade_full行(12-01)", "n_trade_v2行(12-01)", "Mapper数", "Mapper(前5)"])
for t in sorted(rows, key=lambda t: (stage(t), t)):
    x = rows[t]
    tr = tables.get(t, {})
    des = "n_trade_full" if t in trade else design.get(t) or tr.get("设计库") or "—"
    ms = sorted(x["mappers"])
    out.writerow([stage(t), t, bizz(t, x), des, status(t, x), ",".join(sorted(x["handle"])), ",".join(sorted(x["db"])),
                  tr.get("拆库处置", ""), tr.get("目标表/并入", "").replace("\t", " ")[:120], tr.get("方案", ""), have(t, x), cnt("n_trade_full", t), cnt("n_trade_v2", t), len(ms), " ".join(ms[:5])])
