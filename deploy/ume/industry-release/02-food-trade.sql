-- Target the verified n_trade_v2 schema. First verify each source table is empty.
-- Carry the current mapper contract across without copying any records.
-- 不要整份执行：fnb_bundle、fnb_bundle_choice、fnb_bundle_group、fnb_modifier、fnb_modifier_component 不要建，见下面两处注释。
-- 不要执行下面 3 张：套餐、加料 2026-12-24 已并入商品表，代码不再用（TDD-餐饮F1商品并入prd §8）。
CREATE TABLE `fnb_bundle` LIKE `ai_shop_ume`.`fnb_bundle`;
CREATE TABLE `fnb_bundle_choice` LIKE `ai_shop_ume`.`fnb_bundle_choice`;
CREATE TABLE `fnb_bundle_group` LIKE `ai_shop_ume`.`fnb_bundle_group`;
CREATE TABLE `fnb_business_day` LIKE `ai_shop_ume`.`fnb_business_day`;
CREATE TABLE `fnb_business_share_plan` LIKE `ai_shop_ume`.`fnb_business_share_plan`;
CREATE TABLE `fnb_cart_delivery` LIKE `ai_shop_ume`.`fnb_cart_delivery`;
CREATE TABLE `fnb_channel_import_guard` LIKE `ai_shop_ume`.`fnb_channel_import_guard`;
CREATE TABLE `fnb_channel_order_source` LIKE `ai_shop_ume`.`fnb_channel_order_source`;
CREATE TABLE `fnb_channel_party` LIKE `ai_shop_ume`.`fnb_channel_party`;
CREATE TABLE `fnb_charge_intent` LIKE `ai_shop_ume`.`fnb_charge_intent`;
CREATE TABLE `fnb_check` LIKE `ai_shop_ume`.`fnb_check`;
CREATE TABLE `fnb_check_cart` LIKE `ai_shop_ume`.`fnb_check_cart`;
CREATE TABLE `fnb_check_cart_item` LIKE `ai_shop_ume`.`fnb_check_cart_item`;
CREATE TABLE `fnb_core_line_allocation` LIKE `ai_shop_ume`.`fnb_core_line_allocation`;
CREATE TABLE `fnb_core_order_binding` LIKE `ai_shop_ume`.`fnb_core_order_binding`;
CREATE TABLE `fnb_dish` LIKE `ai_shop_ume`.`fnb_dish`;
CREATE TABLE `fnb_dish_option_group` LIKE `ai_shop_ume`.`fnb_dish_option_group`;
CREATE TABLE `fnb_menu` LIKE `ai_shop_ume`.`fnb_menu`;
CREATE TABLE `fnb_menu_category` LIKE `ai_shop_ume`.`fnb_menu_category`;
CREATE TABLE `fnb_menu_channel_binding` LIKE `ai_shop_ume`.`fnb_menu_channel_binding`;
CREATE TABLE `fnb_menu_context` LIKE `ai_shop_ume`.`fnb_menu_context`;
CREATE TABLE `fnb_menu_exception` LIKE `ai_shop_ume`.`fnb_menu_exception`;
CREATE TABLE `fnb_menu_item` LIKE `ai_shop_ume`.`fnb_menu_item`;
CREATE TABLE `fnb_menu_item_option_group` LIKE `ai_shop_ume`.`fnb_menu_item_option_group`;
CREATE TABLE `fnb_menu_item_sku` LIKE `ai_shop_ume`.`fnb_menu_item_sku`;
CREATE TABLE `fnb_menu_schedule` LIKE `ai_shop_ume`.`fnb_menu_schedule`;
CREATE TABLE `fnb_menu_store` LIKE `ai_shop_ume`.`fnb_menu_store`;
-- 不要执行下面 2 张：套餐、加料 2026-12-24 已并入商品表，代码不再用（TDD-餐饮F1商品并入prd §8）。
CREATE TABLE `fnb_modifier` LIKE `ai_shop_ume`.`fnb_modifier`;
CREATE TABLE `fnb_modifier_component` LIKE `ai_shop_ume`.`fnb_modifier_component`;
CREATE TABLE `fnb_option_group` LIKE `ai_shop_ume`.`fnb_option_group`;
CREATE TABLE `fnb_option_group_item` LIKE `ai_shop_ume`.`fnb_option_group_item`;
CREATE TABLE `fnb_order_batch` LIKE `ai_shop_ume`.`fnb_order_batch`;
CREATE TABLE `fnb_order_component` LIKE `ai_shop_ume`.`fnb_order_component`;
CREATE TABLE `fnb_order_line` LIKE `ai_shop_ume`.`fnb_order_line`;
CREATE TABLE `fnb_order_modifier` LIKE `ai_shop_ume`.`fnb_order_modifier`;
CREATE TABLE `fnb_return` LIKE `ai_shop_ume`.`fnb_return`;
CREATE TABLE `fnb_return_amendment` LIKE `ai_shop_ume`.`fnb_return_amendment`;
CREATE TABLE `fnb_return_item` LIKE `ai_shop_ume`.`fnb_return_item`;
CREATE TABLE `fnb_sales_quota_claim` LIKE `ai_shop_ume`.`fnb_sales_quota_claim`;
CREATE TABLE `fnb_sales_restriction` LIKE `ai_shop_ume`.`fnb_sales_restriction`;
CREATE TABLE `fnb_seat` LIKE `ai_shop_ume`.`fnb_seat`;
CREATE TABLE `fnb_settlement` LIKE `ai_shop_ume`.`fnb_settlement`;
CREATE TABLE `fnb_settlement_item` LIKE `ai_shop_ume`.`fnb_settlement_item`;
CREATE TABLE `fnb_sku_station` LIKE `ai_shop_ume`.`fnb_sku_station`;
