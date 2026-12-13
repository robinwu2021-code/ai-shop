-- 门店代码登录（pocket 19 号方案 v2 §12.8；TDD-门店代码登录 §2 L-1）。
-- 生产 n_base 对应 deploy/ume/v2-166-release/35-store-login-code.sql（须用户批准）；那份另加 mch_device_binding 三列 ——
-- 设备绑门店表只在 n_base（n-base-four-domains/06-device-binding.sql）与测试设计库 V2 补充里，迁移链里没有它，所以这里不改。
ALTER TABLE mch_store
    ADD COLUMN login_code    CHAR(8)     DEFAULT NULL COMMENT '门店代码：yymm+4位序列号(1000-9999)，员工登录用；不变、不回收',
    ADD COLUMN login_code_at DATETIME(3) DEFAULT NULL COMMENT '门店代码发放时间';
ALTER TABLE mch_store ADD UNIQUE KEY uk_mch_store_login_code (login_code);

ALTER TABLE mch_login_log
    ADD COLUMN login_method   VARCHAR(24) DEFAULT NULL COMMENT '登录方式：PHONE_PASSWORD/EMAIL_PASSWORD/STORE_EMPLOYEE/PHONE_OTP/EMAIL_OTP',
    ADD COLUMN store_no       VARCHAR(32) DEFAULT NULL COMMENT '门店代码登录时的门店',
    ADD COLUMN mch_account_no VARCHAR(32) DEFAULT NULL COMMENT '识别到的员工',
    ADD COLUMN device_id      VARCHAR(64) DEFAULT NULL COMMENT '设备号';
CREATE INDEX idx_mch_login_store ON mch_login_log (store_no, at);

INSERT IGNORE INTO sys_sequence (seq_name, next_value) VALUES ('store_login_code', 0);

-- v3 门店型帐号（19 号方案 §15.2）：员工可以没有手机号和 Email，只用门店代码 + 员工编号 + 密码登录。
ALTER TABLE mch_account ADD COLUMN account_kind VARCHAR(12) NOT NULL DEFAULT 'CONTACT' COMMENT '帐号类型：CONTACT 有手机或Email / STORE_ONLY 只能门店代码登录';
ALTER TABLE mch_account ADD COLUMN pwd_change_required TINYINT NOT NULL DEFAULT 0 COMMENT '1=下次登录必须先改密码（临时密码）';
ALTER TABLE mch_account ADD COLUMN temp_pwd_expires_at DATETIME(3) DEFAULT NULL COMMENT '临时密码过期时间';
ALTER TABLE mch_account ADD COLUMN temp_pwd_issued_by VARCHAR(32) DEFAULT NULL COMMENT '临时密码由谁发的（mch_account_no）';
ALTER TABLE usr_account ADD COLUMN account_origin VARCHAR(12) NOT NULL DEFAULT 'USER' COMMENT '帐号来源：USER 本人注册 / STAFF 门店型员工由系统建立';
