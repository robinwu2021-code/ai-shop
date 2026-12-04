-- 商城去掉内嵌进销存，只经独立库存服务（TDD-进销存独立服务与多业态 §2.36）。
-- 1) shop.inventory.enabled 已退役（配了会启动失败），运营端库存页改由「配了库存服务」门着：
--    属性 shop.inventory.console 由 InventoryConsoleSwitch 按形态折出来，与这些控制器上的 @ConditionalOnInventoryService 同一口径。
UPDATE sys_function_point SET gated_by='shop.inventory.console', updated_at=NOW()
 WHERE point_code IN (
   'OPS_INVENTORY',
   'OPS_INVENTORY__TAB_LEDGER',
   'OPS_INVENTORY__TAB_RECON',
   'OPS_INVENTORY__TAB_LINK_HEALTH',
   'OPS_INVENTORY__TAB_CREDENTIALS');

-- 2) 链条画像读的是内嵌进销存库（建账、首次进货、最近记账），服务上没有对应口径，整页撤掉。
DELETE FROM sys_role_point
 WHERE point_code = 'OPS_MERCHANT__TAB_CHAIN';

DELETE FROM sys_function_point
 WHERE point_code = 'OPS_MERCHANT__TAB_CHAIN'
    OR href = '/merchants?tab=chain';
