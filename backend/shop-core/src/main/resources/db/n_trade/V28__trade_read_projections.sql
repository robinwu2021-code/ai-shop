-- 原单、建单意图先于点菜单、退款写入。保留原单的归属，缺失原单不授予任何门店可见性。
ALTER TABLE ord_store_order
  ADD COLUMN dine_idem_key varchar(128) COLLATE utf8mb4_bin NULL COMMENT '后付点菜单的建单幂等键',
  ADD INDEX idx_order_store_paid (tenant_no, store_no, admission_kind, paid_at);
ALTER TABLE ord_item ADD INDEX idx_item_batch_order (source_batch_no, store_order_no);
ALTER TABLE ord_refund_obligation
  ADD COLUMN entity_no varchar(32) COLLATE utf8mb4_bin NULL COMMENT '原门店订单所属主体编号',
  ADD COLUMN store_no varchar(32) COLLATE utf8mb4_bin NULL COMMENT '原门店订单所属门店编号',
  ADD INDEX idx_refund_store_time (tenant_no, entity_no, store_no, created_at);
ALTER TABLE prd_goods
  ADD COLUMN category_name varchar(64) NULL COMMENT '收银快照的有效平台类目名',
  ADD INDEX idx_goods_category (category_no);

-- 保持按商品号查询的左前缀，收银快照直接从二级索引取同市场 SKU。
ALTER TABLE prd_sku DROP INDEX idx_goods,
  ADD INDEX idx_goods (goods_no, market, tenant_no, sku_no, deleted, status, price, barcode, updated_at);

CREATE TRIGGER trg_order_batch_insert BEFORE INSERT ON ord_store_order FOR EACH ROW
SET NEW.dine_idem_key = IF(NEW.order_kind='DINE_BATCH',
    (SELECT c.idem_key FROM ord_create_intent c WHERE c.pay_no=NEW.pay_group_no), NULL);

CREATE TRIGGER trg_refund_scope_insert BEFORE INSERT ON ord_refund_obligation FOR EACH ROW
SET NEW.entity_no = (SELECT s.entity_no FROM ord_store_order s
                     WHERE s.tenant_no=NEW.tenant_no AND s.store_order_no=NEW.store_order_no),
    NEW.store_no = (SELECT s.store_no FROM ord_store_order s
                    WHERE s.tenant_no=NEW.tenant_no AND s.store_order_no=NEW.store_order_no);

-- 全局类目号唯一。换类目时锁住当前类目，避免旧快照覆盖并发改名。
CREATE TRIGGER trg_goods_category_insert BEFORE INSERT ON prd_goods FOR EACH ROW
SET NEW.category_name = (SELECT c.name FROM prd_category c
                         WHERE c.category_no=NEW.category_no AND c.deleted=0 FOR SHARE);

CREATE TRIGGER trg_goods_category_update BEFORE UPDATE ON prd_goods FOR EACH ROW
SET NEW.category_name = IF(NEW.category_no <=> OLD.category_no, NEW.category_name,
    (SELECT c.name FROM prd_category c WHERE c.category_no=NEW.category_no AND c.deleted=0 FOR SHARE));

CREATE TRIGGER trg_category_insert AFTER INSERT ON prd_category FOR EACH ROW
UPDATE prd_goods SET category_name=IF(NEW.deleted=0,NEW.name,NULL), updated_at=updated_at
WHERE category_no=NEW.category_no;

CREATE TRIGGER trg_category_update AFTER UPDATE ON prd_category FOR EACH ROW
UPDATE prd_goods SET category_name=IF(category_no=NEW.category_no AND NEW.deleted=0,NEW.name,NULL),
    updated_at=updated_at
WHERE category_no IN (OLD.category_no,NEW.category_no)
  AND (NOT (OLD.category_no <=> NEW.category_no) OR NOT (CAST(OLD.name AS BINARY) <=> CAST(NEW.name AS BINARY))
       OR NOT (OLD.deleted <=> NEW.deleted));

CREATE TRIGGER trg_category_delete AFTER DELETE ON prd_category FOR EACH ROW
UPDATE prd_goods SET category_name=NULL, updated_at=updated_at WHERE category_no=OLD.category_no;

-- 不改动历史游标和审计时间。
UPDATE ord_store_order s JOIN ord_create_intent c ON c.pay_no=s.pay_group_no
SET s.dine_idem_key=c.idem_key, s.updated_at=s.updated_at WHERE s.order_kind='DINE_BATCH';

UPDATE ord_refund_obligation o JOIN ord_store_order s
    ON s.tenant_no=o.tenant_no AND s.store_order_no=o.store_order_no
SET o.entity_no=s.entity_no, o.store_no=s.store_no, o.updated_at=o.updated_at;

UPDATE prd_goods g JOIN prd_category c ON c.category_no=g.category_no AND c.deleted=0
SET g.category_name=c.name, g.updated_at=g.updated_at;
