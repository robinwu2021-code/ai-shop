#!/bin/bash
# 第 5 步（在 ume-db61 上以 sudo 执行）：给 n_inventory_svc 加每日备份，照现有 inventory-ume-stage-backup 的模板。
# 只新增文件：/usr/local/sbin/n-inventory-svc-backup、/etc/cron.d/n-inventory-svc-backup、/data0/backups/n-inventory-svc/。
# 每天 02:40（Asia/Shanghai）全库 mysqldump（含触发器），保留 14 天；执行后立即跑一次并检查产物。
# 用法：sudo bash 04-backup-cron-db61.sh
set -euo pipefail
S=/usr/local/sbin/n-inventory-svc-backup
[ -e "$S" ] && { echo "$S 已存在，停止"; exit 1; }
sed -e 's#/data0/backups/inventory-ume-stage#/data0/backups/n-inventory-svc#' \
    -e 's#inventory_ume_stage-#n_inventory_svc-#g' \
    -e 's#--set-gtid-purged=OFF inventory_ume_stage#--set-gtid-purged=OFF n_inventory_svc#' \
    /usr/local/sbin/inventory-ume-stage-backup > "$S"
grep -q inventory_ume_stage "$S" && { echo "模板替换不完整，停止"; rm -f "$S"; exit 1; }
chmod 700 "$S"; mkdir -p /data0/backups/n-inventory-svc; chmod 700 /data0/backups/n-inventory-svc
printf 'CRON_TZ=Asia/Shanghai\n40 2 * * * root /usr/local/sbin/n-inventory-svc-backup\n' > /etc/cron.d/n-inventory-svc-backup
chmod 644 /etc/cron.d/n-inventory-svc-backup
"$S"
f=$(ls -t /data0/backups/n-inventory-svc/*.sql.gz | head -1); ls -l "$f"
echo "表 $(zcat "$f" | grep -c 'CREATE TABLE')（应为 58）· 触发器 $(zcat "$f" | grep -c 'CREATE.*TRIGGER')（应为 4）"
# 回滚：rm -f /etc/cron.d/n-inventory-svc-backup /usr/local/sbin/n-inventory-svc-backup
