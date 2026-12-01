# 代码与 .81 库对账：模块 → 句柄 → 表（2026-12-01）

> 起因：联调 .81 美业实例时查到的 10500，根因全是同一类 —— 代码按旧单库读表，而 .81 主库是新设计库 `n_platform`。按交接文档建议一次列清，不再按报错逐个修。
> 基线：`v2` @ `b0ad5ffac`（.81 运行 `0e8b10d9f`）。.61 表清单取自 2026-12-01 只读查询（`db61-tables-20261201.tsv`）。
> 进度（2026-12-01）：消息 → 服务库、审计/设置/审批 → 基础能力库已改（[TDD-通知与基础能力换句柄](../../../../docs/technical/TDD-通知与基础能力换句柄.md)），重跑后挂错句柄 141 → 128；`summary.tsv`/`detail.tsv` 为重跑后结果，下文 §三 数字为首轮。
> 关联：[交接-美业实例商户接口](../../../../docs/handoff/beauty81-merchant-endpoints-2026-11-30/README.md) · [11-29 整包 PREPARE 对齐清单](../代码与61库对齐清单.md) · [逐表对账](../数据库清单-逐表对账.tsv) · ADR-066

## 一、方法与边界

脚本 [`backend/scripts/module-db-reconcile.py`](../../../../backend/scripts/module-db-reconcile.py)，静态扫描 `backend/**/src/main` 与美业插件（不含餐饮，.81 不含餐饮）：

1. **Mapper**：按继承的标记接口与所在包定句柄，规则与 `MybatisPlusConfig`、`ModuleMapperScanConfig`、`PayDataSourceConfig`、`BeautyPersistenceConfiguration` 的 `@MapperScan` 一致
   （`PlatformTableMapper`→platform、`TradeTableMapper`/`TradeSqlMapper`→trade、`ProductTableMapper`→product、`MemberMarketingTableMapper`→会员营销、`CommonTableMapper`→common、`IndustryTableMapper`→industry、`PayMerchantTableMapper`→支付商户；
   其余 `BaseMapper` 与 `@Mapper` → 主库）。表取实体 `@TableName` 与 Mapper 注解里的 SQL。
2. **JdbcTemplate / DataSource**：按文件里 `@Qualifier` 点名的句柄；没点名即主库。表取 SQL 字面量里 `FROM/JOIN/INTO/UPDATE/TABLE/EXISTS` 之后、且在 .61 或逐表对账里登记过的名字。
3. 句柄按 .81 实际配置映射到库，核对 .61 该库有没有这张表；没有时看 .61 其他新库有没有、逐表对账里的设计归属。

**结论分类**：`OK`（所连库有）· `挂错句柄`（所连库没有、别的新库有 —— 改绑句柄即可）· `旧表·按设计改模型`（非设计表，新设计里并入/改名/退役，要改代码用新表）。本次没有「设计表新库未建」「未登记」两类。

**边界（会有误报或漏报）**：
- 运行时改写 SQL 的不认：预约读表 `BookingReadTables` 把 `mch_resource` 等改写到 `n_trade_full.rsv_*`（`merchant.booking` 的旧表/挂错多数是这类，实测已通）。
- .81 上不运行的模块照样列出：独立部署下的内嵌支付（`pay.*`，`shop.pay.deployment=standalone`）、商城下单（`commerce.mall` 关闭）、作业（`job.store`）、报表（`report`）。它们的数字大，但不影响 .81 联调。
- 拼接出来的表名、同文件多句柄只按文件粗分；`inventory.domain` 的 `JdbcTemplate` 走自己的 `inv` 数据源，标成主库是误判。
- 只核对「表在不在」，不核对列（11-29 的整包 PREPARE 清单有缺列明细）。

## 二、.81 拓扑

| 句柄 | 库 | 依据 |
|---|---|---|
| 主库、platform、print | `n_platform` | `spring.datasource`；platform、print 未绑定即主库 |
| trade、product | `n_trade_full` | `trade61`，`run.sh` 覆盖为 `n_trade_full` |
| common、foundation | `n_common` | `common61` |
| invoice、notification | `n_service` | `service61` |
| industry | `n_industry` | `industry81` |
| 会员营销 | `n_member` | `member81` |
| 支付、支付商户 | `nearpay_prod` | 未绑定即支付数据源 |
| 库存、密钥 | `n_inventory`、`n_secret` | 各自数据源 |

**注意**：`n_report`、`n_job`、`n_mall`、`n_settle`、`n_pay` 在 .81 没有对应句柄；用到这些库的模块即使改绑也要先加句柄或数据源。

## 三、挂错句柄：表在别的新库，改绑即可（141 处，按目标库）

