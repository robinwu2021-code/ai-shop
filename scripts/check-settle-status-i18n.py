#!/usr/bin/env python3
"""结算单状态文案对账 —— 后端枚举全集 ↔ 三端词条。

B 端结算单页写的是 ``$t(`settle.status${b.status}`)``，**动态键**。
i18n 闸门扫的是字面量键，这一片它一个字都看不见：缺词条不报错、不回退，
直接把键名原样渲染到界面上。2026-09-29 线上实测，虹选合并证照转自营后，
``PENDING_RECON`` / ``CONFIRMED`` / ``PAID`` 三个状态全露成
``settle.statusPENDING_RECON`` 这样的字符串，而所有闸门都是绿的。

所以这里换个方向量：不从键出发找文案，而从 **StlBill.STATUS_ALL** 出发，
要求每个状态在每种语言里都有一条 ``settle.status<VALUE>``。

2026-12-03 起结算在独立服务 near-pay，本仓库已没有 ``StlBill.java``：全集冻结为下面的
``STATUS_ALL``（取自删除前最后一版）。near-pay 那边增减状态时，在这里同步改。
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LOCALES = {
    "zh-CN": ROOT / "b-app/src/i18n/locale/zh-CN.ts",
    "en": ROOT / "b-app/src/i18n/locale/en.ts",
    "ar": ROOT / "b-app/src/i18n/locale/ar.ts",
}


# near-pay 的 StlBill.STATUS_ALL（本仓库 2026-12-03 删除内嵌支付前最后一版）
STATUS_ALL = {
    "CONFIRMED", "MANUAL", "OFFLINE_SETTLED", "PAID", "PENDING", "PENDING_RECON",
    "RETRYING", "REVERSED", "SPLIT", "SPLITTING", "SPLIT_CONFIRMED",
}


def backend_statuses() -> set[str]:
    return set(STATUS_ALL)


def locale_keys(path: Path) -> set[str]:
    """只取 settle 段里的 status* 键 —— 别的段也有同名键（goods、pickup…）。"""
    src = path.read_text(encoding="utf-8")
    seg = re.search(r"\n  settle: \{(.*?)\n  \},", src, re.S)
    if not seg:
        sys.exit(f"✗ {path.relative_to(ROOT)} 里找不到 settle 段")
    return set(re.findall(r"\bstatus([A-Z][A-Z_]*)\s*:", seg.group(1)))


def main() -> int:
    want = backend_statuses()
    bad = False
    for lang, path in LOCALES.items():
        have = locale_keys(path)
        for miss in sorted(want - have):
            print(f"✗ {lang}: 缺 settle.status{miss} —— 界面会把这个键名原样显示给店主")
            bad = True
        for extra in sorted(have - want):
            print(f"✗ {lang}: settle.status{extra} 在后端 STATUS_ALL 里没有对应状态")
            bad = True
    if bad:
        print(f"\n  后端全集（StlBill.STATUS_ALL，{len(want)} 个）：{', '.join(sorted(want))}")
        return 1
    print(f"✓ 结算单状态文案：{len(want)} 个状态 × {len(LOCALES)} 种语言，齐")
    return 0


if __name__ == "__main__":
    sys.exit(main())
