-- 第 7 步：旧表改名。新包稳定 7 天后，另行批准才执行。
-- 先单独跑第一条，必须为 0；这时新表已有新写入，不能再用 03-verify.sql 核对。
-- 日期改成执行当天。改名后再过 7 天、重新备份，才另行批准删除，本目录不放删除脚本。
-- 改回：RENAME TABLE n_member.zz_mbr_guest_registration_<日期> TO n_member.mbr_guest_registration;

SET NAMES utf8mb4;

-- 旧表里有、新表里没有的登记
SELECT COUNT(*) AS old_missing FROM n_member.mbr_guest_registration g
 WHERE NOT EXISTS (SELECT 1 FROM n_industry.ind_guest_registration t
                    WHERE t.tenant_no = COALESCE(NULLIF(g.tenant_no, ''), 'MAIN') COLLATE utf8mb4_bin
                      AND t.guest_no = g.guest_no COLLATE utf8mb4_bin);

RENAME TABLE n_member.mbr_guest_registration TO n_member.zz_mbr_guest_registration_20261223;
