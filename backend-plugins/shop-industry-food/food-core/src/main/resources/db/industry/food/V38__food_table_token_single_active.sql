-- 每张桌同一时刻只能有一个有效扫码令牌。原先只靠「吊销旧令牌」那条 UPDATE 排队：读已提交下桌上没有有效令牌时
-- 它不锁任何行，并发两次同版本轮换会各插一个有效令牌（DiningSessionTest#sameVersionRotationHasOneWinner）。
-- active_slot：有效令牌为 1，吊销后为 NULL；与 entity_no、table_no 唯一，NULL 不参与唯一。
ALTER TABLE fnb_table_token ADD COLUMN active_slot TINYINT NULL COMMENT '有效令牌为1，吊销后为NULL；每桌唯一';
-- 已有的重复有效令牌：同一张桌只留最新一条，其余按吊销处理
UPDATE fnb_table_token t
  JOIN (SELECT entity_no, table_no, MAX(id) AS keep_id FROM fnb_table_token
         WHERE revoked_at IS NULL GROUP BY entity_no, table_no) k
    ON t.entity_no = k.entity_no AND t.table_no = k.table_no
   SET t.revoked_at = NOW(3), t.revoked_reason = 'DEDUPED_V38', t.updated_at = NOW(3), t.updated_by = 'SYSTEM'
 WHERE t.revoked_at IS NULL AND t.id <> k.keep_id;
UPDATE fnb_table_token SET active_slot = 1 WHERE revoked_at IS NULL;
ALTER TABLE fnb_table_token ADD UNIQUE KEY uk_fnb_table_token_active (entity_no, table_no, active_slot);
