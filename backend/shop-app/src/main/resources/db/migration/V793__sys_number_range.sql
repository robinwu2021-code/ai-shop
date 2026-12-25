-- 发号引擎换 CosId（TDD-号码生成换CosId）：新计数表，列由 CosId 规定，所以没有公共列。
-- n_base 部署不走本迁移，跑 deploy/ume/n-base-four-domains/30-number-range.sql。
CREATE TABLE sys_number_range
(
    range_key  VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '计数键：shop/<前缀或名字>，如 shop/OD、shop/store_login_code',
    next_value BIGINT       NOT NULL COMMENT '下一个要发的值，只增不减',
    sealed     BOOLEAN      NOT NULL DEFAULT FALSE COMMENT '是否封存（CosId 周期计数用，本系统恒为 0）',
    PRIMARY KEY (range_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '发号计数：一个前缀或名字一行';

-- 旧表存的是「已发出的最大值」，这里是「下一个要发的值」，所以加 1；
-- 另留 10 万间隔：新旧版本并存或回滚时，旧版本接着用旧表也不会追上新版本已发的号。
INSERT INTO sys_number_range (range_key, next_value)
SELECT CONCAT('shop/', SUBSTRING(seq_name, 5)), next_value + 1 + 100000
FROM sys_sequence WHERE REGEXP_LIKE(seq_name, '^doc:[A-Z]{1,3}$', 'c');

-- 门店代码不留间隔：撞上时唯一索引拒绝，发码处会自动取下一个。
INSERT INTO sys_number_range (range_key, next_value)
SELECT CONCAT('shop/', seq_name), next_value + 1
FROM sys_sequence WHERE seq_name = 'store_login_code';