| 目标库 | 模块（现在的句柄） | 表 | 联调影响 |
|---|---|---|---|
| `n_member` | `promotion`（主库） | pmt_activity、pmt_activity_scope、pmt_activity_version、pmt_enrollment、pmt_preset_template、pmt_quota、pmt_reservation、pmt_brand_cost_rule、pmt_brand_cost_source | **`/biz/activities` 10500** |
| `n_member` | `member`、`portal`（主库） | mbr_member、mbr_member_source、mbr_store_profile、mbr_guest_registration、mbr_level_rule、mbr_member_tag、mbr_tag、mbr_segment、mbr_reach_task、mbr_brand_audience_snapshot | 会员相关页 |
| `n_member` | `product`（主库） | rvw_review、rvw_review_like、rvw_appeal | 评价 |
| `n_member` | `marketing`、`merchantbridge`、`paybridge`（主库） | mkt_attribution、mkt_attribution_rule、pmt_brand_cost_source、pmt_activity_scope | |
| `n_service` | `message`（主库） | notify_message、notify_template、notify_channel、notify_push_task、notify_push_token、notify_scene_channel、notify_subscribe、mch_notify_pref、mch_notify_recipient、sys_notify_log | **`/biz/message/unread-count` 10500** |
| `n_service` | `printing`（print=主库） | prn_job、prn_printer、prn_attempt、prn_batch、prn_request、prn_route_catalog、prn_scene_policy、prn_template_catalog | 打印 |
| `n_service` | `risk`、`fulfillment`/`logistics`、`community`/`platform`（主库） | risk_*、lgs_carrier、lgs_waybill、lgs_waybill_node、geo_place、geo_poi_cache | 风控、物流、地址 |
| `n_common` | `platform`（主库） | **sys_audit_log**、sys_approval、sys_setting | **审计全部写丢**；轻量审批、设置 |
| `n_common` | `invbridge`（主库） | sys_outbox | |
| `n_trade_full` | `trade.order`、`trade.service`、`trade.mapper`、`platform`、`promotion`、`paybridge`（主库） | ord_order、ord_sub_order、ord_item、ord_after_sale、ord_after_sale_item、ord_refund_obligation | **订单状态流转、退款、售后会 10500**（`StatusCasMapper`、`RefundLedgerMapper`、`RefundObligationMapper`、`AfterSaleSlotMapper` 等是不带标记的 `@Mapper`，收在主库工厂；尚未联调到）。**⚠️ 不能单独改绑**：属 [TDD-零售域对齐门店交易库](../../../../docs/technical/TDD-零售域对齐门店交易库.md) S4、簇乙「专用分支逐子模块对齐新表、全部完成后一次绑定」（用户 2026-11-26），新表还有 D3 缺列（`ord_refund_obligation.input_hash`） |
| `n_trade_full` | `beauty`（主库模板） | ord_appointment、ord_appointment_command、ord_appointment_revision | 美业预约操作 Mapper 的 SQL |
| `n_mall` | `commerce.persistence`、`commercebridge`、`merchant.plan` | mall_order、mall_payment_ref、mall_refund 等 11 张 | 商城下单（.81 未开） |
| `n_report`、`n_job`、`n_settle`、`n_pay` | `report`、`job.store`、`pay.*` | rpt_*、job_*、pts_*、pay_checkout_session 等 | .81 不运行；且无句柄 |

另：`merchant.booking` 的 trade 句柄引用 `mch_personnel` 等平台表、`trade.mapper` 的 `mkt_coupon` 在 `n_platform` —— 前者由 `BookingReadTables` 跨库改写（误报），后者是 `05` 在主库建的兼容表、却挂在交易句柄上（`LegacyCouponCheckoutMapper`）。

## 四、旧表：要按新设计改代码（428 处）

集中在内嵌支付（`pay.mapper` 77、`pay.storedvalue` 等，.81 不运行）、交易（`trade.mapper` 64、`trade.order` 27）、营销（`promotion` 28、`marketing` 15）、`inventory.domain`。
营销的去向举例（逐表对账「拆库清单去向」）：`mkt_campaign`、`mkt_fission_campaign` → 并入 `pmt_activity`（活动类型）；`mkt_group_buy` → `pmt_group`；`mkt_content_slot` → 门店交易库 `prd_topic`；`mkt_coupon_issue` 退役；
`pmt_activity_goods/rule/audience` → 并入 `pmt_activity_scope/version`。逐表见 `detail.tsv`（`结论=旧表·按设计改模型`，「设计去向」列）。

## 五、按模块汇总

