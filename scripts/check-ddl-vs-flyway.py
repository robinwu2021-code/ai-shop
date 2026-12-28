#!/usr/bin/env python3
"""设计 DDL 与模块 Flyway 序列的约束比对（v2 评审优化方案 R1，2026-12-10）。

建库只认模块 Flyway；docs/technical/design/schema/ddl/*.sql 是目标形态文档。两者对不上的每一处，
必须在白名单里登记处置，否则本检查失败。

做法：在一个临时 MySQL 实例里，每个库建两个空库 —— 一个执行设计 DDL，一个按 flyway-map.json
依次执行该库的模块迁移与明确列出的部署脚本 —— 再从 information_schema 取表名与主键/唯一键比对。普通索引与列不在本检查范围。

    python3 scripts/check-ddl-vs-flyway.py                    # 报告差异（不判失败）
    python3 scripts/check-ddl-vs-flyway.py --check            # 有未登记或已过期的白名单项则退出码 1
    python3 scripts/check-ddl-vs-flyway.py --write-allowlist  # 把当前差异写进白名单（新项处置为「待定」）
    python3 scripts/check-ddl-vs-flyway.py --lib n_job        # 只看一个库

默认自己起一个临时 mysqld（数据目录在临时目录，结束即删），不碰共享实例；
--socket 可改用已在运行的实例（会建删 zz_ddlchk_* 库）。mysqld/mysql 从 --mysql-bin、PATH、~/.local/opt/mysql/bin 找。
"""
from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DDL_DIR = ROOT / "docs/technical/design/schema/ddl"
MAP_FILE = DDL_DIR / "flyway-map.json"
ALLOWLIST = DDL_DIR / "flyway-drift-allowlist.tsv"
ALLOW_HEADER = ["库", "类别", "对象", "差异", "处置", "说明"]
DISPOSITIONS = {"改名", "迁域", "尚未实施", "文档错误", "补迁移", "改设计", "待定"}

# ── MySQL ────────────────────────────────────────────────────────────────


def find_bin(name: str, hint: str | None) -> str:
    for d in ([hint] if hint else []) + [None, str(Path.home() / ".local/opt/mysql/bin")]:
        p = shutil.which(name, path=d) if d else shutil.which(name)
        if p:
            return p
    sys.exit(f"找不到 {name}：用 --mysql-bin 指定 MySQL 的 bin 目录")


