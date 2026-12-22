-- 先付桌车挂在桌上（TDD-餐饮先付后吃-整体开发 工作包 A）。列名、生成列与唯一键和行业库建表脚本
-- deploy/ume/food-tables/01-n_industry-create.sql 一致。open_table_no 由数据库算，代码不写：
-- 没关的先付桌车才有值，同一张桌只能有一辆。原有的车桌号为空，不参与唯一。
ALTER TABLE fnb_check_cart
  ADD COLUMN table_no VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL
    COMMENT '桌台编号；只有能用共用桌车的先付会话建车时才填，其余为空',
  ADD COLUMN open_table_no VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin
    GENERATED ALWAYS AS (IF(status IN ('OPEN','SUBMITTING') AND deleted = 0 AND check_no IS NULL
      AND fulfillment = 'DINE_IN' AND order_source = 'QR', table_no, NULL)) VIRTUAL
    COMMENT '自动算出，不写入：先付桌码的车没下单时才有值，保证一张桌只有一辆',
  ADD UNIQUE KEY uk_check_cart_open_table (entity_no, store_no, open_table_no);
-- 顾客查自己的先付单
CREATE INDEX idx_fnb_batch_buyer ON fnb_order_batch(buyer_no, created_at, id);
