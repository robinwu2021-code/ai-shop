-- n_base：发号游标 sys_sequence 补「一个序列名一行」的约束，并建定时任务锁表 shedlock（2026-12-03 81 冒烟发现）
-- 分析见 docs/technical/基础功能域清单/50-81问题分析与方案.md §2.6（A2）与 §3（B）。
-- 状态：草稿，等用户批准后执行。不可重复执行（第 3 步 ADD UNIQUE、第 4 步建备份表会失败）；看到 sequence keyed 即完成。
--
-- ── 为什么要改 ────────────────────────────────────────────────────────────────────────────────
-- JdbcDocumentNumberRepository.advance：INSERT IGNORE INTO sys_sequence(seq_name,next_value) VALUES(?,0)，
-- 再 UPDATE … WHERE seq_name=? 且要求恰好改 1 行。它依赖 seq_name 唯一（应用自己的 Flyway V399 是 PRIMARY KEY(seq_name)），
-- 设计库 n_common / n_base 只有 PRIMARY(id) —— INSERT IGNORE 每次都会新插一行，同名第二次领号段就改到 2 行而失败。
-- 现状（12-03 只读）：62 行 / 50 个名字；12 个名字各两行（一行 scope 空、一行 scope_kind='CORE'）；另 3 个名字只有 CORE 行
-- （ord_main、doc:OD:20261129、doc:OS:20261129）。
--
-- ── 带 CORE 范围的行是谁写的、唯一键该建在哪 ─────────────────────────────────────────────────
-- * core_global_key 是生成列：scope_kind='CORE' 且 tenant_no、scope_no 都为空时等于 seq_name（pay_global_key 同理，管
--   scope 全空的 PAY_ORDER_NO / PLATFORM_MERCHANT:*）。所以 CORE 行之间本来就唯一，缺约束的是 scope 全空的行。
-- * 15 行 CORE：13 行 created_at 都是 2026-11-28 23:37:37（一次性批量写入，复制了已有的 scope 空行），
--   2 行（doc:OD/OS:20261129）created_at 11-28 23:39:23、11-29 00:05:44 推进过一次。
-- * 代码：ai-shop 所有分支（含 v2、release/166-live-20261117）与本机 nearpay 仓库**没有任何代码写 scope_kind / tenant_no /
--   scope_no 或读 core_global_key**；现行发号只写 (seq_name, next_value)，读写都只按 seq_name。那 15 行 CORE 是仓库外的一次性
--   操作写的，现在没有代码在按范围计数。
-- * 结论：
--   1. 唯一键只建在 seq_name 上。若把 tenant_no/scope_kind/scope_no 算进复合唯一键，这三列在代码写的行里都是 NULL，
--      MySQL 的唯一键不比较 NULL，等于没约束，修不了问题。
--   2. CORE 行必须全部并成 scope 空：代码 UPDATE … WHERE seq_name=? 不看 scope，同名两行（不管 scope）都会让它失败；
--      只有 CORE 行的 3 个名字，代码下次 INSERT IGNORE 会再插一行 scope 空的，同样失败。
--   3. 以后若真要按租户 / 范围分别发号，要先改代码（读写都带 scope），再把唯一键换成生成列方案；届时另议。
--
-- ── 号码不会倒退 ────────────────────────────────────────────────────────────────────────────
-- 合并取两行 next_value 的较大值（GREATEST），游标只会前进，已发出的号不会再发。
-- 触发器 protect_pay_global_sequence 只拦 scope 全空的 PAY_ORDER_NO / PLATFORM_MERCHANT:* 的回退与改类，本脚本不碰这些行。
--
-- ── 执行顺序 ────────────────────────────────────────────────────────────────────────────────
-- 必须在 81 配上 SHOP_NUMBERING_REGISTER_TABLE=sys_document_number 之前执行。表很小（62 行），在线可跑；
-- 执行瞬间若恰有人建单领号，最多一笔失败重试即可。
--
-- ── 备份（执行前，在 166 上跑，凭证只走 166 的 env 文件，不打印）──────────────────────────────
--   mysqldump --single-transaction --no-create-db n_base sys_sequence > bk-sys_sequence-<UTC>.sql
--   （本脚本第 0 步另在库内建 nf_bak_sys_sequence_20261203，回退直接用它）
--
-- ── 回退 ───────────────────────────────────────────────────────────────────────────────────
--   DROP TABLE IF EXISTS n_base.shedlock;                       -- 空表；若已有锁行，先停定时任务
--   ALTER TABLE n_base.sys_sequence DROP INDEX uk_sys_sequence_name;
--   -- 把被删、被改 scope 的行按 id 恢复；游标取较大值，不让已发出的号倒回去
--   INSERT INTO n_base.sys_sequence (id,seq_name,tenant_no,scope_kind,scope_no,next_value,created_at,created_by,updated_at,updated_by)
--     SELECT b.id,b.seq_name,b.tenant_no,b.scope_kind,b.scope_no,b.next_value,b.created_at,b.created_by,b.updated_at,b.updated_by
--       FROM n_base.nf_bak_sys_sequence_20261203 b LEFT JOIN n_base.sys_sequence s ON s.id=b.id WHERE s.id IS NULL;
--   UPDATE n_base.sys_sequence s JOIN n_base.nf_bak_sys_sequence_20261203 b ON b.id=s.id
--      SET s.scope_kind=b.scope_kind, s.next_value=GREATEST(s.next_value,b.next_value) WHERE b.scope_kind='CORE';
--   注意：回退后同名两行的问题回来，建单会再次失败；回退只用于本脚本把数据弄坏的情况。
--
-- ── 核对（执行前后各跑一次）────────────────────────────────────────────────────────────────────
--   SELECT COUNT(*) total, COUNT(DISTINCT seq_name) names, SUM(scope_kind IS NOT NULL) scoped FROM n_base.sys_sequence;
--       -- 执行前 62 / 50 / 15；执行后 50 / 50 / 0
--   SELECT seq_name, next_value FROM n_base.sys_sequence WHERE seq_name IN
--       ('ord_main','PAY_ORDER_NO','doc:OD:20261124','doc:OD:20261129','doc:OD:20261203') ORDER BY seq_name;
--       -- 执行前后 next_value 不变（重名的两行原本相等）
--   SELECT index_name, non_unique FROM information_schema.statistics
--    WHERE table_schema='n_base' AND table_name='sys_sequence' AND index_name='uk_sys_sequence_name';   -- 执行后 1 行，non_unique=0
--   SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='n_base' AND table_name='shedlock';  -- 执行后 1

