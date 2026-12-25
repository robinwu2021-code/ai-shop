#!/usr/bin/env bash
# 本机测试专用 MySQL（SHOP_TEST_DB=mysql 时用）：数据放内存盘、关掉每表一个文件与逐次落盘 ——
# 500 多张表的建库从默认配置的约 9 秒降到 1 秒内，每个测试上下文建一个新库也不拖慢。
# 数据随容器重启清空（没有 docker 的机器改用本机 mysqld，down 时删数据），只放测试用的临时库，别往里放要留的东西。
#
#   backend/scripts/test-mysql.sh up      # 起（已在跑就跳过）
#   backend/scripts/test-mysql.sh down    # 停并删除
#   backend/scripts/test-mysql.sh reset   # 删掉残留的测试库（shopt_ 开头）
#   backend/scripts/test-mysql.sh status
set -euo pipefail
NAME="${SHOP_TEST_MYSQL_CONTAINER:-shop-test-mysql}"
PORT="${SHOP_TEST_MYSQL_PORT:-3499}"
PASS="${SHOP_TEST_MYSQL_PASSWORD:-shoptest}"
IMAGE="${SHOP_TEST_MYSQL_IMAGE:-mysql:9.7}"

# 本机没有 docker 时直接起一个 mysqld：独立端口、独立数据目录，与常驻的 3306 互不相干；停掉就删数据
if ! command -v docker >/dev/null 2>&1; then
  BIN="${SHOP_TEST_MYSQL_HOME:-$HOME/.local/opt/mysql}/bin"
  TMP="${TMPDIR:-/tmp}"; DIR="${TMP%/}/$NAME-$PORT"
  lsql() { MYSQL_PWD="$PASS" "$BIN/mysql" --no-defaults -uroot -h127.0.0.1 -P"$PORT" -N "$@" 2>/dev/null; }
  case "${1:-status}" in
    up)
      if lsql -e "select 1" >/dev/null; then echo "已在运行：$DIR（127.0.0.1:$PORT）"; exit 0; fi
      if lsof -nP -iTCP:"$PORT" -sTCP:LISTEN >/dev/null; then echo "端口 $PORT 被别的程序占着" >&2; exit 1; fi
      [ -x "$BIN/mysqld" ] || { echo "没有 docker，也没有 $BIN/mysqld" >&2; exit 1; }
      rm -rf "$DIR"; mkdir -p "$DIR"
      printf "ALTER USER 'root'@'localhost' IDENTIFIED BY '%s';\n" "$PASS" > "$DIR/init.sql"
      "$BIN/mysqld" --no-defaults --initialize-insecure --datadir="$DIR/data" --innodb-file-per-table=OFF >"$DIR/log" 2>&1
      nohup "$BIN/mysqld" --no-defaults --datadir="$DIR/data" --port="$PORT" --bind-address=127.0.0.1 \
        --socket="$DIR/s.sock" --mysqlx=OFF --pid-file="$DIR/pid" --init-file="$DIR/init.sql" \
        --innodb-file-per-table=OFF --innodb-doublewrite=OFF --innodb-flush-log-at-trx-commit=0 \
        --sync-binlog=0 --skip-log-bin --innodb-buffer-pool-size=512M --max-connections=1000 --default-time-zone=+00:00 \
        --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci >>"$DIR/log" 2>&1 &
      for _ in $(seq 1 60); do
        if lsql -e "select 1" >/dev/null; then
          # 测试连接按 JVM 的时区名设会话时区，没有时区表会被拒绝（Unknown or incorrect time zone）
          "$BIN/mysql_tzinfo_to_sql" /usr/share/zoneinfo 2>/dev/null | lsql mysql
          echo "已就绪：$DIR（127.0.0.1:$PORT）"; exit 0
        fi; sleep 1; done
      echo "等了 60 秒还没就绪，看 $DIR/log" >&2; exit 1 ;;
    down)
      [ -f "$DIR/pid" ] || { echo "没在运行"; exit 0; }
      pid=$(cat "$DIR/pid"); kill "$pid"; while kill -0 "$pid" 2>/dev/null; do sleep 1; done
      rm -rf "$DIR"; echo "已停止并删除：$DIR"; exit 0 ;;
    status) if lsql -e "select 1" >/dev/null; then echo "$DIR  运行中  127.0.0.1:$PORT"; fi; exit 0 ;;
  esac
  sql() { lsql "$@"; }
else
  sql() { docker exec -i "$NAME" mysql -uroot -p"$PASS" -N "$@" 2>/dev/null; }
fi

case "${1:-status}" in
  up)
    if docker ps --format '{{.Names}}' | grep -qx "$NAME"; then echo "已在运行：$NAME（127.0.0.1:$PORT）"; exit 0; fi
    docker rm -f "$NAME" >/dev/null 2>&1 || true
    docker run -d --name "$NAME" --tmpfs /var/lib/mysql:rw,size=6g -e MYSQL_ROOT_PASSWORD="$PASS" \
      -p "127.0.0.1:$PORT:3306" "$IMAGE" \
      --innodb-file-per-table=OFF --innodb-doublewrite=OFF --innodb-flush-log-at-trx-commit=0 \
      --sync-binlog=0 --skip-log-bin --innodb-buffer-pool-size=1G --max-connections=1000 \
      --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci >/dev/null
    for _ in $(seq 1 90); do sql -e "select 1" >/dev/null && { echo "已就绪：$NAME（127.0.0.1:$PORT）"; exit 0; }; sleep 1; done
    echo "等了 90 秒还没就绪，看 docker logs $NAME" >&2; exit 1 ;;
  down) docker rm -f "$NAME" >/dev/null && echo "已删除：$NAME" ;;
  reset)
    for db in $(sql -e "select schema_name from information_schema.schemata where schema_name like 'shopt\\_%'"); do
      sql -e "DROP DATABASE \`$db\`"; done; echo "已清理残留测试库" ;;
  status) docker ps --filter "name=^${NAME}\$" --format '{{.Names}}  {{.Status}}  {{.Ports}}' ;;
  *) echo "用法：$0 up|down|reset|status" >&2; exit 2 ;;
esac
