-- 触达明细合并（expand）：mbr_reach_log 一人一行，既记「发了」也记「待发 / 跳过」。
-- mbr_reach_recipient 与批次头 opened/ordered 汇总列留到后续 contract 迁移再删。
ALTER TABLE mbr_reach_log
    MODIFY reach_no VARCHAR(64) NULL,
    MODIFY sent_at BIGINT NULL,
    ADD COLUMN outcome VARCHAR(24) NOT NULL DEFAULT 'SENT' COMMENT 'SENT / PENDING / 跳过原因（OPT_OUT 等）',
    ADD INDEX idx_mbr_reach_pending (task_no, outcome, member_no);

-- 已有逐人结果：已发的在 log 里（outcome 默认 SENT），其余补成行
INSERT INTO mbr_reach_log(entity_no, member_no, task_no, channel, scene, outcome, tenant_no,
                          created_at, updated_at, version, deleted)
SELECT t.entity_no, r.member_no, r.task_no, 'INBOX', t.scene, r.outcome, 'MAIN',
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0
FROM mbr_reach_recipient r
JOIN mbr_reach_task t ON t.task_no = r.task_no
WHERE r.outcome <> 'SENT'
  AND NOT EXISTS (SELECT 1 FROM mbr_reach_log l WHERE l.task_no = r.task_no AND l.member_no = r.member_no);
