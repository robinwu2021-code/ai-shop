#!/usr/bin/env python3
"""把运营端和收银台的界面扫成一份清单（JSON + 可发布的 HTML）。

用法：
  python3 scripts/gen-ui-catalog.py            重新生成
  python3 scripts/gen-ui-catalog.py --check    只校验（pre-push 闸门用；不一致就退出 1）

来源都是**代码里已有的真源**，不手工维护第二份：
  · checkout-h5 → 收银台路由
  · ops-web        → `lib/nav.ts`（模块 → 子功能，带权限码与矩阵编号）
  · 原型 → prototypes/registry.json（每一屏挂的端与路由；路由还没建的列成「原型」行）

为什么不手工列：手工清单第二周就会漏。凡是加了一页而清单没变的，
都说明清单该重新生成 —— 所以它必须能一条命令跑出来。
"""
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
OUT_JSON = ROOT / "docs/technical/design/ui-catalog.json"
OUT_HTML = ROOT / "docs/technical/design/ui-catalog.page.html"  # 见文件末尾的说明

# 路由前缀 → 功能域。加了新页面而它落进「其它」，就该在这里补一行
DOMAINS = [
    ("工作台", ["home"]),
    ("订单与履约", ["orders", "order", "verify", "picking", "delivery", "after-sale",
                     "cart", "checkout", "pay", "order-confirm"]),
    ("商品", ["goods", "goods-list", "goods-edit", "goods-publish", "goods-detail", "search", "category", "my-specs", "store-categories"]),
    ("门店", ["stores", "store", "store-notice", "store-scope", "store-pick", "qualifications"]),
    ("会员与营销", ["customers", "marketing", "coupons", "member", "cards", "members",
                    "member-detail", "member-tag", "member-segment",
                    "member-tags", "member-settings", "segments", "coupon-edit", "coupon-issue", "member-card",
                    "coupon", "coupon-send", "coupon-issues", "coupon-code",
                    "platform-activities", "platform-activity-apply"]),
    ("团购与求团", ["groups", "quotes", "requests", "group", "request", "request-create", "group-host",
                    "group-open"]),
    ("钱", ["ops/stores/payment-methods", "ops/stores/channel-environments", "ops/terminals/platform-binding",
            "settle", "payment", "plan", "wallet", "points", "points-records",
            "income", "invoice",
            # 销售发票（ADR-063）：B 端列表 / 详情 / 开票 / 设置，C 端我的发票 / 载具 / 开法
            "sales-invoices", "sales-invoice", "sales-invoice-issue", "invoice-setup", "invoice-carriers", "invoice-choice",
            # 商家端支付（TDD-支付服务-I5接入层 S8）
            "pay-collect", "pay-flow", "pay-qrcodes", "pay-grants"]),
    ("数据", ["stats", "cross-store"]),
    # 进销存（P-18）。**独立成一个域，不并进「商品」** —— 那边管的是
    # 「这件货长什么样、能不能卖」，这边管的是「现在有多少、是怎么变成这么多的」
    ("进销存", ["stock", "stock-detail", "stock-check", "purchase-edit", "stock-docs",
                "stock-out", "transfer", "stock-report", "locations", "suppliers"]),
    ("账号与设置", ["login", "me", "apply", "staff", "staff-detail", "role-detail",
                    "settings", "address", "address-pick", "profile", "legal"]),
    ("消息与评价", ["messages", "reviews", "notice", "review-write"]),
    ("店铺与逛", ["merchant", "merchants", "community"]),
]

def domain_of(path: str, app: str = "") -> str:
    seg = path.split("/")[1] if path.startswith("pages/") else path.strip("/")
    for name, prefixes in DOMAINS:
        if seg in prefixes:
            return name
    return "其它"


