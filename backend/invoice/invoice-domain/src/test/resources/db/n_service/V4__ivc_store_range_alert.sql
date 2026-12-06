-- 台湾发票 P1 S13b：号段水位告警改按门店，告警键从主体（ivc_regime_profile）移到门店设定。
-- 生产 n_service 由 DBA 执行同样两句；只加可空列，不动已有数据。
ALTER TABLE `ivc_store_setting` ADD COLUMN `range_alert_key` varchar(64) DEFAULT NULL COMMENT '本期号段告警键：期别:级别（LOW / EMPTY），同期同级只告警一次';
ALTER TABLE `ivc_store_setting` ADD COLUMN `next_range_alert_key` varchar(64) DEFAULT NULL COMMENT '下期缺号段已告警的期别';
