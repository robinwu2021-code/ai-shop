-- 品牌、门店范围的会员并进 mbr_member（库-08 第二期，docs/technical/TDD-会员模型合并-范围会员并入.md §2.7，2026-12-22）。
--
-- 由 root 执行，先跑本脚本、再换含本提交的包：先换包的话，并发入会在唯一键加上之前会出重复行。
-- 旧表 mbr_scope_member、mbr_scope_legacy_link 不删，退役见 backend/scripts/retire-member-scope-tables.sql。
--
-- 执行前核对（都应当没有结果；有就先处理数据，本脚本不替人决定留哪一行）：
--   SELECT id, member_no, entity_no, person_no, scope_type, scope_no FROM mbr_member
--    WHERE member_no IS NULL OR person_no IS NULL OR COALESCE(scope_no, entity_no) IS NULL
--       OR (scope_type = 'ENTITY' AND scope_no <> entity_no) OR scope_type <> 'ENTITY';
--   SELECT member_no, COUNT(*) FROM mbr_member GROUP BY member_no HAVING COUNT(*) > 1;
--   SELECT tenant_no, entity_no, person_no, COUNT(*) FROM mbr_member GROUP BY tenant_no, entity_no, person_no HAVING COUNT(*) > 1;
-- 执行后核对：mbr_scope_member 与 mbr_member 里 scope_type <> 'ENTITY' 的行数相等；ENTITY 行数与执行前相等。
--
-- 数据有问题时会报错停下，不会丢行：第 1、2 步报错，会员表的数据行与结构都没被改坏（最多补上了空的范围号与租户号），
-- 改好数据、清掉历史表里的失败记录后整份重跑；第 3 步报错，第 2 步已生效，从第 1 步的建表起重做、跳过第 2 步。

-- 空值、超长一律报错，不许按宽松模式改成空串或截断
SET @member_scope_sql_mode = @@SESSION.sql_mode;
SET SESSION sql_mode = CONCAT_WS(',', NULLIF(@@SESSION.sql_mode, ''), 'STRICT_ALL_TABLES');

-- 1 旧表先装进临时表：重复、空值、超长在这里就报错，会员表还没动。旧表不在（现场就没有）时为空
DROP TEMPORARY TABLE IF EXISTS tmp_member_scope;
CREATE TEMPORARY TABLE tmp_member_scope (
  `source_id` bigint NOT NULL,
  `member_no` varchar(32) NOT NULL,
  `scope_type` varchar(16) NOT NULL,
  `scope_no` varchar(32) NOT NULL,
  `person_no` varchar(32) NOT NULL,
  `status` varchar(10) NOT NULL,
  `first_store_no` varchar(32) NOT NULL,
  `shared_profile` json NULL,
  `joined_at` bigint NOT NULL,
  `tenant_no` varchar(32) NOT NULL,
  `deleted` tinyint NOT NULL,
  `version` int NOT NULL,
  `created_at` datetime NOT NULL,
  `created_by` varchar(32) NOT NULL,
  `updated_at` datetime NOT NULL,
  `updated_by` varchar(32) NOT NULL,
  PRIMARY KEY (`source_id`),
  UNIQUE KEY `uk_tmp_member_no` (`member_no`),
  UNIQUE KEY `uk_tmp_member_scope_person` (`tenant_no`, `scope_type`, `scope_no`, `person_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

SET @member_scope_load = IF(
  (SELECT COUNT(*) FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'mbr_scope_member') = 0,
  'DO 0',
  'INSERT INTO tmp_member_scope (source_id, member_no, scope_type, scope_no, person_no, status, first_store_no,
      shared_profile, joined_at, tenant_no, deleted, version, created_at, created_by, updated_at, updated_by)
   SELECT id, scope_member_no, scope_type, scope_no, customer_no, status, first_store_no, shared_profile,
      TIMESTAMPDIFF(MICROSECOND, ''1970-01-01 00:00:00'', joined_at) DIV 1000,
      tenant_no, deleted, version, created_at, created_by, updated_at, updated_by
     FROM mbr_scope_member');
PREPARE member_scope_load FROM @member_scope_load;
EXECUTE member_scope_load;
DEALLOCATE PREPARE member_scope_load;

-- 2 扩结构：补空的范围号与租户号，再用一条语句换键（原子，有空值或重复就整条失败并指出是哪个值）
UPDATE mbr_member SET scope_no = entity_no, updated_at = updated_at WHERE scope_type = 'ENTITY' AND scope_no IS NULL;
UPDATE mbr_member SET tenant_no = 'MAIN', updated_at = updated_at WHERE tenant_no IS NULL;
ALTER TABLE mbr_member
  MODIFY COLUMN `member_no` varchar(32) NOT NULL COMMENT '会员号，会员关系的业务唯一编号',
  MODIFY COLUMN `entity_no` varchar(32) DEFAULT NULL COMMENT '所属商家主体号；同一人在同一主体下各门店算一个会员。只有 ENTITY 范围有值且等于 scope_no，品牌行、门店行为空',
  MODIFY COLUMN `scope_no` varchar(32) NOT NULL COMMENT '范围对象编号：主体号、品牌号或门店号，与 scope_type 对应',
  MODIFY COLUMN `person_no` varchar(32) NOT NULL COMMENT '平台人档号（平台基础库）；不存 user_no 与手机号，需要时从人档取',
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  DROP KEY `uk_mbr_member_no`,
  DROP KEY `uk_mbr_member_person`,
  ADD UNIQUE KEY `uk_mbr_member_no` (`member_no`),
  ADD UNIQUE KEY `uk_mbr_member_scope_person` (`tenant_no`, `scope_type`, `scope_no`, `person_no`),
  ADD KEY `idx_mbr_member_entity_person` (`tenant_no`, `entity_no`, `person_no`),
  ADD CONSTRAINT `ck_mbr_member_scope` CHECK ((`scope_type` = 'ENTITY' AND `entity_no` IS NOT NULL AND `entity_no` = `scope_no`) OR (`scope_type` IN ('BRAND', 'STORE') AND `entity_no` IS NULL));

-- 3 搬数据：号沿用旧的 MSM 号（重发在第三期），软删的行也搬；来源与消费指标只有主体行维护，留空
INSERT INTO mbr_member (member_no, entity_no, scope_type, scope_no, person_no, status, first_store_no, shared_profile,
    joined_at, tenant_no, deleted, version, created_at, created_by, updated_at, updated_by)
SELECT member_no, NULL, scope_type, scope_no, person_no, status, first_store_no, shared_profile,
    joined_at, tenant_no, deleted, version, created_at, created_by, updated_at, updated_by
  FROM tmp_member_scope ORDER BY source_id;

DROP TEMPORARY TABLE tmp_member_scope;
SET SESSION sql_mode = @member_scope_sql_mode;