def read_ops() -> list[dict]:
    """解析 nav.ts。只认对象字面量里的 href/label/group/matrix/ready/soon 六个键。"""
    src = (ROOT / "ops-web/lib/nav.ts").read_text(encoding="utf-8")
    out: list[dict] = []
    section = None
    for line in src.splitlines():
        s = line.strip()
        if s.startswith("//") or s.startswith("*") or s.startswith("/*"):
            continue
        # section 头：key: "x", label: "商家治理", ... href: "/merchants"
        m = re.match(r'key:\s*"([^"]+)",\s*label:\s*"([^"]+)"', s)
        if m:
            section = m.group(2)
            href = re.search(r'href:\s*"([^"]+)"', s)
            if "children" not in s and href:
                out.append({"app": "ops-web", "route": href.group(1), "title": section,
                            "domain": section, "tab": False, "status": "已实现",
                            "proto": None, "preview": DEV_ORIGIN["ops-web"] + href.group(1)})
            continue
        # 叶子
        if s.startswith("{ href:") or s.startswith("{href:"):
            href = re.search(r'href:\s*"([^"]+)"', s)
            label = re.search(r'label:\s*"([^"]+)"', s)
            if not (href and label):
                continue
            group = re.search(r'group:\s*"([^"]+)"', s)
            matrix = re.search(r'matrix:\s*"([^"]+)"', s)
            soon = "soon: true" in s
            out.append({
                "app": "ops-web",
                "route": href.group(1),
                "title": label.group(1),
                "domain": section or "其它",
                "group": group.group(1) if group else None,
                "matrix": matrix.group(1) if matrix else None,
                "tab": False,
                "status": "待建" if soon else "已实现",
                "proto": proto_of("ops-web", href.group(1).lstrip("/"))[0],
                "protoUrl": proto_of("ops-web", href.group(1).lstrip("/"))[1],
                "preview": DEV_ORIGIN["ops-web"] + href.group(1),
            })
    return out


def read_checkout() -> list[dict]:
    """收银台 H5：路由表 `checkout-h5/src/routes.ts` 是唯一真源（path / title 两个键，一行一条）。"""
    src = (ROOT / "checkout-h5/src/routes.ts").read_text(encoding="utf-8")
    out: list[dict] = []
    for m in re.finditer(r'\{\s*path:\s*"([^"]+)"[^}]*?title:\s*"([^"]+)"', src):
        route, title = m.group(1), m.group(2)
        out.append({
            "app": "checkout-h5", "route": route, "title": title, "domain": "收银", "tab": False, "status": "已实现",
            "proto": proto_of("checkout-h5", route.lstrip("/"))[0],
            "protoUrl": proto_of("checkout-h5", route.lstrip("/"))[1],
            "preview": DEV_ORIGIN["checkout-h5"] + route,
        })
    return out


# 原型稿。**登记表只有一份**：prototypes/registry.json（真源在仓库，claude.ai 上的是发布副本）。
# 此前这里手写了四张表（默认地址、按路由指到哪一份、锚点、还没落地的页面），
# 三份稿子先后覆盖同一批路由时，谁赢取决于几段 update 的先后 —— 没人说得清。
# 现在按登记表的顺序：同一路由被多份登记时排在前面的赢；作废的稿子不参与。
REGISTRY = json.loads((ROOT / "prototypes/registry.json").read_text(encoding="utf-8"))["prototypes"]

#: app → 路由 → (锚点, 原型地址)。锚点可以缺（画布式原型），地址不能缺。
PROTO_BY_ROUTE: dict = {}  # app → 路由 → (锚点 | None, 地址)
#: 登记了路由的屏：(app, 路由, 屏名)。路由还不存在的会在清单里列成「原型」行
PROTO_SCREENS: list = []
for _p in REGISTRY:
    _url = _p.get("artifact") or _p.get("localPreview")
    if _p["status"] == "作废" or not _url:
        continue
    for _s in _p.get("screens", []):
        if not (_s.get("client") and _s.get("route")):
            continue
        _route = _s["route"].lstrip("/")
        _mine = PROTO_BY_ROUTE.setdefault(_s["client"], {})
        if _route in _mine:
            continue
        _mine[_route] = (_s["id"] or None, _url)
        # 清单里那一行叫页面的名字（pageTitle），没写就用屏名
        PROTO_SCREENS.append((_s["client"], _route, _s.get("pageTitle") or re.sub(r"^s\d+\s+", "", _s["title"])))


