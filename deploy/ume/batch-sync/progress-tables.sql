-- UME 批量迁移·进度记录表（与 mig_ume_merchant_20261117 同库）。2026-11-17。
-- mig_ume_run_20261117      每户每步一行的「当前状态」：同步脚本每执行一步就 upsert，重跑据此续跑
-- mig_ume_run_log_20261117  只追加的事件日志：每次检查、写入、回读验证一行，用于事后追溯
-- 只存编号、状态与错误摘要；不存个人资料、证号、密钥。
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS nearpay_prod.mig_ume_run_20261117 (
  source_merchant_id VARCHAR(32)  NOT NULL,
  step               VARCHAR(24)  NOT NULL COMMENT 'ENTITY / STORE_SYNC / PAY_MERCHANT / CHANNEL_ACCOUNTS / STORE_BINDINGS',
  status             VARCHAR(12)  NOT NULL COMMENT 'PENDING / DONE / SKIPPED / BLOCKED / FAILED',
  verified           TINYINT      NOT NULL DEFAULT 0 COMMENT '写入后已回读并与预期一致（已存在而未写入的也算已核对）',
  attempts           INT          NOT NULL DEFAULT 0,
  ids_json           JSON         NULL COMMENT '本步产生或核对到的编号：applyNo、entityNo、payMerchantNo、bindingNo 等',
  note               VARCHAR(500) NOT NULL DEFAULT '' COMMENT 'BLOCKED / FAILED 的原因，或 SKIPPED 的说明',
  run_id             VARCHAR(32)  NOT NULL COMMENT '最后一次执行此步的运行编号',
  updated_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (source_merchant_id, step),
  KEY idx_mig_run_status (step, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='UME 批量迁移·每户每步当前状态';

CREATE TABLE IF NOT EXISTS nearpay_prod.mig_ume_run_log_20261117 (
  id                 BIGINT       NOT NULL AUTO_INCREMENT,
  run_id             VARCHAR(32)  NOT NULL,
  source_merchant_id VARCHAR(32)  NOT NULL,
  step               VARCHAR(24)  NOT NULL,
  event              VARCHAR(16)  NOT NULL COMMENT 'CHECK / WRITE / VERIFY / RESULT / ABORT',
  detail             VARCHAR(500) NOT NULL DEFAULT '',
  created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_mig_log_merchant (source_merchant_id, step),
  KEY idx_mig_log_run (run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='UME 批量迁移·事件日志（只追加）';
