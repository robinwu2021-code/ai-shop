-- 门店收藏改到通用收藏 mbr_favorite（TDD-会员营销通用能力-旧包拆分 §2.3）。
-- 一个人对一家店只有一条：V1 里 uk_user_store 建成了普通索引，挡不住连点两次。改成唯一键，与旧表 usr_store_favorite 一致。
-- 商品收藏的 store_no 为空，空值不参与唯一比较，不受影响；此前表里没有门店收藏，不会撞存量。
ALTER TABLE `mbr_favorite`
  DROP INDEX `uk_user_store`,
  ADD UNIQUE KEY `uk_user_store` (`user_no`, `store_no`);
