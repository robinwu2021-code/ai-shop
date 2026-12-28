-- 后付点菜单由 IndustryOrderServiceImpl 从已锁定的建单意图写入原幂等键。
-- 必须先停旧版建单请求并排空事务。V28 已回填存量订单，此处不重写历史数据。
DROP TRIGGER IF EXISTS trg_order_batch_insert;
