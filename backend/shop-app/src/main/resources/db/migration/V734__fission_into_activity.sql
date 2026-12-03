-- 裂变迁入统一活动（TDD-会员营销库收敛 P6-F）：裂变活动 = pmt_activity 一行（trigger_type = FISSION），
-- 邀请台账改存 pmt_invite。线上 n_member 不跑 Flyway，同样的变更见 deploy/ume/v2-166-release/28-member-fission-expand.sql。
-- 旧表 mkt_fission_campaign、mkt_fission_invite 不删、不迁数据（联调阶段）。
ALTER TABLE pmt_activity
    ADD COLUMN inviter_reward_count INT NULL COMMENT 'FISSION：邀请人得几份奖励',
    ADD COLUMN invitee_reward_count INT NULL COMMENT 'FISSION：被邀请人得几份奖励';

CREATE TABLE pmt_invite
(
    id                  BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
    tenant_no           VARCHAR(32)  NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
    invite_no           VARCHAR(32)  NULL COMMENT '邀请编号',
    activity_no         VARCHAR(64)  NOT NULL COMMENT '属于哪个活动（pmt_activity.activity_no）',
    activity_version_no INT          NULL COMMENT '按活动的哪一版规则算',
    inviter_user_no     VARCHAR(64)  NOT NULL COMMENT '邀请人',
    invitee_user_no     VARCHAR(64)  NOT NULL COMMENT '被邀请人',
    store_no            VARCHAR(64)  NULL COMMENT '在哪家门店发生',
    status              VARCHAR(10)  NOT NULL COMMENT '状态：INVITED 已邀请 / QUALIFIED 已达成 / REWARDED 已发奖励 / INVALID 无效',
    qualify_order_no    VARCHAR(64)  NULL COMMENT '使邀请达成的那一单（被邀请人首单）',
    qualified_at        DATETIME(3)  NULL COMMENT '达成时间',
    reward_type         VARCHAR(16)  NULL COMMENT '奖励类型：COUPON 券 / POINTS 积分',
    reward_ref          VARCHAR(64)  NULL COMMENT '发出的奖励的编号，如券模板号',
    rewarded_at         DATETIME(3)  NULL COMMENT '发奖励的时间',
    invalid_reason      VARCHAR(255) NULL COMMENT '判为无效的原因，如 NOT_NEW_USER 非新客',
    device_id           VARCHAR(64)  NULL COMMENT '被邀请人设备号，新客判定因子 DEVICE',
    phone_tail          VARCHAR(8)   NULL COMMENT '被邀请人手机号后四位，新客判定因子 PHONE',
    is_new_user         TINYINT      NOT NULL DEFAULT 1 COMMENT '是否新客：1 是 / 0 否（非新客照样落行、不发奖）',
    reward_error        VARCHAR(255) NULL COMMENT '发奖失败原因（券停用、预算耗尽）',
    created_at          DATETIME     NOT NULL COMMENT '创建时间',
    created_by          VARCHAR(64)  NULL COMMENT '创建人',
    updated_at          DATETIME     NOT NULL COMMENT '更新时间',
    updated_by          VARCHAR(64)  NULL COMMENT '更新人',
    version             BIGINT       NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    deleted             TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常 / 1 已删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_pmt_invite_invitee (tenant_no, activity_no, invitee_user_no),
    KEY idx_pmt_invite_inviter (activity_no, inviter_user_no),
    KEY idx_pmt_invite_invitee_user (invitee_user_no)
) COMMENT ='裂变邀请：谁邀请了谁、是否达成、奖励发了没有';