| 模块 | 句柄 | 表 | 挂错句柄 | 旧表·按设计改模型 | OK |
|---|---|---|---|---|---|
| `pay.mapper` | main,memberMarketing,pay,payMerchant | 139 | 7 | 77 | 55 |
| `trade.mapper` | main,trade | 74 | 4 | 64 | 6 |
| `promotion` | main,trade | 41 | 12 | 28 | 1 |
| `inventory.domain` | inventory,main | 51 | 5 | 31 | 15 |
| `trade.order` | main,trade | 33 | 6 | 27 | 0 |
| `pay.storedvalue` | main | 32 | 5 | 27 | 0 |
| `printing` | main,print | 23 | 8 | 15 | 0 |
| `paybridge` | main,trade | 26 | 3 | 18 | 5 |
| `merchant.booking` | main,trade | 20 | 6 | 14 | 0 |
| `commerce.persistence` | commerce | 43 | 11 | 8 | 24 |
| `marketing` | main,trade | 18 | 2 | 15 | 1 |
| `member` | main | 17 | 10 | 7 | 0 |
| `platform` | common,main,platform | 22 | 7 | 7 | 8 |
| `message` | main | 13 | 10 | 3 | 0 |
| `report` | main | 10 | 5 | 5 | 0 |
| `commercebridge` | main | 15 | 7 | 2 | 6 |
| `fulfillment` | main,trade | 8 | 3 | 5 | 0 |
| `logistics` | main | 8 | 3 | 5 | 0 |
| `product` | main,memberMarketing,product | 27 | 3 | 5 | 19 |
| `invoice` | invoice,main | 21 | 0 | 7 | 14 |
| `merchant.plan` | main | 17 | 1 | 5 | 11 |
| `user` | main,platform | 11 | 0 | 6 | 5 |
| `invbridge` | common,main | 6 | 1 | 4 | 1 |
| `merchant.funds` | main | 5 | 0 | 5 | 0 |
| `merchant.mapper` | main,platform,trade | 20 | 0 | 5 | 15 |
| `merchantbridge` | main,pay,platform | 20 | 2 | 3 | 15 |
| `beauty` | industry,main,trade | 20 | 4 | 0 | 16 |
| `content` | main | 4 | 0 | 4 | 0 |
| `risk` | main | 4 | 4 | 0 | 0 |
| `trade.service` | main | 4 | 3 | 1 | 0 |
| `community` | main,trade | 4 | 1 | 2 | 1 |
| `job.store` | main | 3 | 3 | 0 | 0 |
| `pay.service` | main | 3 | 1 | 2 | 0 |
| `portal` | main,memberMarketing | 4 | 3 | 0 | 1 |
| `` | main | 5 | 0 | 2 | 3 |
| `media` | main | 2 | 0 | 2 | 0 |
| `merchant.approval` | main,platform | 4 | 0 | 2 | 2 |
| `merchant.paymerchant` | main | 2 | 0 | 2 | 0 |
| `merchant.service` | platform | 14 | 0 | 2 | 12 |
| `pay.acquiring` | main | 2 | 1 | 1 | 0 |
| `approval` | main | 2 | 0 | 1 | 1 |
| `config` | main,pay | 2 | 0 | 1 | 1 |
| `job` | main | 1 | 0 | 1 | 0 |
| `link` | main | 1 | 0 | 1 | 0 |
| `merchant.brand` | main | 10 | 0 | 1 | 9 |
| `merchant.dictionary` | main | 1 | 0 | 1 | 0 |
| `merchant.paysync` | main | 3 | 0 | 1 | 2 |
| `merchant.violation` | main | 1 | 0 | 1 | 0 |
| `trade.port` | main,trade | 10 | 0 | 1 | 9 |
| `trade.stock` | trade | 1 | 0 | 1 | 0 |
| `auth` | main | 2 | 0 | 0 | 2 |
| `event` | common | 1 | 0 | 0 | 1 |
| `gateway` | common | 3 | 0 | 0 | 3 |
| `idem` | main | 2 | 0 | 0 | 2 |
| `merchant.organization` | main | 4 | 0 | 0 | 4 |
| `merchant.port` | platform | 9 | 0 | 0 | 9 |
| `pay.channel` | common | 1 | 0 | 0 | 1 |
| `payclient` | main | 1 | 0 | 0 | 1 |
| `secret.store` | secret | 7 | 0 | 0 | 7 |


## 六、建议的修复顺序（按对 .81 联调与正确性的影响）

1. **改绑即可、影响大**：`message` → 服务库（修 `unread-count`）；`platform` 的审计、审批、设置 → 基础能力库（审计不再丢）。已按 [TDD-通知与基础能力换句柄](../../../../docs/technical/TDD-通知与基础能力换句柄.md) 实施。
   **更正**：`trade.order` 等读订单表的不能单独改绑 —— 它们是交易库迁移簇乙的一部分，按 TDD-零售域对齐门店交易库在专用分支上与簇内其余子模块一起切（含 §2.6 DDL 缺陷先修）；本表只用来标出范围。
   做法统一：Mapper 加对应标记接口（或在 `ModuleMapperScanConfig` 按包收），`JdbcTemplate` 改点名模块句柄；同时核对涉及的事务点名（`ModuleTxManagerConventionTest`，美业预约命令三处已失败）。
2. **营销**：`promotion` 现有设计表（9 张在 `n_member`）先改绑；其余 28 张旧表与 `mkt_campaign` 老模型按 [TDD-活动与营销活动的合并](../../../../docs/technical/design/TDD-活动与营销活动的合并.md) 收口（C 端限时价、详情仍走老模型）。
3. **会员、评价、打印、风控、物流**：改绑到 `n_member`、`n_service`。
4. **.81 不运行的**（内嵌支付、商城下单、报表、作业）：按各自部署形态单独排期；需要的先给 `n_report`、`n_job`、`n_mall` 等加句柄。

## 七、重跑

```bash
# 在 .61 只读导出表清单（schema、table、type、rows，制表符分隔），再：
python3 backend/scripts/module-db-reconcile.py . <db61-tables.tsv> deploy/ume/v2-166-release/代码与81库对账
```
