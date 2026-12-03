#!/bin/bash
# 第 1 步（在 ume-db61 上执行）：为电商套新建空库与专用账号。2026-12-03 用户选方案甲。
# - 只新建：库 n_inventory_svc、账号 inv_shop_svc@192.168.3.81；不碰 n_inventory 与任何旧库。
# - n_secret 只给服务用到的 4 张表读写，其余只读（与 InventorySecretConfig 注释一致）。
# - 执行前先把 n_secret 现有授权存档（只是 SHOW GRANTS，便于回滚核对）。
# - 密码在本机生成、写进 600 文件，不打印；第 2 步把它拷到 .81 的 inventory.env。
# 用法：bash 01-create-db.sh            # 执行
#       bash 01-create-db.sh --rollback # 删账号与库（库里还没有业务数据时才可用）
set -euo pipefail
MYSQL=${MYSQL:-$HOME/deploy/v2-166-release-91ce0a3a6/mysqlw}   # ume-db61 现场的管理员客户端（容器内 root）
DIR=$HOME/inventory-svc-shop-20261203                         # /data0/mysql9 属 root，ume 账号不可写
mkdir -p "$DIR" && chmod 700 "$DIR"

if [ "${1:-}" = "--rollback" ]; then
  $MYSQL -e "DROP USER IF EXISTS 'inv_shop_svc'@'192.168.3.81'; DROP DATABASE IF EXISTS n_inventory_svc;"
  echo "已回滚：账号与库 n_inventory_svc 已删除"; exit 0
fi

# 备份：n_secret 现有授权与 n_inventory_svc 是否已存在
$MYSQL -N -e "SELECT grantee, table_name, privilege_type FROM information_schema.TABLE_PRIVILEGES WHERE table_schema='n_secret'
              UNION ALL SELECT grantee, '*', privilege_type FROM information_schema.SCHEMA_PRIVILEGES WHERE table_schema='n_secret'" \
  > "$DIR/n_secret-grants-before.tsv"
if $MYSQL -N -e "SHOW DATABASES LIKE 'n_inventory_svc'" | grep -q .; then
  echo "n_inventory_svc 已存在，停止（不覆盖）"; exit 1
fi

umask 077
openssl rand -base64 24 | tr -d '/+=\n' > "$DIR/inv_shop_svc.pw"
PW=$(cat "$DIR/inv_shop_svc.pw")
$MYSQL <<SQL
CREATE DATABASE n_inventory_svc DEFAULT CHARSET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER 'inv_shop_svc'@'192.168.3.81' IDENTIFIED BY '$PW';
GRANT ALL ON n_inventory_svc.* TO 'inv_shop_svc'@'192.168.3.81';
GRANT SELECT ON n_secret.* TO 'inv_shop_svc'@'192.168.3.81';
GRANT INSERT, UPDATE ON n_secret.sec_key         TO 'inv_shop_svc'@'192.168.3.81';
GRANT INSERT, UPDATE ON n_secret.sec_key_version TO 'inv_shop_svc'@'192.168.3.81';
GRANT INSERT, UPDATE ON n_secret.sec_key_event   TO 'inv_shop_svc'@'192.168.3.81';
GRANT INSERT, UPDATE ON n_secret.sec_access_log  TO 'inv_shop_svc'@'192.168.3.81';
SQL
unset PW
$MYSQL -e "SHOW GRANTS FOR 'inv_shop_svc'@'192.168.3.81'"
echo "完成。密码文件：$DIR/inv_shop_svc.pw（600），第 2 步拷到 .81 后删除。"
echo "备份：把 n_inventory_svc 加进 .61 的每日备份清单（漏备一个库的事故发生过两次）。"
