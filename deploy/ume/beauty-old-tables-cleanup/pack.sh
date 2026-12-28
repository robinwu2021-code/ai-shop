#!/bin/bash
# 把执行脚本和仓库里的 V9、V10 原文件拷到一个空目录，算好校验值。用法：bash pack.sh <目标目录>
set -euo pipefail
H=$(cd "$(dirname "$0")" && pwd); R=$(cd "$H/../../.." && pwd); T=${1:?要写目标目录}
[ ! -e "$T/sql" ] || { echo "$T 里已经有 sql/，换一个空目录"; exit 1; }; mkdir -p "$T/sql"
cp "$H/run.sh" "$H/legacy-trade.sql" "$H/../beauty-next-release/qa-bindings.sh" "$T/"
S=$R/backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty
cp "$S/V9__drop_unused.sql" "$T/sql/V9.sql"; cp "$S/V10__drop_replaced_columns.sql" "$T/sql/V10.sql"
ORDERS_FILE=${2:-}
if [[ -n $ORDERS_FILE && $ORDERS_FILE != /* ]]; then ORDERS_FILE=$PWD/$ORDERS_FILE; fi
cd "$T"; if command -v sha256sum >/dev/null; then sha256sum sql/*.sql; else shasum -a 256 sql/*.sql; fi > sql/SHA256SUMS; cat sql/SHA256SUMS

if [ -n "${2:-}" ]; then
  umask 077
  [[ ${3:-} =~ ^[0-9a-f-]{36}$ && ${4:-} =~ ^[0-9]+$ ]] || exit 2
  python3 "$H/prepare_current.py" "$ORDERS_FILE" current
  cp "$H/current.sh" .
  printf 'INSTANCE=%s\nPORT=%s\n' "$3" "$4" >instance.conf
  if command -v sha256sum >/dev/null; then sha256sum current/* current.sh run.sh instance.conf; else shasum -a 256 current/* current.sh run.sh instance.conf; fi >current.sha256
fi
