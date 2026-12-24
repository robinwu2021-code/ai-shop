-- 定时任务第一次启用前的积压检查。只读，不改任何数据。用法见 docs/technical/定时任务-上线手册.md §4。
-- 库名按 docs/technical/reference/正式数据库清单.md；在 .61:3307 上用只读账号执行。
-- DATETIME 列存的是 UTC，用 UTC_TIMESTAMP(3) 比；毫秒列用 @now_ms 比。两者都不受会话时区影响。
-- 第 4、6 条按会员营销库 V15 之后的列写（datetime）；V15 还没执行时这两列是毫秒，跑出来不对。
SET @now_ms = CAST(UNIX_TIMESTAMP(NOW(3)) * 1000 AS UNSIGNED);

-- 1. outbox-dispatch：没投出去的事件，按类型看多少、最早是哪天
SELECT 'outbox-dispatch' AS job, status, event_type, COUNT(*) AS cnt, MIN(created_at) AS oldest
  FROM n_base.sys_outbox WHERE status <> 'SENT' GROUP BY status, event_type ORDER BY cnt DESC;

-- 2. order-auto-close：过了付款期限还没付的单。第一轮会全部关掉（没有单轮上限），并放回库存、券和积分
SELECT 'order-auto-close' AS job, status, COUNT(*) AS cnt, FROM_UNIXTIME(MIN(pay_deadline_at) / 1000) AS oldest
  FROM n_trade_full.ord_pay_group
 WHERE deleted = 0 AND status IN ('WAIT_PAY', 'POINTS_PENDING') AND pay_deadline_at <= @now_ms GROUP BY status;

-- 3. activity-reservation-recovery：到期没了结的活动名额与券占用
SELECT 'activity-reservation-recovery' AS job, reservation_type AS part, COUNT(*) AS cnt, MIN(deadline) AS oldest
  FROM n_member.pmt_reservation
 WHERE deleted = 0 AND status = 'RESERVED' AND deadline <= UTC_TIMESTAMP(3) GROUP BY reservation_type
UNION ALL
SELECT 'activity-reservation-recovery', 'COUPON_HOLD', COUNT(*), MIN(expires_at)
  FROM n_member.ent_use_intent
 WHERE deleted = 0 AND status = 'HELD' AND source_type = 'ORDER' AND expires_at < UTC_TIMESTAMP(3);

-- 4. group-expire：到期没成团的（会置失败并退款），以及近 3 天失败的（会再核一遍退款）
SELECT 'group-expire' AS job, status, COUNT(*) AS cnt, MIN(end_at) AS oldest
  FROM n_member.pmt_group
 WHERE deleted = 0 AND ((status = 'OPEN' AND end_at < UTC_TIMESTAMP(3))
    OR (status = 'FAILED' AND updated_at >= UTC_TIMESTAMP(3) - INTERVAL 3 DAY)) GROUP BY status;

-- 5. period-cutoff：到点没截单的、不足量且超时没处理的（后者会取消并退款）
SELECT 'period-cutoff' AS job, status, COUNT(*) AS cnt, MIN(COALESCE(decide_deadline, cutoff_at)) AS oldest
  FROM n_trade_full.cmt_period
 WHERE deleted = 0 AND ((status = 'OPEN' AND cutoff_at <= UTC_TIMESTAMP(3))
    OR (status = 'SHORT' AND decide_deadline <= UTC_TIMESTAMP(3))) GROUP BY status;

-- 6. scheduled-member-reach：到点没发、发了一半的群发。旧的先在商家端取消，不要补发很久以前的消息
SELECT 'scheduled-member-reach' AS job, delivery_status, COUNT(*) AS cnt, SUM(matched_count) AS people,
       MIN(scheduled_at) AS oldest, MIN(created_at) AS oldest_created
  FROM n_member.mbr_reach_task
 WHERE deleted = 0 AND delivery_status IN ('SCHEDULED', 'SENDING')
   AND (scheduled_at IS NULL OR scheduled_at <= UTC_TIMESTAMP(3)) GROUP BY delivery_status;

-- 7. coupon-expiry-reminder：3 天内到期、还没提醒过的券与人数。第一次开会一起提醒
SELECT 'coupon-expiry-reminder' AS job, COUNT(*) AS coupons, COUNT(DISTINCT user_no) AS people
  FROM n_member.ent_instance
 WHERE deleted = 0 AND status = 'ACTIVE' AND kind IN ('ORDER_COUPON', 'STORE_EXCHANGE')
   AND remaining_units > reserved_units AND effective_from <= UTC_TIMESTAMP(3)
   AND effective_until >= UTC_TIMESTAMP(3) AND effective_until < UTC_TIMESTAMP(3) + INTERVAL 4 DAY
   AND expiry_reminded_days IS NULL;

