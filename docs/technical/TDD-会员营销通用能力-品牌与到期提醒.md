# TDD · 会员营销通用能力：品牌币种、品牌命令接口、券到期提醒

> 状态：代码与测试已写，测试未跑（用户 2026-12-22：最后统一跑） · 2026-12-22 · 档位：1（动接口地址、库表、配置）
> 依据：[会员营销任务清单](会员营销-任务清单.md) 代码-03 品牌部分、接口-10、功能-16 券部分；
> [接口路径不带参数](TDD-接口路径不带参数-全量.md)；[第一批](TDD-会员营销通用能力-第一批.md)的 `MarketingCurrency`。

## 0 需求与验收

| AC | 验收 | 落点 |
|---|---|---|
| AC1 | 品牌券、品牌活动、分摊规则、分摊快照、对账单的币种取主体市场，和普通券、普通活动同一个入口 | `MarketingCurrency` |
| AC2 | 以前标 CNY 的规则能列、能发布、能冻结到新活动；以前标 CNY 的券能读、能发；以前标 CNY 的快照能继续记账、出账、确认、作废 | `BrandPromotionCostServiceImpl`、`BrandCouponModels` |
| AC3 | 真正用 CNY 付过款的旧订单能单独出一张 CNY 账单，不和 TWD 混在一张里 | `generate` |
| AC4 | 一个动作一个固定地址，各自的权限、入参类型；全部写操作必须带 `Idempotency-Key`；旧地址删除 | `BizBrandMarketingController` |
| AC5 | 券到期前按配置的天数提醒会员，走现有触达；退订、频控、可达判断不重写 | `CouponExpiryReminderService` → `MemberReachPort` |
| AC6 | 同一张券同一档只提醒一次；重跑、补跑、两个实例同时跑都不重复发；漏跑和没处理完的下一轮接着发 | 券上的两列进度 + 触达任务的防重键 |
| AC7 | 默认关闭，用配置打开 | `shop.promotion.coupon-expiry-reminder` |

不做：次卡到期提醒；平台券、品牌券的到期提醒（见 §2 局限）；套餐购买、报表、储值、商城里的 `CNY`；时区写法 `Asia/Shanghai`（与台北同一偏移）。

## 1 契约变化

### 库表

`n_member` 迁移 `V3__coupon_expiry_reminder_progress.sql`，给 `ent_instance` 加两列和一个索引：

| 列 | 类型 | 含义 |
|---|---|---|
| `expiry_reminded_days` | int，可空 | 已提醒到哪一档（提前几天）；空为还没提醒过 |
| `expiry_remind_batch` | varchar(32)，可空 | 占了还没发完的批次号，发完清空 |

索引 `ix_instance_remind_batch (tenant_no, expiry_remind_batch)`。实体不映射这两列，只有提醒自己的 SQL 用到，
所以没执行迁移的环境只是不能开提醒，其余功能照常。批次号前缀 `EXB`。

### 接口

统一前缀 `/biz/brand-marketing`。查询用 `?managementNo=&brandNo=`；写操作的 body 是
`{managementNo, brandNo, expectedRevision, payload}`，并且必须带 `Idempotency-Key` 头。
`expectedRevision` 仍是管理空间的授权版本号。权限判在品牌或主体这个资源上，不是全局权限码。

