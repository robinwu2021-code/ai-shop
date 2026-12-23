-- 随服务单买的商品（TDD-美业随单买商品 §2）。只加一个可空列，不动现有数据；旧包不认识它，照跑。

SET NAMES utf8mb4;

ALTER TABLE `bty_work_order`
  ADD COLUMN `goods` json DEFAULT NULL COMMENT '随单买的商品：[{lineRef 订单行标识, skuNo, quantity}]；没有为空。名称、价格、库存都看零售';