-- 8. fission-reward-grant：首单付清满 7 天、还没发的邀请奖
SELECT 'fission-reward-grant' AS job, COUNT(*) AS cnt, MIN(first_paid_at) AS oldest
  FROM n_member.pmt_invite
 WHERE deleted = 0 AND reward_on = 'FIRST_PAID' AND status = 'QUALIFIED'
   AND first_paid_at <= UTC_TIMESTAMP(3) - INTERVAL 7 DAY
   AND (reward_retry_at IS NULL OR reward_retry_at <= UTC_TIMESTAMP(3));

-- 9. platform-subsidy-dispatch：没送进结算的补贴明细
SELECT 'platform-subsidy-dispatch' AS job, status, COUNT(*) AS cnt, MIN(occurred_at) AS oldest
  FROM n_member.pmt_platform_subsidy WHERE deleted = 0 AND status <> 'SENT' GROUP BY status;

-- 10. notify-push-task：到点没下发的平台广播
SELECT 'notify-push-task' AS job, status, COUNT(*) AS cnt, MIN(scheduled_at) AS oldest
  FROM n_service.notify_push_task
 WHERE deleted = 0 AND status = 'QUEUED' AND (scheduled_at IS NULL OR scheduled_at <= UTC_TIMESTAMP(3))
 GROUP BY status;

-- 11. stored-value-notification：没发出去的储值扣款通知（先不启用，只看有没有）
SELECT 'stored-value-notification' AS job, status, COUNT(*) AS cnt, MIN(next_attempt_at) AS oldest
  FROM n_service.notify_stored_value_task WHERE status IN ('QUEUED', 'RETRY') GROUP BY status;

-- 12. entitlement-recovery、entitlement-target-refund：储值、权益没走完的旧单。删这两个任务之前必须都是 0
SELECT 'entitlement-recovery' AS job, 'RECHARGE' AS part, COUNT(*) AS cnt, MIN(created_at) AS oldest
  FROM n_member.pmt_recharge_intent WHERE deleted = 0 AND status = 'PENDING'
UNION ALL
SELECT 'entitlement-recovery', 'SERVICE_USE', COUNT(*), MIN(created_at) FROM n_trade_full.ord_ent_service_order
 WHERE deleted = 0 AND status IN ('PENDING', 'COMMIT_DECIDED', 'CANCEL_DECIDED')
UNION ALL
SELECT 'entitlement-recovery', 'ORDER_USE', COUNT(*), MIN(created_at) FROM n_trade_full.ord_ent_order_use
 WHERE deleted = 0 AND status IN ('PENDING', 'APPLIED', 'COMMIT_DECIDED', 'CANCEL_DECIDED')
UNION ALL
SELECT 'entitlement-target-refund', 'SERVICE_REFUND', COUNT(*), MIN(created_at) FROM n_trade_full.ord_ent_service_order
 WHERE deleted = 0 AND refund_status = 'REFUND_PENDING';

-- 13. store-terminal-payment-recon：结果没定的终端收款。自带线程在跑，正常应接近 0；不是 0 先查原因再切换
SELECT 'store-terminal-payment-recon' AS job, status, COUNT(*) AS cnt, MIN(created_at) AS oldest
  FROM n_trade_full.ord_terminal_payment
 WHERE deleted = 0 AND status IN ('CREATING', 'PENDING', 'UNKNOWN', 'CLOSING')
   AND entry IN ('TERMINAL_READER', 'TERMINAL_WALLET_QR')
   AND created_at < UTC_TIMESTAMP(3) - INTERVAL 60 SECOND AND updated_at < UTC_TIMESTAMP(3) - INTERVAL 60 SECOND
 GROUP BY status;

-- 14. 锁表在不在、现在有没有人占着
SELECT name, lock_until, locked_at, locked_by FROM n_base.shedlock ORDER BY locked_at DESC;

-- 15. times-card-reissue：付清了、含次卡、却没有发放记录的单。启用后会按订单现状补发；只看 oldest 决定手动那次的 days 给多大
SELECT 'times-card-reissue' AS job, 'NOT_ISSUED' AS status, COUNT(*) AS cnt,
       FROM_UNIXTIME(MIN(COALESCE(o.paid_at, g.paid_at)) / 1000) AS oldest
  FROM n_trade_full.ord_store_order o
  LEFT JOIN n_trade_full.ord_pay_group g ON g.pay_group_no = o.pay_group_no AND g.deleted = 0
 WHERE o.deleted = 0 AND o.status NOT IN ('REFUNDED', 'CANCELLED') AND COALESCE(o.paid_at, g.paid_at) IS NOT NULL
   AND EXISTS (SELECT 1 FROM n_trade_full.ord_item i
                WHERE i.store_order_no = o.store_order_no AND i.category_type = 'CARD' AND i.deleted = 0)
   AND NOT EXISTS (SELECT 1 FROM n_member.ent_grant e WHERE e.source_type = 'ORDER' AND e.source_no = o.store_order_no)
UNION ALL
SELECT 'times-card-reissue', reason_code, COUNT(*), MIN(created_at) FROM n_member.ent_grant
 WHERE deleted = 0 AND grant_type = 'PAID_CARD' AND status = 'EXCEPTION' GROUP BY reason_code;
