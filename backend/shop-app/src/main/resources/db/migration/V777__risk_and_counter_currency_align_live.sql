-- 风控规则、风险事件与结账确认的币别约束对齐现场库（2026-12-22 Mapper 对齐）。
-- 现场 n_service.risk_rule / risk_event 与 n_trade_full.ord_checkout_confirmation 已是这个结构，不需要在那边执行；
-- 本脚本给本机库与测试建表用。
-- 同一张表里还有支付的监控规则与告警，用 rule_kind / event_kind 区分，所以 type 可以为空。
ALTER TABLE risk_rule ADD COLUMN rule_no VARCHAR(64) NULL COMMENT '规则编号，跨版本不变' AFTER tenant_no;
ALTER TABLE risk_rule ADD COLUMN rule_kind VARCHAR(16) NULL COMMENT '规则类别：RISK 风险识别 / MONITOR 监控指标' AFTER rule_no;
ALTER TABLE risk_rule RENAME COLUMN window_hours TO window_seconds;
ALTER TABLE risk_rule MODIFY COLUMN window_seconds INT NULL COMMENT '统计窗口（秒）';
-- 只换算还没标类别的旧行，重复执行不会再乘一次
UPDATE risk_rule SET rule_kind = 'RISK', rule_no = CONCAT('RISK-', type), window_seconds = window_seconds * 3600
WHERE rule_kind IS NULL;
ALTER TABLE risk_rule MODIFY COLUMN type VARCHAR(32) NULL COMMENT '风险识别类型；监控指标类为空';

ALTER TABLE risk_event ADD COLUMN event_kind VARCHAR(16) NULL COMMENT '事件类别：RISK 风险判定 / ALERT 监控告警 / VIOLATION 商家违规处置' AFTER risk_event_no;
UPDATE risk_event SET event_kind = 'RISK' WHERE event_kind IS NULL;

ALTER TABLE ord_checkout_confirmation DROP CHECK ck_checkout_confirm_money;
ALTER TABLE ord_checkout_confirmation ADD CONSTRAINT ck_checkout_confirm_money CHECK (
    amount_minor >= 0 AND purpose = 'ORDINARY_SERVICE_PURCHASE' AND
    (currency = 'CNY' OR (currency = 'TWD' AND amount_minor > 0 AND MOD(amount_minor, 100) = 0
        AND admission_kind = 'MANUAL_OFFLINE' AND purchase_authority = 'MERCHANT_RECORDED_IN_PERSON')
        OR (CHAR_LENGTH(currency) = 3 AND amount_minor > 0
        AND admission_kind = 'MANUAL_OFFLINE' AND purchase_authority = 'MERCHANT_RECORDED_IN_PERSON')));
