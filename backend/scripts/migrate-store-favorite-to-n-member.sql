-- 门店收藏：n_base.usr_store_favorite → n_member.mbr_favorite（TDD-会员营销通用能力-旧包拆分 §2.3）
--
-- 【人工执行】不会被任何程序自动跑。执行账号要能读 n_base、写 n_member（两库同一实例）。
-- 先后：① n_member 迁移 V4__store_favorite_unique.sql 已执行；② 停写或已换上读写 mbr_favorite 的新包；
--       ③ 第 1 段核对，逐项看结果；④ 第 2 段搬；⑤ 第 3 段核对，差额为 0 才 COMMIT，否则 ROLLBACK。
-- 可以重复执行：已在新表里的不再插。旧表不删，留作核对；没有代码再读写它，何时删另排。
-- 源库若还没并进 n_base，把下面的 n_base 换成 n_platform。
--
-- 不要整份丢给 mysql 跑：第 1 段有一项不为 0 就停。

-- ---------------------------------------------------------------- 1 核对（只读）
-- 1.1 要搬多少行
SELECT COUNT(*) AS to_move FROM n_base.usr_store_favorite WHERE deleted = 0;
-- 1.2 新表列宽是 32，旧表是 64：超长的行会报错，必须为 0
SELECT COUNT(*) AS too_long FROM n_base.usr_store_favorite
WHERE deleted = 0 AND (CHAR_LENGTH(user_no) > 32 OR CHAR_LENGTH(entity_no) > 32 OR CHAR_LENGTH(store_no) > 32
    OR CHAR_LENGTH(created_by) > 32 OR CHAR_LENGTH(updated_by) > 32);
-- 1.3 唯一键已改好：必须是 1
SELECT COUNT(DISTINCT index_name) AS uk_ready FROM information_schema.statistics
WHERE table_schema = 'n_member' AND table_name = 'mbr_favorite' AND index_name = 'uk_user_store' AND non_unique = 0;

-- ---------------------------------------------------------------- 2 搬
START TRANSACTION;

-- 按 id 顺序插：「最近收藏在前」是按新表 id 倒序排的。
-- store_no 为空的是历史按主体收藏的行，原样保留，读取时解析到默认门店；空值不受唯一键约束，所以按主体去重。
INSERT INTO n_member.mbr_favorite
    (tenant_no, user_no, favorite_type, entity_no, store_no, goods_no, deleted, version,
     created_at, created_by, updated_at, updated_by)
SELECT COALESCE(o.tenant_no, 'MAIN'), o.user_no, 'STORE', o.entity_no, o.store_no, NULL, 0, 0,
       o.created_at, o.created_by, o.updated_at, o.updated_by
FROM n_base.usr_store_favorite o
WHERE o.deleted = 0
  AND NOT EXISTS (
      SELECT 1 FROM n_member.mbr_favorite f
      WHERE f.favorite_type = 'STORE' AND f.user_no = o.user_no AND f.entity_no = o.entity_no
        AND f.store_no <=> o.store_no)
ORDER BY o.id;

-- ---------------------------------------------------------------- 3 核对：必须为 0
SELECT COUNT(*) AS missing FROM n_base.usr_store_favorite o
WHERE o.deleted = 0
  AND NOT EXISTS (
      SELECT 1 FROM n_member.mbr_favorite f
      WHERE f.favorite_type = 'STORE' AND f.user_no = o.user_no AND f.entity_no = o.entity_no
        AND f.store_no <=> o.store_no AND f.deleted = 0);

-- missing = 0 → COMMIT;   否则 → ROLLBACK;
