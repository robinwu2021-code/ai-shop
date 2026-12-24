-- 会员带上范围（TDD-会员模型合并-范围会员并入 第一期）：现有的行都是「人与主体」的关系，标成 ENTITY。
-- 本脚本给本机库与测试建表用。线上 n_member 不走本迁移，等价脚本是
-- deploy/ume/v2-166-release/64-member-scope-expand.sql，要在发这一期代码之前执行。
ALTER TABLE mbr_member ADD COLUMN scope_type VARCHAR(16) NOT NULL DEFAULT 'ENTITY' COMMENT '会员范围类型：ENTITY 按主体 / BRAND 按品牌 / STORE 按门店';
ALTER TABLE mbr_member ADD COLUMN scope_no VARCHAR(64) NULL COMMENT '范围对象编号：主体号、品牌号或门店号，与 scope_type 对应';
UPDATE mbr_member SET scope_no = entity_no WHERE scope_no IS NULL;
