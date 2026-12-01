# 审查 · Controller 层（2026-12-01）

> 统计见 [03-Controller](../03-Controller/README.md)；口径见 [整理策略](../00-整理策略.md) §5。范围：全仓 669 个 Controller，重点看 **Pocket 在用的 52 个**与商品/服务/菜品链路。

## 1 结论

- 全仓 ≤200 行的占 93%（622/669），Controller 层整体不胖；问题集中在少数「门面型」Controller 一个类挂多个资源。
- Pocket 在用的 52 个里：>200 行 9 个、跨 ≥3 个资源 24 个。
- 越层（Controller 直接注入 Mapper）5 个，都在运营端，不在 Pocket 路径上。

## 2 问题

| # | 问题 | 对象 | 依据 | 建议 |
|---|---|---|---|---|
| C1 | 一个 Controller 承载多个资源（规范 §七「按业务资源命名」） | `product.api.biz.BizGoodsController`（1112 行，30 个资源路径，Pocket 用 15 个端点）；`portal.biz.BizMerchantController`（1307 行，22 个资源）；`portal.biz.BizMemberController`（541 行，15 个资源） | 03-Controller「资源最多」表 | 随 P1 拆：商品、SKU 定价策略、规格库、平台类目、门店分类各一个 Controller；门面 `portal.biz.*` 按资源拆分，组合逻辑下沉 Service |
| C2 | 越层：Controller 直接用 Mapper | `OpsGrowthController`、`OpsStoreBasicsController`、`OpsBannedWordController`、`OpsCategoryPolicyController`、`OpsStoreStatsController` | 03-Controller「直接注入 Mapper」 | 改走本域 Service（运营端，不阻塞 Pocket） |
| C3 | 美业 Controller 用 `ObjectProvider<Service>` 延迟取服务 | `beauty.api.biz.*`（如 `BizAppointmentController`） | 方法级链路解析时发现 | 插件装配所致；保留，但每个请求 `getObject()` 取 bean 的写法统一到构造注入（插件启用时必有该 bean） |
| C4 | 接口粒度过细，迫使前端串行编排 | 美业建预约 5 步、现场开单 5 步、结账 4 步（见 [页面与API](页面与API.md) P8） | 专题 §2 | 增加组合命令端点（服务端编排与补偿），属方案 B2、B4 |
| C5 | Pocket 调用但服务端缺端点 | `PUT /biz/fnb/dishes/{}/sold-out`、`GET /biz/stores/{}/snapshots/dine-menu` 等 11 个 | [01-页面](../01-页面/README.md) | 餐饮两个随 F1/F2 定；其余逐个确认是改名还是下线 |
