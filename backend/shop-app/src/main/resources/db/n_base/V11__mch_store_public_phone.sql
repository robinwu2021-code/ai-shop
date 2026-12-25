-- 门店的对外电话（TDD-门店对外电话）。库：n_base，MySQL 9，手工执行。
-- 先执行这份再换包：新包读 mch_store 时会带上这一列，没有列的话所有读门店的地方都会报错。旧包不认得它，先加没有影响。
-- 不从 contact_phone 带值：那是门店联系人的号码，可能是私人手机，由店主自己填。
ALTER TABLE mch_store
    ADD COLUMN public_phone VARCHAR(32) NULL COMMENT '对外电话，顾客看得到；店主自己填' AFTER contact_phone;
