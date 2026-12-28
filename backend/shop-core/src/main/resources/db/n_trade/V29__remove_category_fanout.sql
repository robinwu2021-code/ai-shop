-- 类目名称由收银快照按本页类目号读取，不再双向写商品与类目。
DROP TRIGGER IF EXISTS trg_category_insert;
DROP TRIGGER IF EXISTS trg_category_update;
DROP TRIGGER IF EXISTS trg_category_delete;
DROP TRIGGER IF EXISTS trg_goods_category_insert;
DROP TRIGGER IF EXISTS trg_goods_category_update;
ALTER TABLE prd_goods DROP INDEX idx_goods_category, DROP COLUMN category_name;
