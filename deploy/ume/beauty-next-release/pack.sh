#!/bin/bash
# 把 db.sh、qa-bindings.sh 与仓库里的脚本原文件拷到一个目录，算好校验值。用法：bash pack.sh <目标目录>
set -euo pipefail
R=$(cd "$(dirname "$0")/../../.." && pwd); T=$1; mkdir -p "$T/sql"
cp "$R/deploy/ume/beauty-next-release/db.sh" "$R/deploy/ume/beauty-next-release/qa-bindings.sh" "$T/"
cp "$R/backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V12__redo_appointment.sql" "$T/sql/V12.sql"
cp "$R/backend/shop-core/src/main/resources/db/n_trade/V21__quote_allocation_benefit_name.sql" "$T/sql/V21.sql"
cd "$T" && if command -v sha256sum >/dev/null; then sha256sum sql/*.sql; else shasum -a 256 sql/*.sql; fi > sql/SHA256SUMS && cat sql/SHA256SUMS
