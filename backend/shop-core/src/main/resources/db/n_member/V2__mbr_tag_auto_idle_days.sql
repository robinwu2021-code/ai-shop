-- 自动打标签的沉睡条件（会员营销 功能-15，TDD-会员营销通用能力-会员接口，2026-12-22）：规则跟着标签走，一个标签一条。
ALTER TABLE mbr_tag ADD COLUMN `auto_idle_days` int DEFAULT NULL COMMENT '自动打标签：满多少天没来就打上，来了就去掉；空 = 不自动' AFTER merged_into;
