# 审查 · Mapper 层（2026-12-01）

> 统计见 [05-Mapper](../05-Mapper/README.md)；目标对照 [target-mappers.tsv](../05-Mapper/target-mappers.tsv)。规则：一表一个实体 Mapper（MyBatis-Plus + 句柄标记）；手写 SQL 只用于跨表读；句柄库 = 设计库。

## 1 结论

- Mapper 571 个；无句柄标记、落主库的 195 个（34%），碰非设计表的 392 个（69%）。
- 句柄库 ≠ 设计库 30 个（方案 H1）：会员、营销活动、评价、归因 → `n_member`；物流、打印 → `n_service`；餐饮配置修订 → `n_industry`。
- 交易库 + 行业库 109 张设计表：已有实体 Mapper 50、待建 49、多个实体 Mapper 共表 6、在行业插件须移到基座 4。

## 2 问题

| # | 问题 | 对象 | 影响 | 建议（方案） |
|---|---|---|---|---|
| M1 | 行业插件直接映射交易库表（违反 L1） | 美业 `BeautyMappers` 里 `ord_appointment*` 的 Mapper（target-mappers 状态「在行业插件，移到基座」） | 美业预约全链路；Pocket B01–B24 | 移到基座 `TradeMappers.Appointment*Mapper`，插件经 `AppointmentPort`（T6、B2） |
| M2 | 句柄挂错库 | 30 个（`mappers.tsv` 目标列含「≠」） | `/biz/activities`、`/biz/coupons` 在 .81 报 10500；#63 收银下单失败同类 | 改绑句柄（H1） |
| M3 | 一表多实体 Mapper | `ord_order`、`ord_sub_order`、`ord_item` 各 2 个实体 Mapper；`ord_sub_order` 共被 11 个 Mapper 碰 | 写入口分散，状态迁移难收口 | 收为一个实体 Mapper，跨表读留 `TradeSqlMapper`（T1、T7） |
| M4 | 设计表缺实体 Mapper | `ord_payment`（现仅手写 SQL）、`ord_item_component`、`ord_fulfillment(_unit)`、`ord_execution`、`ord_visit*`、`rsv_*`、`chn_*`、`prd_bundle_*` 等 49 张 | 主干方案无法落地 | 按 README §3 目标类逐个建（T1–T6、P1、R5、R6） |
| M5 | 商品/服务/菜品链路里的非设计表 | `mch_resource*`、`mch_booking_*`、`mch_schedule_rule`（R5）；`ord_checkout_*`（R2c）；`ord_offline_record`、`ord_store_collection`（R3）；`ent_migration_*`、`pmt_coupon`（卡券迁移） | 在 .81 新库缺表 | 按缺表清单迁移（见 [数据库审查](数据库.md)） |
