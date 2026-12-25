# B 端功能点 · 权限码 · 页面

状态：**已落地（六角色判权 + 13 权限码）· 产物随代码重生成**

> **本文是生成的**：`node scripts/gen-biz-feature-perm-matrix.mjs`。不要手改。

> 四份来源全部取自代码：权限码与含义取 `BizPerms`，角色→码取 `BizPerms.ROLE_PERMS`，
> 端点→码取 `BizEndpointPermTest.REQUIRED`（唯一被守卫强制对过账的那份），
> **功能点中文名与页面归属取 `b-app/src/api/endpoints.ts` 与 `b-app/src/pages/`**。

> 与 [B端功能矩阵-按角色](./B端功能矩阵-按角色.md) 的分工：那份是**角色视角**
> （谁能碰哪些路径），这份是**功能视角**（哪个功能点归哪个码、画在哪一页）。

统计：**59 个权限码 × 6 个角色 × 630 个受控功能点**
（另有 0 个登录即可、69 个「任一权限即可」）。

> ⚠️ 角色列只有 6 个平台预置角色。商家自定义角色（V71 `mch_role`）按主体存库，
> 不在这份生成物里 —— 但它们能勾的权限点就是本表第一列（少一个 `biz:store:admin`）。

## 一、权限码总表

| 权限码 | 常量 | 含义 | 功能点数 | 老板 | 店长 | 店员 | 理货员 | 配送员 | 客服 |
|---|---|---|---|---|---|---|---|---|---|
| `biz:store:admin` | `STORE_ADMIN` | 建店、改名、停用、设默认店、挂收款号 | 108 | ✅ | — | — | — | — | — |
| `biz:stock` | `STOCK` | 改库存（含门店库存） | 53 | ✅ | ✅ | — | ✅ | — | — |
| `biz:goods` | `GOODS` | 建/改商品、上下架、规格模板、识图 | 51 | ✅ | — | — | — | — | — |
| `biz:campaign` | `CAMPAIGN` | 营销活动、开团、报价 | 51 | ✅ | — | — | — | — | — |
| `biz:customer` | `CUSTOMER` | 顾客列表（含累计消费额）、经营数据 | 32 | ✅ | — | — | — | — | — |
| `biz:store` | `STORE` | 门店经营面：装修、配送规则、店铺码、分享物料 | 27 | ✅ | — | — | — | — | — |
| `biz:finance` | `FINANCE` | 结算账单、费率卡、收款进件、积分开关 | 25 | ✅ | — | — | — | — | — |
| `biz:order:view` | `ORDER_VIEW` | 订单列表与详情、工作台待办 | 18 | ✅ | ✅ | — | — | — | — |
| `biz:verify` | `VERIFY` | 核销、批量核销、按码搜索 | 17 | ✅ | — | — | — | — | — |
| `biz:invoice:read` | `INVOICE_READ` | 发票（ADR-063）：查、开、作废与折让、税制与号段设置 | 17 | ✅ | — | — | — | — | — |
| `biz:order:create` | `ORDER_CREATE` | 门店零售单（TDD-统一订单与开票资料）：店员在 POS 给散客建单 | 16 | ✅ | — | ✅ | — | — | — |
| `biz:print:read` | `PRINT_READ` | 外部收款更正与作废，不含退款 | 16 | ✅ | — | — | — | — | — |
| `biz:invoice:setup` | `INVOICE_SETUP` | 发票（ADR-063）：查、开、作废与折让、税制与号段设置 | 15 | ✅ | — | — | — | — | — |
| `biz:ship` | `SHIP` | 发货、标记自送送达 | 14 | ✅ | — | — | — | — | — |
| `biz:print:config` | `PRINT_CONFIG` | 外部收款更正与作废，不含退款 | 14 | ✅ | — | — | — | — | — |
| `biz:aftersale` | `AFTERSALE` | 售后同意/驳回/收货 | 12 | ✅ | — | — | — | — | — |
| `biz:receive` | `RECEIVE` | 到货登记、分拣单、短少上报 | 9 | ✅ | — | — | ✅ | — | — |
| `biz:print:resolve` | `PRINT_RESOLVE` | 外部收款更正与作废，不含退款 | 8 | ✅ | — | — | — | — | — |
| `biz:invoice:issue` | `INVOICE_ISSUE` | 发票（ADR-063）：查、开、作废与折让、税制与号段设置 | 8 | ✅ | — | — | — | — | — |
| `biz:review` | `REVIEW` | 评价回复、差评申诉 | 6 | ✅ | — | — | — | — | ✅ |
| `biz:print:device` | `PRINT_DEVICE` | 外部收款更正与作废，不含退款 | 6 | ✅ | — | — | — | — | — |
| `biz:pricing:tax:update` | `PRICING_TAX_UPDATE` | 修改全主体所有门店的税配置，仅主体属主，不可按门店委派 | 4 | ✅ | — | — | — | — | — |
| `biz:pricing:config:publish` | `PRICING_CONFIG_PUBLISH` | Shared pricing configuration: read | 4 | ✅ | — | — | — | — | — |
| `pay:sv:account:read` | `SV_ACCOUNT_READ` | 查看主体级权益目录，不授予变更能力 | 4 | ✅ | — | — | — | — | — |
| `biz:invoice:void` | `INVOICE_VOID` | 发票（ADR-063）：查、开、作废与折让、税制与号段设置 | 4 | ✅ | — | — | — | — | — |
| `pay:cash:receive` | `CASH_RECEIVE` | 确认整笔线下实收；独立收款授权，旧到货登记与订单查看权限不能代替 | 3 | ✅ | — | ✅ | — | — | — |
| `pay:sv:consume:create` | `SV_CONSUME_CREATE` | 查看主体级权益目录，不授予变更能力 | 3 | ✅ | — | — | — | — | — |
| `biz:print:submit` | `PRINT_SUBMIT` | 外部收款更正与作废，不含退款 | 3 | ✅ | — | — | — | — | — |
| `biz:print:reprint` | `PRINT_REPRINT` | 外部收款更正与作废，不含退款 | 3 | ✅ | — | — | — | — | — |
| `biz:print:export` | `PRINT_EXPORT` | 外部收款更正与作废，不含退款 | 3 | ✅ | — | — | — | — | — |
| `biz:delivery:self` | `DELIVERY_SELF` | 装置软件更新 | 3 | ✅ | — | — | — | ✅ | — |
| `biz:pricing:config:read` | `PRICING_CONFIG_READ` | Shared pricing configuration: read | 2 | ✅ | — | — | — | — | — |
| `biz:pricing:config:update` | `PRICING_CONFIG_UPDATE` | Shared pricing configuration: read | 2 | ✅ | — | — | — | — | — |
| `biz:stock:align` | `STOCK_ALIGN` | 盘点后按库存重算全店线上可售量：预览差异、确认写回（TDD-店长门店 | 2 | ✅ | ✅ | — | — | — | — |
| `pay:sv:plan:read` | `SV_PLAN_READ` | 查看主体级权益目录，不授予变更能力 | 2 | ✅ | — | — | — | — | — |
| `pay:sv:plan:manage` | `SV_PLAN_MANAGE` | 查看主体级权益目录，不授予变更能力 | 2 | ✅ | — | — | — | — | — |
| `pay:sv:recharge:create` | `SV_RECHARGE_CREATE` | 查看主体级权益目录，不授予变更能力 | 2 | ✅ | — | — | — | — | — |
| `pay:sv:recharge:read` | `SV_RECHARGE_READ` | 查看主体级权益目录，不授予变更能力 | 2 | ✅ | — | — | — | — | — |
| `biz:print:simulate` | `PRINT_SIMULATE` | 外部收款更正与作废，不含退款 | 2 | ✅ | — | — | — | — | — |
| `pay:sv:recharge:receive` | `SV_RECHARGE_RECEIVE` | 查看主体级权益目录，不授予变更能力 | 1 | ✅ | — | — | — | — | — |
| `biz:print:extra` | `PRINT_EXTRA` | 外部收款更正与作废，不含退款 | 1 | ✅ | — | — | — | — | — |
| `biz:sv:refund` | `SV_REFUND` | 装置软件更新 | 1 | ✅ | — | — | — | — | — |
| `biz:pricing:tax:read` | `PRICING_TAX_READ` | 查看当前授权商家的有效税配置 | 0 | ✅ | — | — | — | — | — |
| `biz:order:reprice` | `ORDER_REPRICE` | 建门店零售单时按不同于商品价的成交价卖（改价） | 0 | ✅ | — | — | — | — | — |
| `biz:report:export` | `REPORT_EXPORT` | 盘点后按库存重算全店线上可售量：预览差异、确认写回（TDD-店长门店 | 0 | ✅ | — | — | — | — | — |
| `pay:ent:use` | `ENT_USE` | 查看主体级权益目录，不授予变更能力 | 0 | ✅ | — | — | — | — | — |
| `pay:ent:issue` | `ENT_ISSUE` | 查看主体级权益目录，不授予变更能力 | 0 | ✅ | — | — | — | — | — |
| `pay:ent:read` | `ENT_READ` | 查看主体级权益目录，不授予变更能力 | 0 | ✅ | — | — | — | — | — |
| `pay:ent:template:read` | `ENT_TEMPLATE_READ` | 查看主体级权益目录，不授予变更能力 | 0 | ✅ | — | — | — | — | — |
| `pay:ent:template:write` | `ENT_TEMPLATE_WRITE` | 编辑权益草稿，不能发布 | 0 | ✅ | — | — | — | — | — |
| `pay:ent:template:publish` | `ENT_TEMPLATE_PUBLISH` | 发布与停发影响全主体，需单独授权 | 0 | ✅ | — | — | — | — | — |
| `pay:ent:issue:manage` | `ENT_ISSUE_MANAGE` | 调整发行容量，不直接发放实例 | 0 | ✅ | — | — | — | — | — |
| `biz:booking:view` | `BOOKING_VIEW` | Cross-industry appointment reading | 0 | ✅ | — | — | — | — | — |
| `biz:booking:manage` | `BOOKING_MANAGE` | Explicit appointment management, i | 0 | ✅ | — | — | — | — | — |
| `biz:service:task:self` | `SERVICE_TASK_SELF` | 本人服务任务，预置给技师 | 0 | ✅ | — | — | — | — | — |
| `biz:service:task:view` | `SERVICE_TASK_VIEW` | Independently assignable service a | 0 | ✅ | — | — | — | — | — |
| `biz:service:task:coordinate` | `SERVICE_TASK_COORDINATE` | Independently assignable service a | 0 | ✅ | — | — | — | — | — |
| `biz:service:task:approve` | `SERVICE_TASK_APPROVE` | Independently assignable service a | 0 | ✅ | — | — | — | — | — |
| `biz:service:task:close` | `SERVICE_TASK_CLOSE` | Independently assignable service a | 0 | ✅ | — | — | — | — | — |

> `OWNER` 是 `*`：**不走这张表**。新增权限码时老板自动有，其余角色要显式加。

## 二、功能点明细（按权限码分组）

「页面」列为空 = **后端有能力、b-app 没有入口**，见 §四。

