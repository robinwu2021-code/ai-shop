#!/bin/bash
# 本机演练：起一个一次性的 MySQL 9.7（2 GB 内存上限，与 .61 相同），造数据，把 run.sh 整套走一遍，最后删掉容器。不连任何服务器。
# 用法：bash rehearse.sh   约一分半；每一项打印 PASS 或 FAIL，有 FAIL 则退出码非 0
set -uo pipefail
H=$(cd "$(dirname "$0")" && pwd); R=$(cd "$H/../../.." && pwd); B=$R/backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty
C=beauty-cleanup-rehearsal-$$; W=$(mktemp -d); bad=0
trap 'docker rm -f $C >/dev/null 2>&1; rm -rf "$W"' EXIT
docker run -d --name $C --memory 2g -e MYSQL_ALLOW_EMPTY_PASSWORD=yes mysql:9.7 >/dev/null || exit 1
export M="docker exec -i $C mysql -uroot" D="docker exec -i $C mysqldump -uroot" WAIT=3
q() { $M -N --default-character-set=utf8mb4 "$@"; }
up() { local i; for i in $(seq 60); do docker exec $C mysqladmin -uroot -h127.0.0.1 ping >/dev/null 2>&1 && return; sleep 1; done; echo 起不来; exit 1; }
up; docker exec $C mysqld --version
ok() { local n=$1 want=$2 re=$3; shift 3; local out rc; out=$("$@" 2>&1); rc=$?
  if [ $((rc != 0)) = "$want" ] && grep -qE "$re" <<<"$out"; then echo "PASS $n"; else echo "FAIL $n（退出码 $rc）"; echo "$out" | tail -12; bad=1; fi; }
eq() { local got; got=$(echo "$2" | q 2>&1); if [ "$got" = "$3" ]; then echo "PASS $1"; else echo "FAIL $1：应为 $3，得到 $got"; bad=1; fi; }

# ---- 建库：.61 现在的样子（美业 V1–V8、V11、V12；交易库现行结构加旧表）
{ echo 'CREATE DATABASE n_industry DEFAULT CHARACTER SET utf8mb4; CREATE DATABASE n_trade_full DEFAULT CHARACTER SET utf8mb4;'; } | q
for v in 1 2 3 4 5 6 7 8 11 12; do q n_industry < "$(ls "$B"/V${v}__*.sql)" >/dev/null || { echo "建库停在 V$v"; exit 1; }; done
for v in $(seq 24); do f=$(ls "$R"/backend/shop-core/src/main/resources/db/n_trade/V${v}__*.sql 2>/dev/null) || continue; q n_trade_full < "$f" >/dev/null || { echo "交易库停在 V$v"; exit 1; }; done
cd "$R/deploy/ume/v2-166-release"
awk '/^CREATE TABLE.*`(rsv_[a-z_]+|ord_appointment[a-z_]*|bty_appointment_operation|ord_checkout_[a-z_]+|ord_manual_service_admission[a-z_]*)` \(/{p=1} p{print} p&&/;[ \t]*$/{p=0}' \
  10-trade-full-create.sql 19-trade-full-beauty-operation.sql 41-trade-missing-order-tables.sql | sed 's/CREATE TABLE IF NOT EXISTS `n_trade_full`\./CREATE TABLE /' | q n_trade_full || exit 1
bash "$H/pack.sh" "$W/w" >/dev/null; cd "$W/w"
python3 "$H/rehearse-seed.py" "$M" || exit 1
run() { bash ./run.sh "$@"; }
snap() { $D --databases n_industry n_trade_full --skip-dump-date --skip-extended-insert --set-gtid-purged=OFF | shasum | cut -c1-40; }

echo '---- 默认只核对，不改库'; S0=$(snap)
ok '不带参数：全部核对，列出挡住的' 0 '应为 0，得到 2' run
ok '核对 tables 挡住 4 张旧服务单' 1 '还有 4 张开着的服务单' run check tables
ok 'apply 不带 --confirmed 不执行' 1 '用户批准' run apply V9
ok '没备份不能 apply' 1 '没有 V9 的备份' run apply V9 --confirmed
ok '旧准入绑定没清，V9 备份前就停' 1 '绑定里没有旧准入' run backup V9
[ "$(snap)" = "$S0" ] && echo 'PASS 以上都没改库' || { echo 'FAIL 核对阶段改了库'; bad=1; }

echo '---- 直接跑原文件（不经脚本）会怎样'
ok '绑定没清：第 1 句就被约束挡住' 1 'ERROR 3819' bash -c "$M n_industry < sql/V9.sql"
eq '  旧列、旧表都还在' "SELECT (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='n_industry' AND table_name='bty_trade_binding' AND column_name='source_revision')+(SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='n_industry' AND table_name='bty_source_observation')" 2

