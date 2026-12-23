"""python3 scripts/tests/service_watch_test.py"""
import contextlib
import importlib.util
import io
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("service_watch", ROOT / "scripts/service-watch.py")
watch = importlib.util.module_from_spec(spec)
spec.loader.exec_module(watch)

RULES = str(ROOT / "deploy/alerts/beauty.json")
NOW = datetime(2026, 12, 23, 4, 0, tzinfo=timezone.utc)
JOBS = ["beauty-store-sale-recovery", "beauty-appointment-recovery", "beauty-reception-recovery",
        "beauty-service-overdue", "beauty-appointment-reminder", "beauty-trade-exception-notice"]


def stamp(minutes):
    return (NOW - timedelta(minutes=minutes)).strftime("%Y-%m-%dT%H:%M:%S.123Z")


def api(rid, ms=20, outcome="OK", path="/biz/x/beauty/service/list", ago=5):
    return (f"{stamp(ago)}  INFO rid={rid} 1 --- [exec-1] api.access : "
            f"api m=GET p={path} s=200 ms={ms} rid={rid} bizCode=0 outcome={outcome} store=ST1")


def job(name, st="SUCCESS", ms=30, left=None, ago=1):
    return f"{stamp(ago)}  INFO rid= 1 --- [exec-1] job.exec : job n={name} st={st} ms={ms}" \
           f"{'' if left is None else f' left={left}'} run=r1"


HEALTHY = [api(f"r{i}") for i in range(30)] + [job(name) for name in JOBS]


class ServiceWatchTest(unittest.TestCase):
    def run_watch(self, lines, *extra):
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            code = watch.main(["--rules", RULES, *extra, "-"], io.StringIO("\n".join(lines)), NOW)
        return code, out.getvalue()

    def test_healthy_log_is_silent(self):
        self.assertEqual((0, ""), self.run_watch(HEALTHY))

    def test_nothing_recognised_is_not_healthy(self):
        code, out = self.run_watch(["hello", api("old", ago=90)])
        self.assertEqual(2, code)
        self.assertIn("log-unreadable", out)

    def test_system_errors(self):
        code, out = self.run_watch(HEALTHY + [api("e1", outcome="SYSTEM_ERROR")])
        self.assertEqual(1, code)
        self.assertIn("WARN beauty/api-error 系统错误 1/31", out)
        _, out = self.run_watch(HEALTHY + [api(f"e{i}", outcome="SYSTEM_ERROR") for i in range(5)])
        self.assertIn("CRIT beauty/api-error", out)

    def test_slow_line_written_twice_counts_once(self):
        _, out = self.run_watch(HEALTHY + [api(f"s{i}", ms=3500) for i in (1, 2, 3, 1, 2, 3)])
        self.assertIn("≥3000ms 的 3 次", out)
        self.assertNotIn("api-slow", out)

    def test_rejections_and_other_industries(self):
        _, out = self.run_watch(HEALTHY + [api(f"x{i}", outcome="REJECTED") for i in range(20)])
        self.assertIn("api-rejected 被拒绝 20/50", out)
        food = [api(f"f{i}", ms=9000, outcome="SYSTEM_ERROR", path="/biz/x/food/table") for i in range(20)]
        self.assertEqual((0, ""), self.run_watch(HEALTHY + food))

    def test_stopped_job(self):
        lines = [line for line in HEALTHY if JOBS[0] not in line]
        code, out = self.run_watch(lines + [job(JOBS[0], ago=11)])
        self.assertEqual(1, code)
        self.assertIn(f"CRIT beauty/job-silent {JOBS[0]}", out)
        self.assertEqual((0, ""), self.run_watch([api("only")], "--no-jobs"))

    def test_job_failures_must_be_consecutive(self):
        failing = [job(JOBS[1], "FAILED", ago=ago) for ago in (0.7, 0.5, 0.3)]
        self.assertIn(f"job-failed {JOBS[1]} 最近连续失败 3 轮", self.run_watch(HEALTHY + failing)[1])
        self.assertEqual((0, ""), self.run_watch(HEALTHY + failing + [job(JOBS[1], ago=0.1)]))

    def test_slow_job_and_backlog(self):
        _, out = self.run_watch(HEALTHY + [job(JOBS[0], ms=61000, left=51, ago=0.1)])
        self.assertIn("job-slow", out)
        self.assertIn("还有 51 条没处理完", out)

    def test_window_too_short_to_see_a_stopped_job(self):
        self.assertEqual(2, self.run_watch(HEALTHY, "--window", "20")[0])


if __name__ == "__main__":
    unittest.main()
