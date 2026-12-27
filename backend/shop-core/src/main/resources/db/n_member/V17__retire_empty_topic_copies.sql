-- 专题的写权已移交交易库 V11。升级前停旧写入，保留有历史的整组表供 migrate-topic-slot-to-n-trade.sql 对账。
-- 只清会员库 V1 的两个旧副本。交易版有 archived_at，混库、缺表或不认识的结构均跳过。
SET @member_topic_legacy = (
    SELECT COUNT(*) = 3
    FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' AND engine = 'InnoDB'
      AND table_name IN ('mbr_member', 'prd_topic', 'prd_topic_goods')
) AND NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name IN ('ord_store_order', 'prd_goods')
) AND NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'prd_topic' AND column_name = 'archived_at'
) AND EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'prd_topic' AND column_name = 'title'
      AND column_type = 'varchar(64)'
);
SET @member_topic_empty = 0;
SET @member_topic_sql = IF(@member_topic_legacy,
    'SELECT NOT EXISTS(SELECT 1 FROM prd_topic) AND NOT EXISTS(SELECT 1 FROM prd_topic_goods) INTO @member_topic_empty',
    'DO 0');
PREPARE member_probe FROM @member_topic_sql;
EXECUTE member_probe;
DEALLOCATE PREPARE member_probe;

SET @member_topic_sql = IF(@member_topic_empty, 'DROP TABLE prd_topic_goods, prd_topic', 'DO 0');
PREPARE member_retire FROM @member_topic_sql;
EXECUTE member_retire;
DEALLOCATE PREPARE member_retire;
SET @member_topic_sql = NULL, @member_topic_empty = NULL, @member_topic_legacy = NULL;
