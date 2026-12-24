#!/bin/bash
# 从仓库原文件拷出要执行的脚本与回退脚本，算好校验值。用法：bash pack.sh <目标目录>
set -euo pipefail
R=$(cd "$(dirname "$0")/../../.." && pwd); O=${1:?目标目录}; mkdir -p "$O/sql"; cp "$R/deploy/ume/food-release/db.sh" "$O/"
F=$R/deploy/ume/food-tables; T=$R/deploy/ume/v2-166-release
for f in "$F"/{01,05,07,08,09,10,11,13,15}-n_industry-*.sql "$F"/03-n_trade_full-*.sql "$T"/{53,55}-trade-*.sql; do
  n=$(basename "$f" | cut -d- -f1); case "$f" in *-rollback.sql) cp "$f" "$O/sql/$n-rollback.sql";; *) cp "$f" "$O/sql/$n.sql";; esac; done
cp "$R/backend/shop-app/src/main/resources/db/n_base/V8__food_role_templates.sql" "$O/sql/V8.sql"
cp "$R/deploy/ume/outbox-legacy-rows/01-check-readonly.sql" "$O/sql/outbox-check.sql"; cp "$R/deploy/ume/outbox-legacy-rows/02-archive-print-control.sql" "$O/sql/outbox-archive.sql"
(cd "$O" && sha256sum sql/*.sql > sql/SHA256SUMS && wc -l < sql/SHA256SUMS)
