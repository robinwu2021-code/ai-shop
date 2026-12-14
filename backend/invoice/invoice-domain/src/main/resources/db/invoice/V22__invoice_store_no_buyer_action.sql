-- 发票设置优化 S6（TDD-发票设置优化-S1至S14-2026-12-15）：门店设定加「顾客没给载具或统编时」。
-- no_buyer_action：PRINT 印证明联 / DONATE 捐赠；NULL = PRINT（旧行不用回填）。donate_code 只在 DONATE 时有值。
ALTER TABLE ivc_store_setting
  ADD COLUMN no_buyer_action VARCHAR(16) NULL COMMENT '顾客没给载具或统编时：PRINT 印证明联 / DONATE 捐赠 / ASK 每次询问（自动开票时按 PRINT）；空 = PRINT',
  ADD COLUMN donate_code VARCHAR(16) NULL COMMENT '捐赠爱心码（3–7 位数字），DONATE 时有值';
ALTER TABLE ivc_store_setting
  ADD CONSTRAINT ck_ivc_store_setting_no_buyer CHECK (no_buyer_action IS NULL OR no_buyer_action IN ('PRINT','DONATE','ASK'));
