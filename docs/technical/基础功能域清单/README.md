# 基础功能域清单：页面 → API → Controller → Service → Mapper → n_base 表

> 生成：`python3 backend/scripts/gen-base-chain.py`（`--check` 只比对；需要同级目录 `../pocket`）。除 `n_base实库表.tsv`（.61 导出）、[20-任务清单.md](20-任务清单.md)、[30-测试交接.md](30-测试交接.md) 外都是生成的，不手改。
> 口径同 [零售调用链](../交易开发清单/70-零售调用链/README.md) §1（追踪方法与局限）与 [整理策略](../交易开发清单/00-整理策略.md)（分层清单 + 关联键）；范围换成「链路触达 n_base 表」，页面取 Pocket 全部模块（含美业、餐饮）。

## 1 统计

| 层 | 数量 | 明细 |
|---|---:|---|
| n_base 表 | 107（.61 实库 107） | [00-n_base表.tsv](00-n_base表.tsv) |
| Pocket 页面（触达 n_base） | 143 | [01-页面.tsv](01-页面.tsv) |
| API（Pocket 调用且触达 n_base） | 109 | [02-API.tsv](02-API.tsv) |
| Controller 方法 | 110 | [03-Controller.tsv](03-Controller.tsv) |
| 服务方法 | 110 | [04-Service.tsv](04-Service.tsv) |
| Mapper 方法 | 72（链路行按种类：手写 60、旧 360） | [05-Mapper.tsv](05-Mapper.tsv) |
| 表（Pocket 链路触达） | 26 | [06-数据库.tsv](06-数据库.tsv) |
| 全部服务端端点（不限 Pocket） | 885（B端 439、运营端 286、其他 90、内部 67、公共 3） | [12-全部端点-表.tsv](12-全部端点-表.tsv) |
| 关联 | 页面→API 436 行；API→表 420 行 | [10-页面-API.tsv](10-页面-API.tsv)、[11-API-表.tsv](11-API-表.tsv)；按页面读 [10-关联.md](10-关联.md) |

**n_base 分组**：1.1 商户组织 39、1.2 账号、会话、协议 11、1.3 权限与功能目录 9、1.4 公共能力 18、1.5 暂住与过渡的其他领域 25、1.6 迁移备份表 5

**页面分组**：交班 4、会员 10、公共·开通 8、公共·激活 1、公共·登录 9、公共·系统 1、员工 7、商品 5、套餐与商城 3、库存 13、开票 2、报表 4、收银 12、美业 16、营销 5、订单与退款 11、连锁 1、门店 7、餐饮 21、首页 3

## 2 公共上下文：门店身份解析（每个 /biz 请求都经过，链路里不展开）

`BizIdentityResolverImpl` 在网关解析「谁、哪个主体、哪家店、什么权限」，读下列 n_base 表。改这些表会影响全部 B 端接口。另经 `StoreRoleGrants`、`storePermissionGrants` 读门店角色与权限码授权（`mch_grant`、`mch_role`、`mch_role_point`、`sys_function_point`），这两处经端口实现，下表追不到：

| 表 | 读它的 Mapper 方法 |
|---|---|
| `cmt_pickup_point` | `PickupPointMapper#selectList` |
| `mch_account` | `MchAccountMapper#selectList` |
| `mch_entity` | `MchEntityMapper#selectOne` |
| `mch_store` | `MchStoreMapper#selectList`；`MchStoreMapper#selectOne` |

## 3 被最多页面触达的 n_base 表

| 表 | 分组 | Pocket 页面数 | Pocket API 数 | 全部端点数 |
|---|---|---:|---:|---:|
| `mch_entity` | 1.1 商户组织 | 86 | 35 | 371 |
| `mch_store` | 1.1 商户组织 | 83 | 35 | 289 |
| `mch_account` | 1.1 商户组织 | 58 | 34 | 99 |
| `sys_audit_log` | 1.4 公共能力 | 52 | 38 | 345 |
| `usr_account` | 1.2 账号、会话、协议 | 49 | 11 | 108 |
| `sys_outbox` | 1.4 公共能力 | 43 | 25 | 93 |
| `mkt_coupon` | 1.5 暂住与过渡的其他领域 | 33 | 3 | 28 |
| `usr_person` | 1.2 账号、会话、协议 | 25 | 10 | 52 |
| `mch_personnel` | 1.1 商户组织 | 19 | 3 | 10 |
| `mch_personnel_store` | 1.1 商户组织 | 19 | 2 | 6 |
| `mch_personnel_position` | 1.1 商户组织 | 19 | 2 | 5 |
| `mch_device_binding` | 1.1 商户组织 | 11 | 3 | 6 |

## 4 对账

- 交接文档 §一 与 .61 实库：实库缺 0 张；实库有而交接文档未列 0 张。
- 端点链路追不到、但生产代码里有类用 SQL 字符串或 `@TableName` 直接访问的表 32 张（经 JdbcTemplate、端口实现、会话存储等，链路在 `*Port`/`*Facade` 处止步）：`mch_brand_financial_change`、`mch_category_license`、`mch_chain_franchise`、`mch_hq_release`、`mch_hq_release_store`、`mch_login_log`、`mch_operating_entity`、`mch_pos_staff_pin`、`mch_service_area`、`mch_session`、`mch_store_end_grant`、`mch_store_group`、`mch_store_group_member`、`mch_store_opening_request`、`ops_login_log`、`ops_session`、`usr_login_log`、`usr_session`、`sys_api_resource`、`sys_api_resource_point`、`sys_grant`、`sys_approval`、`sys_auth_captcha_rate`、`sys_auth_captcha_state`、`sys_dict_item`、`sys_document_number`、`sys_outbox_delivery`、`sys_outbox_operation`、`sys_outbox_stream`、`sys_sequence`、`payment_collection_receipt`、`payment_collection_source`。类名见 00-n_base表.tsv 末两列；测试按功能覆盖（见 30-测试交接）。
- 端点追不到、代码里也找不到表名的 31 张（不含备份表）：`mch_attendance`、`mch_end_schedule_event`、`mch_store_code`、`mch_store_setting`、`mch_trusted_device`、`usr_guest_session`、`sys_open_app`、`sys_open_app_grant`、`agr_agreement_consent`、`agr_agreement_version`、`sys_outbox_attempt`、`commerce_event_inbox`、`commerce_outbox`、`mall_catalog_change`、`mall_category`、`mall_end_entitlement`、`mall_product`、`mall_sku`、`mall_sku_component`、`mall_sku_version`、`mch_subscription_account`、`mch_subscription_conversion`、`mch_subscription_conversion_item`、`mch_subscription_credit_account`、`mch_subscription_credit_ledger`、`mch_subscription_credit_lot`、`mch_subscription_migration_map`、`mch_subscription_period`、`mch_subscription_reservation`、`sys_industry_plan`、`sys_plan_version_end`。可能是动态拼表名或确实没有入口。

## 5 下一步

- 本会话任务与状态：[20-任务清单.md](20-任务清单.md)
- 交给测试会话的统一测试范围：[30-测试交接.md](30-测试交接.md)
