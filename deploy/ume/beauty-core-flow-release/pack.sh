#!/bin/bash
# 把 db.sh 与仓库里的脚本原文件拷到一个目录，算好校验值。用法：bash pack.sh <目标目录>
set -euo pipefail
R=$(cd "$(dirname "$0")/../../.." && pwd); T=$1; mkdir -p "$T/sql"
B=$R/backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty; G=$R/deploy/ume/beauty-guest-registration
cp "$R/deploy/ume/beauty-core-flow-release/db.sh" "$T/"
cp "$R/backend/shop-core/src/main/resources/db/n_trade/V20__stock_lock_claim_qty.sql" "$T/sql/V20.sql"
cp "$B/V8__required_columns.sql" "$T/sql/V8.sql"; cp "$B/V11__guest_registration.sql" "$T/sql/V11.sql"
cp "$R/backend/shop-app/src/main/resources/db/n_base/V9__receptionist_front_desk_perms.sql" "$T/sql/base-V9.sql"
cp "$R/backend/shop-app/src/main/resources/db/migration/V786__external_refund_perm.sql" "$T/sql/base-V786.sql"
cp "$G/02-copy.sql" "$G/03-verify.sql" "$G/04-rollback-copy-back.sql" "$T/sql/"
cd "$T" && if command -v sha256sum >/dev/null; then sha256sum sql/*.sql; else shasum -a 256 sql/*.sql; fi > sql/SHA256SUMS && cat sql/SHA256SUMS
