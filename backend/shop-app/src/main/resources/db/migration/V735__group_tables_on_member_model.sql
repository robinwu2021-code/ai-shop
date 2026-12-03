-- 补建 pmt_group、pmt_group_member（TDD-会员营销库收敛 P6-C1 的漏项）。
-- P6-C1 把拼团实体改名到这两张表时，只在测试库结构文件里手工改了表名，没有迁移；V733 又删了旧表 mkt_group_*，
-- 于是按迁移重新生成测试库结构时这两张表会消失。列与旧表（V1 + V336 + V365）一致。
-- 线上 n_member 由 deploy/ume/v2-166-release/18-member-group-expand.sql 建，本迁移只服务主库与测试库。
CREATE TABLE IF NOT EXISTS pmt_group
(
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    group_no           VARCHAR(64)  NOT NULL,
    goods_no           VARCHAR(64)  NOT NULL,
    sku_no             VARCHAR(64)  DEFAULT NULL,
    entity_no          VARCHAR(64)  NOT NULL,
    title              VARCHAR(255) DEFAULT NULL,
    cover              VARCHAR(512) DEFAULT NULL,
    group_price_minor  BIGINT       NOT NULL,
    origin_price_minor BIGINT       NOT NULL DEFAULT 0,
    min_count          INT          NOT NULL DEFAULT 2,
    joined_count       INT          NOT NULL DEFAULT 0,
    status             VARCHAR(16)  NOT NULL DEFAULT 'OPEN',
    end_at             BIGINT       NOT NULL,
    tenant_no          VARCHAR(32)  NOT NULL DEFAULT 'MAIN',
    created_at         DATETIME     NOT NULL,
    created_by         VARCHAR(64)  DEFAULT NULL,
    updated_at         DATETIME     NOT NULL,
    updated_by         VARCHAR(64)  DEFAULT NULL,
    version            BIGINT       NOT NULL DEFAULT 0,
    deleted            TINYINT      NOT NULL DEFAULT 0,
    pickup_no          VARCHAR(64)  DEFAULT NULL,
    initiator_user_no  VARCHAR(64)  DEFAULT NULL,
    activity_no        VARCHAR(64)  DEFAULT NULL,
    notified_at        BIGINT       DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_group_no (group_no)
) COMMENT ='团：一次开团的实例';

CREATE TABLE IF NOT EXISTS pmt_group_member
(
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    group_no     VARCHAR(64) NOT NULL,
    user_no      VARCHAR(64) NOT NULL,
    nickname     VARCHAR(64) DEFAULT NULL,
    joined_at    BIGINT      NOT NULL,
    tenant_no    VARCHAR(32) NOT NULL DEFAULT 'MAIN',
    created_at   DATETIME    NOT NULL,
    created_by   VARCHAR(64) DEFAULT NULL,
    updated_at   DATETIME    NOT NULL,
    updated_by   VARCHAR(64) DEFAULT NULL,
    version      BIGINT      NOT NULL DEFAULT 0,
    deleted      TINYINT     NOT NULL DEFAULT 0,
    sub_order_no VARCHAR(64) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_group_user (group_no, user_no),
    UNIQUE KEY uk_group_member_sub (sub_order_no)
) COMMENT ='团成员';
