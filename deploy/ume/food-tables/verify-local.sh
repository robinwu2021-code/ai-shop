#!/usr/bin/env bash
# 本机从零建行业库、交易库，跑全部餐饮脚本 → 逐份回退 → 重建，每一步比对结构。只连本机容器，不碰共享环境。
#
#   MYSQL_PASSWORD=<本机测试口令> ./verify-local.sh <本机 MySQL 容器名> [库名前缀，默认 food_host_smoke_scripts]
#
# 建 <前缀>_ind、<前缀>_trd，已存在就先删；结束后保留，供核对或拿去跑整链用例。
set -euo pipefail
cd "$(dirname "$0")/.."
C="${1:?用法: verify-local.sh <容器名> [库名前缀]}"; P="${2:-food_host_smoke_scripts}"
[[ "$P" =~ ^food_host_smoke_[a-z0-9_]{1,24}$ ]] || { echo "库名前缀不合规：$P" >&2; exit 2; }
IND="${P}_ind"; TRD="${P}_trd"; TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
q() { docker exec -i -e MYSQL_PWD="${MYSQL_PASSWORD:?}" "$C" mysql -uroot --default-character-set=utf8mb4 -N "$@"; }
run() { q "$1" < "$2" > "$TMP/out" || { echo "!! 失败 $2" >&2; exit 1; }; }
shape() { # 列、索引、约束；不含说明文字与自增值
  q -e "SET SESSION group_concat_max_len=65535;
    SELECT 'c',table_name,ordinal_position,column_name,column_type,is_nullable,IFNULL(column_default,'<null>'),extra,IFNULL(collation_name,''),generation_expression FROM information_schema.columns WHERE table_schema='$1' ORDER BY 2,3;
    SELECT 'i',table_name,index_name,non_unique,GROUP_CONCAT(IFNULL(column_name,expression) ORDER BY seq_in_index) FROM information_schema.statistics WHERE table_schema='$1' GROUP BY 2,3,4 ORDER BY 2,3;
    SELECT 'k',t.table_name,t.constraint_name,c.check_clause FROM information_schema.table_constraints t JOIN information_schema.check_constraints c ON c.constraint_schema=t.constraint_schema AND c.constraint_name=t.constraint_name WHERE t.table_schema='$1' ORDER BY 2,3"
}
same() { diff "$1" "$2" > "$TMP/diff" && echo "   一致：$3" || { echo "!! 不一致：$3" >&2; head -40 "$TMP/diff" >&2; exit 1; }; }

q -e "DROP DATABASE IF EXISTS \`$IND\`; DROP DATABASE IF EXISTS \`$TRD\`; CREATE DATABASE \`$IND\`; CREATE DATABASE \`$TRD\`"

echo "== 行业库基线（.61 已执行过的那几份）"
# 与美业共用的两张表现场早已有，cutover 不建；这里从定稿取建表语句
awk '/^CREATE TABLE `ind_(store_policy|config_revision)`/{p=1} p{print} p&&/;$/{p=0}' food-industry-cutover/final-tables.sql > "$TMP/shared.sql"
run "$IND" "$TMP/shared.sql"
for f in food-industry-cutover/02-rebuild-food-tables food-industry-cutover/03-alter-shared-tables food-print-fact/01-create \
         food-notice/01-create beauty-industry-cutover/03-alter-shared-table v2-166-release/history/02-industry-commission-rule industry-standard/01-align; do run "$IND" "$f.sql"; echo "   $f"; done
echo "== 交易库基线：只取餐饮脚本要改的两张零售表"
# 10-trade-full-create.sql 自带建库与 USE，不能整份执行；建表稿里已并入 claim_qty，这里去掉，还原到 06 之前
awk '/^CREATE TABLE `prd_stock_lock`/{p=1} p&&!/`claim_qty`/{print} p&&/;$/{exit}' v2-166-release/10-trade-full-create.sql > "$TMP/trade.sql"
awk '/^CREATE TABLE IF NOT EXISTS `ord_create_intent`/{p=1} p{print} p&&/;$/{exit}' v2-166-release/41-trade-missing-order-tables.sql >> "$TMP/trade.sql"
run "$TRD" "$TMP/trade.sql"

IND_STEPS="01-n_industry-create 02-n_industry-later 05-n_industry-occupancy-history 07-n_industry-order-exception 08-n_industry-order-batch-stock 09-n_industry-recipe 10-n_industry-day-close 11-n_industry-queue-short-no 13-n_industry-line-portion 15-n_industry-reservation-preorder 17-n_industry-fee-source-binding 18-n_industry-fee-contract-claim 20-n_industry-reservation-phone 21-n_industry-reservation-note 04-n_industry-drop-banquet-plan"
TRD_STEPS="food-tables/03-n_trade_full-create:food-tables/03-n_trade_full-rollback food-tables/06-n_trade_full-menu-columns:food-tables/06-n_trade_full-menu-columns-rollback v2-166-release/53-trade-food-party-intent:v2-166-release/53-trade-food-party-intent-rollback"
steps=(); for s in $IND_STEPS; do
  case $s in 01-*|03-*) r="${s%-create}-rollback";; *) r="$s-rollback";; esac
  steps+=("$IND|food-tables/$s|food-tables/$r"); done
for s in $TRD_STEPS; do steps+=("$TRD|${s%%:*}|${s##*:}"); done

forward() { local i=0; for s in "${steps[@]}"; do IFS='|' read -r db f _ <<< "$s"
  shape "$db" > "$TMP/$1.before.$i"; run "$db" "$f.sql"; shape "$db" > "$TMP/$1.after.$i"
  cmp -s "$TMP/$1.before.$i" "$TMP/$1.after.$i" && { echo "!! $f 执行后结构没变" >&2; exit 1; }
  echo "   执行 $f"; i=$((i+1)); done; }
echo "== 执行"; forward first
echo "== 倒序回退，每退一份比对执行前的结构"
for ((i=${#steps[@]}-1; i>=0; i--)); do IFS='|' read -r db f r <<< "${steps[$i]}"
  run "$db" "$r.sql"; shape "$db" > "$TMP/back"; same "$TMP/first.before.$i" "$TMP/back" "$r"; done
echo "== 重建"; forward second
for i in "${!steps[@]}"; do cmp "$TMP/first.after.$i" "$TMP/second.after.$i"; done
echo "== 通过：$(q -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$IND'") 张行业库表，$(q -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$TRD' AND table_name LIKE 'fnb\_%'") 张交易库餐饮表"
