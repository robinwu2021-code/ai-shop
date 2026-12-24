-- 没退成的售后能标成不再处理（TDD-美业业绩归属与售后不再处理 §2）。只加一个可空列，不动现有数据；旧包不认识它，照跑。

SET NAMES utf8mb4;

ALTER TABLE `bty_service_aftersale`
  ADD COLUMN `close_reason` varchar(200) DEFAULT NULL COMMENT '没退成之后不再处理的原因，给申请人看；没批的原因看审批单' AFTER `failure_code`;
