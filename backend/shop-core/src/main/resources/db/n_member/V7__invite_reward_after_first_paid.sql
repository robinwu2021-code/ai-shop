-- 邀请奖改为好友首单付清满期限再发（代码-12，TDD-会员营销通用能力-归因邀请与迁表 §2.2）。
-- reward_on 默认 REGISTER：已有的行，以及换包期间旧程序写进来的行，奖励都在登记时发过，新任务不会再碰它们。
ALTER TABLE `pmt_invite`
  MODIFY COLUMN `status` varchar(10) DEFAULT NULL COMMENT '状态：INVITED 已邀请 / QUALIFIED 首单已付清待发奖 / REWARDED 已发奖励 / INVALID 无效',
  ADD COLUMN `reward_on` varchar(10) NOT NULL DEFAULT 'REGISTER' COMMENT '发奖时机：REGISTER 好友登记时已发（旧数据，不再补发）/ FIRST_PAID 好友首单付清满期限后发',
  ADD COLUMN `first_paid_order_no` varchar(64) DEFAULT NULL COMMENT '好友付清时间最早的门店订单号',
  ADD COLUMN `first_paid_at` datetime(3) DEFAULT NULL COMMENT '那张单的付清时间（UTC），发奖期限从这里算',
  ADD COLUMN `reward_retry_at` datetime(3) DEFAULT NULL COMMENT '发奖失败后下一次重试的时间（UTC），没失败过为空',
  ADD KEY `idx_pmt_invite_reward_due` (`reward_on`, `status`, `first_paid_at`);
