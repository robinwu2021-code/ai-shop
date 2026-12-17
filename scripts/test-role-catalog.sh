#!/usr/bin/env bash
# MySQL 9 only. Run from repo root, pass mysql client options as arguments.
set -euo pipefail
db="qa_role_$(date +%s)_$$"
client=(mysql "$@" --batch --skip-column-names)
[[ $("${client[@]}" -e 'SELECT VERSION()') == 9.* ]] || exit 2
"${client[@]}" -e "CREATE DATABASE $db"
trap '"${client[@]}" -e "DROP DATABASE $db"' EXIT
sql() { "${client[@]}" "$db" "$@"; }
assert_sql() { [[ $(sql -e "$1") == "$2" ]] || { echo "failed: $1"; exit 1; }; }
dir=deploy/ume/n-base-four-domains
sed -n '/^CREATE TABLE `mch_role` (/,/^)/p; /^CREATE TABLE `mch_role_point` (/,/^)/p; /^CREATE TABLE `mch_grant` (/,/^)/p' backend/shop-app/src/test/resources/db/n_base/V1__platform_design.sql | sql
sql <<'SQL'
CREATE TABLE mch_store(tenant_no varchar(32), entity_no varchar(32), store_no varchar(32), deleted int);
CREATE TABLE mch_entity(tenant_no varchar(32),entity_no varchar(32),management_no varchar(32),deleted int);
INSERT INTO mch_entity VALUES ('MAIN','A','G',0),('MAIN','B','H',0);
INSERT INTO mch_store VALUES ('MAIN','A','S',0),('MAIN','B','T',0);
INSERT INTO mch_role(tenant_no,entity_no,role_code,name,builtin)
VALUES ('MAIN','*','CLERK','旧收银',1),('MAIN','*','MANAGER','店长',1),('MAIN','A','MANAGER','自定义',0);
INSERT INTO mch_role_point(tenant_no,entity_no,role_code,perm_code)
VALUES ('MAIN','*','CLERK','biz:order:create'),('MAIN','*','MANAGER','pos:shift:others'),('MAIN','A','MANAGER','biz:review');
INSERT INTO mch_grant(tenant_no,management_no,actor_no,resource_type,resource_no,grant_kind,role_code,status,valid_from,deleted)
VALUES ('MAIN','G','MCH:1','STORE','S','ROLE','CLERK','ACTIVE',NOW()+INTERVAL 1 DAY,0),
('MAIN','G','MCH:2','STORE','S','ROLE','MANAGER','ACTIVE',NOW(),0),
('MAIN','H','MCH:3','STORE','T','ROLE','UNKNOWN','ACTIVE',NOW(),0);
SQL
sql < backend/shop-app/src/main/resources/db/n_base/V7__role_catalog.sql
assert_sql "SELECT count(*) FROM mch_role_template" 11
assert_sql "SELECT group_concat(template_code ORDER BY template_code) FROM mch_role_template WHERE availability='OPEN'" CLERK,MANAGER
sql < "$dir/20-role-local.sql"
snapshot() {
  { echo "SET @subject_no='A';"; cat "$dir/role-grant-snapshot.sql"; } | sql
}
before=$(snapshot)
[[ -n "$before" ]]
sql -e "CALL migrate_local_roles('A'); CALL migrate_local_roles('A')"
[[ "$before" == "$(snapshot)" ]]
assert_sql "SELECT group_concat(name ORDER BY role_code) FROM mch_role WHERE entity_no='A'" 旧收银,自定义
assert_sql "SELECT group_concat(perm_code ORDER BY role_code) FROM mch_role_point WHERE entity_no='A'" biz:order:create,biz:review
assert_sql "SELECT count(*) FROM mch_grant" 3
if sql -e "CALL migrate_local_roles('B')" 2>/dev/null; then exit 1; fi
assert_sql "SELECT count(*) FROM mch_role_local WHERE entity_no='B'" 0
sql -e "UPDATE mch_role SET deleted=1 WHERE entity_no='A' AND role_code='CLERK'; CALL migrate_local_roles('A')"
assert_sql "SELECT count(*) FROM mch_role WHERE entity_no='A' AND deleted=0" 1
echo 'PASS: catalog, future grants, local precedence, retry, rollback, no resurrection'
# Exercise menu visibility and resource identity against the actual n_common table definitions.
sed -n '/^CREATE TABLE `sys_role_point` (/,/^)/p; /^CREATE TABLE `sys_api_resource` (/,/^)/p; /^CREATE TABLE `sys_function_point` (/,/^)/p' docs/technical/design/schema/ddl/02-n_common.sql | sql
sed -n '/^ALTER TABLE `sys_function_point` MODIFY COLUMN `backend_status`/,/;$/p' "$dir/02-migrate.sql" | sql
sed -n '/^CREATE TABLE IF NOT EXISTS sys_api_action_rule/,/^);/p' backend/shop-app/src/main/resources/db/migration/V762__api_action_rule.sql | sql
sql -e "INSERT INTO sys_role_point(tenant_no,role_code,point_code,end_code) VALUES ('MAIN','ADMIN','OPS_IAM__TAB_ROLES','OPS')"
for round in 1 2; do
    sql < backend/shop-app/src/main/resources/db/migration/V770__role_catalog_api.sql
    sql < "$dir/21-role-template-menu.sql"
done
assert_sql "SELECT COUNT(*) FROM sys_api_action_rule WHERE perm_code='biz:store:admin'" 4
assert_sql "SELECT COUNT(*) FROM sys_role_point WHERE point_code='OPS_IAM__TAB_TEMPLATES'" 1
sql < "$dir/22-new-subject-local.sql"
sql -e "INSERT INTO mch_entity VALUES('MAIN','C','G3',0)"
assert_sql "SELECT GROUP_CONCAT(entity_no ORDER BY entity_no) FROM mch_role_local" A,C
echo 'PASS: API rules, operations menu, new subject opt-in'