def proto_of(app, path):
    """→ (锚点, 原型地址)。没有原型时两个都是 None。

    **锚点可以缺，地址不能缺。** 早先两者绑死：没登记锚点就当成「没有原型」，
    于是原型是一张画布（各屏并排摆着、没有 `#sNN` 这种页内锚点）时无处登记 ——
    只能编一个跳不到任何地方的锚点，或者干脆不挂链接。
    编锚点是往数据里写一句假话；不挂链接是让清单说「这一页没有原型稿」，而它有。
    所以：只登记地址也算数，链接落到画布本身。
    """
    return PROTO_BY_ROUTE.get(app, {}).get(path, (None, None))


# 本机 dev server 端口（mock 模式）。点「预览」直接进那一页，不用自己拼路由
DEV_ORIGIN = {
              "ops-web": "http://localhost:3100",
              # 收银台 H5 本机用假接口起（npm run dev:mock -w ai-shop-checkout-h5）；路由带参数，预览落到参数占位上
              "checkout-h5": "http://localhost:5177"}


def main() -> None:
    check = "--check" in sys.argv
    rows = read_ops() + read_checkout()
    # 登记了路由、页面还没建的屏：列成「原型」行。落地之后它自然从 路由与导航 里出现，
    # 这里不用删任何东西 —— 判据是路由存不存在，不是人记不记得
    have = {(r["app"], r["route"]) for r in rows}
    rows += [{"app": a, "route": "/" + r, "title": t, "domain": domain_of(r, a), "tab": False, "status": "原型",
              "proto": proto_of(a, r)[0], "protoUrl": proto_of(a, r)[1], "preview": None}
             for a, r, t in PROTO_SCREENS if a in DEV_ORIGIN and (a, "/" + r) not in have]

    apps = {"ops-web": "运营端", "checkout-h5": "收银台 H5"}
    catalog: dict = {"apps": [], "total": len(rows)}
    for app, app_label in apps.items():
        mine = [r for r in rows if r["app"] == app]
        domains: dict[str, list] = {}
        for r in mine:
            domains.setdefault(r["domain"], []).append(r)
        catalog["apps"].append({
            "key": app, "label": app_label, "count": len(mine),
            "domains": [{"name": k, "pages": v} for k, v in domains.items()],
        })

    fresh = json.dumps(catalog, ensure_ascii=False, indent=2) + "\n"

    if check:
        old = OUT_JSON.read_text(encoding="utf-8") if OUT_JSON.exists() else ""
        if old != fresh:
            print("✗ 界面清单过期了：有页面加了/改了/删了，但 ui-catalog.json 没跟上。", file=sys.stderr)
            print("  跑一下：python3 scripts/gen-ui-catalog.py（然后把 JSON 一起提交）", file=sys.stderr)
            _diff(json.loads(old) if old else {"apps": []}, catalog)
            sys.exit(1)
        print(f"✓ 界面清单是最新的（{catalog['total']} 个界面）")
        return

    OUT_JSON.write_text(fresh, encoding="utf-8")
    OUT_HTML.write_text(render(catalog), encoding="utf-8")
    print(f"{OUT_JSON.relative_to(ROOT)}: {catalog['total']} 个界面")
    for a in catalog["apps"]:
        print(f"  {a['label']:<12} {a['count']:>3} 个 · {len(a['domains'])} 个域")


