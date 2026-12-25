#!/usr/bin/env bash
# MySQL 9 only. Run from repo root, pass mysql client options as arguments.
set -euo pipefail
db="qa_role_$(date +%s)_$$"
client=(mysql "$@" --default-character-set=utf8mb4 --batch --skip-column-names)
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
core="$dir/24-new-subject-core.sql"
sql < "$core"
sql -e "INSERT INTO mch_entity VALUES ('MAIN','D','G4',0)"
assert_sql "SELECT GROUP_CONCAT(name ORDER BY template_code) FROM mch_role WHERE entity_no='D' AND origin_kind='ADOPTED' AND builtin=0 AND adopted_rev=1 AND reviewed_rev=1" 收银员,店长
assert_sql "SELECT COUNT(*) FROM mch_role_point WHERE entity_no='D'" 5
assert_sql "SELECT COUNT(*) FROM mch_role_change_log WHERE entity_no='D'" 2
assert_sql "SELECT COUNT(*) FROM mch_role WHERE entity_no='C'" 0
sql -e "UPDATE mch_role SET name='自定店长' WHERE entity_no='D' AND template_code='MANAGER';
UPDATE mch_role SET deleted=1 WHERE entity_no='D' AND template_code='CLERK';"
sql < "$core"
sql -e "INSERT INTO mch_store VALUES ('MAIN','D','D1',0),('MAIN','D','D2',0)"
assert_sql "SELECT name FROM mch_role WHERE entity_no='D' AND deleted=0" 自定店长
assert_sql "SELECT COUNT(*) FROM mch_grant" 3
sql -e "START TRANSACTION; INSERT INTO mch_entity VALUES ('MAIN','E','G5',0); ROLLBACK;"
assert_sql "SELECT COUNT(*) FROM mch_role_point WHERE entity_no='E'" 0
sql -e "UPDATE mch_role_template SET availability='CLOSED' WHERE template_code='CLERK';
UPDATE mch_role_template SET audience='ALLOWLIST' WHERE template_code='MANAGER';
INSERT INTO mch_entity VALUES ('MAIN','F','G6',0),('OTHER','G','G7',0),('MAIN','H','G8',1)"
assert_sql "SELECT COUNT(*) FROM mch_role WHERE entity_no IN ('F','G','H')" 0
sql -e "UPDATE mch_role_template SET availability='OPEN',audience='ALL' WHERE template_code IN ('MANAGER','CLERK');
UPDATE mch_role_template_rev SET applicability=JSON_OBJECT('tier','PRO') WHERE template_code='MANAGER';
INSERT INTO mch_role_template_point VALUES ('MAIN','CLERK',1,'biz:review');
INSERT INTO mch_entity VALUES ('MAIN','I','G9',0)"
assert_sql "SELECT COUNT(*) FROM mch_role WHERE entity_no='I'" 0
echo 'PASS: core roles, transactional snapshots, store isolation, no grants, no resurrection, scope'
sql -e "DELETE FROM mch_role_template_point WHERE template_code='CLERK' AND perm_code='biz:review';
UPDATE mch_role_template_rev SET applicability=JSON_OBJECT() WHERE template_code='MANAGER';
INSERT INTO mch_entity VALUES('MAIN','J','G10',0);
INSERT INTO mch_store VALUES('MAIN','J','SJ',0);
INSERT INTO mch_grant(tenant_no,management_no,actor_no,resource_type,resource_no,grant_kind,role_code,status,valid_from,deleted)
SELECT 'MAIN','G10','MCH:10','STORE','SJ','ROLE',role_code,'ACTIVE',NOW(),0 FROM mch_role WHERE entity_no='J' AND template_code='CLERK'"
for script in "$dir"/{25-shared-roles,26-merge-role-copies}.sql; do
    sql < "$script"
