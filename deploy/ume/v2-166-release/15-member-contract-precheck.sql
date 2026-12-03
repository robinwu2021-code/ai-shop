-- 会员营销库收敛 contract 前置核对（只读）。每条结果都必须为 0，才可执行 16-member-contract-pending.sql。
-- 对应 TDD-会员营销库收敛 P2-a / P2-b。在 n_member（或仍在旧库时的对应库）执行。

-- 1. 逐人触达：mbr_reach_recipient 中每个非 SENT 的人，在 mbr_reach_log 里都有行
SELECT 'recipient_not_in_log' AS check_name, COUNT(*) AS bad
FROM mbr_reach_recipient r
WHERE r.outcome <> 'SENT'
  AND NOT EXISTS (SELECT 1 FROM mbr_reach_log l WHERE l.task_no = r.task_no AND l.member_no = r.member_no);

-- 2. 逐人触达：已 SENT 的人，在 mbr_reach_log 里有同一触达号
SELECT 'sent_recipient_not_in_log' AS check_name, COUNT(*) AS bad
FROM mbr_reach_recipient r
WHERE r.outcome = 'SENT' AND r.reach_no IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM mbr_reach_log l WHERE l.reach_no = r.reach_no);

-- 3. 同任务同会员不应有多行（唯一键上线前的重复检查）
SELECT 'duplicate_task_member' AS check_name, COUNT(*) AS bad FROM (
  SELECT task_no, member_no FROM mbr_reach_log WHERE task_no IS NOT NULL
  GROUP BY task_no, member_no HAVING COUNT(*) > 1) d;

-- 4. 仍有未发完的预约任务（SENDING）时不得删：旧实例可能还在续跑
SELECT 'tasks_still_sending' AS check_name, COUNT(*) AS bad FROM mbr_reach_task WHERE delivery_status = 'SENDING';

-- 5. 券卡分摊：ent_use_allocation 每行都已回填到意图，且数值一致
SELECT 'allocation_not_in_intent' AS check_name, COUNT(*) AS bad
FROM ent_use_allocation a
LEFT JOIN ent_use_intent o ON o.tenant_no = a.tenant_no AND o.operation_no = a.operation_no
WHERE a.deleted = 0
  AND (o.id IS NULL OR o.instance_no <> a.instance_no OR o.units <> a.units
       OR o.discount_minor <> a.discount_minor
       OR o.reversed_units <> a.reversed_units OR o.reversed_discount_minor <> a.reversed_discount_minor);
