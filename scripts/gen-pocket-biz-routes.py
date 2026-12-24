#!/usr/bin/env python3
"""Pocket 调用的 ai-shop /biz 路由清单（门店准入覆盖测试的输入）。

用法：python3 scripts/gen-pocket-biz-routes.py [pocket 仓库路径，默认 ../pocket] [--check]
读 Pocket 已提交（HEAD）的 Kotlin 源码里的 "/biz/..." 字符串，与本仓库控制器的映射对上，
新 POST 路径按 biz-noid-aliases.tsv、改过名的旧地址按 biz-legacy-paths.tsv 换成过滤器转去的旧路径（门店准入看到的是旧路径），
写出 backend/shop-app/src/test/resources/pocket-biz-routes.tsv：方法<TAB>路径模式<TAB>Pocket 写法。
"""
import re, subprocess, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "backend/shop-app/src/test/resources/pocket-biz-routes.tsv"
ALIASES = ROOT / "backend/shop-gateway/src/main/resources/gateway/biz-noid-aliases.tsv"
LEGACY = ROOT / "backend/shop-gateway/src/main/resources/gateway/biz-legacy-paths.tsv"
MAP = re.compile(r'@(Get|Post|Put|Delete|Patch|Request)Mapping\s*\(\s*(?:value\s*=\s*|path\s*=\s*)?(\{[^)]*\}|"[^"]*")')


def norm(p):
    p = re.sub(r"\$\{[^}]*\}|\$[A-Za-z_][A-Za-z0-9_]*|\{[^}/]+\}", "{}", p.split("?")[0])
    return p.rstrip("/")


def endpoints():
    out = {}
    for f in (ROOT / "backend").glob("**/src/main/java/**/*.java"):
        s = f.read_text(encoding="utf-8")
        if "Mapping" not in s:
            continue
        cls = re.search(r'@RequestMapping\s*\(\s*(?:value\s*=\s*|path\s*=\s*)?"([^"]*)"\s*\)\s*(?:@\w+(?:\([^)]*\))?\s*)*public\s+(?:final\s+)?class', s)
        prefix = cls.group(1) if cls else ""
        for kind, arg in MAP.findall(s):
            if kind == "Request":
                continue
            for p in re.findall(r'"([^"]*)"', arg):
                full = prefix + p
                if full.startswith("/biz/"):
                    out.setdefault(norm(full), {})[kind.upper()] = full
    return out


def main():
    args = [a for a in sys.argv[1:] if a != "--check"]
    pocket = Path(args[0]) if args else ROOT.parent / "pocket"
    if not (pocket / ".git").exists():
        pocket = Path.home() / "work/ai/pocket"
    raw = subprocess.run(["git", "-C", str(pocket), "grep", "-hoE", r'"/biz/[^"]*"', "HEAD", "--",
                          "android/*.kt", ":!*/test/*", ":!*Test*.kt"], capture_output=True, text=True, check=True).stdout
    used = sorted({l.split(":", 1)[-1].strip('"') for l in raw.split()})
    eps = endpoints()
    alias = {}
    for line in (ALIASES.read_text(encoding="utf-8") + "\n" + LEGACY.read_text(encoding="utf-8")).splitlines():
        if line and not line.startswith("#"):
            c = line.split("\t")
            alias[(c[0], norm(c[1]))] = (c[3] if len(c) > 3 and c[3] else c[0], c[2])
    rows, unmatched = set(), []
    for p in used:
        n = norm(p)
        hit = False
        for (m, ap), (tm, target) in alias.items():
            if ap == n:
                rows.add((tm, target, p)); hit = True
        if n in eps:
            for m, full in eps[n].items():
                rows.add((m, full, p)); hit = True
        tail = re.match(r"(.*[^/])\$[A-Za-z_]\w*$", p.split("?")[0])
        if not hit and tail:  # "…/terminal-refunds$rest"：Pocket 拼后缀，展开为本仓库该前缀下的全部映射
            base = norm(tail.group(1))
            for en, ms in eps.items():
                if en == base or en.startswith(base + "/"):
                    for m, full in ms.items():
                        rows.add((m, full, p)); hit = True
        if not hit:
            unmatched.append(p)
    text = "# 生成：python3 scripts/gen-pocket-biz-routes.py（Pocket HEAD）。方法\t路径模式\tPocket 写法\n" + \
        "".join(f"{m}\t{t}\t{p}\n" for m, t, p in sorted(rows))
    if "--check" in sys.argv:
        ok = OUT.exists() and OUT.read_text(encoding="utf-8") == text
        print("pocket-biz-routes.tsv " + ("up to date" if ok else "STALE: rerun the generator"))
        sys.exit(0 if ok else 1)
    OUT.write_text(text, encoding="utf-8")
    print(f"{len(rows)} routes from {len(used)} Pocket strings; {len(unmatched)} not matched to an ai-shop mapping:")
    for p in unmatched:
        print("  ?", p)


main()