| 旧 | 新 | payload | 权限 |
|---|---|---|---|
| GET `…/marketing/context` | GET `context` | — | `brand.read` |
| GET `…/activities` | GET `activity/list` | — | `promotion.activity.read` |
| GET `…/coupons` | GET `coupon/list` | — | `promotion.coupon.read` |
| GET `…/coupon-issues` | GET `coupon-issue/list` | — | `promotion.coupon.read` |
| GET `…/cost-rules` | GET `cost-rule/list` | — | `promotion.cost.rule.manage`，或能发活动 / 管券（只看已发布的） |
| GET `…/cost-statements` | GET `cost-statement/list` | — | 逐主体 `promotion.cost.read` |
| GET `…/commands?operationId=` | GET `command/get?operationId=` | — | 原命令的权限 |
| POST `…/commands` `saveActivity` | POST `activity/update` | `BrandOrderActivityInput` | `promotion.activity.manage` |
| `publishActivity` | POST `activity/publish` | `PublishActivity` | `promotion.activity.publish`，另查出资授权 |
| `pauseActivity` | POST `activity/pause` | `PauseActivity` | `promotion.activity.manage` |
| `saveCoupon` | POST `coupon/create` | `SaveCoupon` | `promotion.coupon.manage` |
| `publishCoupon` | POST `coupon/publish` | `PublishCoupon` | `promotion.coupon.manage`，另查出资授权 |
| `pauseCoupon` | POST `coupon/pause` | `PauseCoupon` | `promotion.coupon.manage` |
| `previewAudience` | POST `coupon-issue/preview` | `PreviewAudience` | `promotion.coupon.issue` |
| `issueCoupon` | POST `coupon-issue/create` | `IssueCoupon` | `promotion.coupon.issue` |
| `saveRule` | POST `cost-rule/create` | `SaveRule` | `promotion.cost.rule.manage` |
| `publishRule` | POST `cost-rule/publish` | `PublishRule` | `promotion.cost.rule.manage` + 出资主体 `promotion.cost.authorize` |
| `generateStatement` | POST `cost-statement/generate` | `GenerateStatement` | 该主体 `promotion.cost.authorize` |
| `confirmStatement` | POST `cost-statement/confirm` | `StatementRevision` | 该主体 `promotion.cost.confirm` |
| `voidStatement` | POST `cost-statement/cancel` | `StatementRevision` | 该主体 `promotion.cost.confirm` |

旧前缀是 `/biz/management/brands/{brandNo}/marketing`，网关别名是 `/biz/brand/marketing/*`。
查过 Pocket、`b-app`、`c-app`、`ops-web`、`packages`，没有调用方，两套都删。
**旧商户 App 仓库 `ai-shop-bapp`（最后提交 2026-11-26）还写着旧地址**（`http_chain_repository.dart` 的连锁营销页）。
用户 2026-12-17 定前端只有 Pocket、H5、运营端，它不在列，所以照删；还在用旧安装包的店，换包后那一页会打不开。
`docs/api` 里给它登记的两条契约和三条交付记录一并去掉；新地址另登记在 `docs/api/brand-marketing.openapi.json`，标为「前端未接入」。

入参变化：保存活动、保存券、保存规则不再收 `currency`、`currencyScale` 以及固定值的 `type`、`status`，由服务端填；
还传的会被忽略。生成账单的 `currency` 改为可选，不传就是主体市场币种。
响应结构不变，`context.actions` 里的动作名也不变。

### 配置

| 键 | 环境变量 | 默认 | 含义 |
|---|---|---|---|
| `shop.promotion.coupon-expiry-reminder.enabled` | `SHOP_COUPON_EXPIRY_REMINDER_ENABLED` | `false` | 开关 |
| `shop.promotion.coupon-expiry-reminder.days-before` | `SHOP_COUPON_EXPIRY_REMINDER_DAYS_BEFORE` | `3` | 提前几天，逗号分隔可配多档 |

任务 `coupon-expiry-reminder` 由任务系统触发（用户 2026-12-22 定），不带定时器、没有 cron 配置键。
声明里默认停用，初始排期 `0 0 2 * * *`（生产进程是 UTC，即台北 10:00），之后归运营改。

### 文案键

`coupon.expiry.title`、`coupon.expiry.body`、`coupon.expiry.audience`，简中、英、阿三份齐。

## 2 设计

### 币种与旧数据

- **新写入**：券定义、活动定义、规则、快照、默认账单都写 `MarketingCurrency.of(品牌出资主体)`。
- **规则**：只有分摊比例参与计算，币种是标签。发布和冻结不再比币种，标 CNY 的旧规则照常用；冻结出的快照写当前市场币种。
- **快照与记账**：订单币种才是事实。记账时不再拿快照标签和订单币种比 —— 标 CNY 的旧活动现在卖的是 TWD 订单，一比就全部冲突。
- **账单**：按**订单币种**挑分摊明细，一张账单只含一种币种。默认出市场币种；旧的 CNY 订单传 `currency=CNY` 单独出。
  已有账单按账单号取明细，不再按快照币种过滤，读、确认、作废都照旧。
