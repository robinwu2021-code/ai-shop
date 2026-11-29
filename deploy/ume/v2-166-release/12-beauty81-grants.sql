-- 12：美业测试实例（192.168.3.81）的库账号与授权（用户 2026-11-29「部署到 192.168.3.81」「授权所有需要的库」）。
-- 账号：shop80_retail_45f2@192.168.3.81，口令摘要在库内照 @192.168.3.80 复制（SHOW CREATE USER 直接执行，口令不出库）。
-- 授权：与 @192.168.3.80 相同，另加 n_industry、n_member 的增删改查（美业接待、工单、门店策略在行业库，会员在会员库）。
-- 回退：DROP USER 'shop80_retail_45f2'@'192.168.3.81';
GRANT SELECT, INSERT, UPDATE, DELETE ON `n_common`.* TO `shop80_retail_45f2`@`192.168.3.81`;
GRANT SELECT, INSERT, UPDATE, DELETE ON `n_inventory`.* TO `shop80_retail_45f2`@`192.168.3.81`;
GRANT SELECT, INSERT, UPDATE, DELETE ON `n_platform`.* TO `shop80_retail_45f2`@`192.168.3.81`;
GRANT SELECT ON `n_secret`.* TO `shop80_retail_45f2`@`192.168.3.81`;
GRANT SELECT, INSERT, UPDATE, DELETE ON `n_service`.* TO `shop80_retail_45f2`@`192.168.3.81`;
GRANT SELECT, INSERT, UPDATE, DELETE ON `n_trade_v2`.* TO `shop80_retail_45f2`@`192.168.3.81`;
GRANT INSERT, UPDATE ON `n_secret`.`sec_master_key` TO `shop80_retail_45f2`@`192.168.3.81`;
GRANT SELECT ON `nearpay_prod`.`pay_channel_product_market` TO `shop80_retail_45f2`@`192.168.3.81`;
GRANT SELECT ON `nearpay_prod`.`pay_channel_product` TO `shop80_retail_45f2`@`192.168.3.81`;
GRANT SELECT ON `nearpay_prod`.`sys_market` TO `shop80_retail_45f2`@`192.168.3.81`;
GRANT SELECT, INSERT, UPDATE, DELETE ON `n_industry`.* TO `shop80_retail_45f2`@`192.168.3.81`;
GRANT SELECT, INSERT, UPDATE, DELETE ON `n_member`.* TO `shop80_retail_45f2`@`192.168.3.81`;
