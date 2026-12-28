"""离线发布与环境模板回归。远端命令仅写入测试日志。"""
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
CLEAN = ROOT / "scripts/clean-module-env.py"


class ReleaseTest(unittest.TestCase):
    def test_only_obsolete_assignments_are_removed(self):
        retained = b"# SHOP_FOOD_ENABLED=x\r\nSHOP_FOOD_SCOPE_KEY=secret\nCOMMERCE_ENABLED=true\n" \
                   b"SHOP_TRADE_CHANNEL_ENABLED=false\nSHOP_FOOD_COMMERCE_BINDING_ENABLED=true\n"
        with tempfile.TemporaryDirectory() as tmp:
            src, out = Path(tmp) / "sample", Path(tmp) / "clean"
            original = retained + b"export SHOP_FOOD_ENABLED = yes\nSHOP_COMMERCE_DEPLOYMENT=old\n"
            src.write_bytes(original)
            cmd = [sys.executable, CLEAN, src]
            check = subprocess.run(cmd, capture_output=True)
            self.assertEqual(check.returncode, 1)
            self.assertNotIn(b"secret", check.stdout + check.stderr)
            subprocess.run(cmd + ["--output", out], check=True, capture_output=True)
            self.assertEqual(src.read_bytes(), original)
            self.assertEqual(out.read_bytes(), retained)
            self.assertEqual(out.stat().st_mode & 0o777, 0o600)
            self.assertNotEqual(subprocess.run(cmd + ["--output", out], capture_output=True).returncode, 0)

    def test_external_client_cannot_succeed_silently(self):
        import runpy
        verify = runpy.run_path(str(ROOT / "scripts/lib/client_acceptance.py"))["verify_client"]
        with tempfile.TemporaryDirectory() as tmp:
            log = Path(tmp) / "log"
            with self.assertRaises(RuntimeError):
                verify("true", "chain", Path(tmp) / "ready", log)

    def test_template(self):
        subprocess.run([sys.executable, CLEAN, ROOT / "deploy/env-templates/shop-app.env.example"], check=True)

    def test_rollback_requires_distinct_matching_history_and_lock(self):
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            subprocess.run(["git", "init", "-q"], cwd=work, check=True)
            subprocess.run(["git", "-c", "user.name=test", "-c", "user.email=test@invalid",
                            "-c", "commit.gpgsign=false", "commit", "-qm", "base", "--allow-empty"],
                           cwd=work, check=True)
            (work / "scripts/lib").mkdir(parents=True)
            (work / "scripts/lib/backend-gate-paths.sh").write_bytes(
                (ROOT / "scripts/lib/backend-gate-paths.sh").read_bytes())
            current = "shop-app-20261228-125900-bbbbbbbb.jar"
            old = "shop-app-20261227-1200-aaaaaaaa.jar"
            ssh = work / "ssh"
            ssh.write_text("""#!/bin/bash
echo "$*" >> calls
case "$*" in
  *readlink*"-f"*) echo "$CURRENT" ;;
  *"cat "*deploy.log*) cat history ;;
  *"unzip -p "*) echo "build.gitSha=$PREVIOUS_SHA" ;;
  *"curl -s "*info*) printf '{"gitSha":"%s"}' "$PREVIOUS_SHA" ;;
esac
""")
            ssh.chmod(0o700)
            def rollback(history, sha="a" * 40):
                (work / "history").write_text("".join("date time " + jar + " sha user\n" for jar in history))
                (work / "calls").write_text("")
                env = {key: os.environ[key] for key in ("JAVA_HOME", "HOME") if key in os.environ}
                env.update(PATH=tmp + os.pathsep + os.environ["PATH"], CURRENT=current, PREVIOUS_SHA=sha)
                return subprocess.run(["bash", ROOT / "scripts/deploy-backend.sh", "--rollback"], cwd=work,
                                      env=env, text=True, capture_output=True)
            result = rollback([old, current, current])
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            calls = (work / "calls").read_text()
            self.assertLess(calls.index("mkdir "), calls.index("ln -sfn"))
            self.assertIn("ln -sfn '" + old + "'", calls)
            self.assertIn("systemctl restart", calls)
            self.assertIn("/actuator/info", calls)
            for history in ([current], [current, old], ["../" + old, current],
                            [old.replace("shop-app", "pay-svc"), current]):
                self.assertNotEqual(rollback(history).returncode, 0)
                self.assertNotIn("ln -sfn", (work / "calls").read_text())
            self.assertNotEqual(rollback([old, current], "b" * 40).returncode, 0)


if __name__ == "__main__":
    unittest.main()