echo '---- 清两条测试绑定（qa-bindings.sh）'
ok 'check' 0 '两项任务都已做完' bash qa-bindings.sh check
ok '没备份不能 clean' 1 '没有备份' bash qa-bindings.sh clean
ok 'backup' 0 '备份好 2 行' bash qa-bindings.sh backup
ok 'clean' 0 '绑定行数 5 → 3' bash qa-bindings.sh clean
ok 'restore 逐字放回' 0 '逐字一致' bash qa-bindings.sh restore
ok '再 clean' 0 '绑定行数 5 → 3' bash qa-bindings.sh clean

echo '---- 旧服务单作废（可选步骤）'
ok '用户定了留着：带 KEEP_OLD_ORDERS=4 就放行' 0 '用户已定留着这 4 张' env KEEP_OLD_ORDERS=4 bash run.sh check tables
ok '张数写得不对不放行' 1 '还有 4 张开着的服务单' env KEEP_OLD_ORDERS=3 bash run.sh check tables
echo "UPDATE n_industry.bty_service_task SET status='IN_SERVICE',started_at=NOW(3) WHERE task_no='TKOLD3A'" | q
ok '有一张开过工：停' 1 '都能直接作废' run backup orders
echo "UPDATE n_industry.bty_service_task SET status='PENDING',started_at=NULL WHERE task_no='TKOLD3A'" | q
ok 'backup orders' 0 '备份好' run backup orders
echo "UPDATE n_industry.bty_service_task SET done_qty=1 WHERE task_no='TKOLD4A'" | q
ok '备份后有一项变了：不作废' 1 '名单和备份时一样' run apply orders --confirmed
echo "UPDATE n_industry.bty_service_task SET done_qty=0 WHERE task_no='TKOLD4A'" | q
ok 'apply orders' 0 'ok 服务单都已作废' run apply orders --confirmed
ok '重跑不再改' 0 '什么都没改' run apply orders --confirmed
eq '有预约的在做的单没被碰到' "SELECT status FROM n_industry.bty_work_order WHERE work_order_no='WOLIVE'" OPEN
ok 'restore orders' 0 'ok 都放回' run restore orders --confirmed
ok '再 apply orders' 0 'ok 服务单都已作废' run apply orders --confirmed

echo '---- V9'
ok 'V10 不能抢在 V9 前' 1 'V9 还没做完' run backup V10
echo "UPDATE n_industry.bty_source_allocation_guard SET admission_kind='LEGACY_FUNDED',source_revision=0,source_hash=REPEAT('a',64) WHERE guard_no='G1'" | q
ok '占用里有旧准入：停' 1 '占用里没有旧准入' run backup V9
echo "UPDATE n_industry.bty_source_allocation_guard SET admission_kind='STORE_SALE',source_revision=NULL,source_hash=NULL WHERE guard_no='G1'" | q
ok 'backup V9' 0 '备份好' run backup V9
echo "UPDATE n_industry.bty_appointment SET check_no='X' WHERE appointment_no='AP1'" | q
ok '备份后会丢的数据变了：停' 1 '和备份时不一样' run apply V9 --confirmed
echo "UPDATE n_industry.bty_appointment SET check_no=NULL WHERE appointment_no='AP1'" | q
hold() { echo "START TRANSACTION; SELECT COUNT(*) FROM $1; SELECT SLEEP($2);" | q >/dev/null 2>&1 & sleep 1; }
hold n_industry.bty_appointment_item 7
ok '第 4 句等锁超时：停在 4，前 3 句留着' 1 'V9 停在第 4 句' run apply V9 --confirmed
ok '半路时 verify 说得清' 1 'V9 做了 3/7 句' run verify V9; wait
hold n_industry.bty_service_execution_fence 30; (WAIT=30 run apply V9 --confirmed > killed.txt 2>&1) & sleep 5; docker kill $C >/dev/null; wait; docker start $C >/dev/null; up
ok '第 6 句执行中数据库被杀、重启：停在半路' 1 'V9 做了 5/7 句' run verify V9
grep -q '停在第 6 句' killed.txt && echo 'PASS 脚本报出停在第 6 句' || { echo 'FAIL 没报停在哪'; cat killed.txt; bad=1; }
ok '重跑同一条接着做完' 0 'V9 第 7/7 句完成' run apply V9 --confirmed
ok '再重跑不改' 0 '什么都没改' run apply V9 --confirmed
ok 'verify V9' 0 '行数与备份时一样' run verify V9
ok 'V9 之后旧准入写不进' 1 'ERROR 3819' bash -c "echo \"UPDATE bty_trade_binding SET admission_kind='MANUAL_OFFLINE' WHERE binding_no='BD1'\" | $M n_industry"
ok 'V9 之后 qa restore 会拒绝' 1 '核对不过' bash qa-bindings.sh restore

