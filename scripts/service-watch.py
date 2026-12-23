#!/usr/bin/env python3
"""按规则文件判断一段日志：接口慢了、错了、被拒多了，任务停了、失败了、积压了（TDD-美业准入兼容与监控）。

    docker logs --since 1h <容器> 2>&1 | python3 scripts/service-watch.py --rules deploy/alerts/beauty.json -
    python3 scripts/service-watch.py --rules deploy/alerts/beauty.json --window 60 <日志文件>

读两种行：ApiAccessLogFilter 的 `api m=… outcome=…` 和 LockedJobs 的 `job n=… st=…`。
每条告警一行 `WARN|CRIT 项 说明`，与 logwatch.sh 同形，可以直接接 logwatch-mail.py。

退出码：0 正常；1 有告警；2 日志读不到（一行都没认出来）或参数不对。读不到不能当成健康。
"""
import argparse
import json
import re
import sys
from collections import defaultdict
from datetime import datetime, timedelta, timezone

TS = re.compile(r"(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:?\d{2}))")
API = re.compile(r"\bapi m=(?P<m>[A-Z]+) p=(?P<p>\S+) s=\d{3} ms=(?P<ms>\d+) rid=(?P<rid>\S+)"
                 r"(?: bizCode=\d+)? outcome=(?P<outcome>[A-Z_]+)")
JOB = re.compile(r"\bjob n=(?P<n>\S+) st=(?P<st>[A-Z]+) ms=(?P<ms>\d+)(?: left=(?P<left>\d+))? run=")


def parse(lines, since):
    """只留窗口内的。一个慢请求有 api.access、api.slow 两行，按 rid 只算一次。"""
    apis, jobs, seen = [], [], set()
    for line in lines:
        kind = API.search(line) or JOB.search(line)
        stamp = TS.search(line)
        if not kind or not stamp:
            continue
        at = datetime.fromisoformat(stamp[1].replace("Z", "+00:00"))
        if at < since:
            continue
        if kind.re is JOB:
            jobs.append((at, kind.groupdict()))
        elif kind["rid"] not in seen:
            seen.add(kind["rid"])
            apis.append(kind.groupdict())
    return apis, jobs


def worst(rows):
    """「哪个接口最多」，告警里带上，省得再去翻日志。"""
    count = defaultdict(int)
    for row in rows:
        count[f"{row['m']} {row['p']}"] += 1
    name, n = max(count.items(), key=lambda item: item[1])
    return f"最多的是 {name}（{n} 次）"


def check_apis(rule, apis):
    rows = [row for row in apis if row["p"].startswith(tuple(rule["prefixes"]))]
    total = len(rows)
    enough = total >= rule["minRequests"]
    errors = [row for row in rows if row["outcome"] == "SYSTEM_ERROR"]
    if len(errors) >= rule["systemErrors"]:
        crit = enough and len(errors) * 100 >= rule["systemErrorPct"] * total
        yield "CRIT" if crit else "WARN", "api-error", f"系统错误 {len(errors)}/{total} 次，{worst(errors)}"
    bad = [row for row in rows if int(row["ms"]) >= rule["badMs"]]
    if len(bad) >= rule["badCount"]:
        yield "WARN", "api-bad", f"≥{rule['badMs']}ms 的 {len(bad)} 次，{worst(bad)}"
    slow = [row for row in rows if int(row["ms"]) >= rule["slowMs"]]
    if enough and len(slow) * 100 >= rule["slowPct"] * total:
        yield "WARN", "api-slow", f"≥{rule['slowMs']}ms 的 {len(slow)}/{total} 次，{worst(slow)}"
    rejected = [row for row in rows if row["outcome"] == "REJECTED"]
    if enough and len(rejected) * 100 >= rule["rejectedPct"] * total:
        yield "WARN", "api-rejected", f"被拒绝 {len(rejected)}/{total} 次，{worst(rejected)}"


def check_job(name, rule, jobs, now):
    # SKIPPED 是上一轮还没跑完，说明任务活着，但没有结果可看
    alive = [at for at, row in jobs if row["n"] == name]
    if not alive or now - max(alive) > timedelta(minutes=rule["silentMin"]):
        last = f"上次是 {max(alive).isoformat()}" if alive else "整段日志里都没有"
        yield "CRIT", f"job-silent {name}", f"超过 {rule['silentMin']} 分钟没跑，{last}"
    rounds = [row for _, row in sorted(jobs, key=lambda job: job[0]) if row["n"] == name and row["st"] != "SKIPPED"]
    if not rounds:
        return
    failures = 0
    for row in reversed(rounds):
        if row["st"] == "SUCCESS":
            break
        failures += 1
    if failures >= rule["failures"]:
        yield "CRIT", f"job-failed {name}", f"最近连续失败 {failures} 轮，原因看运营端任务页"
    latest = rounds[-1]
    if int(latest["ms"]) > rule["maxMs"]:
        yield "WARN", f"job-slow {name}", f"最近一轮 {latest['ms']}ms，上限 {rule['maxMs']}ms"
    if "maxBacklog" in rule and int(latest["left"] or 0) > rule["maxBacklog"]:
        yield "WARN", f"job-backlog {name}", f"还有 {latest['left']} 条没处理完，上限 {rule['maxBacklog']}"


def main(argv=None, stdin=sys.stdin, now=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("log", help="日志文件路径，- 表示标准输入")
    ap.add_argument("--rules", required=True, help="规则文件，如 deploy/alerts/beauty.json")
    ap.add_argument("--window", type=int, default=60, help="看最近多少分钟，默认 60；给进来的日志要盖得住")
    ap.add_argument("--no-jobs", action="store_true", help="这个实例不跑后台任务时用")
    args = ap.parse_args(argv)
    with open(args.rules, encoding="utf8") as file:
        rules = json.load(file)
    now = now or datetime.now(timezone.utc)
    wanted = {} if args.no_jobs else rules["jobs"]
    longest = max((rule["silentMin"] for rule in wanted.values()), default=0)
    if args.window < longest:
        print(f"--window 至少要 {longest} 分钟，否则判断不了任务有没有停", file=sys.stderr)
        return 2
    source = stdin if args.log == "-" else open(args.log, encoding="utf8", errors="replace")
    with source:
        apis, jobs = parse(source, now - timedelta(minutes=args.window))
    if not apis and not jobs:
        print("CRIT log-unreadable 最近一段一条访问日志、任务日志都没认出来：日志关了、格式变了，或文件给错了")
        return 2
    alerts = list(check_apis(rules["apis"], apis))
    for name, rule in wanted.items():
        alerts += check_job(name, rule, jobs, now)
    for level, item, text in alerts:
        print(level, f"{rules['name']}/{item}", text)
    return 1 if alerts else 0


if __name__ == "__main__":
    sys.exit(main())