USE `n_base`;

-- 预检：没有 tenant_no / scope_no 有值的行（有就说明有按范围计数的写入方，停下来）
DROP TEMPORARY TABLE IF EXISTS nf_s1; CREATE TEMPORARY TABLE nf_s1 (ok TINYINT, CONSTRAINT nf_ok_no_tenant_scope CHECK (ok = 1));
INSERT INTO nf_s1 SELECT (SELECT COUNT(*) FROM sys_sequence WHERE tenant_no IS NOT NULL OR scope_no IS NOT NULL
                            OR (scope_kind IS NOT NULL AND scope_kind <> 'CORE')) = 0;

-- 0. 库内备份
CREATE TABLE nf_bak_sys_sequence_20261203 AS
    SELECT id, seq_name, tenant_no, scope_kind, scope_no, next_value, created_at, created_by, updated_at, updated_by
      FROM sys_sequence;

START TRANSACTION;
-- 1. 重名的一对：scope 空那行取两行较大的游标
UPDATE sys_sequence s
  JOIN (SELECT seq_name, MAX(next_value) mx FROM sys_sequence GROUP BY seq_name HAVING COUNT(*) > 1) d
    ON d.seq_name = s.seq_name
   SET s.next_value = GREATEST(s.next_value, d.mx)
 WHERE s.scope_kind IS NULL;
-- 2a. 删掉重名里的 CORE 行（12 行）
DELETE c FROM sys_sequence c
  JOIN sys_sequence k ON k.seq_name = c.seq_name AND k.id <> c.id AND k.scope_kind IS NULL
 WHERE c.scope_kind = 'CORE';
-- 2b. 只有 CORE 行的名字（3 个）改成 scope 空，代码才认得它
UPDATE sys_sequence SET scope_kind = NULL WHERE scope_kind = 'CORE';
COMMIT;

-- 3. 一个序列名一行
ALTER TABLE sys_sequence ADD UNIQUE KEY uk_sys_sequence_name (seq_name);

-- 4. 定时任务锁表：结构由 ShedLock 规定（V91__shedlock.sql 原样），空表
CREATE TABLE IF NOT EXISTS shedlock (
    name       VARCHAR(64)  NOT NULL COMMENT '锁名 = 任务名，与 @SchedulerLock(name) 一致',
    lock_until TIMESTAMP(3) NOT NULL COMMENT '锁持有到什么时候；到点后其他实例可抢',
    locked_at  TIMESTAMP(3) NOT NULL COMMENT '本次加锁时刻，排查时用来看是谁在跑',
    locked_by  VARCHAR(255) NOT NULL COMMENT '持锁实例标识（默认为主机名）',
    PRIMARY KEY (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '定时任务分布式锁（ShedLock 规定的表结构，勿改列名）';

SELECT COUNT(*) total, COUNT(DISTINCT seq_name) names, SUM(scope_kind IS NOT NULL) scoped,
       'sequence keyed' AS done FROM sys_sequence;
