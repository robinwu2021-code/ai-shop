-- n_base：新建发号计数表 sys_number_range，并从 sys_sequence 搬入计数（TDD-号码生成换CosId 第 1 步）
--
-- 状态：草稿，未执行。须用户批准后执行；先备份 sys_sequence。可重复执行（计数只会变大）。
-- 何时跑：**换新包之前**。没有这张表，新包一取号就报错；表里没有计数，会从 1 重新发，可能与当天已发的号重复。
-- 旧包不认识这张表，先跑不影响旧包。只读 sys_sequence，不改它。
--
-- 回滚应用：直接换回旧包，旧包接着用 sys_sequence。两边隔着 10 万个号，旧包追上之前不会重号。
-- 回退本脚本：确认新包没有在跑后 DROP TABLE n_base.sys_number_range;

USE `n_base`;

CREATE TABLE IF NOT EXISTS sys_number_range
(
    range_key  VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '计数键：shop/<前缀或名字>，如 shop/OD、shop/store_login_code',
    next_value BIGINT       NOT NULL COMMENT '下一个要发的值，只增不减',
    sealed     BOOLEAN      NOT NULL DEFAULT FALSE COMMENT '是否封存（CosId 周期计数用，本系统恒为 0）',
    PRIMARY KEY (range_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '发号计数：一个前缀或名字一行';

-- 旧表是「已发出的最大值」，新表是「下一个要发的值」，所以加 1；单据号再留 10 万间隔。
INSERT INTO sys_number_range (range_key, next_value)
SELECT CONCAT('shop/', SUBSTRING(seq_name, 5)), next_value + 1 + 100000
FROM sys_sequence WHERE REGEXP_LIKE(seq_name, '^doc:[A-Z]{1,3}$', 'c')
ON DUPLICATE KEY UPDATE next_value = GREATEST(sys_number_range.next_value, VALUES(next_value));

-- 门店代码不留间隔：撞上时唯一索引拒绝，发码处会自动取下一个。
INSERT INTO sys_number_range (range_key, next_value)
SELECT CONCAT('shop/', seq_name), next_value + 1
FROM sys_sequence WHERE seq_name = 'store_login_code'
ON DUPLICATE KEY UPDATE next_value = GREATEST(sys_number_range.next_value, VALUES(next_value));

-- 核对：missing 与 behind 都应为 0。missing = 旧表有而新表没有；behind = 新表没有领先旧表。
SELECT COUNT(*) AS counters,
       SUM(r.range_key IS NULL) AS missing,
       SUM(r.next_value <= s.next_value) AS behind
FROM sys_sequence s
LEFT JOIN sys_number_range r
  ON r.range_key = CONCAT('shop/', IF(s.seq_name = 'store_login_code', s.seq_name, SUBSTRING(s.seq_name, 5))) COLLATE utf8mb4_bin
WHERE REGEXP_LIKE(s.seq_name, '^doc:[A-Z]{1,3}$', 'c') OR s.seq_name = 'store_login_code';
