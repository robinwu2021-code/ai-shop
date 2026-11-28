-- Run in the prepared n_common on MySQL 9, with writes paused.
-- A nonempty target requires reconciliation before this one-time structural change.
-- MySQL DDL commits per statement. After interruption inspect the applied structures before resuming.
CREATE TEMPORARY TABLE common_outbox_shape_preflight (
    passed TINYINT NOT NULL CHECK (passed = 1)
) ENGINE = InnoDB;

INSERT INTO common_outbox_shape_preflight
SELECT NOT EXISTS (SELECT 1 FROM sys_outbox)
   AND NOT EXISTS (SELECT 1 FROM sys_outbox_delivery)
   AND NOT EXISTS (SELECT 1 FROM sys_outbox_operation)
   AND NOT EXISTS (SELECT 1 FROM sys_outbox_stream);

ALTER TABLE sys_outbox
    MODIFY COLUMN event_no VARCHAR(64) NOT NULL COMMENT '事件业务号，全局唯一',
    MODIFY COLUMN aggregate_id VARCHAR(64) NOT NULL COMMENT '聚合业务号（订单号、支付单号等）',
    MODIFY COLUMN aggregate_type VARCHAR(32) NOT NULL COMMENT '聚合类型：ORDER / SUB_ORDER / PAY_ORDER / STOCK / POINTS 等',
    MODIFY COLUMN event_type VARCHAR(64) NOT NULL COMMENT '事件类型，如 ORDER_PAID / PAYMENT_SUCCEEDED / StockBalanceChanged',
    MODIFY COLUMN source_event_no VARCHAR(64) NULL COMMENT '来源系统里的原事件号（转发或桥接时记录）',
    MODIFY COLUMN payload TEXT NOT NULL COMMENT '事件载荷 JSON，自带消费方所需全部字段，不含码和凭据',
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT '事件运行时状态，保留待发、已发、失败及归档记录',
    MODIFY COLUMN retry_count INT NOT NULL DEFAULT 0 COMMENT '已重试次数',
    DROP INDEX uk_event_no,
    DROP INDEX uk_sys_outbox_source,
    DROP INDEX uk_sys_outbox_sequence,
    ADD UNIQUE KEY uk_event_no (event_no),
    ADD UNIQUE KEY uk_sys_outbox_source (source_system, source_event_no),
    ADD UNIQUE KEY uk_sys_outbox_sequence (stream_key, stream_sequence);

ALTER TABLE sys_outbox_delivery
    MODIFY COLUMN event_no VARCHAR(64) NOT NULL COMMENT '投递的事件号，指向 sys_outbox.event_no',
    MODIFY COLUMN handler_id VARCHAR(128) NOT NULL COMMENT '接收方标识：内部消费者名，或开放应用、终端的编号',
    MODIFY COLUMN stream_key VARCHAR(128) NOT NULL COMMENT '事件流键，同流按序投递',
    MODIFY COLUMN stream_sequence BIGINT NOT NULL COMMENT '流内顺序号',
    MODIFY COLUMN status VARCHAR(16) NOT NULL COMMENT '投递运行时状态，保留投递、失败及人工操作记录',
    MODIFY COLUMN external_workflow TINYINT NOT NULL DEFAULT 0 COMMENT '是否由外部工作流处理：1 是',
    MODIFY COLUMN attempt_count INT NOT NULL DEFAULT 0 COMMENT '累计投递次数',
    MODIFY COLUMN round_attempt_count INT NOT NULL DEFAULT 0 COMMENT '本轮（重放后重新计数）投递次数',
    MODIFY COLUMN replay_count INT NOT NULL DEFAULT 0 COMMENT '人工重放次数',
    MODIFY COLUMN last_error_code VARCHAR(64) NULL COMMENT '最近一次失败错误码',
    DROP INDEX uk_sys_delivery_target,
    ADD UNIQUE KEY uk_sys_delivery_target (event_no, handler_id);

ALTER TABLE sys_outbox_operation
    MODIFY COLUMN request_id VARCHAR(64) NOT NULL COMMENT '人工操作单号，唯一',
    MODIFY COLUMN event_no VARCHAR(64) NOT NULL COMMENT '被操作的事件号',
    MODIFY COLUMN actor VARCHAR(64) NOT NULL COMMENT '操作人编号',
    MODIFY COLUMN original_error_code VARCHAR(64) NULL COMMENT '操作前的错误码快照',
    MODIFY COLUMN before_status VARCHAR(16) NOT NULL COMMENT '操作前的投递状态',
    MODIFY COLUMN after_status VARCHAR(16) NOT NULL COMMENT '操作后的投递状态';

ALTER TABLE sys_outbox_stream
    ADD UNIQUE KEY uk_sys_outbox_stream_key (stream_key);
