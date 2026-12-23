-- 店内备注（TDD-线上单当面收款与备注取消 §2.3）：商家自己写给店里看的，不复用顾客的 remark。只加一列，不动数据。
ALTER TABLE `ord_store_order`
  ADD COLUMN `store_remark` varchar(255) DEFAULT NULL COMMENT '店内备注，商家填写，顾客看不到' AFTER `remark`;