def _diff(old: dict, new: dict) -> None:
    """把差在哪儿直接说出来 —— 只说「不一致」的闸门，人只会去跳过它。"""
    def flat(c: dict) -> dict[str, str]:
        return {f"{a['key']}{p['route']}": p["title"]
                for a in c.get("apps", []) for d in a["domains"] for p in d["pages"]}
    o, n = flat(old), flat(new)
    for k in sorted(n.keys() - o.keys()):
        print(f"  + 新增 {k}（{n[k]}）", file=sys.stderr)
    for k in sorted(o.keys() - n.keys()):
        print(f"  - 删除 {k}（{o[k]}）", file=sys.stderr)
    for k in sorted(o.keys() & n.keys()):
        if o[k] != n[k]:
            print(f"  ~ 改名 {k}：{o[k]} → {n[k]}", file=sys.stderr)


def render(cat: dict) -> str:
    """生成可直接发布成 Artifact 的单页。样式与项目令牌一致，深浅色都画。"""
    from html import escape
    parts = []
    for app in cat["apps"]:
        secs = []
        for dom in app["domains"]:
            items = []
            for p in dom["pages"]:
                badge = {"已实现": "ok", "原型": "proto", "待建": "soon"}[p["status"]]
                extra = " · ".join(x for x in [p.get("group"), p.get("matrix")] if x)
                links = ""
                proto_href = p.get("protoUrl")
                if p.get("proto") or p.get("protoUrl"):
                    # 有锚点就跳那一屏，没有就落到原型本身（画布式原型没有页内锚点）
                    href = f'{proto_href}#{p["proto"]}' if p.get("proto") else proto_href
                    links += (f'<a class="lk proto-lk" href="{href}" '
                              f'target="_blank" rel="noopener">原型</a>')
                if p.get("preview"):
                    links += (f'<a class="lk" href="{escape(p["preview"])}" '
                              f'target="_blank" rel="noopener">预览</a>')
                items.append(
                    f'<li><span class="t">{escape(p["title"])}</span>'
                    f'<code>{escape(p["route"])}</code>'
                    f'{f"<em>{escape(extra)}</em>" if extra else ""}'
                    f'{links}'
                    f'<span class="b {badge}">{p["status"]}</span></li>')
            secs.append(f'<section><h3>{escape(dom["name"])}'
                        f'<span class="n">{len(dom["pages"])}</span></h3>'
                        f'<ul>{"".join(items)}</ul></section>')
        parts.append(f'<article><h2>{escape(app["label"])}'
                     f'<span class="n">{app["count"]}</span></h2>{"".join(secs)}</article>')
    return TEMPLATE.replace("{{BODY}}", "".join(parts)).replace("{{TOTAL}}", str(cat["total"]))


