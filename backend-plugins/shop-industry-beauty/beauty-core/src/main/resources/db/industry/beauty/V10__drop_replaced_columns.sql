-- 美业库表第二批之三（TDD-美业库表第二批 §2）：删新包不再读写、7e271b7e8 还在用的 3 列。不可逆，执行前先备份。
-- 新包上线并确定不退回 7e271b7e8 之后才能执行：删掉以后 7e271b7e8 启动核对缺列，起不来。

SET NAMES utf8mb4;

ALTER TABLE `bty_service_submission`
  DROP COLUMN `trade_paid_minor`,
  MODIFY COLUMN `trade_paid_amount` bigint DEFAULT NULL COMMENT '零售已收金额，最小货币单位（观察值，不是资金事实）；不经零售订单的旧送审为空';

ALTER TABLE `bty_appointment`
  DROP COLUMN `appointment_kind`;

ALTER TABLE `bty_appointment_item`
  DROP COLUMN `item_kind`;
