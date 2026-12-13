-- 收银 PIN 的离线核验资料（06 号契约 §6.6 第 3 点，TDD-POS统一登录与角色权限 S-5）。
-- 设定或修改 PIN 时另存一份 PBKDF2-SHA256（每人一个盐），只在 PIN 开着、本店已绑定的设备拉名册时下发。
-- 服务端自己的 pin_hash（bcrypt + pepper）不变；上线前设的 PIN 这三列为空，只能在线用。
ALTER TABLE mch_pos_staff_pin ADD COLUMN offline_hash VARCHAR(64) NULL;
ALTER TABLE mch_pos_staff_pin ADD COLUMN offline_salt VARCHAR(32) NULL;
ALTER TABLE mch_pos_staff_pin ADD COLUMN offline_iterations INT NULL;