TEMPLATE = """<title>运营端和收银台界面清单</title>
<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=Archivo:wght@500;600;700&family=IBM+Plex+Mono:wght@400&display=swap">
<style>
:root{--sheet:#F4F3F0;--ink:#16161A;--muted:#6C6B66;--rule:#DFDDD8;--card:#fff;
  --ok:#1B7F4B;--ok-bg:rgba(27,127,75,.1);--proto:#B31710;--proto-bg:rgba(225,37,27,.1);
  --soon:#8A6A2F;--soon-bg:rgba(190,150,60,.14)}
@media (prefers-color-scheme:dark){:root:not([data-theme=light]){--sheet:#121214;--ink:#F2F1EE;
  --muted:#9C9A94;--rule:#2A2A2E;--card:#1D1D21;--ok:#4ED08A;--ok-bg:rgba(78,208,138,.12);
  --proto:#FF7A6E;--proto-bg:rgba(255,122,110,.12);--soon:#D9B45F;--soon-bg:rgba(217,180,95,.12)}}
:root[data-theme=dark]{--sheet:#121214;--ink:#F2F1EE;--muted:#9C9A94;--rule:#2A2A2E;--card:#1D1D21;
  --ok:#4ED08A;--ok-bg:rgba(78,208,138,.12);--proto:#FF7A6E;--proto-bg:rgba(255,122,110,.12);
  --soon:#D9B45F;--soon-bg:rgba(217,180,95,.12)}
*{box-sizing:border-box}
body{margin:0;background:var(--sheet);color:var(--ink);
  font-family:Archivo,"PingFang SC","Microsoft YaHei",sans-serif;-webkit-font-smoothing:antialiased}
.wrap{max-width:1100px;margin:0 auto;padding:52px 24px 90px}
header{border-bottom:2px solid var(--ink);padding-bottom:16px}
.eyebrow{font-family:"IBM Plex Mono",monospace;font-size:12px;letter-spacing:.14em;
  text-transform:uppercase;color:var(--muted)}
h1{font-size:clamp(26px,4vw,40px);margin:10px 0 6px;font-weight:700}
.sub{color:var(--muted);font-size:14.5px;line-height:1.65;max-width:64ch;margin:0}
article{margin-top:46px}
h2{font-size:20px;margin:0 0 6px;border-bottom:1px solid var(--rule);padding-bottom:8px;
  display:flex;align-items:baseline;gap:10px}
h3{font-size:14px;margin:22px 0 8px;color:var(--muted);font-weight:600;
  display:flex;align-items:baseline;gap:8px}
.n{font-family:"IBM Plex Mono",monospace;font-size:12px;color:var(--muted);font-weight:400}
ul{list-style:none;margin:0;padding:0;display:grid;gap:6px}
li{background:var(--card);border:1px solid var(--rule);border-radius:8px;padding:9px 12px;
  display:flex;align-items:center;gap:10px;flex-wrap:wrap;font-size:14px}
.t{font-weight:600;min-width:7em}
code{font-family:"IBM Plex Mono",monospace;font-size:12px;color:var(--muted)}
em{font-style:normal;font-family:"IBM Plex Mono",monospace;font-size:11.5px;color:var(--muted);
  opacity:.8}
.lk{font-size:11.5px;padding:2px 8px;border-radius:6px;text-decoration:none;
  border:1px solid var(--rule);color:var(--muted)}
.lk:hover{color:var(--ink);border-color:var(--ink)}
.lk.proto-lk{color:var(--proto);border-color:color-mix(in srgb,var(--proto) 40%,transparent)}
.lk:focus-visible{outline:2px solid var(--ink);outline-offset:2px}
.b{margin-left:auto;font-size:11.5px;padding:2px 9px;border-radius:999px;white-space:nowrap}
.b.ok{color:var(--ok);background:var(--ok-bg)}
.b.proto{color:var(--proto);background:var(--proto-bg)}
.b.soon{color:var(--soon);background:var(--soon-bg)}
footer{margin-top:70px;border-top:1px solid var(--rule);padding-top:16px;
  font-family:"IBM Plex Mono",monospace;font-size:12px;color:var(--muted);line-height:1.9}
</style>
<div class="wrap">
<header>
  <div class="eyebrow">ai-shop · 界面清单 · 由代码生成</div>
  <h1>运营端和收银台界面清单</h1>
  <p class="sub">共 {{TOTAL}} 个界面。运行 <code>python3 scripts/gen-ui-catalog.py</code> 更新。</p>
</header>
{{BODY}}
<footer>已实现 = 路由已存在　原型 = 只有设计稿　待建 = 导航里登记了但页面未建<br>
「原型」跳设计稿对应的那一屏；「预览」跳本机 dev server（ops-web 3100 / 收银台 H5 5177，需先启动）<br>
清单不手工维护：加了一页而清单没变，说明该重新跑一次生成器</footer>
</div>
"""

if __name__ == "__main__":
    main()

# 关于产物放哪：`docs/**/*.html` 整个被 gitignore（那是 md → html 的转换产物），
# 所以这里落成 `.page.html` 也同样进不了库 —— 它本来也不该进：
# HTML 是**发布用的**一次性产物，随时能从 ui-catalog.json 重新渲染。
# 进库的是脚本与 JSON，那两样才是真源。
