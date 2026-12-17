#!/usr/bin/env bash
# Builds the local rehearsal database in its own container. Synthetic data only; see docs/technical/演練方案-商城切換與回退.md.
# REHEARSAL_DIR holds old.jar, new.jar, plat.jar and receives generated keys. PLATSTORE_REPO is the platstore checkout.
set -euo pipefail
: "${REHEARSAL_DIR:?}" "${PLATSTORE_REPO:?}"
root=$(cd "$(dirname "$0")/../.." && pwd); name=mall-rehearsal-mysql; cd "$REHEARSAL_DIR"; umask 077
docker ps -a --format '{{.Names}}' | grep -qx "$name" && { echo "$name exists; not touching it" >&2; exit 1; }
for f in db.pass plat.pass op.tok; do openssl rand -hex 16 > "$f"; done
for f in k1 k2; do openssl rand -hex 32 > "$f"; done
openssl rand -base64 32 > acc.key
docker run -d --name "$name" -e MYSQL_ROOT_PASSWORD="$(cat db.pass)" -p 127.0.0.1:3599:3306 mysql:9.7 --skip-log-bin \
  --innodb-flush-log-at-trx-commit=2 --max-connections=400 --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci >/dev/null
my() { docker exec -i -e MYSQL_PWD="$(cat db.pass)" "$name" mysql -uroot --default-character-set=utf8mb4 "$@"; }
until my -h127.0.0.1 -e 'select 1' >/dev/null 2>&1; do sleep 1; done
res=$root/backend/shop-app/src/test/resources; plat=$root/backend/shop-app/src/main/resources/db/n_platform
my -e 'CREATE DATABASE n_base; CREATE DATABASE n_service'
{ echo 'DELIMITER $$'; cat "$res/schema-mysql-test.sql"; echo; } | my n_base
{ echo 'DELIMITER $$'; cat "$res/schema-service-mysql-test.sql"; echo; } | my n_service
# The shared test schema lags behind the platform design for these.
python3 - "$res" <<'PY' | my n_base
import re, sys
design = open(sys.argv[1] + '/db/n_platform/V1__platform_design.sql', encoding='utf-8').read()
print('DROP TABLE mch_store_end_grant, commerce_event_inbox; ALTER TABLE sys_dict_item MODIFY attrs json NULL;')
print(re.search(r'(?s)CREATE TABLE[^;]*?mch_store_end_grant.*?;', design).group())
PY
cat "$plat"/V3*.sql "$plat"/V4*.sql "$plat"/V5*.sql "$plat"/V6*.sql | my n_base
PLATSTORE_MIGRATE_URL='jdbc:mysql://127.0.0.1:3599/n_base?useSSL=false&allowPublicKeyRetrieval=true' PLATSTORE_MIGRATE_USERNAME=root \
  PLATSTORE_MIGRATE_PASSWORD="$(cat db.pass)" "$(/usr/libexec/java_home -v 21)/bin/java" -jar plat.jar --migrate-mall >/dev/null
my n_base < "$PLATSTORE_REPO/deploy/trade-test/seed-mall.sql"
my n_base <<'SQL'
INSERT INTO sys_dict_item(tenant_no,dict_type,item_level,item_code,name,sort_no,status,version,attrs,deleted) VALUES
('MAIN','BUSINESS_TYPE','TYPE','RETAIL','Retail',1,'ENABLED',6,'{"plan_catalog_version": 8, "plan_catalog_publication_no": "9b5b7f1c-dfb9-4793-9e45-6ff0d4b5eae9"}',0);
SQL
# platstore may touch the mall tables and the industry dictionary, nothing else.
{ echo "CREATE USER 'platstore'@'%' IDENTIFIED BY '$(cat plat.pass)';"
  grep -hoE 'CREATE TABLE (IF NOT EXISTS )?`?[a-z_]+' "$PLATSTORE_REPO"/commerce-persistence/src/main/resources/db/mall/*/*.sql | awk '{print $NF}' | tr -d '`' | sort -u \
    | while read -r t; do echo "GRANT SELECT,INSERT,UPDATE,DELETE ON n_base.$t TO 'platstore'@'%';"; done
  echo "GRANT SELECT,INSERT,UPDATE ON n_base.sys_dict_item TO 'platstore'@'%';"; } | my
echo ready
