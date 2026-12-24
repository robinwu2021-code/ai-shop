#!/bin/bash
# 把库脚本与仓库里的 SQL 原文件拷到一个目录，算好校验值。用法：bash pack.sh <目标目录> [A|B]
# 不写：上一次换包的 V12、V21。A：会员营销库只带 V13；B：带 V13、V14、V15，见 README「再下一次换包」。迁移文件合入后不再改，在最新的 v2 上跑即可。
set -euo pipefail
R=$(cd "$(dirname "$0")/../../.." && pwd); H=$R/deploy/ume/beauty-next-release; T=$1
case "${2:-}" in ''|A|B) ;; *) echo '第二个参数只能是 A 或 B'; exit 1;; esac
[ -z "${2:-}" ] || [ ! -e "$T/sql" ] || { echo "$T 里已经有 sql/，换一个空目录"; exit 1; }; mkdir -p "$T/sql"
if [ -z "${2:-}" ]; then
  cp "$H/db.sh" "$H/qa-bindings.sh" "$T/"
  cp "$R/backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V12__redo_appointment.sql" "$T/sql/V12.sql"
  cp "$R/backend/shop-core/src/main/resources/db/n_trade/V21__quote_allocation_benefit_name.sql" "$T/sql/V21.sql"
else
  cp "$H/member-db.sh" "$T/"; for n in 13 $([ "$2" = A ] || echo 14 15); do cp "$R"/backend/shop-core/src/main/resources/db/n_member/V${n}__*.sql "$T/sql/V$n.sql"; done
fi
cd "$T" && if command -v sha256sum >/dev/null; then sha256sum sql/*.sql; else shasum -a 256 sql/*.sql; fi > sql/SHA256SUMS && cat sql/SHA256SUMS
