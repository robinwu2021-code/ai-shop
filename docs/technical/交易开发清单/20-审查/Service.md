# 审查 · Service 层（2026-12-01）

> 统计见 [04-Service](../04-Service/README.md)；规范：单类 ≤200 行、单方法 ≤50 行（[TDD-订单状态机](../../TDD-订单状态机.md)）。

## 1 结论

- 入口可达的服务层类 1381 个：≤200 行 941、200–1000 行 403、>1000 行 37。**超规的 440 个（32%）**，是各层里问题最集中的一层。
- 商品/服务/菜品专题的方法级链路经过 175 个类，其中 72 个 >200 行；最重的几个都在 Pocket 主路径上。

## 2 问题

| # | 问题 | 对象（行数） | 在 Pocket 哪条路径上 | 建议（方案） |
|---|---|---|---|---|
| S1 | 超大服务类 | `OrderServiceImpl`（5802）、`MerchantGoodsServiceImpl`（4352）、`MerchantPortImpl`（2204）、`CheckoutServiceImpl`（2047）、`AfterSaleServiceImpl`（2038） | 商品全部读写、收银下单、美业结账 | 按能力拆（T8，随 T0/T1/T4/P1 一起做）；商品拆为商品读写、SKU 定价、上下架、门店价、审核提交 |
| S2 | 美业编排类过大 | `ServiceSubmissionServiceImpl`（1606）、`ServiceSourceObservation`（1032）、`WorkOrderCoordinator`（949）、`WorkOrderBillServiceImpl`（897） | B05 结账、B04 签到开工单 | 结账改走统一报价 → 开单 → 收款后，这几类大部分逻辑退出（B4、T5） |
| S3 | 读模型由「列表 + 逐条详情」拼成，服务端没有聚合读 | 预约列表与详情（`AppointmentServiceImpl`、`AppointmentPersistence`） | P1（N+1 的服务端根源） | 预约列表查询一次带出明细（同库 JOIN 或批量 IN），B2 |
| S4 | 全量读接口：商品列表一次返回整店、无增量 | `GoodsServiceImpl`（1019）、`JdbcCatalogRepository`（999） | 零售整店目录 L | 增加 `since` 增量与「写后返回变更行」，P1 |
| S5 | 跨域直连：服务直接用别域 Mapper | 见 [Mapper 审查](Mapper.md) M2（句柄与库不符的 30 个多由此而来） | 收银下单 10500（#63：`CampaignPortImpl` 读主库 `mkt_campaign`） | 走端口并改绑句柄（H1） |
