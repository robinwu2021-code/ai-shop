-- Run against the aligned n_common with producers and dispatchers paused.
-- Preserve statuses, IDs, stream positions, audit entries and replay identity.
-- Recover/resume pending work only after reconciling existing delivery outcomes.
-- The source schema is accessed by the migration operator only. Do not use mysql --force.
CREATE TEMPORARY TABLE common_outbox_history_assertion (
    passed TINYINT NOT NULL CHECK (passed = 1)
) ENGINE = InnoDB;

START TRANSACTION WITH CONSISTENT SNAPSHOT;

INSERT INTO common_outbox_history_assertion
SELECT NOT EXISTS (SELECT 1 FROM sys_outbox)
   AND NOT EXISTS (SELECT 1 FROM sys_outbox_delivery)
   AND NOT EXISTS (SELECT 1 FROM sys_outbox_operation)
   AND NOT EXISTS (SELECT 1 FROM sys_outbox_stream)
   AND NOT EXISTS (
       SELECT 1 FROM ai_shop_ume.sys_outbox_delivery
       WHERE status = 'PROCESSING' OR (claim_token IS NOT NULL AND lease_until > CURRENT_TIMESTAMP)
   );

INSERT INTO sys_outbox (
    id, event_no, aggregate_type, aggregate_id, event_type, payload, status, retry_count, next_retry_at, last_error,
    created_at, sent_at, source_system, source_event_no, schema_version, payload_hash, stream_key, stream_sequence,
    routing_mode, occurred_at
)
SELECT id, event_no, aggregate_type, aggregate_id, event_type, payload, status, retry_count, next_retry_at, last_error,
    created_at, sent_at, source_system, source_event_no, schema_version, payload_hash, stream_key, stream_sequence,
    routing_mode, occurred_at
FROM ai_shop_ume.sys_outbox;

INSERT INTO sys_outbox_delivery (
    id, event_no, handler_id, stream_key, stream_sequence, external_workflow, status, attempt_count, round_attempt_count,
    replay_count, next_retry_at, claim_token, lease_until, first_attempt_at, last_attempt_at, last_replayed_at,
    completed_at, last_error_code, last_error, created_at
)
SELECT id, event_no, handler_id, stream_key, stream_sequence, external_workflow, status, attempt_count, round_attempt_count,
    replay_count, next_retry_at, claim_token, lease_until, first_attempt_at, last_attempt_at, last_replayed_at,
    completed_at, last_error_code, last_error, created_at
FROM ai_shop_ume.sys_outbox_delivery;

INSERT INTO sys_outbox_operation (
    id, request_id, event_no, handler_id, operation, actor, reason, original_error_code, original_error,
    original_attempt_count, original_round_attempt_count, original_last_attempt_at, original_next_retry_at,
    before_status, after_status, created_at
)
SELECT id, request_id, event_no, handler_id, operation, actor, reason, original_error_code, original_error,
    original_attempt_count, original_round_attempt_count, original_last_attempt_at, original_next_retry_at,
    before_status, after_status, created_at
FROM ai_shop_ume.sys_outbox_operation;

INSERT INTO sys_outbox_stream (stream_key, next_sequence)
SELECT stream_key, next_sequence FROM ai_shop_ume.sys_outbox_stream;

INSERT INTO common_outbox_history_assertion
SELECT (SELECT COUNT(*) FROM sys_outbox) = (SELECT COUNT(*) FROM ai_shop_ume.sys_outbox)
   AND (SELECT COUNT(*) FROM sys_outbox_delivery) = (SELECT COUNT(*) FROM ai_shop_ume.sys_outbox_delivery)
   AND (SELECT COUNT(*) FROM sys_outbox_operation) = (SELECT COUNT(*) FROM ai_shop_ume.sys_outbox_operation)
   AND (SELECT COUNT(*) FROM sys_outbox_stream) = (SELECT COUNT(*) FROM ai_shop_ume.sys_outbox_stream);

COMMIT;
