-- 64：会员带范围第一期（TDD-会员模型合并-范围会员并入 §2.7 第 1 步）。.61 已于 2026-12-22 12:30Z 执行，5 行都标成了主体范围。
-- 做什么：把 n_member.mbr_member 现有的行都标成主体范围（scope_type='ENTITY'、scope_no=entity_no），
--         并让 scope_type 非空、默认 ENTITY。
-- 为什么要先于代码：第一期代码查主体的会员一律带 scope_type='ENTITY'。先发代码的话，存量行的 scope_type 是空，
--         会员名单、人数、受众、收银机会员快照都会变空。
-- 默认值的用处：回退到旧包时，旧包新增会员不写这一列，靠默认值仍是 ENTITY，再升回来不用补数据。
-- 含改表语句（MODIFY COLUMN），应用库账号没有这个权限的环境要由 root 执行。
-- 只改 mbr_member 的两个范围列，不动别的列和别的表；可以重复执行。
-- 与 backend/shop-app/src/main/resources/db/migration/V779__mbr_member_scope.sql 等价：
--   V779 面向按旧主链建的库（没有这两列，所以是加列）；这里面向按设计 DDL 建的库（两列已在，可空、没有默认值）。
-- 回退：ALTER TABLE n_member.mbr_member MODIFY COLUMN scope_type varchar(16) DEFAULT NULL COMMENT '…'; 回填的值留着无害。

-- 1 执行前核对（只读）：两列应当都在。哪一列不在，就先按文末的备用语句加上。
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = 'n_member' AND TABLE_NAME = 'mbr_member' AND COLUMN_NAME IN ('scope_type', 'scope_no', 'entity_no');
-- 现有的行应当都还没有范围（两列都空）。已经有非 ENTITY 的行就停下，不要往下执行。
SELECT scope_type, COUNT(*) AS row_count, SUM(scope_no IS NULL) AS scope_no_missing
FROM n_member.mbr_member GROUP BY scope_type;

-- 2 回填
UPDATE n_member.mbr_member SET scope_type = 'ENTITY' WHERE scope_type IS NULL;
UPDATE n_member.mbr_member SET scope_no = entity_no WHERE scope_type = 'ENTITY' AND scope_no IS NULL;

-- 3 改列：非空、默认 ENTITY
ALTER TABLE n_member.mbr_member
    MODIFY COLUMN scope_type varchar(16) NOT NULL DEFAULT 'ENTITY' COMMENT '会员范围类型：ENTITY 按主体 / BRAND 按品牌 / STORE 按门店';

-- 4 执行后核对（只读）：scope_type 没有空的；ENTITY 行的 scope_no 都等于 entity_no，下面这条应当返回 0。
SELECT COUNT(*) AS wrong_rows FROM n_member.mbr_member
WHERE scope_type = 'ENTITY' AND (scope_no IS NULL OR entity_no IS NULL OR scope_no <> entity_no);

-- 备用：第 1 步发现列不在时才用（然后从第 2 步接着做）。
-- ALTER TABLE n_member.mbr_member ADD COLUMN scope_type varchar(16) NULL COMMENT '会员范围类型：ENTITY 按主体 / BRAND 按品牌 / STORE 按门店';
-- ALTER TABLE n_member.mbr_member ADD COLUMN scope_no varchar(32) NULL COMMENT '范围对象编号：主体号、品牌号或门店号，与 scope_type 对应';
