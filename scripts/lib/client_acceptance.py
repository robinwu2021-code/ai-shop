"""外部客户端只接收场景名及当前进程创建的私有 ready 文件。"""
import argparse
import os
from pathlib import Path
import subprocess


def executable(value):
    runner = Path(value).expanduser().resolve()
    if not runner.is_file() or not os.access(runner, os.X_OK):
        raise argparse.ArgumentTypeError("需要可执行的本地客户端验收程序")
    return runner


def verify_client(runner, scenario, ready, log):
    with log.open("x") as stream:
        log.chmod(0o600)
        result = subprocess.run([str(runner), scenario, str(ready)], stdout=stream,
                                stderr=subprocess.STDOUT, timeout=180)
    if result.returncode or f"PASS {scenario}" not in log.read_text().splitlines():
        raise RuntimeError(f"{scenario} 缺少客户端通过记录或执行失败，请检查 {log}")
