#!/usr/bin/env bash
# 本机测试专用 MySQL（SHOP_TEST_DB=mysql 时用）：数据放内存盘、关掉每表一个文件与逐次落盘 ——
# 500 多张表的建库从默认配置的约 9 秒降到 1 秒内，每个测试上下文建一个新库也不拖慢。
# 数据随容器重启清空，只放测试用的临时库，别往里放要留的东西。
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

sql() { docker exec -i "$NAME" mysql -uroot -p"$PASS" -N "$@" 2>/dev/null; }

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