class Server:
    """临时 mysqld；或包装一个已在运行的实例（socket）。"""

    def __init__(self, bin_dir: str | None, socket: str | None):
        self.mysql = find_bin("mysql", bin_dir)
        self.tmp = None
        self.proc = None
        if socket:
            self.socket = socket
            return
        mysqld = find_bin("mysqld", bin_dir)
        self.tmp = Path(tempfile.mkdtemp(prefix="ddlchk-"))
        data = self.tmp / "data"
        self.socket = str(self.tmp / "mysql.sock")
        base = [mysqld, "--no-defaults", f"--datadir={data}"]
        r = subprocess.run(base + ["--initialize-insecure"], capture_output=True, text=True)
        if r.returncode:
            self.close()
            sys.exit("mysqld --initialize-insecure 失败：\n" + r.stderr[-2000:])
        self.proc = subprocess.Popen(
            base + [f"--socket={self.socket}", "--skip-networking", "--mysqlx=OFF",
                    f"--pid-file={self.tmp / 'mysqld.pid'}", f"--log-error={self.tmp / 'error.log'}",
                    "--innodb-buffer-pool-size=64M", "--performance-schema=OFF"],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        for _ in range(120):
            if self.run("SELECT 1", check=False)[0] == 0:
                return
            if self.proc.poll() is not None:
                break
            time.sleep(0.25)
        log = (self.tmp / "error.log").read_text(errors="replace")[-2000:] if (self.tmp / "error.log").exists() else ""
        self.close()
        sys.exit("临时 mysqld 没有起来：\n" + log)

    def run(self, sql: str, db: str | None = None, check: bool = True) -> tuple[int, str, str]:
        cmd = [self.mysql, "--no-defaults", f"--socket={self.socket}", "-uroot",
               "--default-character-set=utf8mb4", "-N", "-B"] + ([db] if db else [])
        r = subprocess.run(cmd, input=sql, capture_output=True, text=True)
        if check and r.returncode:
            raise RuntimeError(r.stderr.strip())
        return r.returncode, r.stdout, r.stderr.strip()

    def close(self):
        if self.proc and self.proc.poll() is None:
            self.proc.terminate()
            try:
                self.proc.wait(timeout=20)
            except subprocess.TimeoutExpired:
                self.proc.kill()
        if self.tmp:
            shutil.rmtree(self.tmp, ignore_errors=True)


# ── 建库 ─────────────────────────────────────────────────────────────────

DB_STMT = re.compile(r"^\s*(CREATE\s+DATABASE|USE)\b[^;]*;\s*$", re.I | re.M)
VERSION = re.compile(r"^V(\d+(?:[._]\d+)*)__.+\.sql$")


def design_sql(path: Path) -> str:
    """设计 DDL 自带 CREATE DATABASE / USE 真实库名：去掉，改由调用方指定库。"""
    return DB_STMT.sub("", path.read_text(encoding="utf-8"))


def deployment_sql(relative: str) -> str:
    """只接受仓内部署 SQL，必须使用检查器分配的临时库。"""
    script = (ROOT / relative).resolve()
    if not script.is_relative_to((ROOT / "deploy").resolve()) or script.suffix != ".sql":
        raise ValueError(relative)
    text = script.read_text(encoding="utf-8")
    if re.search(r"(?im)(?:^|;)\s*(?:USE\b|(?:CREATE|ALTER|DROP)\s+(?:DATABASE|SCHEMA)\b)", text):
        raise ValueError(f"部署脚本不能切换数据库 {relative}")
    return text


def migrations(seq: Path) -> list[tuple[tuple[int, ...], Path]]:
    out = []
    for f in seq.iterdir():
        m = VERSION.match(f.name)
        if m:
            out.append((tuple(int(x) for x in re.split(r"[._]", m.group(1))), f))
    return sorted(out)


def first_error(err: str) -> str:
    line = next((l for l in err.splitlines() if l.startswith("ERROR")), err.splitlines()[0] if err else "")
    return re.sub(r"zz_ddlchk_\d+_\w+?_[dm]\.", "", line)[:300]   # 临时库名带进程号，去掉才能稳定对账


def schema(server: Server, db: str) -> dict[str, dict[tuple[str, ...], bool]]:
    """表名 → {约束列序: 是否主键}；只取主键与唯一键。"""
    _, out, _ = server.run(
        "SELECT t.TABLE_NAME, IFNULL(s.INDEX_NAME,''), IFNULL(GROUP_CONCAT(s.COLUMN_NAME ORDER BY s.SEQ_IN_INDEX),'') "
        "FROM information_schema.TABLES t LEFT JOIN information_schema.STATISTICS s "
        "  ON s.TABLE_SCHEMA=t.TABLE_SCHEMA AND s.TABLE_NAME=t.TABLE_NAME AND s.NON_UNIQUE=0 "
        f"WHERE t.TABLE_SCHEMA='{db}' AND t.TABLE_TYPE='BASE TABLE' "
        "GROUP BY t.TABLE_NAME, s.INDEX_NAME")
    tables: dict[str, dict[tuple[str, ...], bool]] = {}
    for line in out.splitlines():
        table, index, cols = (line.split("\t") + ["", ""])[:3]
        keys = tables.setdefault(table, {})
        if index:
            keys[tuple(cols.split(","))] = index == "PRIMARY"
    return tables


def nonunique(server: Server, db: str) -> set[tuple[str, tuple[str, ...]]]:
    _, out, _ = server.run(
        "SELECT TABLE_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS "
        f"WHERE TABLE_SCHEMA='{db}' AND NON_UNIQUE=1 GROUP BY TABLE_NAME, INDEX_NAME")
    return {(t, tuple(c.split(","))) for t, c in (l.split("\t") for l in out.splitlines())}


# ── 比对 ─────────────────────────────────────────────────────────────────


def fmt(cols: tuple[str, ...], pk: bool) -> str:
    return ("PK" if pk else "UK") + "(" + ",".join(cols) + ")"


def invoice_effects(result: str) -> bool:
    return result.strip() == "2\t1\t2"


INVOICE_CHECK = """
SELECT
  (SELECT COUNT(*) FROM mch_role WHERE
    JSON_CONTAINS(perms, JSON_ARRAY('biz:invoice:read','biz:invoice:issue'))
    AND ((role_code='CLERK' AND JSON_LENGTH(perms)=2)
      OR (role_code='MANAGER' AND JSON_CONTAINS(perms,
          JSON_ARRAY('biz:print:read','biz:invoice:void','biz:invoice:setup'))))),
  (SELECT COUNT(*) FROM sys_function_point WHERE point_code='OPS_FINANCE__E_INVOICES'
    AND group_name='应付发票' AND sort=105),
  (SELECT COUNT(*) FROM sys_role_point WHERE point_code='OPS_FINANCE__E_INVOICES'
    AND role_code IN ('SUPER_ADMIN','FINANCE') AND end_code='OPS')
"""


def compare(lib: str, cfg: dict, server: Server, tag: str) -> list[tuple[str, str, str, str]]:
    """返回 (库, 类别, 对象, 差异)。"""
    if "external" in cfg:
        return []
    seqs = [ROOT / s for s in cfg.get("sequences", [])]
    if not seqs:
        return [(lib, "无迁移序列", "*", "本仓没有该库的模块 Flyway 序列")]
    findings = []
    for seq in seqs:
        vs = migrations(seq)
        if not vs or vs[0][0] != (1,):
            have = " ".join("V" + ".".join(map(str, v)) for v, _ in vs) or "无"
            findings.append((lib, "序列不完整", str(seq.relative_to(ROOT)), f"不从 V1 开始：{have}"))
    if findings:
        return findings

    d_db, m_db = f"zz_ddlchk_{tag}_{lib}_d", f"zz_ddlchk_{tag}_{lib}_m"
    for db in (d_db, m_db):
        server.run(f"DROP DATABASE IF EXISTS `{db}`; CREATE DATABASE `{db}` "
                   "DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;")
    try:
        # 两侧加载同样的历史依赖，平台表的键若被迁移改变也能发现。
        if lib == "n_service":
            fixture = (ROOT / "scripts/tests/ddl/invoice-platform.sql").read_text(encoding="utf-8")
            for db in (d_db, m_db):
                server.run(fixture, db)
        if cfg.get("ddl"):
            code, _, err = server.run(design_sql(DDL_DIR / cfg["ddl"]), d_db, check=False)
            if code:
                return [(lib, "执行失败", cfg["ddl"], first_error(err))]
        # 某个迁移失败（常见是写了别的库的表）记一条，接着执行后面的，免得一处挡住整库比对。
        for seq in seqs:
            for _, f in migrations(seq):
                code, _, err = server.run(f.read_text(encoding="utf-8"), m_db, check=False)
                if code:
                    findings.append((lib, "执行失败", str(f.relative_to(ROOT)), first_error(err)))

        # Some food tables are provisioned by explicit deployment SQL after Flyway.
        # Report the separate source and fail if the deployment script cannot run.
        for relative in cfg.get("deployment_sql", []):
            print(f"  {lib} 追加部署脚本 {relative}")
            text = deployment_sql(relative)
            code, _, err = server.run(text, m_db, check=False)
            if code:
                findings.append((lib, "执行失败", relative, first_error(err)))

        if lib == "n_service":
            code, result, err = server.run(INVOICE_CHECK, m_db, check=False)
            if code or not invoice_effects(result):
                findings.append((lib, "执行失败", "invoice-platform", err or "角色权限或菜单与预期不符"))
        design, actual = schema(server, d_db), schema(server, m_db)
        if not cfg.get("ddl"):
            return findings + [(lib, "无设计DDL表", t, "迁移建了，没有任何设计 DDL 收录") for t in sorted(actual)]
        d_plain, m_plain = nonunique(server, d_db), nonunique(server, m_db)
        for t in sorted(design.keys() - actual.keys()):
            findings.append((lib, "设计独有表", t, "设计 DDL 有，迁移没有建"))
        for t in sorted(actual.keys() - design.keys()):
            findings.append((lib, "迁移独有表", t, "迁移建了，设计 DDL 没有"))
        for t in sorted(design.keys() & actual.keys()):
            dk, mk = design[t], actual[t]
            for cols in sorted(dk.keys() - mk.keys()):
                obj = f"{t}.{fmt(cols, dk[cols])}"
                if (t, cols) in m_plain:
                    findings.append((lib, "唯一性不同", obj, "设计唯一，迁移为普通索引"))
                else:
                    findings.append((lib, "设计独有约束", obj, "迁移没有同列序的主键/唯一键"))
            for cols in sorted(mk.keys() - dk.keys()):
                obj = f"{t}.{fmt(cols, mk[cols])}"
                if (t, cols) in d_plain:
                    findings.append((lib, "唯一性不同", obj, "迁移唯一，设计为普通索引"))
                else:
                    findings.append((lib, "迁移独有约束", obj, "设计没有同列序的主键/唯一键"))
            for cols in sorted(dk.keys() & mk.keys()):
                if dk[cols] != mk[cols]:
                    findings.append((lib, "主键不同", f"{t}.({','.join(cols)})",
                                     "设计为" + ("主键" if dk[cols] else "唯一键") + "，迁移为" + ("主键" if mk[cols] else "唯一键")))
        return findings
    finally:
        server.run(f"DROP DATABASE IF EXISTS `{d_db}`; DROP DATABASE IF EXISTS `{m_db}`;", check=False)


# ── 白名单 ───────────────────────────────────────────────────────────────


def read_allowlist() -> dict[tuple[str, str, str], list[str]]:
    if not ALLOWLIST.exists():
        return {}
    rows = {}
    for n, line in enumerate(ALLOWLIST.read_text(encoding="utf-8").splitlines()):
        if n == 0 or not line.strip() or line.startswith("#"):
            continue
        cells = (line.split("\t") + [""] * 6)[:6]
        if cells[4] not in DISPOSITIONS:
            sys.exit(f"{ALLOWLIST.name}:{n + 1} 处置「{cells[4]}」不在 {sorted(DISPOSITIONS)}")
        rows[tuple(cells[:3])] = cells
    return rows


def write_allowlist(findings, old, libs_run):
    keep = {k: v for k, v in old.items() if k[0] not in libs_run}   # 没跑的库原样保留
    for f in findings:
        prev = old.get(f[:3])
        keep[f[:3]] = [*f, prev[4] if prev else "待定", prev[5] if prev else ""]
    lines = ["\t".join(ALLOW_HEADER)] + ["\t".join(v) for _, v in sorted(keep.items())]
    ALLOWLIST.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--check", action="store_true", help="未登记或已过期的白名单项判失败")
    ap.add_argument("--write-allowlist", action="store_true", help="把当前差异写进白名单，保留已填处置")
    ap.add_argument("--lib", action="append", help="只比对指定库（可多次）")
    ap.add_argument("--socket", help="用已在运行的 MySQL（root 无口令）而不是临时实例")
    ap.add_argument("--mysql-bin", help="mysqld / mysql 所在目录")
    args = ap.parse_args()

    libs = json.loads(MAP_FILE.read_text(encoding="utf-8"))["libs"]
    # Historical design tooling (including ddl-target) uses the migration directory name.
    if "n_trade" in (args.lib or []) and DDL_DIR.name == "ddl-target":
        libs["n_trade"] = libs["n_trade_full"]
    elif args.lib:
        args.lib = ["n_trade_full" if name == "n_trade" else name for name in args.lib]
    names = args.lib or list(libs)
    unknown = [n for n in names if n not in libs]
    if unknown:
        sys.exit(f"flyway-map.json 里没有：{unknown}")

    server = Server(args.mysql_bin, args.socket)
    try:
        tag = str(os.getpid())
        findings = []
        for name in names:
            got = compare(name, libs[name], server, tag)
            findings += got
            note = libs[name].get("external")
            print(f"  {name:<15} " + (f"外部仓库（{note}），跳过" if note else f"{len(got)} 处差异"), file=sys.stderr)
    finally:
        server.close()

    allow = read_allowlist()
    if args.write_allowlist:
        write_allowlist(findings, allow, set(names))
        print(f"已写 {ALLOWLIST.relative_to(ROOT)}：本次 {len(findings)} 处。", file=sys.stderr)
        return 0

    seen = {f[:3] for f in findings}
    new = [f for f in findings if f[:3] not in allow]
    stale = [v for k, v in allow.items() if k[0] in names and k not in seen]
    for f in findings:
        mark = "  " if f[:3] in allow else "＋ "
        print(mark + "\t".join(f))
    for v in stale:
        print("－ " + "\t".join(v[:4]) + "\t（白名单有、差异已消失：删掉这一行）")
    print(f"\n差异 {len(findings)} 处；未登记 {len(new)}；白名单过期 {len(stale)}。", file=sys.stderr)
    if args.check and (new or stale):
        print("设计 DDL 与模块迁移对不上：补迁移 / 改设计 DDL，或在 "
              f"{ALLOWLIST.relative_to(ROOT)} 登记处置。", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
