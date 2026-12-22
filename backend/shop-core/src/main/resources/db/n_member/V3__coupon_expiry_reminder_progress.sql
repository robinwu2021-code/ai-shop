-- 券到期提醒的进度记在券上（TDD-会员营销通用能力-品牌与到期提醒 §2）：提醒过哪一档、占了还没发完的批次。
-- 没有改表权限的环境由 root 先执行；没执行时只有到期提醒不能开，其余功能不读这两列。
ALTER TABLE ent_instance
  ADD COLUMN `expiry_reminded_days` int DEFAULT NULL COMMENT '到期提醒：已提醒到哪一档（提前几天）；空为还没提醒过' AFTER `asset_seq`,
  ADD COLUMN `expiry_remind_batch` varchar(32) DEFAULT NULL COMMENT '到期提醒：占了还没发完的批次号；发完清空' AFTER `expiry_reminded_days`,
  ADD KEY `ix_instance_remind_batch` (`tenant_no`, `expiry_remind_batch`);
