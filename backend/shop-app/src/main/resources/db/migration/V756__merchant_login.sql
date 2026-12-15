-- 商家端独立登录（TDD-商家端独立登录与员工帐号 W1）：商家成员、收银 PIN、开店申请改认商家登录人 login_no。
-- 两张新表与会话、日志、票据、主体的新列在平台设计库（V2 补充 / retail-ddl/merchant-login-tables.sql），迁移链里没有那几张表，所以不在这里。
-- 生产 n_base 对应 deploy/ume/v2-166-release/38-merchant-login-schema.sql（须用户批准）。
ALTER TABLE mch_account ADD COLUMN login_no VARCHAR(32) DEFAULT NULL COMMENT '商家登录人（mch_login.login_no）：老板指全局登录人，员工指本主体登录人';
ALTER TABLE mch_account ADD UNIQUE KEY uk_mch_account_entity_login (entity_no, login_no);
CREATE INDEX idx_mch_account_login ON mch_account (login_no);
ALTER TABLE mch_pos_staff_pin ADD UNIQUE KEY uk_pos_staff_pin_actor (tenant_no, entity_no, store_no, subject_kind, actor_no);
ALTER TABLE mch_entity_apply ADD COLUMN applicant_login_no VARCHAR(32) DEFAULT NULL COMMENT '申请人的商家登录人号';
ALTER TABLE mch_entity_creation_request ADD COLUMN applicant_login_no VARCHAR(32) DEFAULT NULL COMMENT '申请人的商家登录人号';