### `biz:store:admin`　建店、改名、停用、设默认店、挂收款号

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 设发货源 | PUT | `/biz/inventory/locations/:id/source` | `mLocationSetSource` | locations |
| 会员经营口径 | GET | `/biz/member-settings` | `mMemberSettings` | member-settings |
| 改口径（店主） | PUT | `/biz/member-settings` | `mSaveMemberSettings` | member-settings |
| 改本店的邮件接收地址 | PUT | `/biz/notify/email` | `mSaveNotifyEmail` | notify-settings |
| 改本店的额外短信接收号 | PUT | `/biz/notify/sms-phones` | `mSaveNotifyPhones` | notify-settings |
| 录入本店的企业微信群机器人地址 | PUT | `/biz/notify/wecom` | `mSaveNotifyWecom` | notify-settings |
| 往本店的企微群发一条测试 | POST | `/biz/notify/wecom/test` | `mTestNotifyWecom` | notify-settings |
| 我的套餐（档位/用量/三档对比） | GET | `/biz/plan` | `mMyPlan` | me、plan、stores |
| 自助开通试用（一主体一次） | POST | `/biz/plan/trial` | `mStartTrial` | plan、stores |
| 改角色 | POST | `/biz/role` | `mUpdateRole` | role-detail |
| 可勾的权限点 | GET | `/biz/role-perms` | `mRolePerms` | role-detail |
| 删除自定义角色 | POST | `/biz/role/delete` | `mDeleteRole` | role-detail |
| 角色列表（预置 + 自定义） | GET | `/biz/roles` | `mRoles` | role-detail、staff、staff-detail |
| 建自定义角色 | POST | `/biz/roles` | `mCreateRole` | role-detail |
| 员工列表 | GET | `/biz/staff` | `mStaffList` | role-detail、staff、staff-detail |
| 加员工 | POST | `/biz/staff` | `mAddStaff` | — |
| 员工与授权变更记录 | GET | `/biz/staff/logs` | `mStaffLogs` | staff、staff-detail |
| 停用/启用员工 | POST | `/biz/staff/status` | `mSetStaffStatus` | staff-detail |
| 授权到店 | POST | `/biz/staff/store` | `mGrantStore` | staff-detail |
| 新建门店 | POST | `/biz/store/create` | `mCreateStore` | stores |
| 设为默认店 | POST | `/biz/store/default` | `mSetDefaultStore` | stores |
| 换门店收款号 | POST | `/biz/store/payment` | `mSetStorePayment` | stores |
| 改门店名与地址 | POST | `/biz/store/rename` | `mRenameStore` | stores |
| 设门店代码（对外链接那一段） | POST | `/biz/store/slug` | `mSetStoreSlug` | stores |
| 停用/启用门店 | POST | `/biz/store/status` | `mSetStoreStatus` | stores |
| —（b-app 未接） | — | `/biz/notify/setting/update` | — | — |
| —（b-app 未接） | — | `/biz/notify/wecom/update` | — | — |
| —（b-app 未接） | — | `/biz/notify/sms-phones/update` | — | — |
| —（b-app 未接） | — | `/biz/notify/email/update` | — | — |
| —（b-app 未接） | — | `/biz/plan/purchases` | — | — |
| —（b-app 未接） | — | `/biz/plan/purchases/offers` | — | — |
| —（b-app 未接） | — | `/biz/plan/purchases/{}` | — | — |
| —（b-app 未接） | — | `/biz/plan/purchases/{}/cancel` | — | — |
| —（b-app 未接） | — | `/biz/plan/purchases/{}/cash-refunds` | — | — |
| —（b-app 未接） | — | `/biz/plan/purchases/{}/claims` | — | — |
| —（b-app 未接） | — | `/biz/plan/purchases/{}/evidence` | — | — |
| —（b-app 未接） | — | `/biz/plan/purchases/{}/evidence/content` | — | — |
| —（b-app 未接） | — | `/biz/plan/purchases/{}/evidence/url` | — | — |
| —（b-app 未接） | — | `/biz/personnel/{}/assignments` | — | — |
| —（b-app 未接） | — | `/biz/personnel/{}/account-links` | — | — |
| —（b-app 未接） | — | `/biz/personnel/{}/status-changes` | — | — |
| —（b-app 未接） | — | `/biz/personnel/assignments` | — | — |
| —（b-app 未接） | — | `/biz/personnel/account-links` | — | — |
| —（b-app 未接） | — | `/biz/personnel/status-changes` | — | — |
| —（b-app 未接） | — | `/biz/store/{}/stock-reconcile` | — | — |
| —（b-app 未接） | — | `/biz/member-grade/publish` | — | — |
| —（b-app 未接） | — | `/biz/member-grade/stop` | — | — |
| —（b-app 未接） | — | `/biz/store/settings/basic` | — | — |
| —（b-app 未接） | — | `/biz/store/settings/contact` | — | — |
| —（b-app 未接） | — | `/biz/store/settings/public-phone` | — | — |
| —（b-app 未接） | — | `/biz/auth/pos-pin/policy` | — | — |
| —（b-app 未接） | — | `/biz/staff/{}/status` | — | — |
| —（b-app 未接） | — | `/biz/staff/{}/store` | — | — |
| —（b-app 未接） | — | `/biz/staff/login` | — | — |
| —（b-app 未接） | — | `/biz/staff/password` | — | — |
| —（b-app 未接） | — | `/biz/staff/next-employee-code` | — | — |
| —（b-app 未接） | — | `/biz/staff/contact` | — | — |
| —（b-app 未接） | — | `/biz/role-templates` | — | — |
| —（b-app 未接） | — | `/biz/role-template/adopt` | — | — |
| —（b-app 未接） | — | `/biz/role-template/diff` | — | — |
| —（b-app 未接） | — | `/biz/role-template/apply` | — | — |
| —（b-app 未接） | — | `/biz/role/{}` | — | — |
| —（b-app 未接） | — | `/biz/role/{}/delete` | — | — |
| —（b-app 未接） | — | `/biz/store/entity/relink-check` | — | — |
| —（b-app 未接） | — | `/biz/store/entity` | — | — |
| —（b-app 未接） | — | `/biz/store/photos` | — | — |
| —（b-app 未接） | — | `/biz/store/photo/preview` | — | — |
| —（b-app 未接） | — | `/biz/store/{}/entity/relink-check` | — | — |
| —（b-app 未接） | — | `/biz/store/{}/entity` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/account-operations` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/catalog-scopes/{}{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/stores/{}/catalog-scopes` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/catalog-scopes/{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/accounts` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/accounts/{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/accounts/{}{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/stores/{}/connections` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/connections/{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/connections/{}{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/operations/{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/stores/{}/orders` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/orders/{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/orders/{}/revisions` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/orders/{}/lines` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/orders/{}{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/providers` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/providers/{}/profiles` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/stores/{}/redemptions` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/redemptions/{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/redemptions/{}{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/accounts/{}/statements` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/stores/{}/statement-lines` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/stores/{}/statistics/sync` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/stores/{}/inbound-events` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/inbound-events/{}/receipts` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/inbound-events/{}{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/resource-mappings` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/resource-mappings/{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/stores/{}/resource-mappings` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/stores/{}/operations` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/operations/{}/attempts` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/operations/{}{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/stores/{}/sync-runs` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/sync-runs/{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/sync-runs/{}/items` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/sync-runs/{}{}-queued` | — | — |
| —（b-app 未接） | — | `/biz/stores/{}/channel-order-policies` | — | — |
| —（b-app 未接） | — | `/biz/personnel` | — | — |
| —（b-app 未接） | — | `/biz/store/pay-setting/update` | — | — |
| —（b-app 未接） | — | `/biz/store/ship-setting/update` | — | — |
| —（b-app 未接） | — | `/biz/member-settings/update` | — | — |

### `biz:stock`　改库存（含门店库存）

**可用角色**：老板、店长、理货员

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 承运方可选列表（只列启用的） | GET | `/biz/fulfillment/carriers` | `mCarriers` | transfer |
| 商品列表 | GET | `/biz/goods` | `mGoodsList` | activity-edit、goods-list、group-open、platform-activity-apply、stored-value |
| 商品详情 | GET | `/biz/goods/:goodsNo` | `mGoodsDetail` | goods-edit、goods-publish |
| 改库存 | POST | `/biz/goods/:goodsNo/stock` | `mSaveStock` | goods-edit、goods-list |
| 改当前门店库存 | POST | `/biz/goods/:goodsNo/store-stock` | `mSaveStoreStock` | goods-edit、goods-list |
| 几件商品记不记库存（列表标签、编辑页那一行） | GET | `/biz/goods/inv-mode` | `mGoodsInvModes` | goods-edit、goods-list |
| 直接改数（走盘点，落单落流水） | POST | `/biz/inventory/adjust` | `mStockAdjust` | stock-detail |
| 库存列表（默认只给要处理的） | GET | `/biz/inventory/balances` | `mStockBalances` | offline-sale、stock、stock-out、transfer |
| 记库存的品类（各门店经营类目合集，每类一行） | GET | `/biz/inventory/category-setting` | `mInvCategorySettings` | stock-settings、store-categories |
| 开盘点单（锁账面数） | POST | `/biz/inventory/counts` | `mCountOpen` | stock-check |
| 读回盘点单（含账面快照） | GET | `/biz/inventory/counts/:no` | `mCountDetail` | stock-check |
| 填实盘数 | PUT | `/biz/inventory/counts/:no/lines` | `mCountFill` | stock-check |
| 盘点过账 | POST | `/biz/inventory/counts/:no/post` | `mCountPost` | stock-check |
| 作废还在盘的盘点单 | POST | `/biz/inventory/counts/:no/void` | `mCountVoid` | stock-check |
| 跨店库存总览 | GET | `/biz/inventory/cross-store` | `mStockCrossStore` | stock-cross |
| 出入库单据 | GET | `/biz/inventory/documents` | `mStockDocuments` | stock-docs |
| 记一笔进货 | POST | `/biz/inventory/inbounds` | `mInboundCreate` | purchase-edit |
| 改进货草稿 | PUT | `/biz/inventory/inbounds/:no` | `mInboundUpdate` | — |
| 进货过账 | POST | `/biz/inventory/inbounds/:no/post` | `mInboundPost` | purchase-edit |
| 作废入库单 | POST | `/biz/inventory/inbounds/:no/void` | `mInboundVoid` | stock-docs |
| 按平台 SKU 查进销存的账 | GET | `/biz/inventory/item-by-sku` | `mItemBySku` | goods-edit、goods-list |
| 单件库存明细 | GET | `/biz/inventory/items/:itemId` | `mStockItem` | stock-detail |
| 按条码找货（没绑过回 null，不是 404） | GET | `/biz/inventory/items/by-barcode` | `mItemByBarcode` | stock-check |
| 库存变动明细 | GET | `/biz/inventory/ledger` | `mStockLedger` | stock-detail、stock-docs |
| 库位与仓 | GET | `/biz/inventory/locations` | `mStockLocations` | locations、stock、transfer |
| 加一个仓 | POST | `/biz/inventory/locations` | `mWarehouseCreate` | locations |
| 报损/领用出库 | POST | `/biz/inventory/outbounds` | `mOutboundCreate` | stock-out |
| 出库过账 | POST | `/biz/inventory/outbounds/:no/post` | `mOutboundPost` | stock-out |
| 作废出库单 | POST | `/biz/inventory/outbounds/:no/void` | `mOutboundVoid` | stock-docs |
| 可挑的货（含 0 库存，从物料出发） | GET | `/biz/inventory/pickable` | `mStockPickable` | purchase-edit、stock-check |
| 设安全库存（不传 locationId 设默认值；qty 为 null 撤掉库位覆盖） | PUT | `/biz/inventory/safety-stock` | `mSafetyStock` | stock-detail |
| 库存总览三个数 | GET | `/biz/inventory/summary` | `mStockSummary` | home、stock |
| 供应商档案（挑供应商传 activeOnly=true） | GET | `/biz/inventory/suppliers` | `mSuppliers` | purchase-edit、stock-out、suppliers |
| 建供应商档案 | POST | `/biz/inventory/suppliers` | `mSupplierCreate` | purchase-edit、suppliers |
| 改供应商档案（引用平台档案的只能改备注） | PUT | `/biz/inventory/suppliers/:no` | `mSupplierUpdate` | suppliers |
| 停用 / 启用供应商 | POST | `/biz/inventory/suppliers/:no/active` | `mSupplierActive` | suppliers |
| 建调拨单 | POST | `/biz/inventory/transfers` | `mTransferCreate` | transfer |
| 读回调拨单 | GET | `/biz/inventory/transfers/:no` | `mTransferDetail` | transfer |
| 调拨收货 | POST | `/biz/inventory/transfers/:no/receive` | `mTransferReceive` | transfer |
| 调拨发出 | POST | `/biz/inventory/transfers/:no/ship` | `mTransferShip` | transfer |
| 作废调拨草稿 | POST | `/biz/inventory/transfers/:no/void` | `mTransferVoid` | stock-docs、transfer |
| 本店某天的线下卖出 | GET | `/biz/store/:storeNo/offline-sale` | `mOfflineSales` | offline-sale |
| 记一笔线下卖出并过账 | POST | `/biz/store/:storeNo/offline-sale` | `mOfflineSell` | offline-sale |
| 撤销一笔线下卖出（开退回入库单） | POST | `/biz/store/:storeNo/offline-sale/:docNo/revoke` | `mOfflineSaleRevoke` | offline-sale |
| 本店线上可售规则 | GET | `/biz/store/:storeNo/sell-rules` | `mSellRules` | goods-edit、stock-settings |
| 存一条线上可售规则并重算 | PUT | `/biz/store/:storeNo/sell-rules` | `mSaveSellRule` | goods-edit、stock-settings |
| 期初对齐清单：实存与商城库存逐件对照 | GET | `/biz/store/:storeNo/stock-alignment` | `mStockAlignment` | stock-align |
| 查询期初对齐批次结果 | GET | `/biz/store/:storeNo/stock-alignment/batch/:batchNo` | `mStockAlignmentBatch` | stock-align |
| 库存与线上可售总览 | GET | `/biz/store/:storeNo/stock-overview` | `mStockOverview` | stock-detail |
| 批量库存与线上可售总览 | POST | `/biz/store/:storeNo/stock-overview/batch` | `mStockOverviews` | stock |
| 库存同步操作记录 | GET | `/biz/store/:storeNo/stock-reconcile/records` | `mStockSyncRecords` | stock-sync-records |
| 本店库存同步状态 | GET | `/biz/store/:storeNo/stock-sync` | `mStockSync` | goods-edit、stock-settings |
| 开 / 关本店库存同步（要先期初对齐） | PUT | `/biz/store/:storeNo/stock-sync` | `mSetStockSync` | stock-settings |
| —（b-app 未接） | — | `/biz/inventory/items/{}/valuation` | — | — |
| —（b-app 未接） | — | `/biz/store/{}/stock-reconcile/{}` | — | — |
| —（b-app 未接） | — | `/biz/inventory/food-stock-projections` | — | — |
| —（b-app 未接） | — | `/biz/inventory/food-stock-projections/{}` | — | — |
| —（b-app 未接） | — | `/biz/inventory/safety-stock/update` | — | — |

### `biz:goods`　建/改商品、上下架、规格模板、识图

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 读草稿（编辑页回填） | GET | `/biz/goods/:goodsNo/draft` | `mGoodsDraft` | goods-edit |
| 放弃草稿（线上不动，幂等） | POST | `/biz/goods/:goodsNo/draft/discard` | `mDiscardGoodsDraft` | goods-publish |
| 单件商品记不记库存（跟随品类 / 记 / 不记） | PUT | `/biz/goods/:goodsNo/inv-mode` | `mGoodsSetInvMode` | goods-edit |
| 这件商品支持哪几种付款 | GET | `/biz/goods/:goodsNo/pay-mode` | `mGoodsPayMode` | goods-edit |
| 改商品支持的付款方式（即时生效，不重审） | PUT | `/biz/goods/:goodsNo/pay-mode` | `mSetGoodsPayMode` | goods-edit |
| 改截单与到货说明 | POST | `/biz/goods/:goodsNo/presale` | `mSavePresale` | — |
| 发布草稿（原子换版；冲突后带 confirmVersion） | POST | `/biz/goods/:goodsNo/publish` | `mPublishGoods` | goods-publish |
| 发布预览（字段级差异） | GET | `/biz/goods/:goodsNo/publish-preview` | `mPublishPreview` | goods-publish |
| 提交历史（每一版：谁存、怎么录、改了哪几项、何时发布） | GET | `/biz/goods/:goodsNo/revisions` | `mGoodsRevisions` | goods-edit、goods-revisions |
| 某一版详情（对比基版 + 对比此刻线上，两份差异） | GET | `/biz/goods/:goodsNo/revisions/:revisionNo` | `mGoodsRevision` | goods-revision |
| 以这一版建草稿（不直接改线上，仍需发布） | POST | `/biz/goods/:goodsNo/revisions/:revisionNo/fork` | `mForkRevision` | goods-revision |
| 改当前门店售价 | POST | `/biz/goods/:goodsNo/store-price` | `mSaveStorePrice` | goods-list |
| 提交审核（草稿→待审） | POST | `/biz/goods/:goodsNo/submit` | `mSubmitGoods` | goods-edit、goods-list |
| 上下架 | POST | `/biz/goods/:goodsNo/toggle` | `mToggleGoods` | goods-list |
| 自动生成图文详情 | POST | `/biz/goods/describe` | `mDescribeGoods` | goods-edit |
| 文字识别商品信息 | POST | `/biz/goods/parse-text` | `mParseText` | goods-edit |
| 拍照识别商品 | POST | `/biz/goods/recognize` | `mRecognizeGoods` | goods-edit |
| 新建/编辑商品 | POST | `/biz/goods/save` | `mSaveGoods` | goods-edit |
| 压缩包服务端解压（小程序端没有本地解压能力） | POST | `/biz/goods/zip-import` | `mZipImport` | — |
| 压缩包文件归到主图/详情/文案（模型为主、目录规则兜底） | POST | `/biz/goods/zip-plan` | `mZipPlan` | goods-edit |
| 拨一个品类记不记库存（有在途拒绝、有库存要确认） | PUT | `/biz/inventory/category-setting/:categoryNo` | `mInvSetCategory` | — |
| 我建的规格维度（含用量与配额） | GET | `/biz/my-spec-dims` | `mMySpecDims` | my-specs |
| 停用/启用自建维度 | POST | `/biz/my-spec-dims/{dimNo}/archive` | `mArchiveSpecDim` | — |
| 给自建维度改名 | POST | `/biz/my-spec-dims/{dimNo}/rename` | `mRenameSpecDim` | — |
| 还能加进这一类的商品参数（本类目已配 + 平台通用 + 自建） | GET | `/biz/pickable-props` | `mPickableProps` | my-specs |
| 把条码绑到一件 SKU 上（幂等；本店内唯一） | POST | `/biz/sku-identity/barcode` | `mBindBarcode` | — |
| 导出本店全部规格行的条码/货号/单位 | GET | `/biz/sku-identity/export` | `mSkuIdentityExport` | sku-identity |
| 商品编码批量导入 | POST | `/biz/sku-identity/import` | `mSkuIdentityImport` | sku-identity |
| 商品编码导入试算（不写库） | POST | `/biz/sku-identity/import/plan` | `mSkuIdentityPlan` | sku-identity |
| 加规格组时能挑的维度（本类目已配 + 平台通用 + 自建） | GET | `/biz/spec-dims` | `mPickableDims` | goods-edit、my-specs |
| 自建规格维度（只本店可用） | POST | `/biz/spec-dims` | `mAddSpecDim` | goods-edit、my-specs |
| 某个规格下平台有的全部档位（加档位的候选） | GET | `/biz/spec-dims/{dimNo}/values` | `mDimValues` | goods-edit、my-specs |
| 本店用哪几个规格、什么顺序、叫什么 | POST | `/biz/spec-override/{categoryNo}` | `mSaveSpecOverride` | goods-edit、my-specs |
| 这一类的商品参数（产地/保质期/材质，不分 SKU） | GET | `/biz/spec-props` | `mSpecProps` | goods-edit |
| 规格模板 | GET | `/biz/spec-templates` | `mSpecTemplates` | goods-edit |
| 存为常用规格 | POST | `/biz/spec-templates` | `mSaveSpecTemplate` | — |
| 在平台维度下加一个自有规格值 | POST | `/biz/spec-values` | `mAddSpecValue` | goods-edit、my-specs |
| 标准品搜索（建品用） | GET | `/biz/spu-std` | `mSpuStdSearch` | goods-edit |
| 本店货架类目各自能用的规格 | GET | `/biz/store-spec-dims` | `mStoreSpecDims` | my-specs |
| —（b-app 未接） | — | `/biz/store-sales-catalog/versions` | — | — |
| —（b-app 未接） | — | `/biz/sku-identity/barcode/list` | — | — |
| —（b-app 未接） | — | `/biz/sku-identity/barcode/delete` | — | — |
| —（b-app 未接） | — | `/biz/sku-identity/barcode/primary/update` | — | — |
| —（b-app 未接） | — | `/biz/sale-restriction/list` | — | — |
| —（b-app 未接） | — | `/biz/sale-restriction/pause/update` | — | — |
| —（b-app 未接） | — | `/biz/sale-restriction/pause/cancel` | — | — |
| —（b-app 未接） | — | `/biz/sale-restriction/limit/update` | — | — |
| —（b-app 未接） | — | `/biz/sale-restriction/limit/cancel` | — | — |
| —（b-app 未接） | — | `/biz/card-product-presets` | — | — |
| —（b-app 未接） | — | `/biz/store-sales-catalog` | — | — |
| —（b-app 未接） | — | `/biz/chain/peer-stock` | — | — |
| —（b-app 未接） | — | `/biz/chain/store-dispatches` | — | — |
| —（b-app 未接） | — | `/biz/chain/store-dispatch` | — | — |
| —（b-app 未接） | — | `/biz/chain/store-dispatches/apply` | — | — |

### `biz:campaign`　营销活动、开团、报价

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 活动列表 | GET | `/biz/activities` | `mActivities` | activities、group-open |
| 建 / 改活动（敞口在这一步算清） | POST | `/biz/activities` | `mSaveActivity` | activity-edit |
| 活动详情 | GET | `/biz/activities/{activityNo}` | `mActivity` | activity-edit |
| 启停 / 结束 | PUT | `/biz/activities/{activityNo}/status` | `mSetActivityStatus` | activity-edit |
| 这些商品已经在哪些活动里 | POST | `/biz/activity-conflicts` | `mActivityConflicts` | activity-edit |
| 发放记录（含跳过明细） | GET | `/biz/coupon-issues` | `mCouponIssues` | coupon、coupon-issues、reach-tasks |
| 券列表 | GET | `/biz/coupons` | `mCoupons` | coupon-issues、coupons、reach-tasks |
| 建券 / 改券（敞口在这一步算清） | POST | `/biz/coupons` | `mSaveCoupon` | coupon-edit |
| 券详情 | GET | `/biz/coupons/{couponNo}` | `mCoupon` | coupon、coupon-edit、coupon-send |
| 按人群定向发券 | POST | `/biz/coupons/{couponNo}/issue` | `mIssueCoupon` | coupon-send |
| 暂停 / 恢复 / 结束 | PUT | `/biz/coupons/{couponNo}/status` | `mSetCouponStatus` | coupon |
| 报价 | POST | `/biz/group-request/:requestNo/quote` | `mQuote` | quotes |
| 可报价需求单 | GET | `/biz/group-request/pool` | `mRequestList` | quotes |
| 团详情 | GET | `/biz/group/:groupNo` | `mGroup` | group |
| 散团（参团已付款的单全额退款） | POST | `/biz/group/:groupNo/dissolve` | `mDissolveGroup` | group |
| 开团可选的自提点 | GET | `/biz/group/pickups` | `mGroupPickups` | group-open |
| 我的商家团 | GET | `/biz/groups` | `mGroupList` | groups |
| 开团 | POST | `/biz/groups` | `mCreateGroup` | group-open |
| 营销入口一屏的数字 | GET | `/biz/marketing/summary` | `mMarketingSummary` | marketing |
| 按门店当地时间预约触达 | POST | `/biz/member-reach/schedule` | `mScheduleReach` | member-reach |
| 群发（会打扰真实用户） | POST | `/biz/member-reach/send` | `mSendReach` | member-reach |
| 到期前撤销预约 | POST | `/biz/member-reach/task/{taskNo}/cancel` | `mCancelReach` | reach-task |
| 社区集单：按状态列期 | GET | `/biz/period` | `mPeriods` | periods |
| 社区集单：一期详情（按商品 / 自提点汇总） | GET | `/biz/period/{periodNo}` | `mPeriod` | period |
| 社区集单：提前截单 | POST | `/biz/period/{periodNo}/cutoff` | `mCutoffPeriod` | period |
| 社区集单：未达起订量时取消本期或照常发货 | POST | `/biz/period/{periodNo}/decision` | `mDecidePeriod` | period |
| 社区集单：按 SKU 汇总给进货单 | GET | `/biz/period/{periodNo}/purchase-lines` | `mPeriodPurchaseLines` | purchase-edit |
| 平台活动（可报名 / 已报名 / 已结束） | GET | `/biz/platform-activity` | `mPlatformActivities` | platform-activities |
| 平台活动详情（含我的报名） | GET | `/biz/platform-activity/:activityNo` | `mPlatformActivity` | platform-activity-apply |
| 报名平台活动（审核前可改） | POST | `/biz/platform-activity/:activityNo/enrollment` | `mEnroll` | platform-activity-apply |
| 撤回待审的报名 | POST | `/biz/platform-activity/:activityNo/withdraw` | `mWithdrawEnrollment` | platform-activity-apply |
| —（b-app 未接） | — | `/biz/quote/{}/revise` | — | — |
| —（b-app 未接） | — | `/biz/coupon/usage/list` | — | — |
| —（b-app 未接） | — | `/biz/auto-coupon/list` | — | — |
| —（b-app 未接） | — | `/biz/auto-coupon/update` | — | — |
| —（b-app 未接） | — | `/biz/times-card/list` | — | — |
| —（b-app 未接） | — | `/biz/times-card/get` | — | — |
| —（b-app 未接） | — | `/biz/times-card/create` | — | — |
| —（b-app 未接） | — | `/biz/times-card/update` | — | — |
| —（b-app 未接） | — | `/biz/times-card/status/update` | — | — |
| —（b-app 未接） | — | `/biz/times-card/issue-failure/list` | — | — |
| —（b-app 未接） | — | `/biz/times-card/issue-failure/retry` | — | — |
| —（b-app 未接） | — | `/biz/activity-presets` | — | — |
| —（b-app 未接） | — | `/biz/marketing-summary` | — | — |
| —（b-app 未接） | — | `/biz/activities/{}/effect` | — | — |
| —（b-app 未接） | — | `/biz/activities/{}/publish` | — | — |
| —（b-app 未接） | — | `/biz/pricing-manual-adjustments` | — | — |
| —（b-app 未接） | — | `/biz/pricing-manual-adjustments/{}` | — | — |
| —（b-app 未接） | — | `/biz/pricing-manual-adjustments/{}{}` | — | — |
| —（b-app 未接） | — | `/biz/unified-activity/list` | — | — |
| —（b-app 未接） | — | `/biz/unified-activity/get` | — | — |
| —（b-app 未接） | — | `/biz/unified-activity/update` | — | — |
| —（b-app 未接） | — | `/biz/unified-activity/status/update` | — | — |
| —（b-app 未接） | — | `/biz/unified-activity/publish` | — | — |

### `biz:customer`　顾客列表（含累计消费额）、经营数据

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 跨店对比（销售额/订单/复购/缺货） | GET | `/biz/cross-store/compare` | `mCrossStoreCompare` | cross-store |
| 跨店总览（按店并列今日/本月/待办） | GET | `/biz/cross-store/overview` | `mCrossStoreOverview` | stores |
| 客户与复购（跨店总览在用） | GET | `/biz/customers` | `mCustomers` | — |
| 经营数据 | GET | `/biz/dashboard/stats` | `mStats` | home、stats |
| 进销存月报 | GET | `/biz/inventory/report/monthly` | `mStockMonthly` | stock-report |
| 动销/滞销榜 | GET | `/biz/inventory/report/ranking` | `mStockRanking` | stock-report |
| 识别统一会员码 | POST | `/biz/member-code/resolve` | `mResolveMemberCode` | stored-value-recharge |
| 群发试算：能发多少、跳过多少 | POST | `/biz/member-reach/plan` | `mPlanReach` | member-reach |
| 发出去的消息（批次列表） | GET | `/biz/member-reach/task` | `mReachTasks` | reach-tasks |
| 一次触达的效果 | GET | `/biz/member-reach/task/{taskNo}` | `mReachTask` | reach-task |
| 人群列表 | GET | `/biz/member-segments` | `mMemberSegments` | coupon-issues、member-segments、reach-tasks |
| 存人群（存条件不存名单） | POST | `/biz/member-segments` | `mSaveMemberSegment` | customers、member-segments、reach-task |
| 人群详情：此刻人数与用在哪 | GET | `/biz/member-segments/{segmentNo}` | `mMemberSegmentDetail` | member-segment |
| 删人群（端上没有 DELETE，见 http-client） | POST | `/biz/member-segments/{segmentNo}/remove` | `mRemoveMemberSegment` | member-segment、member-segments |
| 试算命中与可触达 | POST | `/biz/member-segments/preview` | `mPreviewMemberSegment` | customers |
| 标签字典（含人数） | GET | `/biz/member-tags` | `mMemberTags` | coupon-issues、customers、member-add、member-detail、member-segment、member-segments、member-tag、member-tags、reach-tasks |
| 新建标签 | POST | `/biz/member-tags` | `mCreateMemberTag` | member-tags |
| 改名 / 停用 | PUT | `/biz/member-tags/{tagNo}` | `mEditMemberTag` | member-tag、member-tags |
| 合并（confirm=false 只试算） | POST | `/biz/member-tags/{tagNo}/merge` | `mMergeMemberTag` | member-tag、member-tags |
| 标签用在哪（活动与人群） | GET | `/biz/member-tags/{tagNo}/usage` | `mMemberTagUsage` | member-tag、member-tags |
| 会员列表（筛选+分页） | GET | `/biz/members` | `mMembers` | customers |
| 手工录入（未注册记为线索） | POST | `/biz/members` | `mEnrollMember` | member-add |
| 会员详情：各店往来与来源轨迹 | GET | `/biz/members/{memberNo}` | `mMemberDetail` | member-detail |
| 改备注 / 拉黑 | PUT | `/biz/members/{memberNo}` | `mPatchMember` | — |
| 选人试算：命中 / 收得到 / 跳过原因 | POST | `/biz/members/audience-preview` | `mAudiencePreview` | activity-edit、coupon-send |
| 四层人数与未计入买家 | GET | `/biz/members/stats` | `mMemberStats` | customers |
| 批量打标 / 去标 | POST | `/biz/members/tags` | `mTagMembers` | member-detail |
| 批量打/去一个标签（confirm=false 只试算） | POST | `/biz/members/tags/batch` | `mBatchTagMembers` | — |
| 近几日报表 | GET | `/biz/report/daily` | `mDailyReport` | — |
| 商品销售榜 | GET | `/biz/report/goods` | `mGoodsRank` | — |
| 按月营收 | GET | `/biz/report/monthly` | `mMonthlyReport` | — |
| —（b-app 未接） | — | `/biz/inventory/export` | — | — |
| —（b-app 未接） | — | `/biz/member/order/list` | — | — |
| —（b-app 未接） | — | `/biz/member-tag/idle-rule/update` | — | — |
| —（b-app 未接） | — | `/biz/member-grade/get` | — | — |
| —（b-app 未接） | — | `/biz/member/birthday/update` | — | — |

### `biz:store`　门店经营面：装修、配送规则、店铺码、分享物料

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 停约 | POST | `/biz/appointment-slots/:slotNo/close` | `mCloseAppointmentSlot` | schedule |
| 我提报过的小区 | GET | `/biz/communities/applies` | `mMyCommunityApplies` | store-scope |
| 提报平台还没有的小区 | POST | `/biz/communities/apply` | `mApplyCommunity` | — |
| 地图上选中的小区直接开通 | POST | `/biz/communities/from-map` | `mOpenCommunityFromMap` | — |
| 自送规则 | GET | `/biz/delivery/rule` | `mDeliveryRule` | delivery、store-scope |
| 保存自送规则 | POST | `/biz/delivery/rule` | `mSaveDeliveryRule` | delivery、store-scope |
| 自建自提点（待运营核实） | POST | `/biz/pickup-points` | `mSelfBuildPickup` | — |
| 门店可引用的取货点候选 | GET | `/biz/pickup-points/candidates` | `mPickupCandidates` | — |
| 我的资质与已获授权的类目 | GET | `/biz/qualifications` | `mQualifications` | entity-detail、qualifications |
| 识别证照（预填编号与有效期，认不出就让他手填） | POST | `/biz/qualifications/recognize` | `mRecognizeQualification` | qualifications |
| 传一张资质证件 | POST | `/biz/qualifications/save` | `mSaveQualification` | qualifications |
| 店铺门面 | GET | `/biz/store` | `mStore` | home、store、store-notice、store-scope |
| 保存店铺门面 | POST | `/biz/store` | `mSaveStore` | store、store-scope |
| 发货设置 | GET | `/biz/store/:storeNo/ship-setting` | `mShipSetting` | order、ship-settings |
| 只改公告（含有效期，可同时发到别的门店） | POST | `/biz/store/announcement` | `mSaveAnnouncement` | store-notice |
| 从常用里删一条 | POST | `/biz/store/announcement/recent/remove` | `mDropNoticeRecent` | store-notice |
| 本店经营类目 | GET | `/biz/store/categories` | `mStoreCategories` | goods-edit、goods-list、store-categories |
| 整份替换本店经营类目 | POST | `/biz/store/categories` | `mSaveStoreCategories` | store-categories |
| 门店送货方式 | GET | `/biz/store/fulfillment` | `mStoreFulfillment` | goods-edit、store-scope |
| 保存门店送货方式 | PUT | `/biz/store/fulfillment` | `mSaveStoreFulfillment` | store-scope |
| 本店收款方式（线下收款 / 货到付款） | GET | `/biz/store/pay-setting` | `mStorePaySetting` | store-scope |
| 开 / 关线下收款与货到付款（开线下要有有效营业执照） | PUT | `/biz/store/pay-setting` | `mSaveStorePaySetting` | store-scope |
| 分享海报 | GET | `/biz/store/poster` | `mPoster` | goods-list、store |
| 店铺码 | GET | `/biz/store/qrcode` | `mStoreQrcode` | store |
| 范围预览 | POST | `/biz/store/scope-preview` | `mScopePreview` | store-scope |
| 分享素材 | GET | `/biz/store/share-kit` | `mShareKit` | goods-list、store |
| 改发货设置 | PUT | `/biz/store/ship-setting` | `mSaveShipSetting` | ship-settings |
| 预约时段列表 | GET | `/biz/stores/:storeNo/appointment-slots` | `mAppointmentSlots` | schedule |
| 开预约时段 | POST | `/biz/stores/:storeNo/appointment-slots` | `mOpenAppointmentSlot` | schedule |
| 关掉这一路会影响的在售商品 | GET | `/biz/stores/:storeNo/fulfillment/:channel/impact` | `mFulfillmentImpact` | store-scope |
| —（b-app 未接） | — | `/biz/store/settings/hours` | — | — |
| —（b-app 未接） | — | `/biz/store/{}/categories` | — | — |
| —（b-app 未接） | — | `/biz/store/fulfillment/update` | — | — |

### `biz:finance`　结算账单、费率卡、收款进件、积分开关

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 保证金账户 | GET | `/biz/deposit` | `mDeposit` | deposit |
| 保证金流水 | GET | `/biz/deposit/txns` | `mDepositTxns` | deposit |
| 我的欠款与流水 | GET | `/biz/merchant/debt` | `mMyDebt` | income |
| 本店能开的收款通道（含没开的） | GET | `/biz/merchant/pay-channel` | `mPayChannels` | payment |
| 支付服务资料审核状态（属主） | GET | `/biz/merchant/pay-service` | `mPayServiceStatus` | payment |
| 收款进件状态 | GET | `/biz/merchant/payment` | `mPayments` | entity-detail、home、payment、stores |
| 补交资料并提交进件 | POST | `/biz/merchant/payment` | `mSubmitPayment` | payment |
| 回查进件结果 | POST | `/biz/merchant/payment/:payChannel/refresh` | `mRefreshPayment` | payment |
| 为门店单独开通收款 | POST | `/biz/merchant/payment/store/:storeNo` | `mOpenStorePayment` | payment |
| 我的收款账户 | GET | `/biz/payout-account` | `mPayoutAccounts` | home、payout-account |
| 提交收款账户 | POST | `/biz/payout-account` | `mSubmitPayoutAccount` | payout-account |
| —（b-app 未接） | — | `/biz/platform-subsidy/list` | — | — |
| —（b-app 未接） | — | `/biz/funds/overview` | — | — |
| —（b-app 未接） | — | `/biz/funds/daily` | — | — |
| —（b-app 未接） | — | `/biz/funds/payouts` | — | — |
| —（b-app 未接） | — | `/biz/funds/reconcile` | — | — |
| —（b-app 未接） | — | `/biz/funds/rates` | — | — |
| —（b-app 未接） | — | `/biz/funds/accounts` | — | — |
| —（b-app 未接） | — | `/biz/merchant/pay-service/apply` | — | — |
| —（b-app 未接） | — | `/biz/merchant/onboarding` | — | — |
| —（b-app 未接） | — | `/biz/pay/v2/channel-account-claims` | — | — |
| —（b-app 未接） | — | `/biz/pay/v2/channel-account-claims/by-request/{}` | — | — |
| —（b-app 未接） | — | `/biz/pay/v2/channel-account-claims/{}` | — | — |
| —（b-app 未接） | — | `/biz/pay/v2/channel-account-claims/{}/files` | — | — |
| —（b-app 未接） | — | `/biz/pay/v2/channel-account-claims/{}/files/{}` | — | — |
| —（b-app 未接） | — | `/biz/pay/v2/channel-account-claims/{}/commands/{}` | — | — |
| —（b-app 未接） | — | `/biz/pay/v2/channel-account-claims/{}/submit` | — | — |

### `biz:order:view`　订单列表与详情、工作台待办

**可用角色**：老板、店长

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 订单列表 | GET | `/biz/order` | `mOrderList` | delivery、orders |
| 订单详情 | GET | `/biz/order/:orderNo` | `mOrderDetail` | order |
| 订单库存追溯 | GET | `/biz/order/:orderNo/inventory-trace` | `mOrderInventoryTrace` | order |
| 物流更新记录 | GET | `/biz/order/:orderNo/logistics-updates` | `mOrderUpdates` | order |
| 物流轨迹 | GET | `/biz/order/:orderNo/trace` | `mOrderTrace` | order |
| 按优先级分页的订单待办 | GET | `/biz/order/worklist` | `mOrderWorklist` | orders |
| —（b-app 未接） | — | `/biz/order/summary` | — | — |
| —（b-app 未接） | — | `/biz/store-orders/{}` | — | — |
| —（b-app 未接） | — | `/biz/store-order/outcome` | — | — |
| —（b-app 未接） | — | `/biz/order/{}/full` | — | — |
| —（b-app 未接） | — | `/biz/auth/pos-pin` | — | — |
| —（b-app 未接） | — | `/biz/auth/pos-pin/verify` | — | — |
| —（b-app 未接） | — | `/biz/auth/pos-pin/recovery/methods` | — | — |
| —（b-app 未接） | — | `/biz/auth/pos-pin/recovery/challenges` | — | — |
| —（b-app 未接） | — | `/biz/auth/pos-pin/recovery/challenges/{}/verify` | — | — |
| —（b-app 未接） | — | `/biz/auth/pos-pin/recovery` | — | — |
| —（b-app 未接） | — | `/biz/x/food/settlements/{}` | — | — |
| —（b-app 未接） | — | `/biz/x/food/checks/{}/tender` | — | — |

### `biz:verify`　核销、批量核销、按码搜索

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 到店核销一次（不可撤销） | POST | `/biz/coupon-redeem` | `mRedeemCoupon` | verify |
| 先看：这张券能不能核 | GET | `/biz/coupon-redeem/{code}` | `mPeekCouponCode` | verify |
| 本自提点订单 | GET | `/biz/pickup/orders` | `mPickupOrders` | picking、verify |
| 自提点履约总览 | GET | `/biz/pickup/overview` | `mPickupOverview` | verify |
| 核销自提码 | POST | `/biz/pickup/verify` | `mVerify` | verify |
| 批量核销 | POST | `/biz/pickup/verify/batch` | `mVerifyBatch` | verify |
| 按取货码片段搜单 | GET | `/biz/pickup/verify/search` | `mVerifySearch` | verify |
| —（b-app 未接） | — | `/biz/x/food/bottle-custody` | — | — |
| —（b-app 未接） | — | `/biz/x/food/bottle-custody/{}/withdrawals` | — | — |
| —（b-app 未接） | — | `/biz/x/food/bottle-custody/{}` | — | — |
| —（b-app 未接） | — | `/biz/x/food/bottle-custody/{}/movements` | — | — |
| —（b-app 未接） | — | `/biz/x/food/service-entitlements/grant` | — | — |
| —（b-app 未接） | — | `/biz/x/food/service-entitlements/consume` | — | — |
| —（b-app 未接） | — | `/biz/x/food/service-entitlements/extend` | — | — |
| —（b-app 未接） | — | `/biz/x/food/service-entitlements/banquet-plan` | — | — |
| —（b-app 未接） | — | `/biz/x/food/service-entitlements/confirm-attendance` | — | — |
| —（b-app 未接） | — | `/biz/x/food/service-entitlements/list` | — | — |

### `biz:invoice:read`　发票（ADR-063）：查、开、作废与折让、税制与号段设置

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 发票设置：税制配置 | GET | `/biz/invoice-setup/profile` | `mSiProfile` | invoice-setup |
| 发票设置：开通 / 修改税制 | PUT | `/biz/invoice-setup/profile` | `mSiSaveProfile` | invoice-setup |
| 发票设置：本市场可选的开票供应商 | GET | `/biz/invoice-setup/providers` | `mSiProviders` | invoice-setup |
| 销售发票：按来源单开票 | POST | `/biz/invoices` | `mSiIssue` | sales-invoice-issue |
| 销售发票：本店分页 | GET | `/biz/invoices` | `mSiList` | sales-invoices |
| 销售发票：详情 | GET | `/biz/invoices/{invoiceNo}` | `mSiDetail` | sales-invoice |
| 销售发票：可模拟打印的打印件 | GET | `/biz/invoices/{invoiceNo}/print-facts` | `mSiPrintFacts` | sales-invoice-print-sim |
| 销售发票：本门店上传积压 | GET | `/biz/invoices/upload-backlog` | `mSiUploadBacklog` | sales-invoices |
| —（b-app 未接） | — | `/biz/invoice-channel-accounts` | — | — |
| —（b-app 未接） | — | `/biz/invoice-channel-routes` | — | — |
| —（b-app 未接） | — | `/biz/invoice-applications` | — | — |
| —（b-app 未接） | — | `/biz/invoice-applications/{}` | — | — |
| —（b-app 未接） | — | `/biz/invoice-applications/{}/revisions` | — | — |
| —（b-app 未接） | — | `/biz/invoice-applications/{}/events` | — | — |
| —（b-app 未接） | — | `/biz/invoices/{}/deliveries` | — | — |
| —（b-app 未接） | — | `/biz/invoices/{}/documents` | — | — |
| —（b-app 未接） | — | `/biz/invoices/{}/timeline` | — | — |
| —（b-app 未接） | — | `/biz/invoice-setup/store-settings` | — | — |
| —（b-app 未接） | — | `/biz/invoice-setup/store-items` | — | — |

### `biz:order:create`　门店零售单（TDD-统一订单与开票资料）：店员在 POS 给散客建单

**可用角色**：老板、店员

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/store-orders` | — | — |
| —（b-app 未接） | — | `/biz/store-orders/offline-import` | — | — |
| —（b-app 未接） | — | `/biz/store-order/quote/create` | — | — |
| —（b-app 未接） | — | `/biz/store-order/quote/get` | — | — |
| —（b-app 未接） | — | `/biz/store-order/quote/confirm` | — | — |
| —（b-app 未接） | — | `/biz/store-orders/{}/cancel` | — | — |
| —（b-app 未接） | — | `/biz/order/remark/update` | — | — |
| —（b-app 未接） | — | `/biz/order/cancel` | — | — |
| —（b-app 未接） | — | `/biz/register/products` | — | — |
| —（b-app 未接） | — | `/biz/sku-identity/lookup` | — | — |
| —（b-app 未接） | — | `/biz/member/coupon/list` | — | — |
| —（b-app 未接） | — | `/biz/x/food/checks/checkout` | — | — |
| —（b-app 未接） | — | `/biz/x/food/check/quote` | — | — |
| —（b-app 未接） | — | `/biz/x/food/batch/settlement/create` | — | — |
| —（b-app 未接） | — | `/biz/x/food/batch/settlement/quote` | — | — |
| —（b-app 未接） | — | `/biz/x/food/settlement/cancel` | — | — |

### `biz:print:read`　外部收款更正与作废，不含退款

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/print/adapters` | — | — |
| —（b-app 未接） | — | `/biz/print/batches/{}` | — | — |
| —（b-app 未接） | — | `/biz/print/monitor/alerts` | — | — |
| —（b-app 未接） | — | `/biz/print/health` | — | — |
| —（b-app 未接） | — | `/biz/print/jobs` | — | — |
| —（b-app 未接） | — | `/biz/print/jobs/{}` | — | — |
| —（b-app 未接） | — | `/biz/print/jobs/{}/attempts` | — | — |
| —（b-app 未接） | — | `/biz/print/jobs/{}/document` | — | — |
| —（b-app 未接） | — | `/biz/print/orders/{}/summary` | — | — |
| —（b-app 未接） | — | `/biz/print/invoices/{}/proof-history` | — | — |
| —（b-app 未接） | — | `/biz/print/printers` | — | — |
| —（b-app 未接） | — | `/biz/print/printers/{}` | — | — |
| —（b-app 未接） | — | `/biz/print/ticket/list` | — | — |
| —（b-app 未接） | — | `/biz/print/requests` | — | — |
| —（b-app 未接） | — | `/biz/print/requests/{}` | — | — |
| —（b-app 未接） | — | `/biz/print/scenes` | — | — |

### `biz:invoice:setup`　发票（ADR-063）：查、开、作废与折让、税制与号段设置

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 发票设置：向加值中心取号段 | POST | `/biz/invoice-setup/provider-ranges` | `mSiFetchProviderRange` | invoice-setup |
| 发票设置：服务商配号方式与已下载字轨 | GET | `/biz/invoice-setup/provider-tracks` | `mSiProviderTracks` | invoice-setup |
| 发票设置：上传下期字轨 | POST | `/biz/invoice-setup/provider-tracks` | `mSiUploadProviderTracks` | invoice-setup |
| 发票设置：核验加值中心账号 | POST | `/biz/invoice-setup/provider-verification` | `mSiVerifyProvider` | invoice-setup |
| 发票设置：字轨号段 | GET | `/biz/invoice-setup/ranges` | `mSiRanges` | invoice-setup |
| 发票设置：登记字轨号段 | POST | `/biz/invoice-setup/ranges` | `mSiAddRange` | invoice-setup |
| —（b-app 未接） | — | `/biz/invoice-channel-accounts/{}/credentials` | — | — |
| —（b-app 未接） | — | `/biz/invoice-channel-accounts/{}/verification` | — | — |
| —（b-app 未接） | — | `/biz/invoice-channel-requests` | — | — |
| —（b-app 未接） | — | `/biz/invoice-channel-requests/{}/cancellation` | — | — |
| —（b-app 未接） | — | `/biz/invoice-channel-routes/activations` | — | — |
| —（b-app 未接） | — | `/biz/invoice-channel-routes/activations/check` | — | — |
| —（b-app 未接） | — | `/biz/invoice-applications/{}/rejections` | — | — |
| —（b-app 未接） | — | `/biz/invoice-applications/{}/cancellations` | — | — |
| —（b-app 未接） | — | `/biz/invoice-setup/store-items/{}` | — | — |
| —（b-app 未接） | — | `/biz/invoice-setup/profile/update` | — | — |
| —（b-app 未接） | — | `/biz/invoice-setup/store-settings/update` | — | — |

### `biz:ship`　发货、标记自送送达

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 自送已送达 | POST | `/biz/order/:orderNo/delivered` | `mDelivered` | delivery、order |
| 叫快递上门取件 | POST | `/biz/order/:orderNo/express` | `mBookExpress` | — |
| 取件单 | GET | `/biz/order/:orderNo/express` | `mExpressPickup` | order |
| 取消取件 | POST | `/biz/order/:orderNo/express/cancel` | `mCancelExpress` | order |
| 快递报价 | GET | `/biz/order/:orderNo/express/quotes` | `mExpressQuotes` | — |
| 配送方式切换 | POST | `/biz/order/:orderNo/fulfillment-change` | `mChangeFulfillment` | order |
| 配送方式切换资格 | GET | `/biz/order/:orderNo/fulfillment-options` | `mFulfillmentOptions` | order |
| 开始备货 | POST | `/biz/order/:orderNo/prepare` | `mPrepare` | order |
| 快递发货 | POST | `/biz/order/:orderNo/ship` | `mShip` | order |
| 运单预检 | POST | `/biz/order/:orderNo/ship/precheck` | `mShipPrecheck` | order |
| 更正运单 | POST | `/biz/order/:orderNo/waybill` | `mCorrectWaybill` | order |
| —（b-app 未接） | — | `/biz/order/delivery-task/assign` | — | — |
| —（b-app 未接） | — | `/biz/order/delivery-task/cancel` | — | — |
| —（b-app 未接） | — | `/biz/order/store-delivery-task/list` | — | — |
| —（b-app 未接） | — | `/biz/order/delivery-task/courier/list` | — | — |

### `biz:print:config`　外部收款更正与作废，不含退款

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/print/routes/{}/versions/{}/dry-run` | — | — |
| —（b-app 未接） | — | `/biz/print/routes/{}/versions/{}/publish` | — | — |
| —（b-app 未接） | — | `/biz/print/routes` | — | — |
| —（b-app 未接） | — | `/biz/print/routes/{}/versions` | — | — |
| —（b-app 未接） | — | `/biz/print/scene-policies` | — | — |
| —（b-app 未接） | — | `/biz/print/scene-policies/{}` | — | — |
| —（b-app 未接） | — | `/biz/print/scenes/{}/examples` | — | — |
| —（b-app 未接） | — | `/biz/print/scenes/{}/fields` | — | — |
| —（b-app 未接） | — | `/biz/print/template-resolutions/preview` | — | — |
| —（b-app 未接） | — | `/biz/print/templates/{}/versions/{}` | — | — |
| —（b-app 未接） | — | `/biz/print/templates/{}/versions/{}/preview` | — | — |
| —（b-app 未接） | — | `/biz/print/templates/{}/versions/{}/publish` | — | — |
| —（b-app 未接） | — | `/biz/print/templates` | — | — |
| —（b-app 未接） | — | `/biz/print/templates/{}/versions` | — | — |

### `biz:aftersale`　售后同意/驳回/收货

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 待处理售后 | GET | `/biz/after-sale` | `mAfterSaleList` | — |
| 售后详情 | GET | `/biz/after-sale/:afterSaleNo` | `mAfterSaleDetail` | after-sale |
| 同意售后 | POST | `/biz/after-sale/:afterSaleNo/approve` | `mApproveAfterSale` | after-sale |
| 在途仅退款：商家确认退款 | POST | `/biz/after-sale/:afterSaleNo/confirm-refund` | `mConfirmRefund` | after-sale |
| 确认收到退货 | POST | `/biz/after-sale/:afterSaleNo/receive` | `mConfirmReturn` | after-sale |
| 驳回售后 | POST | `/biz/after-sale/:afterSaleNo/reject` | `mRejectAfterSale` | after-sale |
| 订单的当前售后 | GET | `/biz/after-sale/by-order/:orderNo` | `mActiveAfterSaleForOrder` | order |
| 分页售后待办 | GET | `/biz/after-sale/worklist` | `mAfterSaleWorklist` | after-sale、messages、orders |
| —（b-app 未接） | — | `/biz/x/commerce/stores/{}/after-sales` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/after-sales/{}` | — | — |
| —（b-app 未接） | — | `/biz/x/commerce/after-sales/{}{}-decision` | — | — |
| —（b-app 未接） | — | `/biz/stores/{}/channel-after-sale-decisions` | — | — |

### `biz:receive`　到货登记、分拣单、短少上报

**可用角色**：老板、理货员

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 确认线下收款 | POST | `/biz/order/:orderNo/confirm-offline-pay` | `mConfirmOfflinePay` | order |
| 破损短少上报 | POST | `/biz/pickup/:orderNo/report` | `mReportShortage` | picking |
| 标记到货 | POST | `/biz/pickup/arrived` | `mMarkArrived` | picking |
| 分拣单 | GET | `/biz/pickup/picking` | `mPickingList` | picking |
| —（b-app 未接） | — | `/biz/order/offline-pay/confirm` | — | — |
| —（b-app 未接） | — | `/biz/stores/{}/pos/access` | — | — |
| —（b-app 未接） | — | `/biz/realtime/stream` | — | — |
| —（b-app 未接） | — | `/biz/realtime/ack` | — | — |
| —（b-app 未接） | — | `/biz/realtime/inbox/claim` | — | — |

### `biz:print:resolve`　外部收款更正与作废，不含退款

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/print/agents/{}/credential-rotations` | — | — |
| —（b-app 未接） | — | `/biz/print/agents/{}/revocations` | — | — |
| —（b-app 未接） | — | `/biz/print/monitor/alerts/{}/ack` | — | — |
| —（b-app 未接） | — | `/biz/print/jobs/{}/manual-confirmations` | — | — |
| —（b-app 未接） | — | `/biz/print/jobs/{}/receipts` | — | — |
| —（b-app 未接） | — | `/biz/print/jobs/{}/result-queries` | — | — |
| —（b-app 未接） | — | `/biz/print/jobs/{}/retries` | — | — |
| —（b-app 未接） | — | `/biz/print/jobs/{}/stale-releases` | — | — |

### `biz:invoice:issue`　发票（ADR-063）：查、开、作废与折让、税制与号段设置

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 销售发票：向服务商查单并对账 | POST | `/biz/invoices/{invoiceNo}/provider-checks` | `mSiProviderCheck` | sales-invoice |
| 销售发票：注销后同号重开 | POST | `/biz/invoices/{invoiceNo}/reissue` | `mSiReissue` | sales-invoice |
| 销售发票：重传待人工处理的上传 | POST | `/biz/invoices/{invoiceNo}/retransmissions` | `mSiRetransmit` | sales-invoice |
| 销售发票：付款前预存买受人 | PUT | `/biz/invoices/buyer-preferences` | `mSiBuyerPreference` | sales-invoice-issue |
| —（b-app 未接） | — | `/biz/store-orders/{}/invoice-data` | — | — |
| —（b-app 未接） | — | `/biz/invoice-applications/{}/issuances` | — | — |
| —（b-app 未接） | — | `/biz/invoices/{}/deliveries/{}/resends` | — | — |
| —（b-app 未接） | — | `/biz/invoices/buyer-preferences/update` | — | — |

### `biz:review`　评价回复、差评申诉

**可用角色**：老板、客服

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 评价列表 | GET | `/biz/review` | `mReviewList` | reviews |
| 申诉差评 | POST | `/biz/review/:reviewNo/appeal` | `mAppealReview` | reviews |
| 回复评价 | POST | `/biz/review/:reviewNo/reply` | `mReplyReview` | reviews |
| —（b-app 未接） | — | `/biz/review/replies` | — | — |
| —（b-app 未接） | — | `/biz/review/appeals` | — | — |
| —（b-app 未接） | — | `/biz/review/{}` | — | — |

### `biz:print:device`　外部收款更正与作废，不含退款

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/print/agents` | — | — |
| —（b-app 未接） | — | `/biz/print/agents/{}` | — | — |
| —（b-app 未接） | — | `/biz/print/agents/{}/enrollments` | — | — |
| —（b-app 未接） | — | `/biz/print/printers/{}/probes` | — | — |
| —（b-app 未接） | — | `/biz/print/printers/{}/status-changes` | — | — |
| —（b-app 未接） | — | `/biz/print/printers/{}/test-jobs` | — | — |

### `biz:pricing:tax:update`　修改全主体所有门店的税配置，仅主体属主，不可按门店委派

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/pricing-tax-settings` | — | — |
| —（b-app 未接） | — | `/biz/pricing-tax-settings/reset` | — | — |
| —（b-app 未接） | — | `/biz/goods/{}/skus/{}/pricing-policy` | — | — |
| —（b-app 未接） | — | `/biz/pricing-tax-settings/update` | — | — |

### `biz:pricing:config:publish`　Shared pricing configuration: read, draft edit and publication are independent grants.

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/pricing/fee-rules/{}` | — | — |
| —（b-app 未接） | — | `/biz/pricing-configs/initialize` | — | — |
| —（b-app 未接） | — | `/biz/pricing-configs/{}/publish` | — | — |
| —（b-app 未接） | — | `/biz/pricing-configs/{}/rollback` | — | — |

### `pay:sv:account:read`　查看主体级权益目录，不授予变更能力

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/stored-value/account/list` | — | — |
| —（b-app 未接） | — | `/biz/stored-value/account/get` | — | — |
| —（b-app 未接） | — | `/biz/stored-value/record/list` | — | — |
| —（b-app 未接） | — | `/biz/stored-value/record/get` | — | — |

### `biz:invoice:void`　发票（ADR-063）：查、开、作废与折让、税制与号段设置

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 销售发票：开折让 | POST | `/biz/invoices/{invoiceNo}/allowances` | `mSiAllowance` | sales-invoice |
| 销售发票：作废折让 | POST | `/biz/invoices/{invoiceNo}/allowances/{allowanceNo}/void` | `mSiVoidAllowance` | sales-invoice |
| 销售发票：注销 | POST | `/biz/invoices/{invoiceNo}/revocation` | `mSiRevoke` | sales-invoice |
| 销售发票：当期作废 | POST | `/biz/invoices/{invoiceNo}/void` | `mSiVoid` | sales-invoice |

### `pay:cash:receive`　确认整笔线下实收；独立收款授权，旧到货登记与订单查看权限不能代替

**可用角色**：老板、店员

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/register/hold-claims` | — | — |
| —（b-app 未接） | — | `/biz/register/hold-releases` | — | — |
| —（b-app 未接） | — | `/biz/register/hold-payments` | — | — |

### `pay:sv:consume:create`　查看主体级权益目录，不授予变更能力

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/stored-value/payment/create` | — | — |
| —（b-app 未接） | — | `/biz/stored-value/payment/get` | — | — |
| —（b-app 未接） | — | `/biz/stored-value/payment/cancel` | — | — |

### `biz:print:submit`　外部收款更正与作废，不含退款

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/print/jobs/{}/cancellations` | — | — |
| —（b-app 未接） | — | `/biz/print/ticket/print` | — | — |
| —（b-app 未接） | — | `/biz/print/ticket/local/report` | — | — |

### `biz:print:reprint`　外部收款更正与作废，不含退款

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/print/jobs/{}/reprints` | — | — |
| —（b-app 未接） | — | `/biz/print/reprints` | — | — |
| —（b-app 未接） | — | `/biz/print/ticket/reprint` | — | — |

### `biz:print:export`　外部收款更正与作废，不含退款

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/print/exports` | — | — |
| —（b-app 未接） | — | `/biz/print/exports/{}` | — | — |
| —（b-app 未接） | — | `/biz/print/exports/{}/download-grants` | — | — |

### `biz:delivery:self`　装置软件更新

**可用角色**：老板、配送员

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/order/delivery-tasks` | — | — |
| —（b-app 未接） | — | `/biz/order/delivery-completions` | — | — |
| —（b-app 未接） | — | `/biz/order/delivery-task/start` | — | — |

### `biz:pricing:config:read`　Shared pricing configuration: read, draft edit and publication are independent grants.

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/pricing-configs/{}/draft` | — | — |
| —（b-app 未接） | — | `/biz/pricing-configs/{}/preview` | — | — |

### `biz:pricing:config:update`　Shared pricing configuration: read, draft edit and publication are independent grants.

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/pricing-configs/{}/reset` | — | — |
| —（b-app 未接） | — | `/biz/pricing-configs/{}/upgrade` | — | — |

### `biz:stock:align`　盘点后按库存重算全店线上可售量：预览差异、确认写回（TDD-店长门店可售量对齐）

**可用角色**：老板、店长

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| 确认期初对齐（以商城为准 / 已实地盘点） | POST | `/biz/store/:storeNo/stock-alignment/confirm` | `mConfirmAlignment` | — |
| 预览期初对齐批次 | POST | `/biz/store/:storeNo/stock-alignment/preview` | `mPreviewStockAlignment` | stock-align |

### `pay:sv:plan:read`　查看主体级权益目录，不授予变更能力

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/stored-value/plan/list` | — | — |
| —（b-app 未接） | — | `/biz/stored-value/plan/get` | — | — |

### `pay:sv:plan:manage`　查看主体级权益目录，不授予变更能力

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/stored-value/plan/create` | — | — |
| —（b-app 未接） | — | `/biz/stored-value/plan/status/update` | — | — |

### `pay:sv:recharge:create`　查看主体级权益目录，不授予变更能力

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/stored-value/recharge/create` | — | — |
| —（b-app 未接） | — | `/biz/stored-value/recharge/cancel` | — | — |

### `pay:sv:recharge:read`　查看主体级权益目录，不授予变更能力

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/stored-value/recharge/get` | — | — |
| —（b-app 未接） | — | `/biz/stored-value/recharge/list` | — | — |

### `biz:print:simulate`　外部收款更正与作废，不含退款

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/print/simulations` | — | — |
| —（b-app 未接） | — | `/biz/print/simulations/{}` | — | — |

### `pay:sv:recharge:receive`　查看主体级权益目录，不授予变更能力

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/stored-value/recharge/receive` | — | — |

### `biz:print:extra`　外部收款更正与作废，不含退款

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/print/jobs/{}/extra-copies` | — | — |

### `biz:sv:refund`　装置软件更新

**可用角色**：老板

| 功能点 | 方法 | 端点 | 契约方法 | 页面 |
|---|---|---|---|---|
| —（b-app 未接） | — | `/biz/stored-value/recharge/reverse` | — | — |

## 三、页面 × 门禁　—— 前端裁剪与后端判权对不对得上

**页面的 `denied` 门禁必须 ⊇ 该页所有调用所需的权限码。**
不满足时的表现不是「拒绝」而是「整页空白」：后端返回 70006，
而页面把它 catch 成空数据或整个 `Promise.all` reject。

「⚠ 会撞码」列里的角色**进得了这一页，但页面里有他打不通的请求**。

| 页面 | 门禁 | 该页需要的码 | 进得来的角色 | ⚠ 会撞码 |
|---|---|---|---|---|
| `activities` | `biz:campaign` | `biz:campaign` | 老板 | — |
| `activity-edit` | `biz:campaign` | `biz:stock`、`biz:campaign`、`biz:customer` | 老板 | — |
| `after-sale` | `biz:aftersale` | `biz:aftersale` | 老板 | — |
| `coupon` | `biz:campaign` | `biz:campaign` | 老板 | — |
| `coupon-edit` | `biz:campaign` | `biz:campaign` | 老板 | — |
| `coupon-issues` | `biz:campaign` | `biz:campaign`、`biz:customer` | 老板 | — |
| `coupon-send` | `biz:campaign` | `biz:campaign`、`biz:customer` | 老板 | — |
| `coupons` | `biz:campaign` | `biz:campaign` | 老板 | — |
| `cross-store` | `biz:customer` | `biz:customer` | 老板 | — |
| `customers` | `biz:customer` | `biz:customer` | 老板 | — |
| `delivery` | `biz:ship` | `biz:store`、`biz:order:view`、`biz:ship` | 老板 | — |
| `deposit` | `biz:finance` | `biz:finance` | 老板 | — |
| `entity-detail` | `biz:store:admin` | `biz:store`、`biz:finance` | 老板 | — |
| `goods-edit` | `biz:goods` | `biz:store`、`biz:goods`、`biz:stock` | 老板 | — |
| `goods-list` | `biz:stock` | `biz:store`、`biz:stock`、`biz:goods` | 老板、店长、理货员 | 店长（缺 biz:store、biz:goods）　理货员（缺 biz:store、biz:goods） |
| `goods-publish` | `biz:goods` | `biz:goods`、`biz:stock` | 老板 | — |
| `goods-revision` | `biz:goods` | `biz:goods` | 老板 | — |
| `goods-revisions` | `biz:goods` | `biz:goods` | 老板 | — |
| `group` | `biz:campaign` | `biz:campaign` | 老板 | — |
| `group-open` | `biz:campaign` | `biz:campaign`、`biz:stock` | 老板 | — |
| `groups` | `biz:campaign` | `biz:campaign` | 老板 | — |
| `home` | **无** | `biz:customer`、`biz:finance`、`biz:store`、`biz:stock` | 老板、店长、店员、理货员、配送员、客服 | 店长（缺 biz:customer、biz:finance、biz:store）　店员（缺 biz:customer、biz:finance、biz:store、biz:stock）　理货员（缺 biz:customer、biz:finance、biz:store）　配送员（缺 biz:customer、biz:finance、biz:store、biz:stock）　客服（缺 biz:customer、biz:finance、biz:store、biz:stock） |
| `income` | `biz:finance` | `biz:finance` | 老板 | — |
| `invoice-setup` | `biz:invoice:setup` | `biz:invoice:read`、`biz:invoice:setup` | 老板 | — |
| `locations` | `biz:store:admin` | `biz:stock`、`biz:store:admin` | 老板 | — |
| `marketing` | `biz:campaign` | `biz:campaign` | 老板 | — |
| `me` | **无** | `biz:store:admin` | 老板、店长、店员、理货员、配送员、客服 | 店长（缺 biz:store:admin）　店员（缺 biz:store:admin）　理货员（缺 biz:store:admin）　配送员（缺 biz:store:admin）　客服（缺 biz:store:admin） |
| `member-add` | `biz:customer` | `biz:customer` | 老板 | — |
| `member-detail` | `biz:customer` | `biz:customer` | 老板 | — |
| `member-reach` | `biz:customer` | `biz:customer`、`biz:campaign` | 老板 | — |
| `member-segment` | `biz:customer` | `biz:customer` | 老板 | — |
| `member-segments` | `biz:customer` | `biz:customer` | 老板 | — |
| `member-settings` | `biz:store:admin` | `biz:store:admin` | 老板 | — |
| `member-tag` | `biz:customer` | `biz:customer` | 老板 | — |
| `member-tags` | `biz:customer` | `biz:customer` | 老板 | — |
| `messages` | **无** | `biz:aftersale` | 老板、店长、店员、理货员、配送员、客服 | 店长（缺 biz:aftersale）　店员（缺 biz:aftersale）　理货员（缺 biz:aftersale）　配送员（缺 biz:aftersale）　客服（缺 biz:aftersale） |
| `my-specs` | `biz:goods` | `biz:goods` | 老板 | — |
| `notify-settings` | `biz:store` | `biz:store:admin` | 老板 | — |
| `offline-sale` | `biz:stock` | `biz:stock` | 老板、店长、理货员 | — |
| `order` | `biz:order:view` | `biz:ship`、`biz:order:view`、`biz:receive`、`biz:aftersale`、`biz:store` | 老板、店长 | 店长（缺 biz:ship、biz:receive、biz:aftersale、biz:store） |
| `orders` | `biz:order:view` | `biz:order:view`、`biz:aftersale` | 老板、店长 | 店长（缺 biz:aftersale） |
| `payment` | `biz:finance` | `biz:finance` | 老板 | — |
| `payout-account` | `biz:finance` | `biz:finance` | 老板 | — |
| `period` | `biz:campaign` | `biz:campaign` | 老板 | — |
| `periods` | `biz:campaign` | `biz:campaign` | 老板 | — |
| `picking` | `biz:receive` | `biz:receive`、`biz:verify` | 老板、理货员 | 理货员（缺 biz:verify） |
| `plan` | `biz:store:admin` | `biz:store:admin` | 老板 | — |
| `platform-activities` | `biz:campaign` | `biz:campaign` | 老板 | — |
| `platform-activity-apply` | `biz:campaign` | `biz:campaign`、`biz:stock` | 老板 | — |
| `purchase-edit` | `biz:stock` | `biz:stock`、`biz:campaign` | 老板、店长、理货员 | 店长（缺 biz:campaign）　理货员（缺 biz:campaign） |
| `qualifications` | `biz:store` | `biz:store` | 老板 | — |
| `quotes` | `biz:campaign` | `biz:campaign` | 老板 | — |
| `reach-task` | `biz:customer` | `biz:customer`、`biz:campaign` | 老板 | — |
| `reach-tasks` | `biz:customer` | `biz:customer`、`biz:campaign` | 老板 | — |
| `reviews` | `biz:review` | `biz:review` | 老板、客服 | — |
| `role-detail` | `biz:store:admin` | `biz:store:admin` | 老板 | — |
| `sales-invoice` | `biz:invoice:read` | `biz:invoice:read`、`biz:invoice:void`、`biz:invoice:issue` | 老板 | — |
| `sales-invoice-issue` | `biz:invoice:issue` | `biz:invoice:read`、`biz:invoice:issue` | 老板 | — |
| `sales-invoice-print-sim` | `biz:print:simulate` | `biz:invoice:read` | 老板 | — |
| `sales-invoices` | `biz:invoice:read` | `biz:invoice:read` | 老板 | — |
| `schedule` | `biz:store` | `biz:store` | 老板 | — |
| `ship-settings` | `biz:store` | `biz:store` | 老板 | — |
| `sku-identity` | `biz:goods` | `biz:goods` | 老板 | — |
| `staff` | `biz:store:admin` | `biz:store:admin` | 老板 | — |
| `staff-detail` | `biz:store:admin` | `biz:store:admin` | 老板 | — |
| `stats` | `biz:customer` | `biz:customer` | 老板 | — |
| `stock` | `biz:stock` | `biz:stock` | 老板、店长、理货员 | — |
| `stock-align` | `biz:stock` | `biz:stock`、`biz:stock:align` | 老板、店长、理货员 | 理货员（缺 biz:stock:align） |
| `stock-check` | `biz:stock` | `biz:stock` | 老板、店长、理货员 | — |
| `stock-cross` | `biz:stock` | `biz:stock` | 老板、店长、理货员 | — |
| `stock-detail` | `biz:stock` | `biz:stock` | 老板、店长、理货员 | — |
| `stock-docs` | `biz:stock` | `biz:stock` | 老板、店长、理货员 | — |
| `stock-out` | `biz:stock` | `biz:stock` | 老板、店长、理货员 | — |
| `stock-report` | `biz:customer` | `biz:customer` | 老板 | — |
| `stock-settings` | `biz:goods` | `biz:stock` | 老板 | — |
| `stock-sync-records` | `biz:stock` | `biz:stock` | 老板、店长、理货员 | — |
| `store` | `biz:store` | `biz:store` | 老板 | — |
| `store-categories` | `biz:store:admin` | `biz:store`、`biz:stock` | 老板 | — |
| `store-notice` | `biz:store` | `biz:store` | 老板 | — |
| `store-scope` | `biz:store` | `biz:store` | 老板 | — |
| `stored-value` | **无** | `biz:stock` | 老板、店长、店员、理货员、配送员、客服 | 店员（缺 biz:stock）　配送员（缺 biz:stock）　客服（缺 biz:stock） |
| `stored-value-recharge` | `pay:sv:recharge:create` | `biz:customer` | 老板 | — |
| `stores` | `biz:store:admin` | `biz:finance`、`biz:store:admin`、`biz:customer` | 老板 | — |
| `suppliers` | `biz:stock` | `biz:stock` | 老板、店长、理货员 | — |
| `transfer` | `biz:stock` | `biz:stock` | 老板、店长、理货员 | — |
| `verify` | `biz:verify` | `biz:verify` | 老板 | — |

> 「进得来的角色」只按 `denied` 门禁算，**不含页面内部按 `can()` 逐块裁的部分** ——
> 工作台那种「每个格子跟着自己的权限走」的写法在这张表里会显示为「会撞码」，但它是对的。
> 这张表定位问题，不定罪。

## 四、后端有能力、b-app 没有入口

| 端点 | 权限码 | 可用角色 |
|---|---|---|
| `/biz/activities/{}/effect` | `biz:campaign` | 老板 |
| `/biz/activities/{}/publish` | `biz:campaign` | 老板 |
| `/biz/activity-presets` | `biz:campaign` | 老板 |
| `/biz/auth/pos-pin` | `biz:order:view` | 老板、店长 |
| `/biz/auth/pos-pin/policy` | `biz:store:admin` | 老板 |
| `/biz/auth/pos-pin/recovery` | `biz:order:view` | 老板、店长 |
| `/biz/auth/pos-pin/recovery/challenges` | `biz:order:view` | 老板、店长 |
| `/biz/auth/pos-pin/recovery/challenges/{}/verify` | `biz:order:view` | 老板、店长 |
| `/biz/auth/pos-pin/recovery/methods` | `biz:order:view` | 老板、店长 |
| `/biz/auth/pos-pin/verify` | `biz:order:view` | 老板、店长 |
| `/biz/auto-coupon/list` | `biz:campaign` | 老板 |
| `/biz/auto-coupon/update` | `biz:campaign` | 老板 |
| `/biz/card-product-presets` | `biz:goods` | 老板 |
| `/biz/cash-count/create` | `undefined` | 老板 |
| `/biz/cash-entry/create` | `undefined` | 老板 |
| `/biz/cash-entry/list` | `undefined` | 老板 |
| `/biz/cash-shift/close` | `undefined` | 老板 |
| `/biz/cash-shift/current` | `undefined` | 老板 |
| `/biz/cash-shift/get` | `undefined` | 老板 |
| `/biz/cash-shift/list` | `undefined` | 老板 |
| `/biz/cash-shift/open` | `undefined` | 老板 |
| `/biz/chain/peer-stock` | `biz:goods` | 老板 |
| `/biz/chain/store-dispatch` | `biz:goods` | 老板 |
| `/biz/chain/store-dispatches` | `biz:goods` | 老板 |
| `/biz/chain/store-dispatches/apply` | `biz:goods` | 老板 |
| `/biz/coupon/usage/list` | `biz:campaign` | 老板 |
| `/biz/day-close/create` | `undefined` | 老板 |
| `/biz/day-close/get` | `undefined` | 老板 |
| `/biz/day-close/list` | `undefined` | 老板 |
| `/biz/funds/accounts` | `biz:finance` | 老板 |
| `/biz/funds/daily` | `biz:finance` | 老板 |
| `/biz/funds/overview` | `biz:finance` | 老板 |
| `/biz/funds/payouts` | `biz:finance` | 老板 |
| `/biz/funds/rates` | `biz:finance` | 老板 |
| `/biz/funds/reconcile` | `biz:finance` | 老板 |
| `/biz/goods/{}/skus/{}/pricing-policy` | `biz:pricing:tax:update` | 老板 |
| `/biz/inventory/export` | `biz:customer` | 老板 |
| `/biz/inventory/food-stock-projections` | `biz:stock` | 老板、店长、理货员 |
| `/biz/inventory/food-stock-projections/{}` | `biz:stock` | 老板、店长、理货员 |
| `/biz/inventory/items/{}/valuation` | `biz:stock` | 老板、店长、理货员 |
| `/biz/inventory/safety-stock/update` | `biz:stock` | 老板、店长、理货员 |
| `/biz/invoice-applications` | `biz:invoice:read` | 老板 |
| `/biz/invoice-applications/{}` | `biz:invoice:read` | 老板 |
| `/biz/invoice-applications/{}/cancellations` | `biz:invoice:setup` | 老板 |
| `/biz/invoice-applications/{}/events` | `biz:invoice:read` | 老板 |
| `/biz/invoice-applications/{}/issuances` | `biz:invoice:issue` | 老板 |
| `/biz/invoice-applications/{}/rejections` | `biz:invoice:setup` | 老板 |
| `/biz/invoice-applications/{}/revisions` | `biz:invoice:read` | 老板 |
| `/biz/invoice-channel-accounts` | `biz:invoice:read` | 老板 |
| `/biz/invoice-channel-accounts/{}/credentials` | `biz:invoice:setup` | 老板 |
| `/biz/invoice-channel-accounts/{}/verification` | `biz:invoice:setup` | 老板 |
| `/biz/invoice-channel-requests` | `biz:invoice:setup` | 老板 |
| `/biz/invoice-channel-requests/{}/cancellation` | `biz:invoice:setup` | 老板 |
| `/biz/invoice-channel-routes` | `biz:invoice:read` | 老板 |
| `/biz/invoice-channel-routes/activations` | `biz:invoice:setup` | 老板 |
| `/biz/invoice-channel-routes/activations/check` | `biz:invoice:setup` | 老板 |
| `/biz/invoice-setup/profile/update` | `biz:invoice:setup` | 老板 |
| `/biz/invoice-setup/store-items` | `biz:invoice:read` | 老板 |
| `/biz/invoice-setup/store-items/{}` | `biz:invoice:setup` | 老板 |
| `/biz/invoice-setup/store-settings` | `biz:invoice:read` | 老板 |
| `/biz/invoice-setup/store-settings/update` | `biz:invoice:setup` | 老板 |
| `/biz/invoices/buyer-preferences/update` | `biz:invoice:issue` | 老板 |
| `/biz/invoices/{}/deliveries` | `biz:invoice:read` | 老板 |
| `/biz/invoices/{}/deliveries/{}/resends` | `biz:invoice:issue` | 老板 |
| `/biz/invoices/{}/documents` | `biz:invoice:read` | 老板 |
| `/biz/invoices/{}/timeline` | `biz:invoice:read` | 老板 |
| `/biz/marketing-summary` | `biz:campaign` | 老板 |
| `/biz/member-grade/get` | `biz:customer` | 老板 |
| `/biz/member-grade/publish` | `biz:store:admin` | 老板 |
| `/biz/member-grade/stop` | `biz:store:admin` | 老板 |
| `/biz/member-settings/update` | `biz:store:admin` | 老板 |
| `/biz/member-tag/idle-rule/update` | `biz:customer` | 老板 |
| `/biz/member/birthday/update` | `biz:customer` | 老板 |
| `/biz/member/coupon/list` | `biz:order:create` | 老板、店员 |
| `/biz/member/order/list` | `biz:customer` | 老板 |
| `/biz/merchant/onboarding` | `biz:finance` | 老板 |
| `/biz/merchant/pay-service/apply` | `biz:finance` | 老板 |
| `/biz/notify/email/update` | `biz:store:admin` | 老板 |
| `/biz/notify/setting/update` | `biz:store:admin` | 老板 |
| `/biz/notify/sms-phones/update` | `biz:store:admin` | 老板 |
| `/biz/notify/wecom/update` | `biz:store:admin` | 老板 |
| `/biz/order/cancel` | `biz:order:create` | 老板、店员 |
| `/biz/order/delivery-completions` | `biz:delivery:self` | 老板、配送员 |
| `/biz/order/delivery-task/assign` | `biz:ship` | 老板 |
| `/biz/order/delivery-task/cancel` | `biz:ship` | 老板 |
| `/biz/order/delivery-task/courier/list` | `biz:ship` | 老板 |
| `/biz/order/delivery-task/start` | `biz:delivery:self` | 老板、配送员 |
| `/biz/order/delivery-tasks` | `biz:delivery:self` | 老板、配送员 |
| `/biz/order/money-summary` | `undefined` | 老板 |
| `/biz/order/offline-pay/confirm` | `biz:receive` | 老板、理货员 |
| `/biz/order/remark/update` | `biz:order:create` | 老板、店员 |
| `/biz/order/store-delivery-task/list` | `biz:ship` | 老板 |
| `/biz/order/summary` | `biz:order:view` | 老板、店长 |
| `/biz/order/{}/full` | `biz:order:view` | 老板、店长 |
| `/biz/pay/v2/channel-account-claims` | `biz:finance` | 老板 |
| `/biz/pay/v2/channel-account-claims/by-request/{}` | `biz:finance` | 老板 |
| `/biz/pay/v2/channel-account-claims/{}` | `biz:finance` | 老板 |
| `/biz/pay/v2/channel-account-claims/{}/commands/{}` | `biz:finance` | 老板 |
| `/biz/pay/v2/channel-account-claims/{}/files` | `biz:finance` | 老板 |
| `/biz/pay/v2/channel-account-claims/{}/files/{}` | `biz:finance` | 老板 |
| `/biz/pay/v2/channel-account-claims/{}/submit` | `biz:finance` | 老板 |
| `/biz/payment/collect-status` | `undefined` | 老板 |
| `/biz/payment/events` | `undefined` | 老板 |
| `/biz/payment/links` | `undefined` | 老板 |
| `/biz/payment/links/{}/reissue` | `undefined` | 老板 |
| `/biz/payment/links/{}/void` | `undefined` | 老板 |
| `/biz/payment/offline-records/{}/correct` | `undefined` | 老板 |
| `/biz/payment/offline-records/{}/refund` | `undefined` | 老板 |
| `/biz/payment/offline-records/{}/void` | `undefined` | 老板 |
| `/biz/payment/orders` | `undefined` | 老板 |
| `/biz/payment/orders/lookup` | `undefined` | 老板 |
| `/biz/payment/orders/summary` | `undefined` | 老板 |
| `/biz/payment/orders/{}` | `undefined` | 老板 |
| `/biz/payment/orders/{}/query` | `undefined` | 老板 |
| `/biz/payment/qr-code/disabled/update` | `undefined` | 老板 |
| `/biz/payment/shift-cash` | `undefined` | 老板 |
| `/biz/payment/store-method-preference/update` | `undefined` | 老板 |
| `/biz/payment/store-method/update` | `undefined` | 老板 |
| `/biz/payment/terminal-profile` | `undefined` | 老板 |
| `/biz/personnel` | `biz:store:admin` | 老板 |
| `/biz/personnel/account-links` | `biz:store:admin` | 老板 |
| `/biz/personnel/assignments` | `biz:store:admin` | 老板 |
| `/biz/personnel/status-changes` | `biz:store:admin` | 老板 |
| `/biz/personnel/{}/account-links` | `biz:store:admin` | 老板 |
| `/biz/personnel/{}/assignments` | `biz:store:admin` | 老板 |
| `/biz/personnel/{}/status-changes` | `biz:store:admin` | 老板 |
| `/biz/plan/purchases` | `biz:store:admin` | 老板 |
| `/biz/plan/purchases/offers` | `biz:store:admin` | 老板 |
| `/biz/plan/purchases/{}` | `biz:store:admin` | 老板 |
| `/biz/plan/purchases/{}/cancel` | `biz:store:admin` | 老板 |
| `/biz/plan/purchases/{}/cash-refunds` | `biz:store:admin` | 老板 |
| `/biz/plan/purchases/{}/claims` | `biz:store:admin` | 老板 |
| `/biz/plan/purchases/{}/evidence` | `biz:store:admin` | 老板 |
| `/biz/plan/purchases/{}/evidence/content` | `biz:store:admin` | 老板 |
| `/biz/plan/purchases/{}/evidence/url` | `biz:store:admin` | 老板 |
| `/biz/platform-subsidy/list` | `biz:finance` | 老板 |
| `/biz/pricing-configs/initialize` | `biz:pricing:config:publish` | 老板 |
| `/biz/pricing-configs/{}/draft` | `biz:pricing:config:read` | 老板 |
| `/biz/pricing-configs/{}/preview` | `biz:pricing:config:read` | 老板 |
| `/biz/pricing-configs/{}/publish` | `biz:pricing:config:publish` | 老板 |
| `/biz/pricing-configs/{}/reset` | `biz:pricing:config:update` | 老板 |
| `/biz/pricing-configs/{}/rollback` | `biz:pricing:config:publish` | 老板 |
| `/biz/pricing-configs/{}/upgrade` | `biz:pricing:config:update` | 老板 |
| `/biz/pricing-manual-adjustments` | `biz:campaign` | 老板 |
| `/biz/pricing-manual-adjustments/{}` | `biz:campaign` | 老板 |
| `/biz/pricing-manual-adjustments/{}{}` | `biz:campaign` | 老板 |
| `/biz/pricing-tax-settings` | `biz:pricing:tax:update` | 老板 |
| `/biz/pricing-tax-settings/reset` | `biz:pricing:tax:update` | 老板 |
| `/biz/pricing-tax-settings/update` | `biz:pricing:tax:update` | 老板 |
| `/biz/pricing/fee-rules/{}` | `biz:pricing:config:publish` | 老板 |
| `/biz/print/adapters` | `biz:print:read` | 老板 |
| `/biz/print/agents` | `biz:print:device` | 老板 |
| `/biz/print/agents/{}` | `biz:print:device` | 老板 |
| `/biz/print/agents/{}/credential-rotations` | `biz:print:resolve` | 老板 |
| `/biz/print/agents/{}/enrollments` | `biz:print:device` | 老板 |
| `/biz/print/agents/{}/revocations` | `biz:print:resolve` | 老板 |
| `/biz/print/batches/{}` | `biz:print:read` | 老板 |
| `/biz/print/exports` | `biz:print:export` | 老板 |
| `/biz/print/exports/{}` | `biz:print:export` | 老板 |
| `/biz/print/exports/{}/download-grants` | `biz:print:export` | 老板 |
| `/biz/print/health` | `biz:print:read` | 老板 |
| `/biz/print/invoices/{}/proof-history` | `biz:print:read` | 老板 |
| `/biz/print/jobs` | `biz:print:read` | 老板 |
| `/biz/print/jobs/{}` | `biz:print:read` | 老板 |
| `/biz/print/jobs/{}/attempts` | `biz:print:read` | 老板 |
| `/biz/print/jobs/{}/cancellations` | `biz:print:submit` | 老板 |
| `/biz/print/jobs/{}/document` | `biz:print:read` | 老板 |
| `/biz/print/jobs/{}/extra-copies` | `biz:print:extra` | 老板 |
| `/biz/print/jobs/{}/manual-confirmations` | `biz:print:resolve` | 老板 |
| `/biz/print/jobs/{}/receipts` | `biz:print:resolve` | 老板 |
| `/biz/print/jobs/{}/reprints` | `biz:print:reprint` | 老板 |
| `/biz/print/jobs/{}/result-queries` | `biz:print:resolve` | 老板 |
| `/biz/print/jobs/{}/retries` | `biz:print:resolve` | 老板 |
| `/biz/print/jobs/{}/stale-releases` | `biz:print:resolve` | 老板 |
| `/biz/print/monitor/alerts` | `biz:print:read` | 老板 |
| `/biz/print/monitor/alerts/{}/ack` | `biz:print:resolve` | 老板 |
| `/biz/print/orders/{}/summary` | `biz:print:read` | 老板 |
| `/biz/print/printers` | `biz:print:read` | 老板 |
| `/biz/print/printers/{}` | `biz:print:read` | 老板 |
| `/biz/print/printers/{}/probes` | `biz:print:device` | 老板 |
| `/biz/print/printers/{}/status-changes` | `biz:print:device` | 老板 |
| `/biz/print/printers/{}/test-jobs` | `biz:print:device` | 老板 |
| `/biz/print/reprints` | `biz:print:reprint` | 老板 |
| `/biz/print/requests` | `biz:print:read` | 老板 |
| `/biz/print/requests/{}` | `biz:print:read` | 老板 |
| `/biz/print/routes` | `biz:print:config` | 老板 |
| `/biz/print/routes/{}/versions` | `biz:print:config` | 老板 |
| `/biz/print/routes/{}/versions/{}/dry-run` | `biz:print:config` | 老板 |
| `/biz/print/routes/{}/versions/{}/publish` | `biz:print:config` | 老板 |
| `/biz/print/scene-policies` | `biz:print:config` | 老板 |
| `/biz/print/scene-policies/{}` | `biz:print:config` | 老板 |
| `/biz/print/scenes` | `biz:print:read` | 老板 |
| `/biz/print/scenes/{}/examples` | `biz:print:config` | 老板 |
| `/biz/print/scenes/{}/fields` | `biz:print:config` | 老板 |
| `/biz/print/simulations` | `biz:print:simulate` | 老板 |
| `/biz/print/simulations/{}` | `biz:print:simulate` | 老板 |
| `/biz/print/template-resolutions/preview` | `biz:print:config` | 老板 |
| `/biz/print/templates` | `biz:print:config` | 老板 |
| `/biz/print/templates/{}/versions` | `biz:print:config` | 老板 |
| `/biz/print/templates/{}/versions/{}` | `biz:print:config` | 老板 |
| `/biz/print/templates/{}/versions/{}/preview` | `biz:print:config` | 老板 |
| `/biz/print/templates/{}/versions/{}/publish` | `biz:print:config` | 老板 |
| `/biz/print/ticket/list` | `biz:print:read` | 老板 |
| `/biz/print/ticket/local/report` | `biz:print:submit` | 老板 |
| `/biz/print/ticket/print` | `biz:print:submit` | 老板 |
| `/biz/print/ticket/reprint` | `biz:print:reprint` | 老板 |
| `/biz/quote/{}/revise` | `biz:campaign` | 老板 |
| `/biz/realtime/ack` | `biz:receive` | 老板、理货员 |
| `/biz/realtime/inbox/claim` | `biz:receive` | 老板、理货员 |
| `/biz/realtime/stream` | `biz:receive` | 老板、理货员 |
| `/biz/register/hold-claims` | `pay:cash:receive` | 老板、店员 |
| `/biz/register/hold-payments` | `pay:cash:receive` | 老板、店员 |
| `/biz/register/hold-releases` | `pay:cash:receive` | 老板、店员 |
| `/biz/register/products` | `biz:order:create` | 老板、店员 |
| `/biz/review/appeals` | `biz:review` | 老板、客服 |
| `/biz/review/replies` | `biz:review` | 老板、客服 |
| `/biz/review/{}` | `biz:review` | 老板、客服 |
| `/biz/role-template/adopt` | `biz:store:admin` | 老板 |
| `/biz/role-template/apply` | `biz:store:admin` | 老板 |
| `/biz/role-template/diff` | `biz:store:admin` | 老板 |
| `/biz/role-templates` | `biz:store:admin` | 老板 |
| `/biz/role/{}` | `biz:store:admin` | 老板 |
| `/biz/role/{}/delete` | `biz:store:admin` | 老板 |
| `/biz/sale-restriction/limit/cancel` | `biz:goods` | 老板 |
| `/biz/sale-restriction/limit/update` | `biz:goods` | 老板 |
| `/biz/sale-restriction/list` | `biz:goods` | 老板 |
| `/biz/sale-restriction/pause/cancel` | `biz:goods` | 老板 |
| `/biz/sale-restriction/pause/update` | `biz:goods` | 老板 |
| `/biz/sku-identity/barcode/delete` | `biz:goods` | 老板 |
| `/biz/sku-identity/barcode/list` | `biz:goods` | 老板 |
| `/biz/sku-identity/barcode/primary/update` | `biz:goods` | 老板 |
| `/biz/sku-identity/lookup` | `biz:order:create` | 老板、店员 |
| `/biz/staff/contact` | `biz:store:admin` | 老板 |
| `/biz/staff/login` | `biz:store:admin` | 老板 |
| `/biz/staff/next-employee-code` | `biz:store:admin` | 老板 |
| `/biz/staff/password` | `biz:store:admin` | 老板 |
| `/biz/staff/password-target` | `undefined` | 老板 |
| `/biz/staff/temp-password` | `undefined` | 老板 |
| `/biz/staff/{}/status` | `biz:store:admin` | 老板 |
| `/biz/staff/{}/store` | `biz:store:admin` | 老板 |
| `/biz/store-order/outcome` | `biz:order:view` | 老板、店长 |
| `/biz/store-order/quote/confirm` | `biz:order:create` | 老板、店员 |
| `/biz/store-order/quote/create` | `biz:order:create` | 老板、店员 |
| `/biz/store-order/quote/get` | `biz:order:create` | 老板、店员 |
| `/biz/store-orders` | `biz:order:create` | 老板、店员 |
| `/biz/store-orders/abnormal-payments` | `undefined` | 老板 |
| `/biz/store-orders/abnormal-payments/return` | `undefined` | 老板 |
| `/biz/store-orders/collections` | `undefined` | 老板 |
| `/biz/store-orders/offline-import` | `biz:order:create` | 老板、店员 |
| `/biz/store-orders/split-plan` | `undefined` | 老板 |
| `/biz/store-orders/split-plans/cancel` | `undefined` | 老板 |
| `/biz/store-orders/split-plans/create` | `undefined` | 老板 |
| `/biz/store-orders/split-plans/get` | `undefined` | 老板 |
| `/biz/store-orders/{}` | `biz:order:view` | 老板、店长 |
| `/biz/store-orders/{}/cancel` | `biz:order:create` | 老板、店员 |
| `/biz/store-orders/{}/invoice-data` | `biz:invoice:issue` | 老板 |
| `/biz/store-orders/{}/terminal-payments` | `undefined` | 老板 |
| `/biz/store-orders/{}/terminal-payments/{}` | `undefined` | 老板 |
| `/biz/store-orders/{}/terminal-payments/{}/cancel` | `undefined` | 老板 |
| `/biz/store-sales-catalog` | `biz:goods` | 老板 |
| `/biz/store-sales-catalog/versions` | `biz:goods` | 老板 |
| `/biz/store/entity` | `biz:store:admin` | 老板 |
| `/biz/store/entity/relink-check` | `biz:store:admin` | 老板 |
| `/biz/store/fulfillment/update` | `biz:store` | 老板 |
| `/biz/store/pay-setting/update` | `biz:store:admin` | 老板 |
| `/biz/store/photo/preview` | `biz:store:admin` | 老板 |
| `/biz/store/photos` | `biz:store:admin` | 老板 |
| `/biz/store/settings/basic` | `biz:store:admin` | 老板 |
| `/biz/store/settings/contact` | `biz:store:admin` | 老板 |
| `/biz/store/settings/hours` | `biz:store` | 老板 |
| `/biz/store/settings/public-phone` | `biz:store:admin` | 老板 |
| `/biz/store/ship-setting/update` | `biz:store:admin` | 老板 |
| `/biz/store/{}/categories` | `biz:store` | 老板 |
| `/biz/store/{}/entity` | `biz:store:admin` | 老板 |
| `/biz/store/{}/entity/relink-check` | `biz:store:admin` | 老板 |
| `/biz/store/{}/stock-reconcile` | `biz:store:admin` | 老板 |
| `/biz/store/{}/stock-reconcile/{}` | `biz:stock` | 老板、店长、理货员 |
| `/biz/stored-value/account/get` | `pay:sv:account:read` | 老板 |
| `/biz/stored-value/account/list` | `pay:sv:account:read` | 老板 |
| `/biz/stored-value/payment/cancel` | `pay:sv:consume:create` | 老板 |
| `/biz/stored-value/payment/create` | `pay:sv:consume:create` | 老板 |
| `/biz/stored-value/payment/get` | `pay:sv:consume:create` | 老板 |
| `/biz/stored-value/plan/create` | `pay:sv:plan:manage` | 老板 |
| `/biz/stored-value/plan/get` | `pay:sv:plan:read` | 老板 |
| `/biz/stored-value/plan/list` | `pay:sv:plan:read` | 老板 |
| `/biz/stored-value/plan/status/update` | `pay:sv:plan:manage` | 老板 |
| `/biz/stored-value/recharge/cancel` | `pay:sv:recharge:create` | 老板 |
| `/biz/stored-value/recharge/create` | `pay:sv:recharge:create` | 老板 |
| `/biz/stored-value/recharge/get` | `pay:sv:recharge:read` | 老板 |
| `/biz/stored-value/recharge/list` | `pay:sv:recharge:read` | 老板 |
| `/biz/stored-value/recharge/receive` | `pay:sv:recharge:receive` | 老板 |
| `/biz/stored-value/recharge/reverse` | `biz:sv:refund` | 老板 |
| `/biz/stored-value/record/get` | `pay:sv:account:read` | 老板 |
| `/biz/stored-value/record/list` | `pay:sv:account:read` | 老板 |
| `/biz/stores/{}/channel-after-sale-decisions` | `biz:aftersale` | 老板 |
| `/biz/stores/{}/channel-order-policies` | `biz:store:admin` | 老板 |
| `/biz/stores/{}/pos/access` | `biz:receive` | 老板、理货员 |
| `/biz/stores/{}/receivables/{}` | `undefined` | 老板 |
| `/biz/times-card/create` | `biz:campaign` | 老板 |
| `/biz/times-card/get` | `biz:campaign` | 老板 |
| `/biz/times-card/issue-failure/list` | `biz:campaign` | 老板 |
| `/biz/times-card/issue-failure/retry` | `biz:campaign` | 老板 |
| `/biz/times-card/list` | `biz:campaign` | 老板 |
| `/biz/times-card/status/update` | `biz:campaign` | 老板 |
| `/biz/times-card/update` | `biz:campaign` | 老板 |
| `/biz/unified-activity/get` | `biz:campaign` | 老板 |
| `/biz/unified-activity/list` | `biz:campaign` | 老板 |
| `/biz/unified-activity/publish` | `biz:campaign` | 老板 |
| `/biz/unified-activity/status/update` | `biz:campaign` | 老板 |
| `/biz/unified-activity/update` | `biz:campaign` | 老板 |
| `/biz/x/commerce/account-operations` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/accounts` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/accounts/{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/accounts/{}/statements` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/accounts/{}{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/after-sales/{}` | `biz:aftersale` | 老板 |
| `/biz/x/commerce/after-sales/{}{}-decision` | `biz:aftersale` | 老板 |
| `/biz/x/commerce/catalog-scopes/{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/catalog-scopes/{}{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/connections/{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/connections/{}{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/inbound-events/{}/receipts` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/inbound-events/{}{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/operations/{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/operations/{}/attempts` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/operations/{}{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/orders/{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/orders/{}/lines` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/orders/{}/revisions` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/orders/{}{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/providers` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/providers/{}/profiles` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/redemptions/{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/redemptions/{}{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/resource-mappings` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/resource-mappings/{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/stores/{}/after-sales` | `biz:aftersale` | 老板 |
| `/biz/x/commerce/stores/{}/catalog-scopes` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/stores/{}/connections` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/stores/{}/inbound-events` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/stores/{}/operations` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/stores/{}/orders` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/stores/{}/redemptions` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/stores/{}/resource-mappings` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/stores/{}/statement-lines` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/stores/{}/statistics/sync` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/stores/{}/sync-runs` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/sync-runs/{}` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/sync-runs/{}/items` | `biz:store:admin` | 老板 |
| `/biz/x/commerce/sync-runs/{}{}-queued` | `biz:store:admin` | 老板 |
| `/biz/x/food/batch/settlement/create` | `biz:order:create` | 老板、店员 |
| `/biz/x/food/batch/settlement/quote` | `biz:order:create` | 老板、店员 |
| `/biz/x/food/bottle-custody` | `biz:verify` | 老板 |
| `/biz/x/food/bottle-custody/{}` | `biz:verify` | 老板 |
| `/biz/x/food/bottle-custody/{}/movements` | `biz:verify` | 老板 |
| `/biz/x/food/bottle-custody/{}/withdrawals` | `biz:verify` | 老板 |
| `/biz/x/food/check/quote` | `biz:order:create` | 老板、店员 |
| `/biz/x/food/checks/checkout` | `biz:order:create` | 老板、店员 |
| `/biz/x/food/checks/{}/tender` | `biz:order:view` | 老板、店长 |
| `/biz/x/food/service-entitlements/banquet-plan` | `biz:verify` | 老板 |
| `/biz/x/food/service-entitlements/confirm-attendance` | `biz:verify` | 老板 |
| `/biz/x/food/service-entitlements/consume` | `biz:verify` | 老板 |
| `/biz/x/food/service-entitlements/extend` | `biz:verify` | 老板 |
| `/biz/x/food/service-entitlements/grant` | `biz:verify` | 老板 |
| `/biz/x/food/service-entitlements/list` | `biz:verify` | 老板 |
| `/biz/x/food/settlement/cancel` | `biz:order:create` | 老板、店员 |
| `/biz/x/food/settlements/{}` | `biz:order:view` | 老板、店长 |

> 这些是「写了、测了、没人调用」—— 要么排期接上，要么从 `REQUIRED` 删掉。
> `noStaleEntries` 只拦已删除的端点，**拦不住「端点还在但没人用」**。

### 四之二、契约接了、页面没画

比上一张更隐蔽：`endpoints.ts` 里有、`contract.ts` 里有类型，
**唯独没有任何一页调用它** —— 看起来像做完了。

| 功能点 | 端点 | 契约方法 | 权限码 |
|---|---|---|---|
| 待处理售后 | `/biz/after-sale` | `mAfterSaleList` | `biz:aftersale` |
| 提报平台还没有的小区 | `/biz/communities/apply` | `mApplyCommunity` | `biz:store` |
| 地图上选中的小区直接开通 | `/biz/communities/from-map` | `mOpenCommunityFromMap` | `biz:store` |
| 客户与复购（跨店总览在用） | `/biz/customers` | `mCustomers` | `biz:customer` |
| 改截单与到货说明 | `/biz/goods/:goodsNo/presale` | `mSavePresale` | `biz:goods` |
| 压缩包服务端解压（小程序端没有本地解压能力） | `/biz/goods/zip-import` | `mZipImport` | `biz:goods` |
| 拨一个品类记不记库存（有在途拒绝、有库存要确认） | `/biz/inventory/category-setting/:categoryNo` | `mInvSetCategory` | `biz:goods` |
| 改进货草稿 | `/biz/inventory/inbounds/:no` | `mInboundUpdate` | `biz:stock` |
| 改备注 / 拉黑 | `/biz/members/{memberNo}` | `mPatchMember` | `biz:customer` |
| 批量打/去一个标签（confirm=false 只试算） | `/biz/members/tags/batch` | `mBatchTagMembers` | `biz:customer` |
| 停用/启用自建维度 | `/biz/my-spec-dims/{dimNo}/archive` | `mArchiveSpecDim` | `biz:goods` |
| 给自建维度改名 | `/biz/my-spec-dims/{dimNo}/rename` | `mRenameSpecDim` | `biz:goods` |
| 叫快递上门取件 | `/biz/order/:orderNo/express` | `mBookExpress` | `biz:ship` |
| 快递报价 | `/biz/order/:orderNo/express/quotes` | `mExpressQuotes` | `biz:ship` |
| 记一笔 App 外收款 | `/biz/payment/offline-records` | `mPayRecordOffline` | `undefined` |
| App 外收款记录 | `/biz/payment/offline-records` | `mPayOfflineRecords` | `undefined` |
| App 外收款合计 | `/biz/payment/offline-records/summary` | `mPayOfflineSummary` | `undefined` |
| 本店付款方式 | `/biz/payment/store-method` | `mPayStoreMethods` | `undefined` |
| 保存本店付款方式 | `/biz/payment/store-method` | `mPaySaveStoreMethods` | `undefined` |
| 本店付款方式设置 | `/biz/payment/store-method-preference` | `mPayStoreMethodPreferences` | `undefined` |
| 保存本店付款方式设置 | `/biz/payment/store-method-preference` | `mPaySaveStoreMethodPreferences` | `undefined` |
| 自建自提点（待运营核实） | `/biz/pickup-points` | `mSelfBuildPickup` | `biz:store` |
| 门店可引用的取货点候选 | `/biz/pickup-points/candidates` | `mPickupCandidates` | `biz:store` |
| 近几日报表 | `/biz/report/daily` | `mDailyReport` | `biz:customer` |
| 商品销售榜 | `/biz/report/goods` | `mGoodsRank` | `biz:customer` |
| 按月营收 | `/biz/report/monthly` | `mMonthlyReport` | `biz:customer` |
| 把条码绑到一件 SKU 上（幂等；本店内唯一） | `/biz/sku-identity/barcode` | `mBindBarcode` | `biz:goods` |
| 存为常用规格 | `/biz/spec-templates` | `mSaveSpecTemplate` | `biz:goods` |
| 加员工 | `/biz/staff` | `mAddStaff` | `biz:store:admin` |
| 确认期初对齐（以商城为准 / 已实地盘点） | `/biz/store/:storeNo/stock-alignment/confirm` | `mConfirmAlignment` | `biz:stock:align` |

## 五、登录即可（不需要授权）

**空角色的人也能调**，所以这张表的每一条都要能回答「为什么它不需要权限」。

| 端点 | 功能点 |
|---|---|

## 六、任一权限即可（汇总型端点）

一次返回好几件互不相干的事，**粒度由端上按 `perms` 裁**。
仍然要求「在这家店有角色」——空角色的人一样进不来。

- `/biz/broken`　
- `/biz/business-types`　
- `/biz/business-types/{}/feature-matrix`　
- `/biz/business-types/{}/plans`　本店行业的门店套餐与价格
- `/biz/chain/overview`　
- `/biz/chain/peer`　
- `/biz/dashboard/todo`　工作台待办
- `/biz/devices/current`　
- `/biz/devices/current/delete`　
- `/biz/devices/current/store`　
- `/biz/entities`　我名下的证照
- `/biz/entities/create-results/{}`　
- `/biz/entities/{}/channel-requests`　
- `/biz/entities/{}/commands/{}`　
- `/biz/entities/{}/contact`　
- `/biz/entities/{}/files`　
- `/biz/entities/{}/files/{}/preview`　
- `/biz/entities/{}/profile-draft`　
- `/biz/entities/{}/profile-template`　
- `/biz/entities/{}/recognitions`　
- `/biz/entities/{}/review-submissions`　
- `/biz/entities/{}/revision-discards`　
- `/biz/entities/{}/revisions`　
- `/biz/entity`　一张证照的详情与门店
- `/biz/entity-recognitions`　
- `/biz/entity/channel-requests`　
- `/biz/entity/command`　
- `/biz/entity/contact`　
- `/biz/entity/create-result`　
- `/biz/entity/file/preview`　
- `/biz/entity/files`　
- `/biz/entity/onboarding-status`　
- `/biz/entity/onboarding-status/refresh`　
- `/biz/entity/profile-draft`　
- `/biz/entity/profile-template`　
- `/biz/entity/review-submissions`　
- `/biz/entity/revision-discards`　
- `/biz/entity/revisions`　
- `/biz/example`　
- `/biz/example/after`　
- `/biz/example/before`　
- `/biz/example/guarded-after`　
- `/biz/example/guarded-before`　
- `/biz/express/companies`　本店可选快递公司
- `/biz/feedback`　提交问题回报（回报号即工单号）
- `/biz/feedback/mine`　我的回报（最近 50 条，带客服回复）
- `/biz/merchant/store-creation-context`　
- `/biz/merchant/store-opening`　
- `/biz/merchant/store-openings`　
- `/biz/merchant/store-openings/{}`　
- `/biz/merchant/store-setup`　
- `/biz/offline-record/outcome`　
- `/biz/pay/v2/channel-catalog`　
- `/biz/register/holds`　
- `/biz/store/context`　
- `/biz/store/plan-status`　
- `/biz/store/settings`　
- `/biz/store/snapshots/beauty-products`　
- `/biz/store/snapshots/beauty-services`　
- `/biz/store/snapshots/dine-menu`　
- `/biz/store/snapshots/members`　
- `/biz/store/staff-roster`　
- `/biz/stores/{}/context`　
- `/biz/stores/{}/end-access`　
- `/biz/stores/{}/end-sessions`　
- `/biz/stores/{}/entitlements`　门店权益及来源时间片
- `/biz/stores/{}/features`　门店功能的当前可用状态
- `/biz/stores/{}/mall/`　
- `/biz/stores/{}/subscription`　平台商城：查询本店订阅版本

