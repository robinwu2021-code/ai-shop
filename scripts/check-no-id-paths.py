#!/usr/bin/env python3
"""接口路径不放编号闸门（TDD-接口路径不带参数-全量 §0）：新写的 @*Mapping 路径带 {…} 又不在例外清单里，就不准推。

    python3 scripts/check-no-id-paths.py --check    # 校验（pre-push 跑）
    python3 scripts/check-no-id-paths.py --shrink   # 改掉旧路径之后，把基线里已不存在的行删掉

基线 known-id-paths.txt：立闸时已有的带编号路径（D4 第二到第四批会逐步改掉），**只准变短**：
新增一条会红，基线里留着已经不存在的也会红（不删的话，那条路径以后再加回来就免检了）。
例外（§3.2）：外部渠道回调、短链与浏览器直接打开的地址、文件下载和图片、健康检查监控，见 EXCEPTIONS。
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BASELINE = ROOT / 'known-id-paths.txt'
SOURCES = ('backend', 'backend-plugins')
MAPPING = re.compile(r'@(?:Get|Post|Put|Delete|Patch|Request)Mapping\s*\(([^)]*)\)', re.S)
LITERAL = re.compile(r'"(/[^"]*\{[^"]*)"')
# §3.2 例外：地址登记在第三方 / 印在纸上由浏览器 GET 打开 / <img> 与下载 / 健康检查
EXCEPTIONS = [re.compile(p) for p in (
    r'^/callbacks?/',            # 外部渠道回调（commerce、invoice、logistics、print）
    r'^/pay/callback/',
    r'^/[ls]/\{',                # 短链
    r'^/checkout/v1/return/',    # 收银台回跳
    r'/share-head(/|$)', r'/boot(/|$)',
    r'/files?/', r'/photos?/', r'/images?/', r'/download(/|$)',
    r'^/actuator',
)]


def scan():
    found = {}
    for top in SOURCES:
        for f in (ROOT / top).glob('**/src/main/java/**/*.java'):
            text = f.read_text(encoding='utf-8', errors='replace')
            for m in MAPPING.finditer(text):
                for path in LITERAL.findall(m.group(1)):
                    if not any(e.search(path) for e in EXCEPTIONS):
                        found.setdefault(path, str(f.relative_to(ROOT)))
    return found


def baseline():
    if not BASELINE.exists():
        return []
    return [l.strip() for l in BASELINE.read_text(encoding='utf-8').splitlines()
            if l.strip() and not l.startswith('#')]


def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else '--check'
    found = scan()
    known = baseline()
    if mode == '--init':
        header = [l for l in BASELINE.read_text(encoding='utf-8').splitlines() if l.startswith('#')] if BASELINE.exists() else []
        BASELINE.write_text('\n'.join(header + sorted(found)) + '\n', encoding='utf-8')
        print(f'基线写入 {len(found)} 条')
        return 0
    if mode == '--shrink':
        keep = [l for l in BASELINE.read_text(encoding='utf-8').splitlines() if l.startswith('#') or not l.strip() or l.strip() in found]
        BASELINE.write_text('\n'.join(keep) + '\n', encoding='utf-8')
        print(f'基线剩 {len([l for l in keep if l and not l.startswith("#")])} 条')
        return 0
    added = sorted(p for p in found if p not in set(known))
    gone = sorted(p for p in known if p not in found)
    if added or gone:
        print('接口路径不带参数：')
        for p in added:
            print(f'  NEW  {p}    ← {found[p]}')
            print('       查询用 GET /<端>/<资源单数>?编号=；写操作用 POST /<端>/<资源单数>/<动作>、编号放 JSON body；确属例外的加进 EXCEPTIONS')
        for p in gone:
            print(f'  GONE {p}    ← 已改掉，跑 --shrink 从基线删掉')
        print('✗ 与基线不符')
        return 1
    print(f'✓ 带编号的路径 {len(found)} 条，都在基线里（只准变短）')
    return 0


if __name__ == '__main__':
    sys.exit(main())
