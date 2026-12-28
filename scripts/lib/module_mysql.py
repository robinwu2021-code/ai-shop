"""为构建矩阵启动一次性 MySQL 9。只允许本机回环连接，不读取应用数据库配置。"""
import os
import secrets
import shutil
import socket
import subprocess
import sys
import tempfile
import time
from contextlib import contextmanager
from pathlib import Path


def mysql_server():
    home = os.getenv("MYSQL9_HOME")
    candidates = [Path(home) / "bin/mysqld"] if home else [
        Path("/opt/homebrew/opt/mysql@9.7/bin/mysqld"), Path("/usr/local/opt/mysql@9.7/bin/mysqld"),
        Path(shutil.which("mysqld") or "mysqld")]
    for binary in candidates:
        if binary.is_file() and "Ver 9." in subprocess.check_output(
                [binary, "--no-defaults", "--version"], text=True):
            return binary
    if home:
        raise RuntimeError("MYSQL9_HOME 未指向 MySQL 9")
    return None


@contextmanager
def instance(root, env):
    binary = mysql_server()
    if not binary:
        # CI 通过 Docker 启动独立实例。只删除本次创建的容器。
        container = subprocess.check_output([
            "docker", "run", "--rm", "-d", "-p", "127.0.0.1::3306", "-e", "MYSQL_ROOT_PASSWORD",
            "-e", "MYSQL_ROOT_HOST=%", "mysql:9.7.2"], env=env, text=True).strip()
        try:
            address = subprocess.check_output(["docker", "port", container, "3306/tcp"], text=True)
            yield int(address.strip().rsplit(":", 1)[1])
        finally:
            subprocess.run(["docker", "rm", "-f", container], check=True)
        return

    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    init = root / "init.sql"
    init.write_text("ALTER USER 'root'@'localhost' IDENTIFIED BY '" + env["MYSQL_ROOT_PASSWORD"] + "';\n")
    log = root / "mysql.log"
    args = [binary, "--no-defaults", f"--datadir={root}/data", "--mysqlx=OFF", "--secure-file-priv=NULL",
            f"--log-error={log}", f"--socket={root}/db.sock", f"--pid-file={root}/db.pid"]
    try:
        subprocess.run([*args, "--initialize-insecure"], timeout=90, check=True)
        with subprocess.Popen([*args, "--bind-address=127.0.0.1", f"--port={port}", f"--init-file={init}"]) as db:
            try:
                yield port
            finally:
                db.terminate()
                try:
                    db.wait(timeout=30)
                except subprocess.TimeoutExpired:
                    db.kill()
                    raise
    except Exception:
        if log.exists():
            print(log.read_text()[-1600:], file=sys.stderr)
        raise


def verify(boot):
    env = dict(os.environ, MYSQL_ROOT_PASSWORD=secrets.token_hex(24))
    with tempfile.TemporaryDirectory(prefix="shop-db-") as tmp:
        root = Path(tmp)
        cp = os.pathsep.join([tmp, str(boot / "classes"), str(boot / "lib/*")])
        source = Path(__file__).resolve().parents[2] / (
            "backend/shop-app/src/module-verify/java/ai/neargo/shop/config/BusinessModuleMigrations.java")
        subprocess.run(["javac", "-proc:none", "-cp", cp, "-d", tmp, source], check=True)
        with instance(root, env) as port:
            for _ in range(300):
                try:
                    with socket.create_connection(("127.0.0.1", port), timeout=1) as sock:
                        if sock.recv(1):
                            break
                except OSError:
                    pass
                time.sleep(0.2)
            else:
                raise RuntimeError("临时 MySQL 9 启动超时")
            result = subprocess.run(
                ["java", "-cp", cp, "ai.neargo.shop.config.BusinessModuleMigrations", str(port)],
                env=env, timeout=300, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
            if result.returncode:
                print(result.stdout, file=sys.stderr)
                result.check_returncode()
            for line in result.stdout.splitlines():
                if line.startswith("MySQL "):
                    print(line)


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
