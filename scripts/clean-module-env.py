#!/usr/bin/env python3
"""检查本地单行环境变量，按需生成新副本。原件不变，日志只含键名。"""
import argparse
import os
from pathlib import Path
import re
import sys

OBSOLETE = {
    f"SHOP_{module}_{suffix}" for module in ("FOOD", "BEAUTY", "COMMERCE")
    for suffix in ("ENABLED", "DEPLOYMENT")
} | {
    f"SHOP_GATEWAY_INTEGRATIONS_{module}_{suffix}" for module in ("FOOD", "BEAUTY", "COMMERCE")
    for suffix in ("ENABLED", "MODE")
} | {"SHOP_RETAIL_COMMERCE_ENABLED", "SHOP_FOOD_COMMERCE_ENABLED"}
ASSIGNMENT = re.compile(rb"^\s*(?:export\s+)?([A-Za-z_][A-Za-z_0-9]*)\s*=")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("file", type=Path)
    parser.add_argument("--output", type=Path, help="写入新文件，拒绝覆盖")
    args = parser.parse_args()
    kept, removed = [], set()
    for number, line in enumerate(args.file.read_bytes().splitlines(keepends=True), 1):
        match = ASSIGNMENT.match(line)
        if not match and line.strip() and not line.lstrip().startswith((b"#", b";")):
            parser.error(f"第 {number} 行不符合单行环境变量格式")
        if match:
            value = line[match.end():].strip()
            if value.endswith(b"\\") or (value.startswith((b"'", b'"')) and not value[1:].endswith(value[:1])):
                parser.error(f"第 {number} 行可能跨行，请先整理为单行")
        key = match[1].decode() if match else None
        if key in OBSOLETE:
            removed.add(key)
        else:
            kept.append(line)
    if removed:
        print("历史装配变量", ", ".join(sorted(removed)))
    if args.output:
        with os.fdopen(os.open(args.output, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "wb") as stream:
            stream.writelines(kept)
    return int(bool(removed) and not args.output)


if __name__ == "__main__":
    sys.exit(main())