- **券**：入参 `SaveCoupon` 与落库的 `CouponTerms` 分开。旧 `source_json` 里的 `type`、`status` 忽略，`currency` 按原样读；`definition_hash` 不重算。
- **活动草稿**：标 CNY 的旧草稿要重新保存一次才能发布，和普通活动一致；已发布的不受影响。
- **参与资格**：原来要求门店市场是 `CN`，台湾门店永远进不来。改成门店主体与出资主体同币种，这也是能分摊的真正前提。

### 命令接口

`BrandMarketingAction` 枚举持有落库的动作码和所需权限，地址由控制器一个方法对一个动作。
落库的动作码不变，旧命令回执照样能查。请求体统一为泛型 `BrandCommand<T>`，校验交给框架。

### 到期提醒

待办由券自己的状态决定：能用、N 天内到期、没提醒过这一档或更近的一档。所以漏跑一轮、一次没处理完，下一轮查出来的就是剩下的。

1. **先补**：券上还留着批次号的，是上一轮断掉或没发成的，先发它们，最多 50 批。
2. **再开新批**：从今天起每个到期日（平台市场时区）归到够得着的最近一档 —— 配 1、7 两档时，今明两天到期的算 1 天档，其余算 7 天档。
   按到期日、按主体，每批最多 200 张，一轮最多 50 批（1 万张）。
3. **一批三步**：把券占进一个批次并记下档位（一条带条件的 UPDATE，别的实例占走的不动）→ 用 `coupon-expiry:{批次号}` 作防重键建触达任务
   → 清掉批次号。断在建任务之前，下一轮按同一批名单建；断在建任务之后，防重键挡住，只清批次号。同键不同内容（中途有人用掉了券）按「已发过」处理。
4. 一批失败不拦后面的，批次号留着下一轮重试，任务记为失败。
5. 投递由现有分钟任务 `scheduled-member-reach` 完成，逐人判退订、拉黑、频控、有没有账号。文案写券真正的到期日，补发时也对。

一批一个任务而不是一人一个，是为了不把商家的「已发送」列表刷满。

新增端口 `MemberReachPort`（`shop-base`），实现在 `member/port`，只做「账号 → 本店会员号」再调 `ScheduledReachService.sendNow`；会员服务实现没有改。

**局限**

- 平台券不归任何商家会员，不提醒；品牌券由支付侧持有，不在 `ent_instance`，不提醒。
- 第一次开启时，N 天内到期的券会一起提醒，不只是正好第 N 天的。
- 领到手时有效期就不足 N 天的券，下一轮也会提醒。
- 建批次时还不是本店会员的持券人不发，之后成了会员也不补这一档。
- 营销场景默认 7 天只发一条，所以两档间隔小于 7 天时第二档多半被频控跳过。默认只配一档 3 天。
- 商家近 7 天发过券类消息的会员也会被频控跳过，这是沿用现有规则的结果。

## 5 验证

用户要求最后统一跑，以下**都没跑**，只保证编译通过。

| AC | 测试 |
|---|---|
| AC1–AC3 | `BrandPromotionCostInputTest`、`BrandPromotionCostNativeMysqlTest`（真 MySQL）、`BrandCouponSnapshotCompatibilityTest`、`BrandCouponApplicationMysqlTest`（真 MySQL） |
| AC1 参与资格 | `BrandPromotionAuthorityTest` |
| AC4 | `BrandMarketingCommandBindingTest`、`BrandMarketingHttpContractTest`、`BrandMarketingPermissionTest`、`ManagementAccountRoutePolicyTest`、`BizEndpointPermTest` |
| AC5–AC7 | `CouponExpiryReminderFlowTest`、`CouponExpiryReminderServiceTest`、`CouponExpiryReminderJobTest`、`MemberSchemaMysqlTest`（真 MySQL） |

## 6 上线

- 会员营销库先执行 `db/n_member/V3__coupon_expiry_reminder_progress.sql`：模块迁移默认关，没有改表权限的环境由 root 执行。不开提醒的话可以晚于换包。
- `/biz/brand/marketing/*` 与 `/biz/management/brands/*/marketing/*` 换包后返回无此地址。
- 顾客侧还没有消息页，提醒先不开。要开：配 `SHOP_COUPON_EXPIRY_REMINDER_ENABLED=true`，并在任务系统里启用 `coupon-expiry-reminder`（两处都要开），`scheduled-member-reach` 也要在跑。
