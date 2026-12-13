-- n_base · 收银 PIN 的离线核验资料三列（TDD-POS统一登录与角色权限 S-5；06 号契约 §6.6 第 3 点）
--
-- 只加列、不动现有行：上线前设的 PIN 这三列为空，只能在线用；本人重设一次后才有离线资料（不强制）。
-- 含 S-5 的 ai-shop 包上线之前先加（新包设 PIN 时会写这三列）。与测试库
-- backend/shop-app/src/test/resources/db/n_platform/V2__platform_supplement.sql 同一份定义。须用户批准后执行。
--
-- 跑前看一眼（只读）：SHOW COLUMNS FROM mch_pos_staff_pin LIKE 'offline_%';   -- 应为空
-- 回滚（只在新包撤下后）：
--   ALTER TABLE mch_pos_staff_pin DROP COLUMN offline_iterations, DROP COLUMN offline_salt, DROP COLUMN offline_hash;

ALTER TABLE `mch_pos_staff_pin`
  ADD COLUMN `offline_hash` varchar(64) DEFAULT NULL COMMENT '离线核验用 PBKDF2-SHA256（base64），空=只能在线' AFTER `locked_until_ms`,
  ADD COLUMN `offline_salt` varchar(32) DEFAULT NULL COMMENT '离线哈希的盐（base64，每人每次设定新生成）' AFTER `offline_hash`,
  ADD COLUMN `offline_iterations` int DEFAULT NULL COMMENT '离线哈希迭代次数' AFTER `offline_salt`;