done
sql -e "INSERT INTO mch_entity VALUES('MAIN','K','G11',0)"
assert_sql "SELECT COUNT(*) FROM mch_role WHERE entity_no='K'" 0
assert_sql "SELECT COUNT(*) FROM mch_role WHERE entity_no='@SYSTEM' AND builtin=1 AND template_code IN ('MANAGER','CLERK')" 2
assert_sql "SELECT COUNT(*) FROM mch_role WHERE entity_no='J' AND deleted=0" 0
assert_sql "SELECT name FROM mch_role WHERE entity_no='D' AND deleted=0" 自定店长
assert_sql "SELECT role_code FROM mch_grant WHERE management_no='G10'" SYS_CLERK
sql -e "UPDATE mch_role_template SET availability='CLOSED' WHERE template_code='CLERK'"
assert_sql "SELECT COUNT(*) FROM mch_role_point WHERE entity_no='@SYSTEM' AND role_code='SYS_CLERK'" 3
echo 'PASS: shared definitions, retained local edits, grants and closure'
sql -e "INSERT INTO mch_role_template_rev SELECT tenant_no,template_code,2,'前台',description,applicability,NOW(3),created_by FROM mch_role_template_rev WHERE template_code='CLERK' AND rev=1;
INSERT INTO mch_role_template_point SELECT tenant_no,template_code,2,perm_code FROM mch_role_template_point WHERE template_code='CLERK' AND rev=1;
UPDATE mch_role_template SET published_rev=2 WHERE template_code='CLERK'"
assert_sql "SELECT name FROM mch_role WHERE entity_no='@SYSTEM' AND role_code='SYS_CLERK'" 前台
assert_sql "SELECT name FROM mch_role WHERE entity_no='D' AND deleted=0" 自定店长
sql < "$dir/25-shared-roles.sql"
sql < "$dir/26-merge-role-copies.sql"
assert_sql "SELECT COUNT(*) FROM mch_role WHERE entity_no='@SYSTEM' AND role_code='SYS_CLERK'" 1
assert_sql "SELECT COUNT(*) FROM mch_role_point WHERE entity_no='@SYSTEM' AND role_code='SYS_CLERK'" 3
echo 'PASS: atomic publish, rename and repeatable deployment'
# 餐饮三个模板：发布触发器装好之后执行，直接投影成共享角色；重跑不重复，运营改过的不覆盖
food=backend/shop-app/src/main/resources/db/n_base/V8__food_role_templates.sql
# 发布时撞上同名的共享角色：全部退回，改掉重名后重跑成功
sql -e "INSERT INTO mch_role(tenant_no,entity_no,role_code,name,builtin) VALUES('MAIN','@SYSTEM','SYS_CLASH','餐饮店长',1)"
if sql < "$food" 2>/dev/null; then echo 'failed: clash accepted'; exit 1; fi
assert_sql "SELECT COUNT(*) FROM mch_role_template WHERE template_code LIKE 'FNB_%'" 0
sql -e "DELETE FROM mch_role WHERE role_code='SYS_CLASH'"
sql < "$food"
assert_sql "SELECT GROUP_CONCAT(name ORDER BY role_code) FROM mch_role WHERE entity_no='@SYSTEM' AND role_code LIKE 'SYS_FNB_%'" 餐饮收银员,餐饮店长,餐饮服务员
assert_sql "SELECT GROUP_CONCAT(perm_code ORDER BY perm_code) FROM mch_role_point WHERE entity_no='@SYSTEM' AND role_code='SYS_FNB_WAITER'" biz:order:view,biz:print:submit,biz:receive,biz:verify,mch:pay:collect
assert_sql "SELECT COUNT(*) FROM mch_role_point WHERE entity_no='@SYSTEM' AND role_code='SYS_FNB_CASHIER'" 13
assert_sql "SELECT COUNT(*) FROM mch_role_point m WHERE entity_no='@SYSTEM' AND role_code='SYS_FNB_MANAGER'" 24
assert_sql "SELECT COUNT(*) FROM mch_role_point p WHERE entity_no='@SYSTEM' AND role_code IN ('SYS_FNB_WAITER','SYS_FNB_CASHIER') AND NOT EXISTS (SELECT 1 FROM mch_role_point m WHERE m.entity_no='@SYSTEM' AND m.role_code='SYS_FNB_MANAGER' AND m.perm_code=p.perm_code)" 0
assert_sql "SELECT COUNT(*) FROM mch_role_point WHERE entity_no='@SYSTEM' AND role_code='SYS_FNB_MANAGER' AND perm_code='biz:finance'" 0
assert_sql "SELECT COUNT(*) FROM mch_role_point WHERE entity_no='@SYSTEM' AND role_code LIKE 'SYS_FNB_%' AND perm_code='biz:print:submit'" 3
assert_sql "SELECT GROUP_CONCAT(role_code ORDER BY role_code) FROM mch_role_point WHERE entity_no='@SYSTEM' AND perm_code='biz:print:reprint' AND role_code LIKE 'SYS_FNB_%'" SYS_FNB_CASHIER,SYS_FNB_MANAGER
assert_sql "SELECT GROUP_CONCAT(role_code,':',perm_code ORDER BY perm_code) FROM mch_role_point WHERE entity_no='@SYSTEM' AND perm_code IN ('biz:print:resolve','biz:print:device') AND role_code LIKE 'SYS_FNB_%'" SYS_FNB_MANAGER:biz:print:device,SYS_FNB_MANAGER:biz:print:resolve
assert_sql "SELECT GROUP_CONCAT(perm_code ORDER BY perm_code) FROM mch_role_point WHERE entity_no='@SYSTEM' AND role_code='SYS_FNB_CASHIER' AND (perm_code LIKE 'biz:invoice:%' OR perm_code LIKE 'mch:pay:%')" biz:invoice:issue,biz:invoice:read,mch:pay:collect,mch:pay:order:view
assert_sql "SELECT GROUP_CONCAT(perm_code ORDER BY perm_code) FROM mch_role_point WHERE entity_no='@SYSTEM' AND role_code='SYS_FNB_MANAGER' AND (perm_code LIKE 'biz:invoice:%' OR perm_code LIKE 'mch:pay:%')" biz:invoice:issue,biz:invoice:read,biz:invoice:void,mch:pay:collect,mch:pay:offline:manage,mch:pay:order:view,mch:pay:refund
assert_sql "SELECT GROUP_CONCAT(role_code ORDER BY role_code) FROM mch_role_point WHERE entity_no='@SYSTEM' AND perm_code IN ('biz:goods','biz:stock') AND role_code LIKE 'SYS_FNB_%'" SYS_FNB_MANAGER,SYS_FNB_MANAGER
assert_sql "SELECT COUNT(*) FROM mch_role_template t JOIN mch_role_template_rev r USING(tenant_no,template_code) WHERE t.template_code LIKE 'FNB_%' AND t.availability='OPEN' AND t.audience='ALL' AND t.draft_rev IS NULL AND r.applicability->>'$.industry'='FOOD'" 3
sql -e "UPDATE mch_role_template SET availability='CLOSED',updated_by='ops' WHERE template_code='FNB_WAITER'"
sql < "$food"
assert_sql "SELECT availability FROM mch_role_template WHERE template_code='FNB_WAITER'" CLOSED
assert_sql "SELECT COUNT(*) FROM mch_role_template_point WHERE template_code LIKE 'FNB_%'" 42
echo 'PASS: food role templates'
# 店长模板加对齐权限：投影到共享店长，重跑不再发版，有草稿时不动，不改主体副本
align=backend/shop-app/src/main/resources/db/n_base/V10__manager_stock_align.sql
sql -e "UPDATE mch_role_template SET draft_rev=9 WHERE template_code='MANAGER'"
sql < "$align" >/dev/null
assert_sql "SELECT published_rev FROM mch_role_template WHERE template_code='MANAGER'" 1
sql -e "UPDATE mch_role_template SET draft_rev=NULL WHERE template_code='MANAGER'"
for round in 1 2; do sql < "$align" >/dev/null; done
assert_sql "SELECT published_rev FROM mch_role_template WHERE template_code='MANAGER'" 2
assert_sql "SELECT GROUP_CONCAT(perm_code ORDER BY perm_code) FROM mch_role_point WHERE entity_no='@SYSTEM' AND role_code='SYS_MANAGER'" biz:order:view,biz:stock,biz:stock:align,pos:shift:others
assert_sql "SELECT COUNT(*) FROM mch_role_template_point WHERE template_code='MANAGER' AND rev=1" 2
assert_sql "SELECT COUNT(*) FROM mch_role_point WHERE entity_no='D' AND perm_code IN ('biz:stock','biz:stock:align')" 0
for round in 1 2; do sql < "$dir/28-stock-align-perm.sql"; done
assert_sql "SELECT COUNT(*) FROM mch_role_point WHERE entity_no='*' AND role_code='MANAGER' AND perm_code IN ('biz:stock','biz:stock:align')" 2
assert_sql "SELECT version FROM mch_role WHERE entity_no='*' AND role_code='MANAGER'" 1
assert_sql "SELECT COUNT(*) FROM sys_function_point WHERE point_code='biz:stock:align' AND backend_status='IMPLEMENTED'" 1
echo 'PASS: manager stock alignment'
# 店长模板加预约权限（TDD-店长预约权限）。上面 V10 已跑过，这里是先 V10 后 V12
booking=backend/shop-app/src/main/resources/db/n_base/V12__manager_booking_perms.sql
undo="$dir/29-manager-booking-perm-rollback.sql"
own_before=$(sql -e "SELECT role_code,perm_code FROM mch_role_point WHERE entity_no='D' ORDER BY 1,2")
others="SELECT entity_no,role_code,perm_code FROM mch_role_point WHERE NOT (role_code IN ('MANAGER','SYS_MANAGER') AND entity_no IN ('*','@SYSTEM')) ORDER BY 1,2,3"
others_before=$(sql -e "$others")
system="SELECT GROUP_CONCAT(perm_code ORDER BY perm_code) FROM mch_role_point WHERE entity_no='@SYSTEM' AND role_code='SYS_MANAGER'"
full=biz:booking:manage,biz:booking:view,biz:order:view,biz:stock,biz:stock:align,pos:shift:others
sql -e "UPDATE mch_role_template SET draft_rev=9 WHERE template_code='MANAGER'"
[[ $(sql < "$booking") == 没有生效：运营端留着未发布的店长草稿* ]]
assert_sql "SELECT published_rev FROM mch_role_template WHERE template_code='MANAGER'" 2
sql -e "UPDATE mch_role_template SET draft_rev=NULL WHERE template_code='MANAGER'"
version_before=$(sql -e "SELECT version FROM mch_role WHERE entity_no='@SYSTEM' AND role_code='SYS_MANAGER'")
for round in 1 2; do [[ $(sql < "$booking") == 店长模板已带预约两项* ]]; done
assert_sql "SELECT published_rev FROM mch_role_template WHERE template_code='MANAGER'" 3
assert_sql "$system" "$full"
assert_sql "SELECT version FROM mch_role WHERE entity_no='@SYSTEM' AND role_code='SYS_MANAGER'" $((version_before+1))
assert_sql "SELECT COUNT(*) FROM mch_role_template_point WHERE template_code='MANAGER' AND rev=2" 4
for round in 1 2; do sql < "$dir/29-manager-booking-perm.sql"; done
assert_sql "SELECT COUNT(*) FROM mch_role_point WHERE entity_no='*' AND role_code='MANAGER' AND perm_code LIKE 'biz:booking:%'" 2
assert_sql "SELECT version FROM mch_role WHERE entity_no='*' AND role_code='MANAGER'" 2
assert_sql "SELECT COUNT(*) FROM sys_function_point WHERE point_code LIKE 'biz:booking:%' AND backend_status='IMPLEMENTED'" 2
[[ "$own_before" == "$(sql -e "SELECT role_code,perm_code FROM mch_role_point WHERE entity_no='D' ORDER BY 1,2")" ]]
[[ "$others_before" == "$(sql -e "$others")" ]]
for round in 1 2; do sql < "$undo"; done
assert_sql "$system" biz:order:view,biz:stock,biz:stock:align,pos:shift:others
assert_sql "SELECT published_rev FROM mch_role_template WHERE template_code='MANAGER'" 4
assert_sql "SELECT COUNT(*) FROM mch_role_point WHERE entity_no='*' AND role_code='MANAGER' AND perm_code LIKE 'biz:booking:%'" 0
[[ "$others_before" == "$(sql -e "$others")" ]]
sql < "$booking" >/dev/null
assert_sql "$system" "$full"
# 反过来：停在 V9 的库先 V12 后 V10，结果一样。25 号后装也一样
for late in 0 1; do
  sql -e "DELETE FROM mch_role_point WHERE entity_no='@SYSTEM' AND role_code='SYS_MANAGER';
DELETE FROM mch_role WHERE entity_no='@SYSTEM' AND role_code='SYS_MANAGER';
DROP TRIGGER mch_system_role_publish;
DELETE FROM mch_role_template_point WHERE template_code='MANAGER' AND rev>1;
DELETE FROM mch_role_template_rev WHERE template_code='MANAGER' AND rev>1;
UPDATE mch_role_template SET published_rev=1 WHERE template_code='MANAGER';"
  [[ $late == 1 ]] || sql < "$dir/25-shared-roles.sql"
  sql < "$booking" >/dev/null
  [[ $late == 1 ]] || assert_sql "$system" biz:booking:manage,biz:booking:view,biz:order:view,pos:shift:others
  sql < "$align" >/dev/null
  [[ $late == 0 ]] || sql < "$dir/25-shared-roles.sql"
  assert_sql "$system" "$full"
  assert_sql "SELECT published_rev FROM mch_role_template WHERE template_code='MANAGER'" 3
done
echo 'PASS: manager booking permissions'