echo '---- V10'
echo "UPDATE n_industry.bty_service_submission SET trade_paid_amount=NULL WHERE submission_no='SB1'" | q
ok '有一笔已收没补到新列：停' 1 '已收金额都补到新列' run backup V10
echo "UPDATE n_industry.bty_service_submission SET trade_paid_amount=trade_paid_minor WHERE submission_no='SB1'" | q
ok 'backup V10' 0 '备份好' run backup V10
hold n_industry.bty_appointment 7
ok '第 2 句等锁超时：停' 1 'V10 停在第 2 句' run apply V10 --confirmed; wait
ok '重跑接着做完' 0 'V10 第 3/3 句完成' run apply V10 --confirmed
ok 'verify V10' 0 '行数与备份时一样' run verify V10
eq '已收金额没变' "SELECT SUM(trade_paid_amount) FROM n_industry.bty_service_submission" 70

echo '---- 删交易库旧表'
echo 'CREATE VIEW n_industry.v_old AS SELECT hold_no FROM n_trade_full.rsv_booking' | q
ok '有视图用到：停' 1 '没有视图用到' run backup tables
echo 'DROP VIEW n_industry.v_old; CREATE TABLE n_trade_full.zz(id INT PRIMARY KEY); CREATE TRIGGER n_trade_full.tr_zz AFTER INSERT ON n_trade_full.zz FOR EACH ROW DELETE FROM ord_appointment WHERE id=-1' | q
ok '有触发器写到：停' 1 '没有过程、触发器、事件写到' run backup tables
echo 'DROP TABLE n_trade_full.zz' | q
ok 'backup tables' 0 '备份好' run backup tables
echo "UPDATE n_trade_full.ord_appointment SET version=version+1,updated_at=updated_at LIMIT 1" | q
ok '备份后有人写过：停' 1 '还有人在写' run apply tables --confirmed
echo "UPDATE n_trade_full.ord_appointment SET version=version-1,updated_at=updated_at WHERE version>0 LIMIT 1" | q
hold n_trade_full.ord_checkout_line 7
ok '一张被占住：一张都没删' 1 '还在 18/18 张' run apply tables --confirmed; wait
hold n_trade_full.ord_checkout_line 30; (WAIT=30 run apply tables --confirmed > killed.txt 2>&1) & sleep 4; docker kill $C >/dev/null; wait; docker start $C >/dev/null; up
ok '删表途中数据库被杀、重启：一张都没删' 1 '还在 18/18 张' run verify tables
cp tables.sql.gz keep.gz; echo x >> tables.sql.gz
ok '备份文件坏了：停' 1 '校验值对不上' run apply tables --confirmed; mv keep.gz tables.sql.gz
ok 'apply tables' 0 'ok 18 张都已删' run apply tables --confirmed
ok '重跑不改' 0 '什么都没改' run apply tables --confirmed
ok 'restore tables：放回后校验值相同' 0 '校验值与备份时一样' run restore tables --confirmed
ok '已放回时不覆盖' 1 '不覆盖' run restore tables --confirmed
ok '再 apply tables' 0 'ok 18 张都已删' run apply tables --confirmed
ok '全部做完后再核对' 0 '旧表还在 0/18 张' run check
eq '行业库预约表的行还在' "SELECT COUNT(*) FROM n_industry.rsv_booking" 1
ok '旧柜台单结清 SQL 跑得通，数得对' 0 '^1	1	0	0	0$' bash -c "$M -N n_trade_full < legacy-trade.sql"

echo '---- 整库备份放得回去'
(gunzip -c V9.sql.gz | sed 's/`n_industry`/`n_check`/g' | q) && eq 'V9 前的备份放到另一个库，旧列旧表都在' "SELECT (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='n_check' AND table_name='bty_trade_binding' AND column_name='source_revision')+(SELECT COUNT(*) FROM n_check.bty_service_execution_fence)" 3
if [ -n "${KEEP_SCHEMA:-}" ]; then echo "SELECT table_name,column_name FROM information_schema.columns WHERE table_schema='n_industry' ORDER BY 1,2" | q > "$KEEP_SCHEMA"; fi
[ $bad = 0 ] && echo '全部通过' || { echo '有 FAIL'; exit 1; }
