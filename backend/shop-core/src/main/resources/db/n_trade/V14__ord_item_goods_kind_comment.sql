-- 订单行的商品种类：注释与代码的五种取值对齐（TDD-付清后按商品种类交接 §5.1）。
-- 只改取值说明，不改列的类型，不动数据。
ALTER TABLE `ord_item`
  MODIFY COLUMN `category_type` varchar(16) DEFAULT NULL COMMENT '商品种类（下单时的快照）：NORMAL 普通商品、FRESH 生鲜、SERVICE 服务、CARD 卡、VIRTUAL 虚拟商品；没有商品的行为空';
