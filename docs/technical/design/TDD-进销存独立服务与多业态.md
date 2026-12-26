# TDD-进销存独立服务与多业态

> 状态：**已确认 · 待实施** · 2026-10-29（方向与五项裁决已定，见 §7.1；§7.2 余项未提异议即按建议）
> 关联需求：[进销存-需求](../../requirements/进销存-需求.md) §十三（多业态与独立服务）
> 决策：[ADR-046](../ADR/ADR-046-进销存独立为服务与业态档案化.md)
> 上游：[TDD-进销存领域模型](./TDD-进销存领域模型.md)（沿用五个聚合根与 A1 ~ A3 约束；本篇是其 D5「可独立交付」的落地）
> 修订：[TDD-进销存模块化与独立部署](./TDD-进销存模块化与独立部署.md) §2.2 ~ 2.3 的部署结论 · [进销存-决策记录](./进销存-决策记录.md)「序列号一期只留位」
> 参照：[TDD-支付域-双形态部署与装配](./TDD-支付域-双形态部署与装配.md)（模块切法、过渡期双形态）
> 执行：[进销存独立服务-执行方案](./进销存独立服务-执行方案.md)（环境、分阶段步骤、上线与回滚）
> 来源：ShareHub 提交的方案与评审原稿 `handoff/sharehub-进销存/`（只作追溯；与本篇冲突处以本篇为准）
> 基线：ai-shop `0e686ab8f`；`shop-inventory` 最后改动 `ab665c74e`，迁移 V1 ~ V15，103 个 Java 文件
> 档位：**2** · 创建 2026-10-29 · 最后更新 2026-10-29

---

## L1 · 定位

**进销存成为一个不认识 ai-shop 的独立服务 `inventory`**：自己的父 POM、包名、进程与版本线；只依赖不含业务的基础包（Maven 引入），不依赖 ai-shop 的业务代码与运行时。电商、餐饮（系统码 `SHOP`）、共享充电宝 ShareHub（`SHAREHUB`）、充电桩及将来的业态，都是它的调用方，经同一套 API 调用。**同一个构件按配置部署**：测试环境共用一套（验证通用性），生产分两套 —— 电商一套、设备（充电宝 / 充电桩）一套，各自一个库。

业态之间的差异**不写进代码**，写进业主级的**业态档案**；契约分**通用内核 + 能力包**。

库存服务**只管仓内**：入库、在仓、出库、盘点、流水。货一旦交出去（签收），它不再跟踪 —— 之后的位置、安装、维修都归调用方。

---

## L2 · 结构

![总体结构](./diagrams/进销存独立服务-总体结构.svg)

图上看不出来的三件事：

- **人不直连库存服务**。仓管、运维、商家只用宿主的界面；宿主后端判权限与数据范围，再以**系统凭证 + 操作人**调用。库存服务没有用户体系。
- **事件由宿主拉取**，不由服务推送。拉取只需要游标；宿主宕机一天回来接着拉，不丢不重。
- **质检不在服务里**。库存只认宿主出具的「放行凭证」。

| 模块 | 内容 | 不包含 |
|---|---|---|
| `inventory-api` | DTO、错误码键、事件信封、业态档案 schema、OpenAPI | 任何实现 |
| `inventory-domain` | 物料、库位、余额、单据、SN 与组装、出库池、冻结、盘点、预留、过账；档案求值；Mapper、Flyway 迁移、Outbox、命令表 | Servlet、任何 `ai.neargo.shop.*` |
| `inventory-guard` | 凭证 → `InventoryPrincipal(system, owner, actor)`；能力包与动作范围校验 | 人的会话与角色 |
| `inventory-svc` | 启动类、`/api/inventory/v1` 控制器、健康检查 | 商城控制器 |
| `inventory-client` | 生成的客户端 + 幂等 / 重试封装 | — |

| 管 | 不管（归调用方） |
|---|---|
| 仓库、物料、仓内余额与 SN | 质检执行与结论（只收放行凭证） |
| 入库（采购、期初、退货、纠正、盘盈） | 出库后的位置：绑定、安装、换站点、撤机 |
| 出库（发货、领用、报废、退供应商、盘亏、销售确认） | 人员账号、角色、数据范围 |
| 出库池：调整、撤回、签收、释放、退回 | 运营与商家界面 |
| 预留（下单锁库存）、生产扣料 | 订单、支付、结算 |
| 盘点与冻结、流水、期间汇总 | 资产折旧与会计、采购订单与应付 |

---

## §0 对账一 · 需求 → 设计

验收用例全文见 [进销存-需求](../../requirements/进销存-需求.md) §13.4。

| AC | 需求（一句话） | 落点 |
|---|---|---|
| AC-01 | 入库过账中途失败全部回滚 | `InboundPostingService`（单事务）· §2.8 |
| AC-02 | 同一 SN 并发入库只成功一个 | `inv_serial.active_episode_id` 条件更新 + `inv_stock_episode.open_serial_id` 唯一 · §2.6 |
| AC-03 | 回包丢失按原键重试返回原结果 | `inv_command` · `CommandService` · §2.12 |
| AC-04 | 缺放行凭证拒绝入库并列出缺件 | `GatePolicy` 校验 · `inv_inbound_line.gate_ref` · §2.8 |
| AC-05 | 发到不属于该商家的站点被拒 | 档案目标规则求值 `TargetRuleEvaluator` · `inv_target_ref.parent_ref` · §2.5、§2.9 |
| AC-06 | 发货过账：余额、周期、出库池、流水、事件同事务 | `IssuePostingService` · §2.9 |
| AC-07 | 待签收可调整并留快照；已签收 409 | `DispatchService#redirect` · `inv_dispatch_adjust` |
| AC-08 | 撤回：池 `REVOKED`、新周期、余额恢复 | `DispatchService#revoke` → `CORRECTION` 入库 |
| AC-09 | 并发签收同一批只一方成功、整批全成全败 | `inv_dispatch_claim` 每记录至多一个 `ACTIVE` |
| AC-10 | 已签收退货：新周期 + 业务确认冻结 | `RETURN` 入库 · `inv_stock_hold(reason=RETURN_PENDING)` |
| AC-11 | 盘点范围内出库 409 | `inv_stock_hold(reason=COUNT)` + 全部写入口的冻结守卫 |
| AC-12 | 期间汇总：期初 + 入 − 出 = 期末 | `PeriodSummaryQuery`（只读流水） |
| AC-13 | 已过账发货不能作废 | `OutboundService#cancel` 按用途拒绝 |
| AC-14 | 游标过期重拉不漏不重 | `inv_event_subscription` / `inv_event_delivery` |
| AC-15 | 跨业主、跨系统访问 403 | `inventory-guard` 覆盖请求参数 · DAO 显式带 `owner_id` |
| AC-16 | 能力包未开通 403 | `CapabilityGuard` · 档案 `capabilities` |
| AC-17 | 充电桩只改档案即可接入 | 档案 · §2.5 |
| AC-18 | 成套出库后撤回主件，从属随动；单撤从属 409 | `inv_dispatch_item.parent_item_id` · §2.6 |
| AC-19 | 非写入方的写命令被拒 | `inv_owner.write_authority` |
| AC-20 | 过渡期两种装配同一组用例结果一致 | 核心用例基类 · §2.3 |
| AC-21 | 不依赖 shop 构件可单独构建 | 闸门 I1 · §2.1 |
| AC-22 | 加 shop import / 依赖即变红 | 闸门 I2、I3 |
| AC-23 | 服务依赖树无 Redis / Security / `shop-*` | 闸门 I3 + `dependency:tree` 断言 |
| AC-24 | 只扫柜码，单据逐块列出柜内宝 | `SerialExpansionService` · `inv_serial.parent_serial_id` |
| AC-25 | 预留幂等；到期自动释放 | `ReservationService` · `expires_at` 回收任务 |
| AC-26 | 订单回滚 → 预留到期回收；确认丢失 → 重投确认一次 | ai-shop 订单 Outbox · `/reservations/{ref}/commit` 幂等 |
| AC-27 | 业主写入方翻转前后数据一致、翻转期间拒写 | `write_authority` 翻转工具 · 对账 |
| AC-28 | 凭证所属系统不在本套放行范围 → 拒绝 | `inventory-guard` `InstanceGuard` · `inventory.instance.allowed-systems` |

**孤立项**：无没落点的 AC。挂不上 AC 的设计：`attributes` JSON（只展示、不参与规则，故无 AC）；监控告警（以演练记录验收，见 T6.2）。

---

## §1 现状与影响面

### 1.1 今天的「可独立部署」是什么

| 形态 | 现状 | 外部系统能用吗 |
|---|---|---|
| `shop-app` `api` / `ops` profile | 商家端 6 个、运营端 2 个控制器 | ❌ 要商城登录（`BizContext`） |
| `shop-app` `openapi` profile 单独起进程 | 3 个接口：查物料、查流水、数量同步 | ❌ 无写接口、无 SN、无出库池；仍要商城主库、Redis、整套装配 |
| 独立服务 | 不存在 | — |

### 1.2 支付服务做到了什么、本篇多做什么

参考支付的**切法**，不是它的**独立程度** —— 支付只做到了进程独立：

| 维度 | 支付服务（2026-10-29 实测） | 进销存 |
|---|---|---|
| 父 POM | `ai.neargo.shop:shop-parent` | `ai.neargo:neargo-build-parent:2.0.0-SNAPSHOT` |
| 依赖 | `shop-base`、`shop-store-mybatis`、`shop-base-auth`、`secret-*` | §2.1 白名单基础包；不依赖任何 `shop-*` 业务构件 |
| 包名 | `ai.neargo.shop.pay…` | `ai.neargo.inventory…` |
| 反向依赖 | 41 处业务 Port | 零：商城把物料推给它，它不回头查商城 |
| 库 | 曾连主库（ADR-025 要求先分库） | 已有独立数据源与 `inv_flyway_history` |
| 形态 | 内嵌 / 独立长期并存 | 终态只有独立；内嵌只作商城切流过渡 |

照搬：`pay-domain → inventory-domain`（「持久层只有一套」）· `pay-guard → inventory-guard` · `pay-svc → inventory-svc`；不要 `pay-portal`（进销存不对人开放）、`pay-channel`。另一条照搬的规矩：**过渡期的内嵌也按「没有共享事务」写**。

### 1.3 依赖底账（`shop-inventory`）

Maven 直接依赖：`shop-base`、`shop-base-auth`、`shop-store-mybatis`、`flyway-core`、`flyway-mysql`、`h2`（测试）。代码引用 **28 个外部顶层类、123 处 import**（2026-10-29 复核）：

| 外部类 | 模块 | 引用文件数 | 处理 |
|---|---|---|---|
| `common.BizException` / `ErrorCode` | shop-base | 23 / 22 | `neargo-common-core` 的异常承载 + `inventory-api` 自己的错误码键（`inventory.*`，三语） |
| `common.BizKey` | shop-base | 1 | `IdGenerator`（neargo-common-core） |
| `common.pricing.PricingSnapshotHash` | shop-base | 5 | 复制为本服务纯函数 |
| `auth.BizContext` / `BizPerms` / `SecurityUtils` / `Perms` | shop-base-auth | 6 / 6 / 5 / 2 | `InventoryPrincipal` + 凭证动作范围（`inventory-guard`） |
| `auth.PasswordHasher` | shop-base-auth | 1 | 凭证哈希自带实现 |
| `spi.inventory.MaterialCatalog*`（3） | shop-base | 10 | **反转**：商城调 `PUT /items` 推送物料 |
| `spi.inventory.InventoryDemandPlan*` / `InventoryProduction*` / `InventoryReservation*`（8） | shop-base | 约 18 | 接口留在 shop-base（商城自己的端口）；进销存在 `inventory-api` 定义自己的契约，商城侧适配 |
| `spi.report.ReportContracts` / `ReportSourceFactsPort` | shop-base | 9 | 报表事实适配移到 ai-shop；服务只提供期间汇总 |
| `svc.InternalHttp` / `InternalServiceResponses` | shop-base | 4 / 4 | 本服务 API 与错误模型；客户端传输层用 `svc-client` |
| `event.DomainEvent` / `event.outbox.RetryPolicy` | shop-base | 1 / 1 | 本服务事件信封与重试 |
| `job.JobSupport` | shop-store-mybatis | 3 | 注册到共用任务服务（`job-api`） |
| `event.outbox.runtime.UnifiedOutboxFacade` | shop-store-mybatis | 2 | 用本模块的 `inv_outbox` |

放错位置的：`ai/neargo/shop/portal/internal/InternalMaterialCatalogController`（属于商城门户）。

反向依赖：`shop-app` 37 个文件（`invbridge` 32）；shop-base `spi.inventory.*` 18 个文件、shop-core 9 个文件引用这些端口。

### 1.4 会被改到的

- `backend/shop-inventory/` 全部（领域代码移走，剩适配）；`backend/pom.xml`（聚合新目录）。
- `shop-app` 37 个引用文件（M1 改 import，M8 改调客户端）。
- 订单侧 `stockPort.confirm` 的事务位置（M8）。
- 配置 `shop.inventory.*` → `inventory.*`。
- `.githooks/pre-push`（加 I1 ~ I4）。

### 1.5 明确不受影响

- 商品域（定义归商品域、数量归进销存域、只共享 `sku_no` 的边界不变）。
- 三端界面：B 端九屏与运营端三个只读功能点照旧经 `shop-inventory` 的控制器，路径与权限码不变。
- 已有 `inv_*` 表名与 `inv_flyway_history`。

---

## §2 方案（L3）

### 2.1 「独立」的定义与闸门

**可以依赖的基础包**（判据：不含业务语义，不带 ai-shop 的运行时）：

| 构件 | 用途 | 结论 |
|---|---|---|
| `ai.neargo:neargo-common-core` | 异常承载、`Result` / `PageResult`、`IdGenerator` | 允许（`shop-base` 今天已依赖它） |
| `ai.neargo:neargo-common-data` | MyBatis-Plus 装配、实体基类、审计填充 | 允许；**不启用**数据范围引擎与租户行拦截器 —— 业主隔离在 SQL 里显式传参 |
| `ai.neargo:neargo-common-web` | 全局异常处理 | 允许，仅 `inventory-svc` |
| `ai.neargo.shop:job-api`（包 `ai.neargo.job.api`，零依赖） | 定时任务注册到共用任务服务 | 允许；groupId 是历史遗留，迁出仓库前随任务服务改坐标 |
| `ai.neargo.shop:svc-client`（包 `ai.neargo.svc.client`，只依赖 spring-web） | `inventory-client` 传输层 | 允许，同上 |
| `neargo-common-security` / `neargo-auth-core` | 人的会话与 RBAC | 不用 |
| `shop-base` | 22 个业务域的契约与商城错误码 | **禁止** |
| `shop-store-mybatis` / `shop-base-auth` | 传递带入 Redis、Spring Security、`shop-auth-store` | **禁止** |

neargo 框架按 powerbank ADR-025 冻结（不做 2.x 重排），但 `2.0.0-SNAPSHOT` 已在 Nexus、ai-shop 在用；只用其中已稳定的类。

**闸门**（每条都能失败）：

| # | 闸门 | 怎么跑 | 防住什么 |
|---|---|---|---|
| I1 | 单独构建 | `mvn -f backend/inventory/pom.xml verify`，删掉 `~/.m2/repository/ai/neargo/shop` 中除 `job-api`、`svc-client` 外的构件后仍绿 | 传递依赖带进 shop 构件 |
| I2 | import 白名单 | ArchUnit：`ai.neargo.inventory..` 只能依赖自身、`ai.neargo.common..`、`ai.neargo.job.api..`、`ai.neargo.svc.client..` 与第三方 | 「先 import 一个商城工具类」 |
| I3 | Maven 依赖白名单 | enforcer `bannedDependencies`：禁 `ai.neargo.shop:*`（`job-api`、`svc-client` 例外） | 构建期拦；也拦经传递依赖带入的 Redis / Security |
| I4 | 目录自洽 | 脚本：`backend/inventory/` 内不出现指向目录外的 `../`（`relativePath`、文档链接、脚本） | 整目录搬走时断链 |
| I5 | 空库启动 | `StandaloneContextTest`：只连库存库、无 Redis、无商城配置、迁移幂等 | 运行期依赖商城 |
| I6 | 过渡期同一组用例 | 核心用例基类以内嵌、独立两种装配各跑一遍（T8.6 后退役） | 内嵌能跑、独立不通 |

I1 ~ I4 挂 `.githooks/pre-push`；I5、I6 进后端测试。

**构建关系**：`backend/pom.xml` 在 `<modules>` 里聚合 `inventory`（聚合 ≠ 继承）；ai-shop 以显式版本属性 `inventory.version` 依赖它，迁出仓库那天只换成 Nexus 发布版。ai-shop enforcer 的 `ai.neargo:*:[2.0.0-SNAPSHOT]` 规则只管 groupId `ai.neargo`，新坐标 `ai.neargo.inventory` 不受影响。

### 2.2 命名

| 项 | 取值 | 现名 |
|---|---|---|
| 目录 | `backend/inventory/` | `backend/shop-inventory/` |
| 坐标 | `ai.neargo.inventory:inventory-{api,domain,guard,svc,client}`，`1.0.0-SNAPSHOT` | `ai.neargo.shop:shop-inventory:0.1.0-SNAPSHOT` |
| 包 | `ai.neargo.inventory.*` | `ai.neargo.shop.inventory` |
| 配置前缀 | `inventory.*`（旧键兼容读一个发布版本） | `shop.inventory.*` |
| 进程 / systemd | `inventory-svc` / `neargo-inventory.service` | — |
| 库 | 现进销存库原地升级，只改连接配置 | — |
| 表 / 迁移历史 | `inv_*` / `inv_flyway_history` **不改** | 同 |
| 系统码 | `SHOP` · `SHAREHUB`（powerbank ADR-023 / 025 的平台代号）· 充电桩待定 | — |

`shop-inventory` 这个名字留给 ai-shop 侧的适配模块（§2.16），它确实属于商城。

### 2.3 部署形态与商城切流

**终态**

| 项 | 取值 |
|---|---|
| 进程 | 同一个 `inventory-svc` 构件，按环境部署：**测试一套**（放行全部系统）；**生产两套** —— 电商套（只放行 `SHOP`）、设备套（放行 `SHAREHUB`、充电桩）。每套无状态，可多实例 |
| 库 | 测试：一个库装全部业态。生产：电商套 = 现商城进销存库 `ai_shop_inv` 原地升级；设备套 = 新库（空库跑迁移）。两套之间不共享任何资源，只共享构件版本 |
| 实例放行 | `inventory.instance.allowed-systems`：凭证所属系统不在内 → 403 `inventory.instance.system_not_served`；凭证只在所属实例的库里签发。**差异只在环境文件**，代码里不判断「我是哪套」 |
| 调用方 | 全部经 `/api/inventory/v1` + 每系统一把凭证 |
| 网络 | 同机内网（各系统与 ai-shop 同在一台腾讯云机器，ADR-025）；`/api/inventory/v1` 与 `/actuator` 不经 nginx 对外。服务自己验凭证，并以凭证中的系统与业主覆盖请求参数 —— 同机多系统时，内网不等于可信 |
| 定时任务 | 注册到共用任务服务作为一个 worker 目标；任务服务不可用时 Outbox 只延迟、不丢 |

**过渡**：商城今天在生产上进程内调用进销存，按支付的双形态做法过渡 ——

| 项 | 内嵌（过渡） | 独立（终态） |
|---|---|---|
| 谁用 | 尚未切流的商城业主 | 已切流的商城业主 + 所有外部系统 |
| 进程 | `shop-app` 依赖 `inventory-domain` 构件 | `inventory-svc` |
| 身份 | 适配层把 `BizContext` 翻译为 `InventoryPrincipal(system=SHOP)` | 凭证 |
| 库 | 同一个 | 同左 |

每个业主只有一个写入方（`inv_owner.write_authority = EMBEDDED / SVC`），按业主灰度翻转，翻回即回滚。生产里过渡期只发生在电商套（它连的就是商城今天内嵌直连的库）。全部切完、观察期过后删除内嵌装配（T8.6）。

**下单预留跨进程**：[TDD-进销存模块化与独立部署](./TDD-进销存模块化与独立部署.md) §2.2「扣减永远不跨进程」的依据是 `stockPort.confirm(orderNo)` 与订单转态、结算计提同在一个事务；[TDD-进销存领域模型](./TDD-进销存领域模型.md) §二 已更正：预留协议下跨进程仍是同步强一致，`available ≥ 0` 只需在进销存自己的库里成立。本篇按后者落地（ADR-046 修订前者）。

| 步骤 | 做法 | 失败时 |
|---|---|---|
| 下单前 | `POST /reservations`，幂等键 = 订单号，全成全败，`expires_at` ≥ 支付窗口 + 余量 | 拒单；熔断后**拒单而不是放行** |
| 订单事务 | 订单落库 + 同事务写 Outbox「待确认 / 待释放」，**不在事务里调远程** | 事务回滚 → 预留由 `expires_at` 回收 |
| 支付成功 | Outbox 投递 `POST /reservations/{ref}/commit`，幂等可重试 | 预留已过期 → 尝试重新预留；仍失败告警进人工（发货前拦截） |
| 关单 / 退款 | Outbox 投递 `release` / 退款回补 | 重试直到成功 |
| 餐饮生产扣料 | 经 Outbox 投递（`PRODUCTION` 能力包） | 重试 |

代价：进销存不可用 = 商城不能下单（今天进程内挂了也一样）；下单多一次同机 RTT（1 ~ 3 ms）；`expires_at` 回收任务成为必需品。生产订单数今天为 0（[进销存-需求](../../requirements/进销存-需求.md) §十二），切流风险最低的时间点就是现在。

### 2.4 租户与身份

**一个业主（Owner）= 一本库存账**。商城里业主是商家主体；ShareHub 里业主是运营方（powerbank ADR-026：唯一运营方 → 一个业主），它的每个仓库是业主下的库位。

| 层 | 含义 | 由谁确定 | 服务怎么用 |
|---|---|---|---|
| 系统 | 哪个调用方（`SHOP` / `SHAREHUB`） | 凭证 | 只放行凭证允许的动作与能力包 |
| 业主 | 动哪本账 | 业主凭证：绑定（**不信请求体**）；**系统凭证**（多商家宿主，如商城，D7）：请求头 `X-Inventory-Owner-Ref` 指定本系统的业主，且该业主写入方须为 `SVC` | 所有读写限定在该业主 |
| 操作人 | 实际点按钮的人 | 宿主透传 `X-Inventory-Actor`（`STAFF:E1003` / `AGENT:AG001` / `SYSTEM:job`） | 只记审计，不授权 |

**外部目标**：宿主单向同步过来、可作为收货方或接收人的对象，以 `system_code + type + ref` 唯一，带名称、状态、上级引用、`sourceVersion`（旧版本到达忽略）。**类型不是枚举**，由业态档案注册（§2.5）。停用的目标不能作新发货的收货方；历史单据保留名称快照。

### 2.5 业态档案（Business Profile）

| 档案项 | 作用 | 修改约束 |
|---|---|---|
| `capabilities` | 开通的能力包：`SERIAL` / `DISPATCH_POOL` / `RESERVATION` / `PRODUCTION` | 关闭时须无进行中的对象 |
| `targetTypes[]` | 外部目标类型、名称键、`parentType` | 删除须无引用 |
| `inboundPurposes[]` | 启用的入库用途；是否要依据 / 附件 | 有草稿时不可停 |
| `outboundPurposes[]` | 启用的出库用途；**目标规则**（必填类型、可选类型、层级约束）与 `handover = POOL / NONE` | 同上 |
| `gateRefTypes[]` | 放行凭证类型（`QC`、`ACCEPTANCE`…） | — |
| `countReview` | 盘点是否强制复核、复核人 ≠ 录入人 | — |

存 `inv_business_profile(owner_id, version, body JSON)`；单据过账时记 `profile_version`。由平台管理员经运维接口修改，宿主只读。内核里不出现任何业态名。

| 档案项 | 商城 | 餐饮 | ShareHub（充电宝） | 充电桩（预案） |
|---|---|---|---|---|
| 系统码 | `SHOP` | `SHOP` | `SHAREHUB` | 待定 |
| 业主 | 商家主体 | 商家主体 | 运营方 | 运营方 |
| 能力包 | `RESERVATION` | `RESERVATION`、`PRODUCTION` | `SERIAL`、`DISPATCH_POOL` | `SERIAL`、`DISPATCH_POOL` |
| 物料 | SKU 按数量 | 原料按数量 | 柜、宝都按 `SERIAL` | 桩主机 / 模块 `SERIAL`；枪线、耗材 `QUANTITY` |
| 放行凭证 | 无 | 无 | `QC` | `ACCEPTANCE` |
| 目标类型 | 无 | 无 | `MERCHANT`、`SITE → MERCHANT`、`PERSON` | `PROJECT`、`STATION → PROJECT`、`PERSON` |
| `ISSUE` | 不启用 | 不启用 | 必填 `MERCHANT` + `PERSON`，可选 `SITE`；`POOL` | 必填 `STATION` + `PERSON`；`POOL` |
| 其它出库 | `SALE`（仅预留确认）、`TRANSFER_OUT`… | `PRODUCTION` | `SCRAP`、`RETURN_SUPPLIER` | `CONSUME` 维修领用（必填 `PERSON`，可带工单引用；`NONE`） |
| 不良品 | — | — | 复检不过不入库（归业务） | 同仓单独的不良品库位，不新增「库存状态」维度 |
| 成套 | — | — | 柜 SN ⊃ 宝 SN（§2.6） | 桩 + 数量附件（成套行） |

**新业态接入判据**

| 新业态需要的 | 怎么做 | 要不要 ADR |
|---|---|---|
| 新的单据用途、目标类型、放行类型、层级约束 | 改档案 | 否 |
| 只展示、不参与规则的物料属性 | 物料 `attributes` JSON | 否 |
| 新的状态机（寄售、租赁到期回收…） | 新能力包 | **是** |
| 库存跟踪出库后的位置 | 不做 | 推翻需 ADR |

### 2.6 物料、SN 与组装

| 字段 | 取值 | 防住什么 |
|---|---|---|
| `trackingMode` | `QUANTITY` / `SERIAL`（`BATCH` 保留值，不实现） | 商城 SKU 不被强制录 SN；设备逐台可追。有流水后不可改 |
| `gatePolicy` + `gateRefType` | `NONE` / `REF_REQUIRED` + 档案里的凭证类型 | 设备没检就入库；内核里长出质检规则 |
| `externalRef` | 宿主物料号（商城 SKU 号、ShareHub 型号） | 商城推送物料时的对应关系 |
| `attributes` | JSON | 宿主自管的展示属性 |

**SN 档案与在库周期**：每个 SN 一份档案（`inv_serial`）；入库开一个在库周期（`inv_stock_episode`，`OPEN`），出库关闭。**同一 SN 同时至多一个 `OPEN` 周期**，用「条件更新档案上的当前周期号 + 生成列唯一索引」双保险；回仓永远开新周期，旧周期不重开。

**组装关系（柜、宝都按 SN 的配套）**：一柜 8 ~ 48 块宝，全按 SN 后扫码量翻几十倍，四件事一起做：

| 配套 | 做法 | 防住什么 |
|---|---|---|
| 组装关系 | `inv_serial.parent_serial_id`：宝挂在柜下；入库时随柜登记（宿主质检单附柜内宝清单）；在仓期间可拆装（`POST /serials/{sn}/assemble`、`/disassemble`，写流水不改余额） | 出库只扫柜码却要逐块录宝 |
| 扫柜码展开 | 单据行与盘点扫码接受柜 SN，服务展开为「柜 + 当前挂着的宝」，结果写进 `inv_document_serial` | 同上；展开在服务里做，宿主不各自实现 |
| 成套随动 | 出库池以柜为主记录，宝为从属记录（`parent_item_id`），随柜调整 / 撤回 / 签收 / 退货；单独动从属 409 | 只撤柜留下孤儿宝 |
| 批量上限 | 单命令按**展开后**计 ≤ 2 000 SN；草稿可分批追加行（`PATCH`），过账一次完成 | 5 柜 × 48 宝超过 200 上限 |

签收后宝在商家处换柜、丢失，库存服务不知道也不该知道；退货回仓按实收重新登记组装关系（新周期）。数量附件（如充电桩枪线）用成套行 `parent_line_no`，随动规则同上。

### 2.7 余额口径

`available = onHand − reserved − unavailable`，三者非负且 `reserved + unavailable ≤ onHand`。`unavailable` 来自多原因冻结 `inv_stock_hold`（盘点、退货待业务确认、人工），可并存、按原因单独解除；**同一件至多计 1**。顺带修复「普通扣减侵占预留」。

### 2.8 入库

| 用途 | 何时用 | 规则 |
|---|---|---|
| `PURCHASE` | 采购到货 | 沿用 |
| `OPENING` | 期初登记（存量设备无发票） | 必带依据（发票 / 送货单 / 合同 / 盘点 / 迁移 / 其他）与附件引用；报表单列 |
| `RETURN` | 退货回仓 | 可引用原出库池记录 → 标「已退回」；原记录已签收的加「退货待业务确认」冻结 |
| `CORRECTION` | 发货撤回的纠正入库 | 只由撤回动作生成，不可手建 |
| `COUNT_GAIN` / `OTHER` | 盘盈 / 其他 | 沿用 |

放行凭证：`gatePolicy = REF_REQUIRED` 的物料，入库行必须带 `gateRef`（SERIAL 逐件、QUANTITY 逐行）；库存校验「有、来源系统授权、未被别的 SN 用过」，不判断内容。SN 校验在**过账时**做（草稿不占用），重复与未知一次列全。

### 2.9 出库与出库池

![发货与出库池](./diagrams/进销存独立服务-发货与出库池.svg)

图以 ShareHub 发货为例；商家 / 站点 / 接收人在其它业态里由档案的目标类型代替。

**出库用途**：沿用 `SCRAP` / `COUNT_LOSS` / `TRANSFER_OUT` / `SALE`（销售只能由预留确认产生）；新增 `ISSUE`（交接给外部目标，按档案生成出库池）、`CONSUME`（领用，不生成出库池）、`RETURN_SUPPLIER`。

**`ISSUE` 过账**（一个事务）：条件更新单头 `DRAFT → POSTED` → 按 SN 升序锁档案与周期 → 校验在本仓、`OPEN`、无冻结、不在盘点范围、目标满足档案规则 → 扣余额 → 关周期 → 写流水 → 逐件 / 逐行建出库池记录（带目标快照与 `root_target`）→ 写事件 → 存命令结果。

| 状态 | 进入方式 | 能做什么 |
|---|---|---|
| `AVAILABLE` 待签收 | 发货过账 | 调整（改目标，原因必填，留前后快照）· 撤回（同事务生成 `CORRECTION` 入库、开新周期、恢复余额）· 签收 |
| `CLAIMED` 已签收 | 接收人签收（宿主调用，批量全成全败） | 受控释放回 `AVAILABLE`（只有原领取系统）· 退货入库 |
| `REVOKED` 已撤回 | 撤回 | 终态 |
| `RETURNED` 已退回 | 退货入库 | 终态 |

规则：已过账的 `ISSUE` 不能作废（纠错只走调整、撤回、退货）；只有待签收能调整或撤回；签收后不再跟踪；出库池按 `root_target`（层级最顶的目标，如商家、项目）与目标多值过滤（`in`），供宿主套数据范围。商城原有用途的反冲语义不变。

### 2.10 盘点

沿用盘点单与「一个库位同时一张」，补：

- **范围冻结持久化**：开盘对 `(业主, 库位, 物料集合)` 写冻结；所有改库存的命令（过账、发货、撤回、退货确认、预留）锁行前先查冻结。范围内有活跃预留或未结命令时拒绝开盘。
- **SN 实盘**：扫码可多次、多人，同一 SN 重扫不重计；扫柜码按组装关系展开；未知 SN 列为异常候选，不自动当盘盈；已出库的 SN 提示「疑似未登记退货」。
- **复核**：提交 → 复核（复核人 ≠ 录入人）→ 过账；批准绑定内容版本，驳回后修改使旧批准失效。
- 作废立即解冻；冻结持久化，重启后仍在。

### 2.11 查询与期间汇总

| 查询 | 用途 |
|---|---|
| 余额（仓 × 物料，含不可用） | 仓内数量 |
| 在库 SN（仓、物料、SN、上级 SN、冻结原因） | 只返回 `OPEN` 周期 |
| 流水（只追加） | 按仓、物料、SN、单号、期间 |
| 期间汇总 | 期初、按用途分类的入与出、期末 —— 宿主的统一库存报表取仓内这一段 |
| 在途 | 待签收数量按 `root_target` 汇总 |

### 2.12 命令幂等、事件、审计

- **幂等**：所有写请求带 `Idempotency-Key`；`inv_command(system, owner, request_id)` 唯一，与业务写入同事务存结果；同键同参返回原结果、同键异参 409；可按键查结果。
- **事件**：沿用 `inv_outbox` 同事务写；订阅序号与游标（提交后分配序号），宿主 `GET /events` 拉取、`POST /event-acks` 确认；信封带 `resourceVersion`。
- **审计**：所有写动作记操作人、系统、前后值、原因、traceId；只追加。

### 2.13 契约

前缀 `/api/inventory/v1`；`Authorization: Bearer <服务凭证>`；写请求带 `Idempotency-Key`；`X-Inventory-Actor`；分页 `{list, total}`；错误 `{code, message, data}`，批量错误在 `data.errors[]` 逐件列出。

| 层 | 端点 | 谁能用 |
|---|---|---|
| 通用内核 | `GET/POST /items` · `PATCH /items/{id}` · `PUT /items/by-ref/{externalRef}` · `GET/POST /warehouses` · `PATCH /warehouses/{id}` · `POST /warehouses/{id}/disable` · `PUT /external-targets/{type}/{ref}` · `GET /external-targets` · `POST/PATCH/GET /inbounds[/{no}]` · `POST /inbounds/{no}/post` · `/cancel` · `/business-clearance` · `POST/PATCH/GET /outbounds[/{no}]` · `POST /outbounds/{no}/post` · `/cancel` · `GET /balances` · `/ledger` · `/documents` · `/reports/period-summary` · `/counts/*` · `GET /commands/{requestId}` · `GET /events` · `POST /event-acks` | 所有凭证 |
| `SERIAL` | `GET /serials` · `POST /serials/{sn}/assemble` · `/disassemble`；单据行 SN 明细；盘点 SN 扫码 | 开通的业主 |
| `DISPATCH_POOL` | `ISSUE` 生成池记录 · `GET /dispatch-pool` · `POST /dispatch-pool/{id}/redirect` · `/revoke` · `POST /dispatch-pool/claims` · `GET /dispatch-pool/claims/by-request/{requestId}` · `POST /dispatch-pool/claims/{claimNo}/release` · `GET /in-transit` | 同上 |
| `RESERVATION` | `POST /reservations` · `POST /reservations/{ref}/commit` · `/release` · `/refund-restore` | 同上 |
| `PRODUCTION` | `POST /demand-plans` · `POST /production-consumptions` | 同上 |
| 平台运维 | 业主开通、凭证签发与轮换、档案变更 | 平台管理员凭证（内网，不对宿主） |

能力包未开通返回 403 `inventory.capability.disabled`。过渡期内嵌装配不走 HTTP，但调用同一组应用服务 facade，契约测试两种装配共用。

错误码示例：`inventory.instance.system_not_served` · `inventory.serial.duplicate_open` · `inventory.gate.ref_missing` · `inventory.dispatch.not_available` · `inventory.dispatch.child_locked` · `inventory.target.disabled` · `inventory.target.rule_violated` · `inventory.count.frozen` · `inventory.issue.void_forbidden` · `inventory.capability.disabled` · `inventory.owner.not_writer` · `inventory.reservation.expired`。

事件：`InboundPosted` · `OutboundPosted` · `DispatchCreated` · `DispatchRedirected` · `DispatchRevoked` · `DispatchClaimed` · `DispatchReleased` · `ReturnReceived` · `ReturnCleared` · `SerialAssembled` · `CountOpened` · `CountPosted` · `CountCancelled` · `ReservationExpired`。信封：`eventId`、`type`、`systemCode`、`ownerId`、`resourceType / resourceId`、`resourceVersion`、`occurredAt`、`actor`、`traceId`、`payload`。

### 2.14 数据模型变更

迁移文件从 `shop-inventory/src/main/resources/db/inventory/` **移到** `inventory-domain` 同路径，历史表 `inv_flyway_history` 不变；新迁移接 V15 之后（开工时再 `ls` 确认）。

| 表 | 变更 |
|---|---|
| `inv_owner` | 加 `system_code`、`external_ref`、`write_authority`、`profile_version`；商城现有业主补 `SHOP` / `EMBEDDED` / 默认商城档案 |
| ★ `inv_client_system` | 系统码登记 |
| ★ `inv_business_profile` | `UK(owner_id, version)`，`body` JSON |
| `inv_open_credential` | 升级为服务凭证：`system_code`、可访问业主、动作范围、能力包 |
| `inv_item` | 加 `tracking_mode`、`gate_policy`、`gate_ref_type`、`external_ref`、`attributes` |
| `inv_location` | 加 `region_ref`、`disabled_at`（停用守卫：有余额 / 未完成单 / 冻结时逐项拒绝） |
| `inv_stock_balance` | 加 `unavailable_quantity` |
| `inv_inbound_order` / `_line` | 用途扩 `OPENING / CORRECTION`；单头加 `basis`、`attachment_refs`、`dispatch_item_id`；行加 `gate_ref`、`parent_line_no` |
| `inv_outbound_order` / `_line` | 用途扩 `ISSUE / CONSUME / RETURN_SUPPLIER`；行加 ~~`parent_line_no`~~ `parent_serial_no`（V21，见 §6 M7） |
| ★ `inv_document_target` | `(doc_kind, doc_no, role, target_type, target_ref, name_snapshot)`，角色 `DESTINATION / PARENT / RECEIVER` |
| 盘点三表 | 加 `scope_items`、`content_version`、`approved_version`、`reviewer`；实扫加 `serial_id` |
| ★ `inv_serial` | `UK(owner_id, serial_no)`，`active_episode_id`，`parent_serial_id` |
| ★ `inv_stock_episode` | 生成列 `open_serial_id` 唯一 |
| ★ `inv_document_serial` | `UK(doc_kind, doc_no, serial_id)` |
| ★ `inv_target_ref` | `UK(owner_id, system_code, object_type, object_ref)`，`parent_ref`；`object_type` 校验来自档案 |
| ★ `inv_dispatch_item` | SERIAL `UK(episode_id)`；`root_target_type`、`root_target_ref`、`parent_item_id` |
| ★ `inv_dispatch_claim` | 每条池记录至多一个 `ACTIVE` |
| ★ `inv_dispatch_adjust` | 调整 / 撤回的前后快照，只追加 |
| ★ `inv_stock_hold` | 多原因冻结 |
| ★ `inv_command` | 命令幂等与结果 |
| ★ `inv_event_subscription` / `inv_event_delivery` | 订阅与序号 |
| ★ `inv_audit` | 审计，只追加 |
| `inv_reservation` | 确认 `external_ref` 唯一与 `expires_at` 必填（领域模型 §5.5） |

实施每条迁移时同步 [进销存-数据库表结构](./进销存-数据库表结构.md) 的表清单与张数（有守卫测试）。

### 2.15 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `backend/inventory/pom.xml` | 父 `neargo-build-parent`；enforcer 白名单 |
| 新增 | `backend/inventory/inventory-{api,domain,guard,svc,client}/` | §L2 模块表 |
| 新增 | `backend/inventory/docs/` | 服务自身的契约与运维文档（随目录迁出）；商城侧用法留 ai-shop `docs/` |
| 移动 + 改包 | `shop-inventory` 的 entity / mapper / service / job / config / 迁移 → `inventory-domain` | `ai.neargo.inventory.domain.*` |
| 修改 | `backend/shop-inventory/` | 只剩控制器（biz 6、ops 2、open 1、internal 3）、`port/` 实现、报表适配、`BizContext → InventoryPrincipal` 翻译 |
| 移动 | `InternalMaterialCatalogController` → `shop-app` | 属于商城门户 |
| 修改 | `shop-app` 37 个引用文件 | M1 改 import；M8 `invbridge` 改调客户端 |
| 修改 | 订单侧 `stockPort.confirm` 调用点 | M8：移出事务，写 Outbox |
| 修改 | `backend/pom.xml` | 聚合 `inventory`；`inventory.version` 属性 |
| 修改 | `.githooks/pre-push` | I1 ~ I4 |
| 新增 | `deploy/tencent/systemd/neargo-inventory@.service`（模板单元，`@shop` / `@device` / `@test`）· `backend/inventory/deploy/inventory.env.example` | 照 `ai-shop-pay.service` 同形；同一程序包按实例名起多套 |
| 修改 | `deploy/tencent/backup-to-cos.sh` | `DBS` 加设备套的库 |

### 2.16 ai-shop 侧留下什么

| 原位置 | 去向 |
|---|---|
| 12 个控制器 | 留 `shop-inventory`，作商城 BFF：判权、数据域在这里做完；过渡期调 `inventory-domain`，切流后调 `inventory-client` |
| `port/` 4 个实现、报表事实适配 | 留 `shop-inventory`，实现 shop-base 的 `spi.inventory.*` / `spi.report.*` |
| shop-base `spi.inventory.*`（18）、shop-core 引用（9） | 接口不动；`confirm` 改为事务外投递（§2.3），这是 ai-shop 唯一的语义改动 |
| `shop-app/invbridge`（32） | 切流后改调 `inventory-client` |
| `MaterialCatalogQueryPort` | 反转：商品变更时商城调 `PUT /items/by-ref/{sku_no}` |

方向只有一条：`ai-shop → inventory`。

### 2.17 走查：平台给商家发一单货

从仓 W1 发 2 台柜（各挂 8 块宝）给商家 AG001 的站点 ST01，由运维 E1001 送达：

| 步 | 调用方动作 | 库存服务里的变化 |
|---|---|---|
| 0 | 商家开通、站点建立、运维入职时，宿主同步外部目标 | `MERCHANT/AG001`、`SITE/ST01（上级 AG001）`、`PERSON/E1001` |
| 1 | 仓管建出库单：W1、AG001、ST01、E1001，扫 2 个柜码 | `ISSUE` 草稿；展开为 2 柜 + 16 宝；库存不变 |
| 2 | 仓管确认出库 | 柜 −2、宝 −16；18 个周期关闭；流水；出库池 2 条主记录 + 16 条从属，`AVAILABLE`；`DispatchCreated` |
| 3 | 路上发现站点选错 | `redirect` 到 ST02（须属于 AG001），从属随动，留快照；`DispatchRedirected` |
| 4 | E1001 签收 | 18 条 → `CLAIMED`；之后库存不再跟踪 |
| 5 | 半年后 1 台柜撤机回仓，宿主复检通过 | `RETURN` 入库（新 `gateRef`、按实收登记柜内宝）→ 新周期、原记录 `RETURNED`、加退货待业务确认冻结 |
| 6 | 宿主解除本地业务关联后确认 | `business-clearance` 解冻，可再次发货 |

### 2.18 实施计划

规模：S ≤ 2 天 · M 3 ~ 5 天 · L 1 ~ 2 周（单人）。每个任务：失败测试 → 最小实现 → 目标测试 → 回归 → 显式路径提交（共享工作区，不 `git add <目录>`）。

| 里程碑 | 目标 | 判据 |
|---|---|---|
| **M0** 契约 | OpenAPI v1（内核 + `SERIAL` + `DISPATCH_POOL`）冻结；档案 schema | ShareHub 联合评审；`inventory-client` 0.1 |
| **M1** 脱离 ai-shop | 新目录与五模块；领域代码改包移入；28 个外部类替换；商城经适配模块调用 | I1 ~ I6 全绿；商城进销存回归 0 新增失败 |
| **M2** 平台层 | 系统 / 业主 / 凭证 / 档案 / 幂等 / 审计 / 通用外部目标 | AC-03、15、16、19 |
| **M3** SN 与放行 | SN 档案与周期、组装与展开、放行凭证、入库用途、处置出库、查询 | AC-01、02、04、24 |
| **M4** 出库池 | `ISSUE` 目标规则、成套随动、调整、撤回、签收、释放、退货确认、事件拉取 | AC-05 ~ 10、13、14、18 → 交付 ShareHub 联调 |
| **M5** 盘点与汇总 | 冻结持久化、SN 实盘、复核、期间汇总、在途 | AC-11、12 |
| **M6** 上线就绪 | ShareHub 数据迁移、监控告警、故障演练、systemd、回滚手册；**设备套**上线 | ShareHub 生产上线；AC-28 |
| **M7** 第二业态 | 充电桩档案 + 成套行 + `CONSUME` + 不良品库位 | AC-17 |
| **M8** 商城切流 | **电商套**上线；预留跨进程、`confirm` 改 Outbox、`invbridge` 改客户端、按业主灰度、删内嵌 | AC-20、25 ~ 27 |
| 后置 | 整目录迁出为独立仓库；`BATCH`；SN 调拨 | 各自立项 |

| # | 任务 | 验收 | 规模 |
|---|---|---|---|
| T0.1 | 档案 schema + 四个业态示例档案（测试夹具） | schema 校验通过 | S |
| T0.2 | OpenAPI v1、错误码三语文案键、事件信封 | 与 ShareHub 联合评审 | M |
| T1.1 | `backend/inventory/` 父 POM 与五模块、聚合；I2 ArchUnit、I3 enforcer、I4 脚本先写上（先红） | 闸门可执行 | S |
| T1.2 | 基础件接白名单包：异常 / 结果（`neargo-common-core`）、错误码键（`inventory-api`）、`IdGenerator`、哈希纯函数、任务注册（`job-api`）、`inv_outbox` | 单测 | S |
| T1.3 | 领域代码与迁移改包移入 `inventory-domain`；配置改 `inventory.*`；逐类替换 §1.3 | I2、I3 绿 | L |
| T1.4 | `inventory-guard`（`InventoryPrincipal`、凭证过滤器、覆盖请求业主）；`inventory-svc` 启动与健康检查 | I5 绿 | M |
| T1.5 | `shop-inventory` 改适配模块；`shop-app` 37 文件改 import；物料推送反转；旧配置键兼容读取 | 商城进销存用例全绿 | L |
| T1.6 | 核心用例基类化，两种装配各跑一遍；I1 ~ I4 挂 pre-push | I1、I6 绿 | M |
| T2.1 | `inv_client_system`、业主扩列、凭证升级、`write_authority`；商城业主补数据 | AC-15、19 | M |
| T2.2 | 档案存储、版本、求值器；能力包开关 | AC-16 | M |
| T2.3 | 命令幂等、操作人、审计 | AC-03 | M |
| T2.4 | 物料（`gatePolicy`、`attributes`、`external_ref`）、库位停用守卫、外部目标（档案类型 + 层级） | §2.4 | M |
| T2.5 | 余额加 `unavailable`、多原因冻结；修「普通扣减侵占预留」 | 原数量过账回归 0 失败 | M |
| T3.1 | SN 档案与在库周期、唯一 `OPEN` 双保险、固定锁序 | AC-02 + 并发测试 | L |
| T3.2 | 入库用途、放行凭证、SN 一次列全 | AC-01、04 | M |
| T3.3 | 处置出库、`inv_document_target`、查询 | — | M |
| T3.4 | 组装关系、拆装、扫柜码展开、展开后 ≤ 2 000、草稿分批追加 | AC-24 | M |
| T4.1 | `ISSUE` 档案目标规则、过账建出库池 | AC-05、06 | L |
| T4.2 | 出库池多值查询、调整、撤回 | AC-07、08 | M |
| T4.3 | 签收与释放 | AC-09 | M |
| T4.4 | 退货入库关联池记录、业务确认冻结 | AC-10 | M |
| T4.5 | 已过账 `ISSUE` 禁止作废 | AC-13 | S |
| T4.6 | 事件订阅、拉取、确认、重放、保留期 | AC-14 | M |
| T4.7 | 成套随动（从属记录随主记录） | AC-18 | M |
| T5.1 | 盘点：持久化冻结、SN 实盘（含展开）、复核、作废 | AC-11 | L |
| T5.2 | 期间汇总、在途 | AC-12 | M |
| T6.1 | ShareHub 迁移工具：dry-run → apply，可重复（仓内设备按 `OPENING`，依据「迁移」） | 重复 apply 无变化 | L |
| T6.2 | 监控告警（命令失败率、冲突率、事件积压、游标延迟、冻结超时、预留过期） | 演练记录 | M |
| T6.3 | 故障演练（库停、重启、事件重放、回包丢失） | 演练记录 | M |
| T6.4 | 两套 systemd 与 env 模板、实例放行系统、内网绑定、凭证分库签发、生产形态演练、回滚手册 | AC-28 | S |
| T7.1 | 成套行（数量附件 `parent_line_no`），复用 T4.7 规则 | — | S |
| T7.2 | 出库用途 `CONSUME` | — | S |
| T7.3 | 充电桩档案 + 端到端用例 | AC-17 | M |
| T8.1 | 预留能力包对外；`expires_at` 回收任务 | AC-25 | M |
| T8.2 | ai-shop：`confirm` 移出订单事务，写 Outbox、事务外投递；过期重新预留与告警 | AC-26 | L |
| T8.3 | ai-shop：`invbridge`、`shop-inventory` 控制器改调客户端；超时与熔断（熔断即拒单） | 商城用例在独立形态 0 失败 | L |
| T8.4 | 餐饮生产扣料经 Outbox 投递 | 餐饮用例 0 失败 | M |
| T8.5 | 按业主灰度：`write_authority` 翻转工具、对账、回滚手册 | AC-27 | M |
| T8.6 | 全部切完 + 观察期后删除内嵌装配、`EMBEDDED` 分支与 AC-20 | `shop-app` 不再依赖 `inventory-domain` | S |

分阶段的前置、步骤、出口、上线与回滚见 [进销存独立服务-执行方案](./进销存独立服务-执行方案.md)。

**规模**：到 ShareHub 上线（M0 ~ M6）约 17.5 周单人 / 两人约 11 周；M7 约 2 周；M8 约 5 周，可在 M6 后与 M7 并行。M1 期间 `shop-inventory` 整体移动，需冻结其他会话对该模块的改动约 2 周。

### 2.19 组织边界与成对单据（M9，2026-10-30）

> 档位 1：动了库表、端点、档案 schema。
>
> 依据：
> - [进销存-库存组织边界与出库对象.md](进销存-库存组织边界与出库对象.md)：用户确认「库存服务只保存最底层、和库存关联的组织，外部关联在业务系统处理；出库对象同步」；
> - 接口见 [进销存独立服务-API文档.md](进销存独立服务-API文档.md) 标「新增」处。
>
> 本节取代 [组织抽象-技术方案与缺口.md](组织抽象-技术方案与缺口.md) §1.4 的 `inv_scope` 设想：管理范围不进库存服务。

**AC**

| AC | Given | When | Then |
|---|---|---|---|
| AC-29 | 同系统已有账本 `(SHOP, ENTITY, X1)` | 开账本 `(SHOP, STORE, X1)` | 成功；再开 `(SHOP, STORE, X1)` → 409。系统凭证只带编号 `X1` 时 → 409 `owner_type_required`；带 `X-Inventory-Owner-Type: STORE` 时 → 命中门店账本 |
| AC-30 | 账本 A、B 同系统、写入方都是 SVC；B 有库位 `externalRef=S3001`；A 同步出库对象 `STORE:S3001`，带 `linkedOwner=B`、`linkedLocationRef=S3001` | A 用 `handover=RECEIPT` 的用途建出库 10 件并过账 | 同一事务：A 在手 −10；B 生成待收入库单（DRAFT、用途 = `receiptPurpose`、库位 S3001、10 件）；成对记录 SHIPPED；B 有事件 `PairedInboundCreated` |
| AC-31 | AC-30 之后 | B 确认收货 9 件 | B 在手 +9；入库单已过账；成对记录 RECEIVED，行差 −1；A 有事件 `PairedTransferReceived`。B 对该入库单直接 `post` 或 `cancel` → 409 |
| AC-32 | 出库对象没有 `linkedOwner` / 出库含 SN / 对方写入方不是 SVC | 用 RECEIPT 用途建出库并过账 | 建单 400 `target.not_linked` / 400 `paired.serial_unsupported`；过账 409 `NOT_WRITER`（判的是过账那一刻的事实），发货方在手不动 |
| AC-33 | 系统凭证；本系统账本 S1（SVC）、S2（EMBEDDED） | 批量余额查 S1、S2、S9 | S1 返回余额；S2 返回 `error=NOT_WRITER`；S9 返回 `error=NOT_FOUND`；带账本凭证调用 → 403 |
| AC-34 | — | 建仓库带 `externalRef`、`holderRef`；按 `holderRef` 列表 | 只列出该持有方的仓库；同账本内 `externalRef` 重复 → 409 |
| AC-35 | 档案 | `handover=RECEIPT` 却没有 `receiptPurpose`，或 `receiptPurpose` 未登记，或必填对象不是恰好一个 | 400 `PROFILE_INVALID` |

**设计**

| 项 | 落点 |
|---|---|
| 账本外部类型 | `inv_owner.external_type`。唯一键改为 `(system_code, external_type, external_ref)`；存量回填 SHOP=ENTITY，其他系统=PLATFORM。`ServicePlatformService.openOwner` 增加类型参数，`ownerByRef(system, type, ref)` 的 type 可空；同号多本且没给 type 时返回 409 `owner_type_required`。认证过滤器读取 `X-Inventory-Owner-Type`。内嵌商城的 `InventoryAclServiceImpl` 按 ENTITY 查询，行为不变 |
| 库位持有方 | `inv_location.holder_ref`（可空），带索引 `(owner_id, holder_ref)`。仓库新建和修改接受 `externalRef` / `holderRef`，列表可按它过滤 |
| 出库对象关联账本 | `inv_target_ref.linked_owner_id`、`linked_location_id`（可空）。同步时由 `linkedOwner{type,ref}` + `linkedLocationRef` 解析，必须同系统 |
| 档案 | `OutboundPurpose` 增加 `receiptPurpose`，`Handover` 增加 `RECEIPT`；`ProfileCodec` 校验 AC-35 |
| 成对单据 | 新表 `inv_paired_transfer`（发货方账本、出库单、收货方账本、入库单、状态 SHIPPED/RECEIVED、`lines` JSON）。新服务 `PairedTransferService`：`ship`（由 `HostOutboundServiceImpl.post` 在 RECEIPT 时调用，同一事务）、`receive`、`list`、`get`。B 侧物料按 A 物料的 `externalRef` 匹配，缺失时用 `HostCatalogService.upsert` 建档。`HostInboundServiceImpl.post/cancel` 拒绝成对入库单 |
| 批量余额 | `SystemBalanceController`：`POST /api/inventory/v1/system/balances/query`，逐账本复用 `BalanceQueryService`，单项错误不影响其他项 |
| 不做 | 账本归档、并账、拆账（文档 C6，后置）；ai-shop 侧 `StockOrgResolver`（C8，另起任务）；成对单据的 SN 与供货价 |

**计划**

| # | 任务 | 验收 | 规模 |
|---|---|---|---|
| T9.1 | V26 迁移：外部类型、持有方、关联账本、成对记录表；重新生成 H2 测试库 | 迁移在 MySQL 9 与 H2 上都能跑 | S |
| T9.2 | 外部类型：开账本、按引用找账本、类型头 | AC-29 | S |
| T9.3 | 仓库 `externalRef` / `holderRef` | AC-34 | S |
| T9.4 | 档案 `RECEIPT` + 出库对象关联账本 | AC-35 | S |
| T9.5 | 成对单据：发货、收货、查询、事件、入库单守卫 | AC-30 ~ 32 | M |
| T9.6 | 系统级批量余额 | AC-33 | S |
| T9.7 | 电商档案夹具 `shop.json` 增加 `STORE` 对象与 `TRANSFER_OUT/SUPPLY_OUT`；API 文档与本节对账 | — | S |

### 2.20 评审第一批（M10，2026-10-30）

> 档位 1：动了库表列宽与 `/in-transit` 的响应结构。依据 [进销存-统一逻辑与设计评审.md](进销存-统一逻辑与设计评审.md) §5 ①（D1、K2、A3）。

| AC | Given | When | Then |
|---|---|---|---|
| AC-36 | 档案登记 32 字符的出库用途与入库用途 | 用它们建单并过账 | 成功；单据与流水都记下完整用途码（D1） |
| AC-37 | 成对入库单草稿 | 收货方确认实收（含某物料收 0） | 入库单行由入库服务按实收改写：收 0 的物料不在单上、总数等于实收合计，过账后余额正确；全收 0 时作废（K2，行为与 M9 相同） |
| AC-38 | 本账本同时有：待签收的出库池记录、已发未收的成对单据、已发运未收货的账内调拨 | `GET /in-transit` | 三种都列出，每条带 `kind`（POOL / PAIRED / TRANSFER）与 `docNo`；没开出库池能力包的账本不再 403，只是没有 POOL 行（A3） |

| 项 | 落点 |
|---|---|
| D1 | `V27__purpose_width.sql`：`inv_outbound_order.purpose`、`inv_inbound_order.source_type` 扩到 `VARCHAR(32)`，与 `inv_ledger.reason_code`（V15）和档案正则一致 |
| K2 | `HostInboundService.replaceLines`（仅草稿：清掉原行与 SN 明细、按新行重建、重算总数）；`PairedTransferServiceImpl.receive` 改调它，不再直接写入库单行 |
| A3 | 新 `InTransitService` 汇总三种来源；`/in-transit` 从 `DispatchController` 移到 `InTransitController`，响应保留 `rootTargetType / rootTargetRef / itemId / qty`，新增 `kind / docNo`。POOL 按顶层目标 + 物料汇总（同现状）；PAIRED 每张成对单据每个物料一行，目标为收货方账本的宿主类型与编号；TRANSFER 每张调拨每个物料一行，目标类型 `LOCATION`、编号为调入库位 |

| # | 任务 | 验收 |
|---|---|---|
| T10.1 | V27 + 两份 H2 重新生成 + MySQL 9 校验 | AC-36 |
| T10.2 | `replaceLines` + 成对收货改调 | AC-37（M9 的 AC-31 测试原样通过） |
| T10.3 | `InTransitService` + 控制器 | AC-38 |

### 2.21 上线前补齐：宿主调拨与「在出库池」导入（M11，2026-10-30）

> 档位 1：新增端点、导入批次结构。依据：[评审](进销存-统一逻辑与设计评审.md) §6 U3、U1；[ShareHub 对接方案](进销存独立服务-ShareHub对接方案.md) S5、S3。

| AC | Given | When | Then |
|---|---|---|---|
| AC-39 | 账本有仓 A、B；A 有数量物料 5 件、柜 C1（挂着宝 P1）、放行策略为必须带凭证 | `POST /transfers`（A → B：数量 2 件 + 扫柜 C1）→ `ship` | A 在手 −2、C1/P1 离开 A；在途库位 +2、C1/P1 在在途库位且仍组装在一起、放行凭证沿用原值；`GET /in-transit` 有 TRANSFER 行 |
| AC-40 | AC-39 之后 | `receive` | B 在手 +2、C1/P1 在 B 且仍组装；在途清零；调拨单 RECEIVED；草稿可 `cancel`，已发运不可 |
| AC-41 | 导入批次带 `pool`：柜 C9 + 宝 P9（挂在 C9 下），目标商家 / 站点 / 接收人 | `imports?apply=false` 再 `apply=true`，再跑一次 `apply=true` | 预演只报告；执行后 C9、P9 在出库池待签收（整套一条主记录 + 一条从属），余额不变（入库后立即出库）；再跑为空、不重复入池 |
| AC-42 | 批次 `pool` 里的 SN 当前还在某个仓里，或池行没有 SN（数量物料） | 预演 / 执行 | 冲突 `<sn>:in_stock` / `<仓号>:pool.serials_required`；执行时整批 409，什么都不落 |

| 项 | 落点 |
|---|---|
| 宿主调拨 | 新 `HostTransferService`（复用 `inv_transfer_order`，不加表）：<br>- `create`：在调出仓建内部出库草稿（用途 `TRANSFER_OUT`，扫上级件带出下级件）；<br>- `ship`：过账出库，同一事务以内部入库（`TRANSFER_IN`）进本账本的在途库位；<br>- `receive`：从在途内部出库，再内部入库到调入仓。<br>SN 的放行凭证取自刚关闭的在库周期，组装关系按单据上的上级件还原；数量物料的放行依据为 `TRANSFER:<调拨单号>`。`TRANSFER_OUT / TRANSFER_IN` 与 `COUNT_LOSS / CORRECTION` 一样是系统用途，不经档案登记 |
| 端点 | `POST /transfers`、`GET /transfers/{no}`、`POST /transfers/{no}/ship`、`/receive`、`/cancel`（宿主接口，带幂等） |
| 导入 | `Batch.pool: List<Pool(warehouseRef, purpose, targets, serials: List<PoolSerial(itemRef, serialNo, gateRef, parentSerialNo)>)>`（柜与宝是不同物料，所以按件带物料号）；报告新增 `poolToIssue`、`outboundNos`。只收 SN 物料；先 `OPENING` 入库（带组装关系与放行凭证），再按 `purpose`（缺省 `ISSUE`）出库进池；已在出库池（待签收 / 已签收）的 SN 跳过 |
| 不做 | 宿主调拨的部分收货与差异；导入数量物料进池（数量行的池记录没有可对账的业务键，宿主有需要再议） |

| # | 任务 | 验收 |
|---|---|---|
| T11.1 | `HostTransferService` + 出入库内部方法 + 控制器 | AC-39、40 |
| T11.2 | 导入批次 `pool` | AC-41、42 |

### 2.22 宿主编号直通（M12，2026-10-30）

> 档位 1：请求与响应字段新增（只加不改）。依据：[评审](进销存-统一逻辑与设计评审.md) A1 / §6 U9。
>
> 统一规则：凡是宿主接口里出现 `itemId` / `locationId` 的请求，都可以改给 `itemRef` / `locationRef`（物料或库位的宿主编号）；两者都给时以内部号为准。查询的响应里两者都带。

| AC | Given | When | Then |
|---|---|---|---|
| AC-43 | 物料 `SKU-1`、仓 `WH-A`、`WH-B` 都只知道宿主编号 | 用 `itemRef` / `locationRef` 建入库、出库、调拨，查余额与 SN | 都成功，结果与用内部号一致；余额与 SN 的响应带 `itemRef`、`locationRef` |
| AC-44 | 成对单据待收 | 收货方按自己的宿主物料号（与发货方同一个 `itemRef`）确认 | 成功，不需要知道收货方的内部物料号 |
| AC-45 | 给了不存在的宿主编号；或物料、库位一个都没给 | 任一请求 | 404 `itemRef:<编号>` / `locationRef:<编号>`；400 `itemId` / `locationId` |

| 项 | 落点 |
|---|---|
| 解析 | `HostReferenceService` 增加 `locationIdOf`（按宿主编号精确找库位，**不**落到发货源，与预留用的 `stockLocationOf` 区分）和反查 `itemRefsOf` / `locationRefsOf`；接口层 `HostRefs` 统一做「内部号或宿主编号 → 内部号」。领域服务签名不变 |
| 请求 | 入库 / 出库（建单、追加）、调拨、成对收货、冻结、开盘点、余额 / SN / 流水查询 |
| 响应 | 余额、在仓 SN 增加 `itemRef`、`locationRef` |
| 不做 | 单据详情、盘点行（路径参数 `{itemId}`）的宿主编号；一个物料挂多个 SKU 时反查不唯一，`itemRef` 为空 |

| # | 任务 | 验收 |
|---|---|---|
| T12.1 | 解析与反查、`HostRefs`、各接口接入 | AC-43 ~ 45 |

### 2.23 统一客户端（M13，2026-10-30）

> 档位 1：`inventory-client` 新增公开接口（不动服务端点）。依据：评审 U13、ShareHub 对接方案 §二 选项 A / J3。
>
> 一个 `InventoryClient` 同时服务两种宿主：
> - 电商：系统凭证，按账本头切换账本；
> - ShareHub：账本凭证。
>
> 封装的是服务的宿主接口；业态差异仍在档案和同步的数据里，不在客户端里。

| AC | Given | When | Then |
|---|---|---|---|
| AC-46 | 电商一把系统凭证；连锁账本与门店账本 | 同一个客户端按 `owner(编号, 类型)` 切换账本，只用宿主编号建仓、入库、发货给关联门店、对方收货、批量查余额、预留 | 全部成功；预留与宿主接口共用一个熔断器 |
| AC-47 | ShareHub 账本凭证 | 用稳定命令键发货、重发同一键、按键查命令；签收；SN 调拨；拉事件 | 重发回放同一单号；按键查到结果；调拨与事件正常 |
| AC-48 | — | 同键异参 / 不存在的宿主编号 | 抛回原错误码 `IDEMPOTENCY_CONFLICT` / `NOT_FOUND` |

| 项 | 落点 |
|---|---|
| 声明 | `InventoryHostApi`：主数据、入库、出库、调拨、成对单据、出库池、余额 / SN / 在途、事件、命令查询、系统级批量余额；请求与响应记录与服务端同名字段 |
| 门面 | `InventoryClient`：`owner(ref, type, actor)` / `self(actor)` 得到 `Session`；写操作第一个参数是调用方给的稳定命令键；`reservations()` 返回同一连接与熔断下的预留客户端 |
| 复用 | 连接规格与错误翻译从 `InventoryReservationClient` 抽出 `spec(...)` / `create(spec, breaker)`，两者共用；原有公开方法不变 |
| 不做 | 盘点、冻结、档案、报表、运维接口（宿主少用，需要时再加）；发布到 Nexus（U13 另一半） |

| # | 任务 | 验收 |
|---|---|---|
| T13.1 | `InventoryHostApi` + `InventoryClient` + 契约测试 | AC-46 ~ 48 |

### 2.24 商城远程模式（M14，2026-12-03）

> 档位 1：配置项语义与启动校验（不动服务端点、不动库表）。依据：用户 2026-12-03 决定「shop-app 进销存只经独立服务，缺口功能先下线」；T8.6 / INV-12。
>
> 商城对进销存有三种形态，**只由两个配置决定，不读库**：
>
> | 形态 | `shop.inventory.enabled` | `shop.inventory.service.base-url` | 说明 |
> |---|---|---|---|
> | 内嵌 | `true` | 可配可不配 | 与 M8 相同：按 `inv_owner.write_authority` 逐商家路由 |
> | **远程** | 不为 `true` | 已配 | 不连 `n_inventory`、没有 `invDataSource`；**所有商家都按 SVC 处理** |
> | 关闭 | 不为 `true` | 未配 | 没有任何进销存入口 |
>
> 库存权威（`shop.inventory.stock-authority`）与形态无关，本轮维持 `PLATFORM`：下单、商品、POS 继续扣平台库存。

| AC | Given | When | Then |
|---|---|---|---|
| AC-49 | 远程形态（不配 `n_inventory`） | 应用启动 | 起得来；没有 `invDataSource`；有 `InventoryClient` 与 40 个商家后台端点、运营库存查询、餐饮库存投影 |
| AC-50 | 远程形态，商家已在服务开业主 | 调商家后台进销存端点 | 转发到服务 `/console`，不查本地库 |
| AC-51 | 远程形态 | SKU 新建或变更（`SKU_UPSERTED`） | 调服务 `PUT /items/by-ref/{skuNo}`；业主未开或不是写入方时记一行警告、不重投 |
| AC-52 | `stock-authority=INVENTORY` 且 `shop.inventory.enabled` 不为 `true` | 应用启动 | 启动失败并明确报错（远程扣库存要先做期初导入与服务侧 `StockPort`，未实现） |
| AC-53 | 远程形态 | 访问 9 项缺口功能（需求计划、生产扣料、物料目录、美业执行留存、原单回补 / 退货收货、POS 线下销售（已由 §2.26 补上）、库存同步、运营健康 / 对账 / 回填、订单库存轨迹、开放凭证） | 没有对应 bean（404 / 调用方按「没有进销存」处理），不悄悄连本地库 |

| 项 | 落点 |
|---|---|
| 形态条件 | `shop-inventory` `config.ConditionalOnInventoryConsole`（内嵌 **或** 配了 base-url）、`config.ConditionalOnInventoryRemote`（远程） |
| 客户端 | `invbridge.InventoryServiceClientConfiguration`：只认 `shop.inventory.service.base-url`，从 `InventoryReservationConfiguration`（内嵌）拆出；键不变：`base-url` / `app-key` / `app-secret` / `*-timeout-ms` / `breaker-*` |
| 路由 | `InventoryConsoleRoute` 挂形态条件；没有 `InventoryAclService`（远程）时一律走服务，不读库 |
| 控制器 | 商家后台 6 个（40 端点）+ `OpsInventoryController`：挂形态条件；领域服务改 `@Lazy` 注入，远程形态下从不解析；每个端点第一句已是 `route.remote()` 分支 |
| 餐饮投影 | 5 个类本来就只走客户端，改挂形态条件 |
| 商品投影 | 远程形态由 `invbridge.ServiceItemProjectionConsumer` 消费 `SKU_UPSERTED`，名称 = 标题 + 规格，条码 / 商家编码 / 规格进 `attributes`；`invManaged=false`（退役）服务无接口，记警告跳过 |
| 菜单开关 | `config.InventoryConsoleSwitch`（EnvironmentPostProcessor）派生 `shop.inventory.console`（内嵌或远程为 true）。运营端 `OPS_INVENTORY`、`OPS_INVENTORY__TAB_LEDGER` 能经服务转发，部署远程形态时把它们的 `gated_by` 改挂这个属性；对账、链路健康、开放凭证、连锁 4 项仍挂 `shop.inventory.enabled`（远程下隐藏）。商家端菜单不挂开关，不受影响 |
| 启动校验 | `invbridge.InventoryDeploymentGuard`：AC-52；`InventoryStockPort` 补 `@ConditionalOnInventory`，`known-conditional-wiring.txt` 去掉它的 4 行 |
| 不做 | 9 项缺口的服务端补齐（README `deploy/ume/inventory-svc-shop` §4 排期）；`OpsOpenCredentialController`、`OpenInventoryController` 仍只在内嵌形态装配（吊销 / 校验要先读本地凭证） |

| # | 任务 | 验收 |
|---|---|---|
| T14.1 | 形态条件 + 客户端拆分 + 路由不读库 + 控制器懒注入 | AC-49、AC-50 |
| T14.2 | 远程商品投影 | AC-51 |
| T14.3 | 启动校验 + 接线基线 | AC-52 |
| T14.4 | 远程形态装配测试 | AC-49、AC-53 |

### 2.25 经 Nacos 发现库存服务（M15，2026-12-03）

> 档位 1：新增配置项（服务端 `inventory.nacos.*`，商城沿用 `shop.nacos.discovery.services.INVENTORY`）。依据：用户 2026-12-03「改成走 Nacos」；ADR-062。
>
> 库存服务把自己登记进 Nacos；商城客户端每次调用先按服务名 `INVENTORY` 问 `ServiceLocator`（Nacos → `shop.services.targets` → `shop.inventory.service.base-url`）。
> `base-url` 仍必填：它决定远程形态（§2.24），也是 Nacos 不可用时的最后回落。

| AC | Given | When | Then |
|---|---|---|---|
| AC-54 | 服务配 `INVENTORY_NACOS_ENABLED=true` 与可达的地址 | 启动就绪 | 以 `inventory.nacos.service-name`、登记地址与端口、元数据 `instance=<实例代号>` 登记为临时实例；停机摘除；登记失败 30 秒重试，不影响服务 |
| AC-55 | 登记地址取到回环（`127.*`） | 启动 | 不登记并记错误日志（别的机器拿到也连不上） |
| AC-56 | 商城配 `shop.nacos.discovery.services.INVENTORY=<服务名>` | 调库存服务 | 地址取自 Nacos 健康实例；Nacos 没有实例或不可用时回落 `base-url` |

| 项 | 落点 |
|---|---|
| 服务端 | `inventory-svc` 新增 `InventoryNacosConfiguration` + `InventoryNacosRegistrar`（Nacos 原生客户端 3.3.0，第三方，符合 §2.1 I2 / I3）；配置 `inventory.nacos.{enabled,server-addr,namespace,group,username,password,service-name,ip}`，默认关 |
| 商城 | `InventoryServiceClientConfiguration` 的地址提供者改为 `ServiceLocator.baseUrlOf("INVENTORY")`，取不到再用 `base-url` |
| 部署 | 服务要改绑内网地址（`SERVER_ADDRESS=192.168.3.81`），不再只绑回环；接口全部要凭证，运维接口要口令。Nacos 与 .80 共用命名空间，服务名按环境区分（ume81 用 `inventory-shop-ume81`），避免 .80 将来按同名发现到测试实例 |


### 2.26 线下卖出走服务（M16，2026-12-03，补缺口 INV-12 第 5 项的卖出 / 列表 / 撤销）

> 档位 2：新增服务端点 3 个、客户端方法 1 个，商城端点不变。依据：2026-12-03 pocket 回归 1121 发现远程形态下
> `POST /biz/store/{storeNo}/offline-sale` 回 404、App 静默忽略 → 线下卖出不扣库存；用户此前定「shop 端远程适配交给库存服务会话」。
>
> 卖出 / 当天列表 / 撤销三段逻辑从商城 `OfflineSaleService` 原样搬进领域层 `OfflineSaleDocService`，服务经 `/console/docs/offline-sales` 暴露；
> 商城 `BizOfflineSaleController` 改挂 `@ConditionalOnInventoryConsole`，按 `InventoryConsoleRoute.remote()` 选：转发服务，或照旧走内嵌。
> 走 console 而不是宿主接口 `/outbounds`：console 按门店号解析库位（与内嵌同一套，缺了就建）、按 SKU 认物料，SHOP 档案不用加用途。
> 内嵌的 `OfflineSaleService` 本轮不改（已有测试、远程是去向），两份同逻辑，待内嵌形态退役时删商城那份。

| AC | Given | When | Then |
|---|---|---|---|
| AC-57 | 远程形态（或商家已翻到服务），门店属于本商家、员工有这家店的 `biz:stock` | `POST /biz/store/{storeNo}/offline-sale` | 服务按门店号解析库位，开一张 `OFFLINE_SALE` 出库单直接过账，返回单号；SKU 在服务上没账 → 404，整单不扣 |
| AC-58 | 同上，带 `Idempotency-Key` | 同一个键重放（含商城记回执前崩溃后的重试） | 只扣一次：商城回执与服务命令表两层都按这个键去重，回首次单号；同键换内容 → 冲突 |
| AC-59 | 同上 | `GET /biz/store/{storeNo}/offline-sale?date=` | 返回服务上这家店当天已过账的线下卖出，新的在前，含行（SKU、名称、规格、件数）与是否已撤销；结构与内嵌相同 |
| AC-60 | 同上 | `POST /biz/store/{storeNo}/offline-sale/{docNo}/revoke` | 服务开一张 `OFFLINE_RETURN` 入库单（来源 = 原单号）过账；别家店 / 不存在 → 404；已撤过 → 400（锁原单后再查，并发也只撤一次） |
| AC-61 | 内嵌或远程，`GET /biz/store/{storeNo}/offline-sale` 不带 `date` | 业务时区 +08:00，UTC 前一天 16:00 之后（当地 00:00–08:00）查 | 「今天」按统一业务时区 `shop.business-zone`（TDD-统一业务时区 §2.3，只认固定偏移，默认 `+08:00`）算；商城用 `BusinessCalendar.today()` 算好显式传给服务 / 内嵌，服务端未传日期时用同键的 `InvBusinessDay`；按日查询取该业务日的半开区间，边界换到发生时间的写入时区（`LocalDateTime.now()`，容器 `-Duser.timezone=UTC` 即 UTC 半开区间） |

| 项 | 落点 |
|---|---|
| 领域 | `inventory-domain` 新增 `OfflineSaleDocService`（+ `impl`）：`sell(ownerId, locationId, lines[skuNo, qty], remark, operator)`、`list(ownerId, locationId, day)`、`revoke(ownerId, locationId, docNo, operator)`；SKU 经 `HostReferenceService.itemIdOf / itemRefsOf` 认（服务投影的物料与内嵌时期的映射都认） |
| 服务 | `ConsoleDocController`：`POST /console/docs/offline-sales?storeRef=`（包在 `CommandService.execute` 里按 `Idempotency-Key` 去重）、`GET /console/docs/offline-sales?storeRef=&date=`、`POST /console/docs/offline-sales/{no}/revoke?storeRef=` |
| 客户端 | `InventoryConsole.postKeyed(path, params, key, body, type)`：调用方给幂等键（其余方法仍每次随机） |
| 商城 | `BizOfflineSaleController` 改挂 `@ConditionalOnInventoryConsole`；门店归属改用 `MerchantQueryPort`（`StockSyncAppService` 只在内嵌装）；远程分支在 `invbridge.OfflineSaleRemote`，卖出仍过商城 `RequestIdempotencyPort`（端点名、请求摘要与内嵌相同） |

| 任务 | 内容 | AC |
|---|---|---|
| T16.1 | 领域服务 + 服务端点 + 服务端流测 | AC-57～AC-60 |
| T16.2 | 客户端带键方法 + 商城控制器分流 + 远程装配测试 | AC-57、AC-58 |
| T16.3 | 列表默认日期与按日区间按统一业务时区 | AC-61 |

### 2.27 远程形态：切成「记库存」时在服务上建账（M17，2026-12-03）

> 档位 1：不加端点与表，商城多消费一种已有事件。依据：2026-12-03 用户定「改用现有商品建账」——
> 生效值为「记库存」（`InvManagedService`：SKU › 分类 › 平台默认）的商品，远程形态下要按 SKU 在服务上自动建物料（绑 `skuNo`），
> 触发点与内嵌一致：保存（含审核通过后的保存）、切换成记库存。App 按 `GET /biz/goods/inv-mode` 的 `managed` 分流：true 只走线下卖出，false 只走店铺库存。
>
> 现状：保存发 `SKU_UPSERTED`（带 `invManaged`），远程 `ServiceItemProjectionConsumer` 已按它建物料（§2.24 AC-51）；
> 但商品 / 分类改成记库存时发的是 `SKU_INV_MODE_CHANGED`，远程没人消费 → 改开关前建的商品在服务上一直没账，线下卖出 404。

| AC | Given | When | Then |
|---|---|---|---|
| AC-62 | 远程形态，商品原为不记库存 | 商品或所属分类改成记库存（`SKU_INV_MODE_CHANGED managed=true`） | 该商品每个 SKU 调服务 `PUT /items/by-ref/{skuNo}` 建 / 更新物料（名称 = 标题 + 规格，条码等进 `attributes`，与 AC-51 同一套）；命令键 `sku-mode:<事件号>`，重投只建一次；业主未开等不可恢复错误记警告不重投，服务不可用抛出由发件箱重投 |
| AC-63 | 同上 | 改成不记库存（`managed=false`） | ~~服务暂无停用物料接口：记一行日志跳过~~ 由 §2.28 AC-66 取代：物料归档 |

| 项 | 落点 |
|---|---|
| 商城 | `ServiceItemProjectionConsumer.supports` 加 `SKU_INV_MODE_CHANGED`：载荷的 `managed` 字段当 `invManaged` 用，其余字段与 `SKU_UPSERTED` 同名；同组 `inventory-product` 保序 |
| 存量 | 切远程前已建、且生效为记库存的商品不回放事件：按环境出脚本经服务 `PUT /items/by-ref` 建物料、`INIT` 入库建期初（.81 见 `deploy/ume/inventory-svc-shop`），先给用户看再执行 |
| 不做 | 服务端停用物料接口；通用的远程回填任务（目前只有 .81 一个商家要补） |

| 任务 | 内容 | AC |
|---|---|---|
| T17.1 | 远程投影消费 `SKU_INV_MODE_CHANGED` + 单测 | AC-62、AC-63 |
| T17.2 | .81 存量建账脚本（计划 → 用户批准 → 执行 → 核对） | AC-62 |

### 2.28 远程形态：商品投影补齐在售 / 退役 / 启停（M18，2026-12-03，缺口 INV-12 第 1 项）

> 档位 2：服务新增宿主端点 1 个、客户端方法 1 个，商城端点不变。依据：用户 2026-12-03「按照建议执行」（缺口清单第 1 项排在交易主路之前）。
>
> 远程投影只会建 / 改物料：商品下架、SKU 删除、改成不记库存，服务上的物料都还是 ACTIVE、在售。
> 内嵌这四件事由 `InventoryAclServiceImpl`（`markItemOnSale` / `retireItem` / `setItemActive` / `retireItemIfEmpty`）做，规则搬到服务，商城远程投影照内嵌四个消费者的分派转发。

| AC | Given | When | Then |
|---|---|---|---|
| AC-64 | 远程形态，SKU 在服务上有物料 | 商品上 / 下架（`GOODS_ON_SALE_CHANGED`） | 这件商品载荷里每个 SKU 的物料「来源在售」标记置为 on / off；物料不存在静默跳过 |
| AC-65 | 同上 | SKU 删除（`SKU_RETIRED`） | 记退休时间（只盖一次）与接位者（`replacedBy` 恰好一条才认，否则空）；任一库位有在库或预留就留在 ACTIVE，否则归档 |
| AC-66 | 同上 | 改成不记库存（`SKU_INV_MODE_CHANGED managed=false`） | 物料归档（商城侧改开关前已过「有数要店主确认」两道判）；`managed=true` 先 upsert 再拨回 ACTIVE（取代 AC-63 的「跳过」） |
| AC-67 | 同上 | 保存时就是不记库存（`SKU_UPSERTED invManaged=false`） | 任一库位有数就不动，否则归档（同内嵌「空则退役」） |
| AC-68 | 任一动作 | 同一事件重投 | 命令键 `<动作>:<事件号>[:<SKU>]`，服务按键去重只执行一次；物料不存在回 `found=false`，不报错 |

| 项 | 落点 |
|---|---|
| 领域 | `inventory-domain` 新增 `HostItemStateService`（+ `impl`）：`apply(ownerId, itemRef, action, succeededBy)`，物料经 `HostReferenceService.itemIdOf` 认（服务投影的 `external_ref` 与内嵌时期的引用都认）；动作 `ON_SALE` / `OFF_SALE` / `ACTIVATE` / `DEACTIVATE` / `RETIRE` / `ARCHIVE_IF_EMPTY` |
| 服务 | `ItemController`：`POST /api/inventory/v1/items/by-ref/{ref}/state`，体 `{action, succeededBy}`，包在 `CommandService.execute`（`item.state`）里；回 `{found, itemId, status}` |
| 客户端 | `InventoryHostApi.itemState` + `InventoryClient.Session.itemState(key, ref, action, succeededBy)` |
| 商城 | `ServiceItemProjectionConsumer` 多消费 `SKU_RETIRED`、`GOODS_ON_SALE_CHANGED`；四种事件按上表分派；不可恢复错误记警告不重投、服务不可用抛出（同 AC-51） |
| 不做 | 内嵌 `InventoryAclServiceImpl` 不改（内嵌退役时删）；存量商品的在售 / 退役状态不回放 |

| 任务 | 内容 | AC |
|---|---|---|
| T18.1 | 领域服务 + 服务端点 + 服务端流测 | AC-64～AC-68 |
| T18.2 | 客户端方法 + 商城远程分派 + 单测 | AC-64～AC-68 |

### 2.29 远程形态：库存同步回写线上额度（M19，2026-12-03，缺口 INV-12 第 6 项）

> 档位 2：服务新增事件类型 1 个、宿主端点 1 个，商城新增远程拉取作业；商城端点不变（`stock-sync` 系列在远程形态重新可用）。
> 依据：用户 2026-12-03「按照建议执行」（缺口第 6 项排在交易主路第一位）。
>
> 现状：内嵌形态下过账一张单（线下卖出、入库、盘点）→ `INV_DocumentPosted` → `InventoryWritebackConsumer` → 读本地单据行与 `stockAt` →
> `StockSyncService.apply` 按售卖规则写 `prd_store_sku.sellable_qty`；夜间 `StockSyncSweepJob` 兜底。整条链都是 `@ConditionalOnInventory`，
> 远程形态一个 bean 都不装：线下卖出扣了服务的数，线上可售额度不动，开了同步的店会超卖。服务端过账写 `inv_outbox`，但没有出口（no-sink），宿主拉不到。

| AC | Given | When | Then |
|---|---|---|---|
| AC-69 | 服务上任一单据过账（线下卖出、入库、出库、盘点、设在仓） | 提交 | 事件流多一条 `DocumentPosted`：载荷 `{docNo, docKind, locationRef, itemRefs[]}`（库位与物料都用宿主编号）；`inv_outbox` 不再堆积 |
| AC-70 | 宿主按门店问「这几件货现在多少」 | `GET /api/inventory/v1/stock-at?storeRef=&itemRefs=` | 按门店实际出货库位（门店共用货源时落到货源仓，与内嵌 `stockAt` 同义）回每件 `{itemRef, onHand, reserved, safety, available, version}`；物料没有的不在结果里 |
| AC-71 | 远程形态，某店开了库存同步 | 拉到 AC-69 的事件，库位是这家店的出货库位 | 对事件里的每个 SKU 按 AC-70 取数，经 `StockSyncService.apply`（售卖规则、操作记录去重同内嵌，`sourceRef` = 事件号）写线上额度；处理完一页再确认序号 |
| AC-72 | 同上 | 夜间兜底 | 与内嵌同一作业、同一键，取数改走 AC-70 |
| AC-73 | 远程形态 | 商家后台 `stock-sync` / `sell-rules` / `stock-overview` / `stock-reconcile` | 端点可用，取数走 AC-70；对齐的「以商城为准」写服务 `POST /stock/on-hand` |
| AC-73a | 远程形态，开关 `shop.inventory.remote-stock-sync.enabled` 未开（默认） | 打开某店库存同步 / 店主改线上额度 / 事件拉取 / 兜底 / 手动校准 | 打开同步、期初对齐（两种方式）回 403；同步页与库存总览照常可看，显示没对齐、没开；`prd_store_stock_sync` 一次都不读不写（正式库没有这张表，2026-12-24）；单品对账的记录为空、单笔当不存在、发起回 403，`prd_stock_sync_operation` 同样不碰（X38，2026-12-24）；额度按老路（商城自己的库存）；拉取作业不装、事件不确认；兜底与校准不写。理由：远程形态线上下单扣商城 `prd_store_sku`、不进服务，服务 `available` 未减线上已卖，照写会抬高线上可卖而超卖。线上扣减走服务后再开 |

| 项 | 落点 |
|---|---|
| 服务 | `inventory-svc` 新增 `InventoryEventSink` 实现：`DocumentPosted` 补出库位与物料宿主编号，经 `EventPublisher` 进事件流；`StockAtController`：`GET /stock-at`（领域 `StockAtQueryService`，从 `InventoryAclServiceImpl.stockAt / stockAtBatch` 搬出，内嵌改调它） |
| 客户端 | `InventoryClient.Session.stockAt(storeRef, itemRefs)` |
| 商城 | 抽 `StockFacts`（`stockAt` / `stockAtBatch` / `stockLocationOf` / 共用货源的门店）：内嵌实现 = 现有 ACL，远程实现 = 客户端；写回链（`InventoryWritebackService`、`StockReconcileService`、`StockSyncSweepJob`、`OnlineQuotaPortImpl`、`StockSyncAppService`、`BizStockSyncController`、`StockAlignmentService`、`InventoryOverviewQuery`）改挂 `@ConditionalOnInventoryConsole`，按 `InventoryConsoleRoute.remote()` 选实现；新增 `@ConditionalOnInventoryRemote` 拉取作业 `InventoryFeedPullJob`（按开了同步的主体逐个拉、处理、确认） |
| 不做 | 内嵌的镜像送达守卫（远程下线上锁在商城 `StockPortImpl`，无镜像）；事件流回放历史单据 |

| 任务 | 内容 | AC |
|---|---|---|
| T19.1 | 服务：过账进事件流 + `stock-at` 端点 + 客户端 + 服务端流测 | AC-69、AC-70 |
| T19.2 | 商城：`StockFacts` 抽取 + 写回链改形态条件 + 拉取作业 + 测试 | AC-71～AC-73 |

### 2.30 远程形态：线上下单走服务预留 + 退货收货 / 原单回补 / 处置（M20，2026-12-04，缺口 INV-12 #2 / #12，#10 的根）

> 档位 2：服务新增端点 6 个（原单处置 4、退货收货 2）、领域服务 1 个；商城新增远程 `StockPort` 与配套 5 个 bean，启动校验放开「远程 + INVENTORY」；不动库表、不动商城端点与权限码。
> 依据：用户 2026-12-04 分派任务 A（「远程形态线上下单走服务预留 + 退货收货 / 原单回补」）。
>
> 现状：远程形态下 `InventoryDeploymentGuard` 只许 `stock-authority=PLATFORM`，线上订单扣商城 `prd_store_sku`（`StockPortImpl`），根本不进服务 ——
> 服务的 `available` 没减线上已卖，于是 §2.29 的远程写回只能默认关（AC-73a）。服务上只有 `reservations` 系列，原单回补因原单从没在服务上出过库而报
> `STOCK_ORIGINAL_POSTING_UNCONFIRMED`；柜台单 / 服务执行的处置协议（`StockDispositionPort`）与 v2 退货收货在服务上没有端点。
>
> 内嵌 INVENTORY 这条链对进销存要的动作与服务端点对照（「补」= 本节新增）：
>
> | 商城动作（内嵌落点） | 进销存动作 | 服务端点 |
> |---|---|---|
> | `lock`（`InventoryStockPort` → `ReservationService.reserve`） | 按商家预留，带履约单时冻结来源清单 | `POST /reservations`（已有） |
> | `release(lockNo, needs)` / `release(lockNo)` | 取消 / 按单号释放 | `POST /reservations/{ref}/cancel`、`POST /system/reservations/{ref}/release`（已有） |
> | `confirm` v1 | 转实扣 + 销售出库 | `POST /system/reservations/{ref}/commit`（已有） |
> | `confirm` v2（发件箱 `INV_MIRROR_ALLOCATE`） / `allocatePaid` | 付款分配 | `POST /system/reservations/{ref}/allocate-paid`（已有） |
> | `issue` / `releaseAllocated` / `releaseAllocatedTo` | 按履约单出库 / 释放 / 部分释放 | `/system/fulfillments/{f}/issue`、`/release-allocated`、`/reservations/{ref}/release-allocated-to`（已有） |
> | `restore`、`restoreOriginal`（`OriginalInventoryRestoreAdapter` → `OriginalReservationRestoreService`） | 按原单回补 | `POST /reservations/restores`（已有） |
> | `receiveReturn` / `returnReceiptStatus`（`ReturnReceiptService`） | v2 退货收货（可售回原库位、不可售进隔离） | **补** `POST /return-receipts`、`GET /return-receipts/{no}` |
> | `StockDisposition` 处置（`ReservationDispositionServiceImpl`） | 预留观测 / 补偿释放 / 处置确认 / 处置观测 | **补** `POST /reservations/originals/{orderNo}/hold-check`、`/release`、`/confirm`、`/disposition` |
> | `setOnHand` / `sellable` | 商品页改数 / 加购可售 | `POST /stock/on-hand`、`GET /stock-at`（已有） |

| AC | Given | When | Then |
|---|---|---|---|
| AC-74 | 远程 + `stock-authority=INVENTORY`，一张父单跨两家商家 | 下单锁货 | 按 SKU 所属商家（商品域查 `prd_sku.entity_no`）每家一笔服务预留（物料 = SKU 号、库位 = 门店号、带履约单冻结来源）；幂等键 = 订单号 + 商家 + 生命周期 + 行的哈希（≤ 64 字符），回包丢失同键重发由服务回放；任一家失败撤回已占的几家再抛（全成全败）；查不到商家的 SKU 不下单 |
| AC-75 | 同上，已锁货 | 付款（v1）/ 付款（v2）/ 发货 / 部分退款 / 关单 | v1 `commitByRef` 转实扣出库；v2 在付款事务里落 `INV_MIRROR_ALLOCATE` 发件箱命令、提交后送服务 `allocate-paid`（失败重投）；发货按履约单出库；部分退款按商家 `release-allocated-to`；关单按单号释放，服务没回应只记日志、交给预留到期回收 |
| AC-76 | 同上，v2 订单已出库，商家确认收到退货 | `receiveReturn` | 按售后单的商家转服务 `POST /return-receipts`：可售回原库位、不可售进隔离库位；同收货单号同内容幂等、换内容 409；原单不是本商家的 404。收货状态按 `RR-` + 售后单号找回商家，认不出的单号回 `NOT_TRACKED` |
| AC-77 | 同上，已出库的订单退货退款 | 回补（普通退货 / 退款资源 / 柜台单按冻结来源） | 普通退货：售后单 → 原订单号与商家，经 `POST /reservations/restores` 按原单回补（键 = 售后单 + 商家，领域按用途号只回一次）；退款资源按 SKU 商家；冻结来源为 INVENTORY 的柜台单商家取自冻结来源。不再报 `STOCK_ORIGINAL_POSTING_UNCONFIRMED`（原单在服务上有出库） |
| AC-78 | 远程形态，冻结来源为 INVENTORY 的柜台单 / 服务执行 | 预留观测 / 补偿释放 / 处置确认 / 处置观测 | 服务按内嵌同一套规则判定（`OriginalDispositionService`，业主 = 原单冻结的商家）；v1 确认即出库、v2 只认领确认号；同确认号重放仍 APPLIED、换号 `STOCK_OPERATION_CONFLICT`；本商家名下没有这张原单 404 → 商城按「原单缺失」（预留 / 释放 UNKNOWN，处置 REJECTED + MISSING）；证据哈希由商城按 `StockDispositionContract` 拼，与内嵌同形 |
| AC-79 | `stock-authority=INVENTORY` | 应用启动 | 内嵌、远程都放行；关闭形态（没开内嵌、没配服务地址）明确报错。远程 + INVENTORY 时交易域拿到 `RemoteInventoryStockPort`（`stockAuthority()=INVENTORY`），远程 + PLATFORM 照旧 `StockPortImpl` |
| AC-80 | 远程 + INVENTORY，服务连不上 / 超时 / 熔断中 | 下单锁货 | 拒单（`INTERNAL_ERROR`），与内嵌已翻商家的语义一致（§7.2 Q7）；加购可售量取不到时不拦（锁货仍是唯一的闸） |
| AC-81 | 远程 + INVENTORY | 是否打开 `shop.inventory.remote-stock-sync.enabled` | **默认值不变（关）**，部署时决定；说明改为「远程 + INVENTORY 时可以打开」。顺序：先切 INVENTORY（线上扣减进服务）、再开写回；远程 + PLATFORM 时不要开（AC-73a 的超卖理由仍成立） |

| 项 | 落点 |
|---|---|
| 服务 | 领域 `OriginalDispositionService`（+ `impl`，照搬内嵌 `ReservationDispositionServiceImpl`，业主由调用方给定、结果为 `Verdict{outcome, state, reason, lines}`）；`inventory-svc` `OriginalReservationController`：处置 4 个端点（观测不经命令表，释放 / 确认经 `CommandService`）、退货收货 2 个端点（`ReturnReceiptService` 已有，物料按宿主编号换号，原单须是本业主的） |
| 客户端 | `InventoryStockApi`：`holdCheck` / `releaseOriginal` / `confirmOriginal` / `disposition` / `receiveReturn` / `returnReceipt` 及记录；`InventoryReservationClient` 同名方法，`reserve` / `restore` 增加带稳定幂等键的重载 |
| 商城 | `invbridge.port.RemoteInventoryStockPort`（`@ConditionalOnInventoryRemote` + INVENTORY，`@Primary`，复用 `ServiceStockRoute`，后者的预留 / 回补 / 收货改用稳定键）；`invbridge.RemoteInventoryLifecycleConsumer`（`INV_MIRROR_ALLOCATE` → 服务）；`invbridge.port.RemoteReservationDisposition`（实现 `ReservationDispositionService`，远程形态）；`inventory.port.RemoteInventoryAvailabilityPort`（`stock-at`）；`invbridge.InventoryRemoteReservationConfiguration`（远程 + INVENTORY 的 `InventoryReservationPort` = `ServiceInventoryReservationPort`）；`OriginalStockReturnPortImpl` / `OriginalStockDispositionPort` 在没有内嵌适配器时落到远程端口；`InventoryProductPort.entityOfSkus`；`InventoryDeploymentGuard` 放开远程 + INVENTORY；`StockFacts` / `InventoryFeedPullJob` 开关说明 |
| 不做 | 期初导入（切 INVENTORY 前把 `prd_store_sku` 的数搬进服务，部署 runbook 的事）；内嵌 `ReservationDispositionServiceImpl` 改调领域实现（见 M20 待定）；远程写回开关的默认值 |

| 任务 | 内容 | AC |
|---|---|---|
| T20.1 | 服务：原单处置领域服务 + 处置 / 退货收货端点 + 客户端 + 服务端流测 | AC-76～AC-78 |
| T20.2 | 商城：远程 `StockPort` + 付款分配消费者 + 远程处置 / 可用量 / 预留端口 + 回补与处置路由兜底 + 启动校验 + 测试 | AC-74～AC-81 |

### 2.31 远程形态：订单库存轨迹与开放凭证校验（M21，2026-12-04，缺口 #8 / #9 / #13 / #14）

> 档位 2：服务新增宿主端点 4 个（2 个系统级读、2 个系统级凭证动作），客户端方法 4 个；商城端点不变（4 个控制器在远程形态重新装配）。
>
> 现状：订单库存轨迹（`BizOrderInventoryTraceController` `GET /biz/order/{subOrderNo}/inventory-trace`、`OpsInventoryOrderTraceController` `GET /ops/inventory/order-trace`）
> 读内嵌 `InventoryOrderTraceService`（预留 → 行 → 出库流水 → 退货收货，按 `external_ref` 不分账本）再由 `InventoryTraceSyncProjection` 拼上商城发件箱的送达状态；
> 开放接口（`OpenInventoryController` 三个 `/open/v1` 端点）在商城本地 `OpenApiCredentialService.ownerOf` 认第三方 AppKey / Secret；运营凭证管理（`OpsOpenCredentialController`）列表 / 签发已按商家号转服务 `/console/platform/credentials`，吊销按凭证号在本地找业主。
> 四者都 `@ConditionalOnInventory`，远程形态不装 —— 服务上只有 `GET /reservations/{ref}`（单本账、单个预留视图），也没有凭证校验口。
>
> 开放接口二选一的理由：**服务补系统级校验口、商城继续对外**，不让开放接口直接在服务上对外。服务是「同机内网、不经 nginx、只认凭证」的设计（§2.4、ConsoleOpsController 注释「服务不对外」），
> 让它直接对外要新开入口、限流、独立故障域（`@Profile("openapi")` 的理由）；而校验口只是一个系统凭证才能调的 POST，商城 `openapi` 档的对外面、头、错误码一字不改。

| AC | Given | When | Then |
|---|---|---|---|
| AC-31.1 | 某账本上有这张单（预留单号）的预留，已出库 | `GET /api/inventory/v1/reservations/{ref}/trace`（系统凭证 + 账本头 / 账本凭证） | 回 `{orderNo, reservations[{reservationId, ownerId, status, lifecycleVersion, outboundNo, createdAt, lines[{…, issueLedger[], returns[]}]}], syncEvents: []}`，与内嵌逐字段相同，只含这本账的预留；没有为空列表 |
| AC-31.2 | 同一单号在本系统几本账、别的系统账本上都有 | `GET /api/inventory/v1/system/reservations/{ref}/trace`（只认系统凭证） | 只回本系统账本上的预留；账本凭证调 403 |
| AC-31.3 | 第三方拿某商家的开放凭证 | `POST /api/inventory/v1/system/open-credentials/verify` `{appKey, appSecret, scope}` | 钥匙对、范围够、账本属本系统且写入方为 SVC → `{ownerRef, ownerType}`；否则一律 `UNAUTHORIZED`（不透露钥匙存在）；`scope` 不是 `read` / `stock:sync` → 400；密钥只在请求体、不进日志 |
| AC-31.4 | 运营按凭证号吊销 | `POST /api/inventory/v1/system/open-credentials/{credentialId}/revoke` | 凭证属本系统 SVC 账本 → 吊销（不删，列表里 `REVOKED`）；否则 404 |
| AC-31.5 | 远程形态（或商家已翻到服务），商家后台查子单轨迹 | `GET /biz/order/{subOrderNo}/inventory-trace` | 同一权限码（`biz:order:view`）、先按商城订单判归属，再按父单号读 AC-31.1（账本 = 商家号）；结构相同，`syncEvents` 为空 |
| AC-31.6 | 远程形态，运营查订单轨迹 | `GET /ops/inventory/order-trace?orderNo=` | 同一权限码，读 AC-31.2；结构相同，`syncEvents` 为空 |
| AC-31.7 | 远程形态，第三方调 `/open/v1/items` / `stock-ledger` / `stock:sync` | 带 `X-App-Key` / `X-App-Secret` | 经 AC-31.3 换商家号，再照已翻商家的路转 `/console/platform`；钥匙不对仍是商城 401 |
| AC-31.8 | 远程形态，运营凭证管理 | 列表 / 签发 / 吊销 | 列表、签发照旧按商家号转 `/console/platform/credentials`；吊销走 AC-31.4 |

| 项 | 落点 |
|---|---|
| 领域 | `InventoryOrderTraceService` 加 `trace(orderNo, ownerId, systemCode)`（原 `trace(orderNo)` 改默认方法 = 不限范围），实现只多一段 `owner_id` / `system_code` 过滤 |
| 服务 | `OrderTraceController`：`GET /reservations/{ref}/trace`、`GET /system/reservations/{ref}/trace`；`OpenCredentialSystemController`：`POST /system/open-credentials/verify`、`POST /system/open-credentials/{credentialId}/revoke`（系统级路径由入口守卫限系统凭证） |
| 客户端 | `InventoryHostApi.orderTrace` / `orderTraceAcross` / `verifyOpenCredential` / `revokeOpenCredential`；`InventoryClient.Session.orderTrace(ref)`、`InventoryClient.orderTraceAcross(ref)` / `verifyOpenCredential(appKey, appSecret, scope)` / `revokeOpenCredential(id)`；请求记录 `toString` 不带密钥 |
| 商城 | `InventoryConsoleRoute` 加 `remoteOnly()`（没有内嵌 ACL）与 `viaSystem(...)`（`InventoryClient`，错误经 `InventoryErrors` 翻码）；`BizOrderInventoryTraceController` / `OpsInventoryOrderTraceController` / `OpenInventoryController` / `OpsOpenCredentialController` 改 `@ConditionalOnInventoryConsole`，内嵌依赖改 `ObjectProvider` / `@Lazy`；商家轨迹按 `remoteFor(商家号)` 选，运营轨迹、开放接口、吊销按 `remoteOnly()` 选 |
| 不做 | `InventoryTraceSyncProjection` 只内嵌：它拼的是商城发件箱里内嵌镜像（`INVENTORY` 聚合的 RESERVE / COMMIT / ISSUE…）的送达状态，远程形态不发这些镜像，没有可拼的；服务的事件流送达不进轨迹。单据 `sourceRef` 不另起查询口 —— 内嵌轨迹的出库流水本来就按预留行上的出库单号取 |

| 任务 | 内容 | AC |
|---|---|---|
| T21.1 | 领域范围过滤 + 服务 4 个端点 + 客户端 + 服务端流测 | AC-31.1～AC-31.4 |
| T21.2 | 商城 4 个控制器改形态条件、路由选实现 + 单测 + 装配测试 | AC-31.5～AC-31.8 |

### 2.32 远程形态：物料目录 / 精确需求计划 / 生产扣料（M22，2026-12-04，缺口 #3 / #16）

> 档位 2：服务新增宿主端点 15 个（物料 2、计划 10、扣料 3）、客户端方法 3 个；商城端点不变（三个内部端点在远程形态重新可用）。
> 能力码不新增：计划与扣料挂已有的 `PRODUCTION` 能力包（「按需计划、生产扣料」），物料目录只读、不挂能力包。
>
> 现状：餐饮订单的精确计划（成品 / 配方叶子预留 → 受理 / 分配 → 按阶段出库 / 释放 / 补料 / 冲回 / 撤回）、出品扣料、物料目录
> 只在内嵌 `InventoryDemandPlanPortImpl` / `InventoryProductionPortImpl` / `MaterialCatalogQueryPortImpl`，连同三个内部端点都是
> `@ConditionalOnInventory`；远程形态这三个端口没有 bean，餐饮下单回「定价归属不支持」、出品扣料与物料查询不可用。
> 表结构（`inv_demand_plan` / `inv_demand_leaf` / `inv_demand_operation` / `inv_production_operation`）与持久层（`InventoryDemandPlanMapper` /
> `InventoryProductionMapper` / `InventoryExactSupportMapper`）早在 `inventory-domain`，服务库已有，不加迁移。

| AC | Given | When | Then |
|---|---|---|---|
| AC-32.1 | 远程形态，凭证业主的宿主编号 = 请求里的商家号 | `POST /materials/batch {entityNo, itemIds}` / `POST /materials/by-sku {entityNo, storeNo, skuNos}` | 回物料定义（含定义摘要，与商城 `MaterialCatalogFacts` 逐位相同）；按 SKU 时带该门店库位在库；查不到 / 停用 / 一物多 SKU 的不在结果里；门店没有库位 403；商家号不是本业主 403 |
| AC-32.2 | 业主开了 `PRODUCTION` | `POST /demand-plans/reserve {plan, ttlSeconds, lifecycleVersion}` | 计划摘要核对通过后逐叶子占货（成品叶子按宿主 SKU 认物料、配方叶子按服务物料号；分支门店按库位宿主编号）；同计划重放不重复占货；缺货 409 `STOCK_SHORT` |
| AC-32.3 | 计划已受理 / 分配 | `issue-delta` / `issue` / `release` / `supplement` / `reverse` / `withdraw` / `accept-unpaid` / `allocate-paid` / `query` | 状态机、余额动作、批次成本与内嵌逐条相同；按 `operationRef` 幂等，同号同参回原回执、异参 409；撤回未到的计划留墓碑，迟到的预留不占货 |
| AC-32.4 | 同上 | `POST /production/consume`（带计划凭证） | 从计划配方叶子出库，回执带实发行与成本；同事件同内容回原回执、异内容 409；`query` 不建单；`reverse` 冲回并恢复占用 |
| AC-32.5 | 同上 | `POST /production/consume`（不带计划凭证） | 门店库位直接过一张生产 / 报损出库单（来源号 = 门店号 + 事件号摘要），同事件幂等；没过账的事件 `query` 回 `ABSENT` |
| AC-32.6 | 业主没开 `PRODUCTION` | 任一计划 / 扣料端点 | 403 `CAPABILITY_DISABLED` |
| AC-32.7 | 商城远程形态 | `MaterialCatalogQueryPort` | 转服务 AC-32.1；本地先过同一组边界（不过不调服务）；服务回来的定义摘要不对 → 409 |
| AC-32.8 | 同上 | `InventoryDemandPlanPort` | 请求体与内部接口 `InventoryDemandPlanInternalApi` 相同地转服务；服务错误经 `InventoryErrors` 翻回商城码；非主租户 400 |
| AC-32.9 | 同上 | `InventoryProductionPort` | 转服务 AC-32.4 / AC-32.5；回执请求摘要必须等于本地 `InventoryProductionFacts.hash`，不同 409；不带计划的非整数量本地回「功能不可用」 |

| 项 | 落点 |
|---|---|
| 领域 | `inventory-domain` 新增 `HostMaterialCatalogService` / `HostDemandPlanService` / `HostProductionService`（+ `impl`）：照搬内嵌三个端口实现，「商家号 → 业主 / SKU → 物料 / 门店 → 库位」换成凭证业主（`ExactOwner` 核商家号 = 业主宿主编号）与 `HostReferenceService`；`support.ExactFacts`：计划校验 / 计划摘要 / 生产规范化与摘要 / 物料定义摘要，与商城 `InventoryDemandPlanFacts` / `InventoryProductionFacts` / `MaterialCatalogFacts` / `PricingSnapshotHash` 逐位相同（独立交付时 `shop-base` 不在，同 `InvKeys` 的理由） |
| 服务 | `ExactStockController`：`POST /api/inventory/v1/materials/{batch,by-sku}`、`/demand-plans/{reserve,withdraw,query,accept-unpaid,allocate-paid,issue-delta,issue,release,supplement,reverse}`、`/production/{consume,query,reverse}`；请求体与商城内部接口逐字段相同；领域按 operationRef / 事件号幂等，不经命令表（同 `SystemReservationController`） |
| 客户端 | `InventoryHostApi.materials / demandPlan / production`（`{action}` 路径变量，体与回执用 `JsonNode`，宿主自己的记录直接收发）+ `Session` 同名方法 |
| 商城 | `invbridge.port`：`ServiceExactCalls`（按商家号开账本会话、错误翻译、回执读回商城记录）+ `ServiceMaterialCatalogPort` / `ServiceDemandPlanPort` / `ServiceProductionPort`，都 `@ConditionalOnInventoryRemote`；`InternalInventoryDemandPlanController` / `InternalInventoryProductionController` / `InternalMaterialCatalogController` 改 `@ConditionalOnInventoryConsole` |
| 不做 | 内嵌形态下已翻到服务的商家（`InventoryConsoleRoute.remoteFor`）仍走内嵌端口 —— 见 M22 待定；内嵌三个实现不改 |

| 任务 | 内容 | AC |
|---|---|---|
| T22.1 | 领域服务 + 服务端点 + 客户端 + 服务端流测 | AC-32.1～AC-32.6 |
| T22.2 | 商城远程三端口 + 内部端点改形态条件 + 单测 + 装配测试 | AC-32.7～AC-32.9 |

### 2.33 远程形态：美业执行留存 + 运营健康 / 报表事实（M23，2026-12-04，缺口 #4/#17、#7/#15）

> 档位 2：服务新增宿主端点 6 个（报表事实、摘要、健康、留存的观察 / 留存 / 出库观察），无新迁移（沿用 V17 留存表）；商城新增远程实现，商城端点不变（远程不适用的 3 个运营端点明确回 403）。
> 不改 `StockPort` 与预留现有端点（另一并行任务在做）；留存走独立的新端点。
>
> 现状：内嵌形态下，美业执行把原单的耗材预留钉成留存（`InventoryExecutionStockRetentionPortImpl` → `ReservationExecutionRetentionServiceImpl`，`@ConditionalOnInventory`），报表事实由 `InventoryReportFactsPortAdapter` 读本地库，运营端健康 / 对账读本地 `inv_*`。远程形态这些 bean 都不装：留存端口缺席，报表缺库存事实，运营健康页无数据。

| AC | Given | When | Then |
|---|---|---|---|
| AC-33.1 | 远程形态，美业执行引用一张走服务的原单 | 留存库存组件 | 商城带期望（原单号、组件号、账本、生命周期版本、确认方式、确认操作号、门店、执行号）问服务；服务在锁内核原单头、链接完整与已分配 / 已出库证明，回事实与事实摘要 |
| AC-33.2 | 同上，事实与原单清单哈希一致 | 留存 | 商城按契约核清单（`PER_HEAD_MANIFEST_CONFLICT` / `FULL_MANIFEST_CONFLICT`）、填头，带摘要调 `retain`；服务锁内事实已变 → `FACTS_CHANGED`（商城回 PENDING）；否则写头与逐行链接，回执哈希与内嵌同一规则 |
| AC-33.3 | 同一组件重复留存 / 幂等键重放 | 留存 | 已有头原样返回，不重复写；身份不符 → `CLAIM_IDENTITY_CONFLICT`；执行已关联别的组件 → `PERMANENT_EXECUTION_ASSOCIATION` |
| AC-33.4 | 现查组件 | `query` | 服务没有 → UNKNOWN；链接残缺按原因码 CONFLICT；表未装 → UNAVAILABLE；服务不可用 → PENDING，不当成没有 |
| AC-33.5 | 原单已出库 | 确认已出库观察 | 商城算观察哈希、调 `issued`；首次写入，再次相同幂等、不同 → `ISSUE_OBSERVATION_CONFLICT` |
| AC-33.6 | 远程形态 | 报表按业主、业务日区间取库存事实 | `GET /report-facts`：日界按 `InvBusinessDay`；回区间流水、当前余额、基本单位与截断标记；商城端口与内嵌同一组指标与错误码 |
| AC-33.7 | 远程形态 | 运营端进销存健康页、商户库存摘要 | `GET /system/health`（系统凭据）与 `GET /digest`；商城补商户名 |
| AC-33.8 | 远程形态 | 运营端 `repair-projection` / `recon` / `link-health`、启动回填 | 回填与修投影 / 对账是内嵌本地库的迁移与自检，远程不装回填、三个端点明确 403 |

| 项 | 落点 |
|---|---|
| 服务 | `HostOpsFactsService` + `OpsFactsController`（`/report-facts`、`/digest`、`/system/health`）；`HostExecutionRetentionService` + `ExecutionRetentionController`（`/execution-retentions/observe`、`/retain`、`/issued`，后两者走 `CommandService` 幂等）；`InvBusinessDay` 补 `stored` / `covers` |
| 客户端 | `InventoryClient.health`；`Session.reportFacts` / `digest` / `retentionObserve` / `retentionRetain` / `retentionIssued` |
| 商城 | `RemoteInventoryReportFactsPort`、`RemoteInventoryHealthService`、`RemoteMerchantStockDigestService`、`RemoteInventoryExecutionStockRetentionPort`（均 `@ConditionalOnInventoryRemote`）；`OpsInventoryHealthController` 改 `@ConditionalOnInventoryConsole`；`OpsInventoryRemoteUnavailableController` 回 403 |
| 不做 | 留存释放（远程回 UNAVAILABLE）；远程回填；`link-health` 远程版 |

| 任务 | 内容 | AC |
|---|---|---|
| T23.1 | 服务：报表事实 / 摘要 / 健康端点 + 客户端 + 服务端流测 | AC-33.6、AC-33.7 |
| T23.2 | 商城：报表事实端口、健康 / 摘要远程实现、远程 403 控制器 + 测试 | AC-33.6～AC-33.8 |
| T23.3 | 服务：留存观察 / 留存 / 出库观察端点 + 客户端 + 服务端流测 | AC-33.1～AC-33.5 |
| T23.4 | 商城：远程留存端口 + 单测 + 装配测试 | AC-33.1～AC-33.5 |

---

### 2.34 库存服务的配方：维护、发布、按时点取生效版本（M24，2026-12-04，缺口 #16 配方部分）

> 档位 2：服务新增宿主端点 6 个、库表 3 张（服务库迁移 V28）、客户端方法 6 个；商城端点不变。
> 依据：用户 2026-12-04 定餐饮自带库存账（`fnb_stock_*` 等 15 张）整套退役，出品扣料 / 退菜回补 / 配方都走独立库存服务
> （`TDD-餐饮自带库存账退役` §2.2 第 ③ 行：「配方：按 SKU 与时点取生效配方（版本、行、选配增减），配方维护与发布」）。
> 能力码不新增：挂已有的 `PRODUCTION` 能力包（配方只为生产扣料服务）。
>
> 现状：配方只在餐饮插件（`fnb_recipe` / `_line` / `_adjustment`，工作头 + 发布修订快照）；库存服务没有配方。宿主侧没有配方 SPI 端口
> （`shop-base` 的 `spi.inventory` 下只有计划分支上的 `recipeRevisionNo`），所以**本节不新造商城端口**，只交付服务 + 客户端，由餐饮会话接。
> 表设计取 `08-n_inventory.sql` 的 `inv_recipe` / `inv_recipe_line` / `inv_recipe_adjustment`，按服务库的约定改：
> `tenant_no` / `entity_no` → `owner_id`（凭证业主）；不要 `deleted` / `version`（同 `InvEntity` 的理由）；
> 头表加 `definition_hash`（版本摘要）；工作头唯一键 `(store, sku, code)` 改为「每一版一行」`(owner, store, sku, code, version_no)`。

**用量口径（与餐饮 `ProductionDemandPolicy` 一致，由宿主算）**：选中选项命中某行的调整：`REMOVE` → 0（同行不得再有别的调整）；
`SET` 至多一条，取其量；再累加所有 `ADD`；毛用量 = 净量 × 出品份数 ÷（`yieldQty` ×（1 − `lossRate`）），6 位小数向上取整。
扣料行的 `itemRef` / `unit` / `definitionHash` 直接取配方行的 `itemRef` / `unit` / `materialDefinitionHash`（= 服务 `materials/batch` 的定义摘要，
`ExactFacts.definitionHash`）；精确计划分支的 `recipeRevisionNo` 填配方的 `recipeNo`（每一版一个号）。

| AC | Given | When | Then |
|---|---|---|---|
| AC-R1 | 业主开了 `PRODUCTION`，行物料是本业主在用的服务物料 | `POST /recipes {storeNo, skuNo, recipeCode?, yieldQty, yieldUnit, lines, adjustments}` | 建草稿（`DRAFT`、无版本号）；行带物料定义摘要；回版本摘要；同 `Idempotency-Key` 同参回原结果、异参 409；物料不存在 404、单位不是物料基本单位 409；同门店 + SKU + 变体已有草稿 409 |
| AC-R2 | 草稿 | `PUT /recipes/{recipeNo} {yieldQty, yieldUnit, lines, adjustments}` | 整体替换定义并重算摘要；已发布的版本 409（不可改） |
| AC-R3 | 草稿 | `POST /recipes/{recipeNo}/publish {effectiveFrom?}` | 成为生效版本：版本号 = 同门店 + SKU + 变体上一版 + 1，起点缺省为当前时刻；上一版截止于新起点；起点不晚于上一版起点 409；行物料定义已变 409 |
| AC-R4 | 有若干已发布版本 | `POST /recipes/effective {storeNo, skuNos, recipeCode?, at?}` | 每个 SKU 回 `at`（缺省当前）时生效的那一版（版本号、摘要、行、选配增减）；旧时点仍取旧版；没有生效版本的 SKU 不在结果里 |
| AC-R5 | 同上 | `GET /recipes?storeNo&skuNo[&recipeCode]` / `GET /recipes/{recipeNo}` | 版本历史（草稿在前，已发布按版本号倒序）/ 单个版本 |
| AC-R6 | 选配增减 | 建 / 改草稿 | 调整目标行必须存在、单位同目标行；`REMOVE` 不带量，`SET` / `ADD` 量 ≥ 0；同一选项 + 目标行不重复；不合法 400 |
| AC-R7 | 摘要 | 两份内容相同的定义 | 版本摘要相同（不含配方号、门店、时间、版本号）；任一用量 / 行 / 调整变化摘要即变 |
| AC-R8 | 他家业主 / 没开 `PRODUCTION` | 任一配方端点 | 他家配方号 404、按 SKU 取空；没开能力包 403 `CAPABILITY_DISABLED` |

| 项 | 落点 |
|---|---|
| 迁移 | `inventory-domain` `db/inventory/V28__recipe.sql`；H2 等价脚本由 `gen-test-schema.py` 重放生成（`inventory-svc` 测试的 `db/inventory-h2/V1__inventory_baseline.sql`） |
| 领域 | 实体 `InvRecipe` / `InvRecipeLine` / `InvRecipeAdjustment` + `InventoryMappers` 三个 Mapper；`HostRecipeService`（+ `impl`）；`ExactFacts.recipeHash` 版本摘要（复用 `ExactFacts.hash` 的规范化）；`InvKeys.RECIPE = "RCP"` |
| 服务 | `RecipeController`：`POST /api/inventory/v1/recipes`、`PUT /recipes/{recipeNo}`、`POST /recipes/{recipeNo}/publish`（三条写走 `CommandService.execute`，要 `Idempotency-Key`）、`POST /recipes/effective`、`GET /recipes`、`GET /recipes/{recipeNo}` |
| 客户端 | `InventoryHostApi.createRecipe / replaceRecipe / publishRecipe / effectiveRecipes / recipeHistory / recipe`（体与回执用 `JsonNode`，宿主自己的记录直接收发，同 §2.32）+ `Session` 同名方法 |
| 商城 | 不动（无配方 SPI 端口） |

| 任务 | 内容 | AC |
|---|---|---|
| T24.1 | 迁移 + 领域服务 + 服务端点 + 客户端 + 服务端流测 | AC-R1～AC-R8 |


### 2.35 生产冲回的处置：RESALE 回库存、LOSS 记报损（M25，2026-12-04，餐饮退菜回补）

> 档位 2：`POST /production/reverse` 请求体里已有的 `disposition` / `reasonCode` / `actorNo` 开始生效（此前只进请求摘要，LOSS 与 RESALE 没有分别）。
> 依据：餐饮会话 2026-12-04（餐饮自带库存账退役，退菜回补走服务）。

| AC | Given | When | Then |
|---|---|---|---|
| AC-35.1 | 带计划的生产出库已过账 | 冲回 `disposition=LOSS`，带 `reasonCode`、`actorNo` | 在手、预留、计划进度都不回；原出库按原批次冲回（`PRODUCTION_REVERSE` 入）后同批同量记一张 `SCRAP` 报损出库单（`reason_code`、`operator` 为所给值），净变动为零；同键重放回原回执，同键改处置 409 |
| AC-35.2 | 同上 | 冲回 `disposition=RESALE` 或不带 | 与原行为相同：原料回库存与计划 |
| AC-35.3 | — | `LOSS` 缺原因码 / 操作人，或处置不是 `RESALE` / `LOSS` | 400 |

| 项 | 落点 |
|---|---|
| 领域 | `HostDemandPlanService.reverse(..., Loss)`，`HostDemandPlanServiceImpl.reverseAsLoss`；`InventoryDemandPlanMapper.insertLossOutbound`；`HostProductionServiceImpl.reverse` 校验处置并传下去 |
| 不做 | 不带计划的生产出库冲回（原本就回 409，未变）；内嵌 `InventoryProductionPortImpl`（餐饮只经服务） |

### 2.36 去掉内嵌形态：商城只经服务，调用收进 shop 端封装层（M26，2026-12-04；2026-12-05 已实现，本地 v2）

> 档位 1：配置项语义（`shop.inventory.enabled` 退役、`stock-authority=DUAL` 退役）、运营端只在内嵌下才有的端点下线、模块依赖。服务端端点与库表不动。
> 依据：用户 2026-12-04「去掉内嵌方式，统一通过微服务方案调用，shop 端封装调用方案」；ADR-046「内嵌只作过渡」；§3「商城长期内嵌 ❌」。
> 这一节是整目录迁出为独立仓库（§2.1 后置项）的前置：做完后 ai-shop 只依赖 `inventory-api` 与 `inventory-client`。
>
> **现状（2026-12-04 核对）**：INV-12 的 9 项缺口已由 §2.26–§2.35 补完，远程形态功能齐全；10-30 统一接入计划的 13 个任务没按原样实施，被 §2.24 起的远程路线取代。
> 商城对 `inventory-domain` 的引用：正式代码 55 个文件（`shop-gateway` 34、`shop-inventory` 20、`shop-app` 1），其中 26 个只在内嵌下装配（`@ConditionalOnInventory`），8 个挂 `shop.inventory.enabled`，
> 19 个两种形态共用（`@ConditionalOnInventoryConsole`：每个端点第一句是 `route.remote()`，后面是本地分支），7 个无条件（`embed/*`、ACL 路由）。测试 62 个文件。
> 调服务的代码散在 33 个文件里，直接用 `InventoryHostApi` / `InventoryConsole` / `InventoryReservationClient` 等，拼路径、认业主、翻错误码各写各的。

**形态（替换 §2.24 的三形态表）**

| 形态 | 判据 | 说明 |
|---|---|---|
| 服务 | 配了 `shop.inventory.service.base-url`（或 `shop.nacos.discovery.services.INVENTORY`） | 唯一的进销存形态；所有商家走服务 |
| 关闭 | 都没配 | 没有任何进销存入口 |

`shop.inventory.enabled=true` 不再有意义：启动时**报错退出**并提示改配 `base-url`（防止旧配置悄悄变成「关闭」）。
`stock-authority` 只剩 `PLATFORM | INVENTORY`；配 `DUAL` 启动报错（双写是内嵌切换期的旁路账，远程下由 §2.29 同步回写取代）。

**shop 端封装（新）**

商城里**只有一处**能碰 `ai.neargo.inventory.client`：`shop-inventory` 模块的 `ai.neargo.shop.inventory.integration` 包。

| 类 | 职责 |
|---|---|
| `InventoryServiceCalls` | 唯一持有 SDK 的 Bean：寻址（Nacos → `base-url`，沿用 §2.25）、系统凭证、按商家号带 `X-Inventory-Owner-Ref`、超时 / 熔断、`InventoryException` → 商城 `BizException` 错误码翻译、「服务不可用」与「业主未开户」两种结果分开 |
| `InventoryConsoleGateway` | 商家后台 / 运营端的转发：`get/post/put/delete(owner, path, query, body, type)`，取代各控制器里的 `route.via(...)` |
| `InventoryReservationGateway` | 预留、确认、释放、处置、退货收货、原单回补（§2.30） |
| `InventoryCatalogGateway` | 物料目录、商品投影（§2.27、§2.28）、配方（§2.34） |
| `InventoryProductionGateway` | 需求计划、生产扣料与冲回（§2.32、§2.35） |
| `InventoryRetentionGateway` | 美业执行留存（§2.33） |
| `InventoryStockGateway` | 按店在库、事件流拉取、线下卖出（§2.26、§2.29） |
| `InventoryOpsGateway` | 订单库存轨迹、开放凭证、健康、报表事实（§2.31、§2.33） |

`shop-gateway/invbridge`、`shop-inventory` 的控制器与端口、餐饮插件 `food-channel` 都只依赖这些 Gateway（或 `shop-base` 的 SPI 端口），不再直接 new / 注入 SDK 类。

| AC | Given | When | Then |
|---|---|---|---|
| AC-36.1 | 服务形态，不配任何 `inv` 数据源 | 应用启动 | 起得来；容器里没有任何 `ai.neargo.inventory.domain.*` 的 Bean，没有 `invDataSource` / 库存 Flyway |
| AC-36.2 | 配了 `shop.inventory.enabled=true` 或 `stock-authority=DUAL` | 应用启动 | 启动失败，报错写明要改的配置 |
| AC-36.3 | 服务形态 | 调 40 个商家后台端点、运营库存查询 | 行为与 §2.24 AC-50 相同（经 `InventoryConsoleGateway` 转发），返回结构不变 |
| AC-36.4 | 服务形态 | 线上下单、退货、POS 卖出、餐饮生产扣料、美业留存、商品投影 | 行为与 §2.26–§2.35 各 AC 相同 |
| AC-36.5 | 服务不可达 / 业主未开户 | 任一 Gateway 调用 | 分别回「进销存服务不可用」与「商家未开通进销存」两个错误码；写操作不自动重试 |
| AC-36.8 | 库存服务不认商城的系统凭证（2026-12-26 补） | 登录着的人调任一库存端点 | 回 `INTERNAL_ERROR`（与服务不可用同码），不回 10401，App 不会把人登出；日志记一条 ERROR，写明是库存服务的凭证，不写凭证内容。没登录仍回 10401；开放接口的第三方钥匙不对仍回 10401（AC-31.7） |
| AC-36.6 | 任何模块 | 编译 / 架构测试 | `shop-*` 与 `backend-plugins` 的 pom 不依赖 `inventory-domain` / `inventory-svc` / `inventory-guard`；ArchUnit：只有 `shop.inventory.integration` 可 import `ai.neargo.inventory.client` |
| AC-36.7 | 关闭形态 | 应用启动 | 起得来，没有进销存入口（与 §2.24 相同） |

| 项 | 落点 |
|---|---|
| 删 · 内嵌装配 | `shop-inventory` `embed/*`（`InventoryEmbeddingConfiguration`、`ShopInventoryJobRunner`、`UnifiedOutboxEventRelay`）、`config.ConditionalOnInventory`、`InventoryDeployment.EMBEDDED`；`shop-app` `MybatisPlusConfig` 里库存 Mapper 扫描 |
| 删 · 只在内嵌下的类（26） | `invbridge` 的内嵌消费者 / 端口（`InventoryItemProjectionConsumer`、`InventoryOnSaleConsumer`、`InventoryInvModeConsumer`、`InventorySkuRetiredConsumer`、`InventoryMirrorConsumer`、`InventoryTraceSyncProjection`、`InventoryWritebackConsumer`、`InventoryStockPort`、`InventoryReservationPortImpl`、`RoutingInventoryReservationPort`、`DualWriteStockPort`、`OriginalInventoryRestoreAdapter`、`OfflineSaleService`、`InvManagedBackfillRunner` …）；`shop-inventory` 的 `Inventory*PortImpl`、`ReservationDispositionServiceImpl`、`ReservationExecutionRetentionServiceImpl`、`MaterialCatalogQueryPortImpl` |
| 删 · 内嵌自检（8） | `GoodsChainServiceImpl`、`MerchantChainServiceImpl`、`InventoryBackfillServiceImpl`、`InventoryHealthServiceImpl`（远程有 `RemoteInventoryHealthService`）、`InventoryOrphanSweepServiceImpl`、`LinkHealthServiceImpl`、`MerchantStockDigestServiceImpl`（远程有 `RemoteMerchantStockDigestService`）、`PlatformInventoryEventSink`；对应运营端点下线，菜单 `gated_by=shop.inventory.enabled` 的项删除 |
| 改 · 两形态共用（19） | 商家后台 6 个控制器、`OpsInventoryController`、`OpsInventoryOrderTraceController`、`BizOrderInventoryTraceController`、`OpenInventoryController`、`OpsOpenCredentialController`、`InventoryOverviewQuery`、`StockAlignmentService`、`StockReconcileService`、`StockSyncAppService`、`InventoryWritebackService`、`StockFacts`、`OfflineSaleRemote`：删本地分支，只留 Gateway 调用；`InventoryConsoleRoute` 并入 `InventoryConsoleGateway` |
| 改 · 远程类改走 Gateway | `Remote*` / `Service*` 端口、`InventoryFeedPullJob`、`ServiceItemProjectionConsumer`、`RemoteInventoryLifecycleConsumer`、`FoodStockProjectionServiceImpl`、餐饮 `FoodInventoryClientConfiguration` / `InventoryFoodStockProjectionPortImpl` |
| 改 · 条件 | `ConditionalOnInventoryConsole` / `ConditionalOnInventoryRemote` 合并为 `ConditionalOnInventoryService`；`InventoryConsoleSwitch` 派生的 `shop.inventory.console` 保留（菜单仍认它） |
| 改 · pom | `backend/pom.xml` 的 dependencyManagement 去掉 `inventory-domain`、`inventory-svc`；`shop-inventory` 去 `inventory-domain`；`shop-app` 去 `inventory-svc`（test）；`backend/pom.xml` 的 `<modules>` 暂留 `inventory`（迁出那一步再拿掉） |
| 改 · 启动校验 | `InventoryDeploymentGuard`：AC-36.2 |
| 测试 | 删只测内嵌的测试（约 40 个，含 `food-embedded-test` 里的 3 个）；远程测试改用本地起的 `inventory-svc` 替身或 MockRestServiceServer 打 Gateway；新增 `InventoryServiceOnlyContextTest`（AC-36.1/36.2/36.7）、`InventoryIntegrationBoundaryTest`（AC-36.6）、`InventoryServiceCallsTest`（AC-36.5） |
| 棘轮 | `known-conditional-wiring.txt` 等基线里的内嵌行一并删掉（只准变短） |
| 不做 | 服务端改动；整目录迁出为独立仓库（下一节）；Nexus 发布 |

| # | 任务 | 验收 |
|---|---|---|
| T26.1 | 建 `integration` 包：`InventoryServiceCalls` + 7 个 Gateway，现有远程类改走 Gateway（内嵌代码先不动） | AC-36.3、AC-36.4、AC-36.5 |
| T26.2 | 两形态共用的 19 个类删本地分支；条件合并 | AC-36.3 |
| T26.3 | 删内嵌装配、只在内嵌下的类与内嵌自检；运营菜单清理 | AC-36.1、AC-36.7 |
| T26.4 | 启动校验 + pom 去依赖 + 边界 ArchUnit | AC-36.2、AC-36.6 |
| T26.5 | 测试清理与改写；棘轮基线收短 | 全部 |

**上线前提**：任何还以内嵌形态运行的环境，先按 `deploy/ume/inventory-svc-shop` 部署 SHOP 套并迁期初，再换这个版本，否则那里的进销存入口会消失。

**实施记录（2026-12-05，与上文的偏差以这里为准）**

| 项 | 上文 | 实际 | 理由 |
|---|---|---|---|
| 封装层 | `InventoryServiceCalls` + 7 个 Gateway | **一个** `InventoryGateway`（`shop.inventory.integration`）：`console / consoleFor / owner / system / reservations` 五种入口，统一定账本、操作人（无登录用户为 `SYSTEM`）、翻错误 | SDK（`InventoryClient.Session`、`InventoryConsole`、`InventoryReservationClient`）本身已按能力分好类型，再包 7 层只是转手；一个入口足够让「拿客户端、定账本、翻错误」不再各写各的 |
| 远程类改走 Gateway | 全部 | 控制器、`StockFacts`、`OfflineSaleRemote`、订单轨迹、开放接口已改；`invbridge` 与 `shop.inventory.port` 里实现 SPI 的适配器（`Remote*` / `Service*` 端口、`InventoryFeedPullJob`、两个投影消费者等）仍直接持 SDK | 这些适配器自己按服务错误码做分支（如幂等查回、`NOT_WRITER`），套上统一翻译会改变行为；边界测试把它们圈在 `invbridge`、`shop.inventory.port`、`shop.inventory.service.impl` 三个包里，控制器一律经 Gateway |
| `InventoryVOs` | — | 从 `inventory-domain` 移到 `inventory-api`（`ai.neargo.inventory.api.console`），作为后台转发的公开契约 | 商城不再依赖 domain，而控制器要用这些返回类型 |
| 订单库存轨迹 | 返回结构不变 | 原样透传服务的 JSON（`JsonNode`） | 原类型在 domain 里；字段与服务一致，前端无感 |
| 菜单 | 删 `gated_by=shop.inventory.enabled` 的项 | V736：库存概览 / 流水 / 对差 / 链路健康 / 开放对接改由 `shop.inventory.console` 门着（对差、链路健康在服务形态下本就回 403，见 §2.33 AC-33.8）；**链条画像整页撤掉**（菜单点、授权、运营端页面与商品全链路抽屉一并删除） | 链条画像与单商品全链路读的是内嵌库的建账 / 进货 / 记账，服务上没有对应口径 |
| 库存对齐「以商城为准」 | — | `ALIGN_MALL` 回 403（`requireAlignmentMode`），确认对齐只记结论不改服务的数 | 以商城为准要改服务上的账，服务没有这条写口 |
| `DUAL` 原单 | 启动报错 | 启动报错；原单处置 / 回补里 DUAL 分支删除 | 同上文 |
| `stockLocationOf` | — | 恒为空，共用货源校验因此放行 | 服务不对外给库位编号；服务补上后在 `StockFacts` 接回 |
| 记库存开关的在途闸 | — | `InvManagedAppService.gate()` 恒放行 | 服务尚无「在途 / 余额」查询口 |
| `InternalInventoryReservationController`、运营 `OpsInventoryPolicyController` / `OpsStockDoubtController` | — | 改挂 `@ConditionalOnInventoryService` | 功能点 `inventory:stock:read` 只在库存模块装配时登记，两边口径一致 |
| 测试 | `InventoryServiceOnlyContextTest` / `InventoryServiceCallsTest` | 由改写后的 `InventoryRemoteAssemblyTest`（AC-36.1）、`InventoryDisabledContextTest`（AC-36.7）、`InventoryRemoteModeTest`（AC-36.2）、`InventoryErrorsTest`（Gateway 翻错误，AC-36.5 的翻译一半）覆盖；新增 `InventoryIntegrationBoundaryTest`（AC-36.6）。精确扣料三个摘要的跨域对拍改为两边各钉金值（`ServiceExactStockPortsTest` ↔ inventory-domain `ExactFactsGoldenTest`） | 不再起两个新上下文 |
| 删除的测试 | 约 40 个 | shop-app 47 个（含美业手工来源三个原生 IT：它们整套建在内嵌进销存宿主上）与 `db/inventory-h2` 测试库脚本、shop-inventory 9 个；只测 domain 的 3 个（含执行留存守卫的架构规则）搬回 inventory-domain | — |

**未覆盖 / 遗留**

- AC-36.8 由 `InventoryCredentialFlowTest`、`InventoryErrorsTest`、`InventoryRemoteTraceAndOpenApiTest` 覆盖。开放接口校验钥匙时，服务对「商城凭证失效」与「对方钥匙不对」回同一个 401，商城分不出来，两种都回 10401。
- AC-36.5 的「业主未开户」与「服务不可用」两个错误码分开：沿用 `InventoryErrors` 现有映射，没有单独加测试。
- 运营端「主动触达商家」（`/ops/merchant/{no}/nudge`）后端仍在，唯一的界面入口在链条画像里，随之没了入口。
- `food-embedded` 测试源集在本次之前已因商城渠道代码删除而编译不过；其中两处进销存引用（`FoodInventorySyncTestServer`、`FoodNonPaymentNativeHttpIT`）未改，留给餐饮会话一并处理。`food-channel` 是独立进程、自带客户端，不在本节范围。
- 整目录迁出为独立仓库（`../inventory`）是下一步（§2.37）。

### 2.37 整目录迁出为独立仓库 `../inventory`（M27，2026-12-05）

> 前置是 §2.36：商城只依赖 `inventory-api` 与 `inventory-client`。本节把 `backend/inventory/` 整目录搬成独立仓库，**不保留历史**，先本机 `mvn install`，Nexus 发布另议（Q5 的发布判据不变）。

**用户决定（2026-12-05）**：放 `../inventory`、新仓库无历史、远端 `codeup.aliyun.com/…/p2027/inventory.git`；商城工具里读进销存迁移 / DDL 的一律拿掉，服务自己的文档随目录搬走，TDD 留 ai-shop。

| AC | 场景 | 验收 |
|---|---|---|
| AC-37.1 | `../inventory` 单独构建 | `mvn install` 在 `../inventory` 根目录通过（只靠本机 `~/.m2` 里的 `neargo-build-parent`、`job-api`、`svc-client`）；I2 / I3 / I4 闸在新仓库里跑 |
| AC-37.2 | ai-shop 构建 | `backend/pom.xml` 不再聚合 `inventory`，以 `inventory.version` 从本机仓库取 `inventory-api` / `inventory-client`；全量编译通过 |
| AC-37.3 | ai-shop 闸门 | pre-push 在干净 checkout 上不依赖 `../inventory` 是否存在 |
| AC-37.4 | 部署 | `deploy/ume/inventory-svc-shop` 改为从 `../inventory` 打包 `inventory-svc` |

| 项 | 落点 |
|---|---|
| 搬走 · 代码 | `backend/inventory/**` → `../inventory/`（父 POM、五模块、`deploy/`） |
| 搬走 · 闸门 | `scripts/check-inventory-independence.mjs`（I2–I4）→ `../inventory/scripts/`；`packages/shared/tests/inv-doc-table-count.test.ts` 改写为 `../inventory/scripts/check-doc-table-count.mjs`（无依赖 node 脚本）；`gen-inventory-execution-retention-schema.mjs` 与其产物随之搬走 |
| 搬走 · 服务文档 | `进销存-数据库表结构.md`、`进销存独立服务-API文档.md`、`进销存独立服务-客户端调用文档.md`、`进销存独立服务-执行方案.md`、`进销存独立服务-设备套上线与回滚手册.md`、`schema/inventory-execution-retention-schema.json` → `../inventory/docs/`；ai-shop 原位置留一行指向新仓库 |
| 改 · 商城工具去掉进销存库 | `scripts/lib/ddl.mjs`（删 `INVENTORY_MIGRATION_DIR`）、`gen-glossary`、`gen-model-align`、`check-enum-fields`、`entity-alignment` / `ddl-parsable` / `inventory-write-ownership` 测试、`gen-test-schema.py` 与 `h2-fixture-policy.json`（`INVENTORY` 数据集）、`H2FixtureProjection(Test)`、`gen-food-system-design`、`food-delivery-status` / `test-gen-test-schema` / `test-schema-constraints` 测试、`verify-manual-*`、`check-generated-docs`、`gen-legacy-db-usage`、`gen-gateway-api-inventory`、`persistence-owners.json`、`test-food-inventory-sync-mysql.sh` |
| 改 · 基线 | `known-sql-dialect.txt`、`known-common-table-access.txt`、`known-fat-controllers.txt` 删进销存行（只准变短） |
| 改 · pre-push | 去掉进销存独立性那一道（已随仓库搬走） |
| 改 · 会话须知 | `CLAUDE.md` 加一行：进销存代码在 `../inventory`，改服务去那边提交 |
| 不做 | 服务端代码改动；Nexus 发布；`docs/` 里其余进销存文档（B 端交互、界面、决策记录等商城侧内容）留原处；历史文档（`handoff/`、`docs/superpowers/`）里的旧路径不改 |

**代价（已接受）**：商城共享契约里的库存类型（`StockBalance` 等）不再与进销存表结构逐列对账 —— 它们对齐的是服务返回，表结构归服务自己管。

| # | 任务 | 验收 |
|---|---|---|
| T27.1 | 建 `../inventory`（git init、首个提交、远端 origin）；搬闸门与服务文档；本机 `mvn install` | AC-37.1 |
| T27.2 | ai-shop 删 `backend/inventory`、去聚合；工具与测试去掉进销存库；基线收短 | AC-37.2、AC-37.3 |
| T27.3 | 部署脚本与会话须知 | AC-37.4 |

---

## §3 选型

| 方案 | 优点 | 缺点 | 结论 |
|---|---|---|---|
| A. 沿用 `openapi` profile 多起 `shop-app` | 已实现 | 只有 3 个只读 / 同步接口；仍要商城主库、Redis 与整套装配 | ❌ |
| B. 作为 Java 库嵌入各宿主 | 无网络跳 | 带入商城假设；账本分散；版本被宿主绑死 | ❌ |
| C. 各宿主各自建库存 | 互不影响 | 重写单据、流水、盘点、冻结；口径分叉（ShareHub 做完设计后放弃） | ❌ |
| D. 独立服务，仍依赖 `shop-base` 等（支付今天的样子） | 改动最小 | 进程独立而依赖不独立；外部宿主仍间接依赖商城词汇与运行时 | ❌ |
| E. 独立服务，零依赖（基础件全部自写） | 最彻底 | 约 10 个基础类与框架重复 | ❌ 用户裁决：基础代码可经 Maven 包依赖 |
| **F. 独立服务，基础包白名单（本篇）** | 不依赖 ai-shop 业务与运行时；复用框架 | 需三道闸门持续守 | ✅ |
| 生产所有业态共用一套 | 运维最省 | 设备批量作业与商城锁库存争用同一库；爆炸半径覆盖全部业务 | ❌ |
| 每个系统一套实例 | 隔离彻底 | 套数随系统增长 | ❌ 按负荷特征分电商、设备两套已够 |
| **测试一套、生产两套（本篇）** | 测试同库多业态压出通用性与隔离问题；生产负荷与故障隔离 | 测试与生产形态不同 | ✅ 上线前临时按生产形态演练补上差异 |
| 商城长期内嵌 | 下单不跨进程 | 两套装配长期并存，一套没人测 | ❌ 内嵌只作过渡 |
| 业态差异写代码分支 | 直观 | 每来一个业态改一次内核 | ❌ 档案化 |

不可逆的部分见 [ADR-046](../ADR/ADR-046-进销存独立为服务与业态档案化.md)。

**取舍记录**

| 冲突 | 让了谁 | 为什么 |
|---|---|---|
| 出库后继续跟踪 vs 交接即止 | 交接即止 | 跟踪到安装意味着绑定、换站点、撤机都要回写库存，跨系统交互翻几倍 |
| 质检放库存 vs 放业务 | 放业务，库存只收凭证 | 检测项是设备专属的；凭证足以防「没检就入库」 |
| 已过账可作废 vs 发货禁止 | 发货禁止作废 | 反冲只改账不改实物；商城原有用途的反冲不变 |
| 独立前端 vs 宿主界面 | 宿主界面 | 运营不应在两个后台之间切换 |
| 充电宝按数量（扫码少）vs 按 SN（可追） | 按 SN + 组装关系 | 用户裁决；以组装、展开、随动把扫码量压回「扫柜码」 |
| 商城扣减同进程 vs 走服务 | 走服务 | 用户裁决；预留协议保证强一致，代价是可用性耦合与一次 RTT |

---

## §4 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| 爆炸半径：一套挂了影响其上所有系统 | 中 | 生产分电商套与设备套，互不共享资源；每套多实例无状态；宿主侧写入转持久化任务重试、查询降级；商城熔断即拒单；监控分套告警 |
| 测试「一套能跑」掩盖生产「两套才暴露」的问题 | 中 | 上线前在测试机按生产形态临时起两套演练（执行方案 M6、M8） |
| 配错实例地址把一个系统的数据写进另一套 | 高 | 实例放行系统 + 凭证分库签发 + 调用方启动自检；AC-28 |
| 越权：一个系统读到另一系统的账 | 高 | 凭证强制覆盖业主；DAO 显式带 `owner_id`；AC-15 |
| M1 大移动与其他会话冲突 | 中 | 冻结 `shop-inventory` 改动约 2 周；显式路径提交 |
| 商城 `confirm` 事务语义改变 | 中 | 预留幂等 + `expires_at`；AC-26；生产订单为 0 时完成切流 |
| 双写：内嵌与独立同时写一个业主 | 高 | `write_authority`；AC-19、27 |
| 基础包回流 shop 依赖 | 中 | I1 ~ I3 + 消融 AC-22 |
| 框架冻结期间 `neargo-common-*` 变动 | 低 | 只用已稳定类；显式版本 |
| 充电宝全按 SN 的规模（10 万 SN 级） | 中 | 组装展开在服务内；单命令 ≤ 2 000；P95 写 < 500 ms 的压测进 T6.3 |
| 档案改坏导致历史单据解释不通 | 中 | 档案带版本、单据记 `profile_version`；变更走审批（Q4） |

---

## §5 对账三 · 实现 → 需求（测试）

实施时逐行填写「跑过」与「消融」两列；测试类名为计划名，落地后按实名更新。

| AC | 测试方法 | 跑过 | 消融验证 |
|---|---|---|---|
| AC-01 | `SerialDocumentFlowTest#midwayFailureRollsBackQuantitiesSerialsAndLedger`（数量行 + 已在仓 SN → 整单失败，余额、流水、新 SN 都不留，单据仍是草稿） | ✅ 2026-10-29 | |
| AC-02 | `SerialDocumentFlowTest#sameSerialCanBeInStockOnlyOnceEvenUnderConcurrentPosting`（顺序 + 两线程并发过账同一新 SN，只成功一个） | ✅ 2026-10-29 | |
| AC-03 | `ServicePlatformFlowTest#ownerCredentialProfileAndIdempotentWarehouse`（同键同参同结果、只建一个仓；同键异参 409；按键查结果） | ✅ 2026-10-29 | ✅ 去掉占键插入 → 变红 |
| AC-04 | `SerialDocumentFlowTest#missingGateRefsAreListedAllAtOnceAndNothingIsPosted`（柜、两块宝、整行数量物料一次列全） | ✅ 2026-10-29 | ✅ 去掉凭证检查 → 变红 |
| AC-05 | `DispatchPoolFlowTest#issueBuildsAKitInThePoolAndRedirectMovesTheWholeKit`（站点不属于所选商家 → 400 `target.parent:SITE`） | ✅ 2026-10-29 | |
| AC-06 | 同上（过账后余额、周期、9 条池记录、流水、事件都在；出库与池记录同一事务） | ✅ 2026-10-29 | |
| AC-07 | 同上（待签收调整成功、整套随动、版本 +1、按站点 / 接收人 / 商家多值查得到；签收后调整 409） | ✅ 2026-10-29 | ✅ 调整只改主记录 → 变红 |
| AC-08 | `#revokeReturnsTheWholeKitToStockWithANewEpisode`（整套撤回、纠正入库、余额恢复、组装照原样、撤回过的不能签收、可再发） | ✅ 2026-10-29 | |
| AC-09 | `#concurrentClaimsOnTheSameBatchLetOnlyOneWinAndReleaseReopens`（两线程抢同一条只一方成功、输方整批不动；按幂等键查签收；释放回待签收） | ✅ 2026-10-29 | |
| AC-10 | `#claimedReturnIsHeldUntilBusinessClearance`（已签收退货 → 池记录已退回 + 退货待确认冻结；确认前发货 409 `C7:held`；确认后放行） | ✅ 2026-10-29 | ✅ 去掉退货冻结 → 变红 |
| AC-11 | `CountAndSummaryFlowTest#openCountFreezesItsScopeUntilCancelled`（范围内出库 409 `inventory.count.frozen`、范围外照常、同库位只一张、作废即解冻）· `#countCannotOpenOverActiveReservations` | ✅ 2026-10-29 | ✅ 去掉冻结检查 → 变红 |
| AC-12 | `#periodSummaryReconcilesOpeningInOutAndClosing`（期初 + 入 − 出 = 期末 = 当前余额；下一段期初 = 上一段期末） | ✅ 2026-10-29 | |
| AC-13 | `#issueBuildsAKitInThePoolAndRedirectMovesTheWholeKit`（已过账交接出库作废 → 409 `inventory.issue.void_forbidden`） | ✅ 2026-10-29 | |
| AC-14 | `#eventsArePulledInOrderAckedAndAnExpiredCursorIsReported`（拉、确认、清理、旧游标 410、从确认点继续只拿到新事件） | ✅ 2026-10-29 | ✅ 去掉游标过期检查 → 变红 |
| AC-15 | `ServicePlatformFlowTest#ownersAreIsolatedByCredential`（B 的凭证带 A 的业主号也看不到 A 的仓）· `#badCredentialsAllLookTheSame` | ✅ 2026-10-29 | |
| AC-16 | `CapabilityGuardTest#dispatch_pool_disabled_403` | | |
| AC-17 | `ChargingPileProfileE2ETest#profileOnlyOnboarding`（同一份 `charging.json`：开业主、装档案、签凭证后走验收入库 → 发场站（桩 + 模块 + 成套枪线）→ 单独撤枪线 409、撤桩整套回仓 → 维修领用不进出库池、缺领用人 400 → 复核盘点提交人自批 403）· `#kitLineMustHangOnATopLevelSerialOfTheSameDocument` | ✅ 2026-10-29 | ✅ 去掉出库池里成套行的挂靠 → 2 例变红 |
| AC-18 | AC-07 / AC-08 两例（单独动从属记录 409 `child_locked`；撤回主记录整套回仓） | ✅ 2026-10-29 | |
| AC-19 | `ServicePlatformFlowTest#writesAreRejectedWhenThisProcessIsNotTheWriter`（写入方翻回 EMBEDDED 后写 409、读照常） | ✅ 2026-10-29 | |
| AC-20 | `CoreScenarioSuite`（内嵌 / 独立两种装配） | | |
| AC-21 | pre-push I1（删本地 shop 构件后构建） | | |
| AC-22 | `InventoryArchitectureTest#inventoryDoesNotDependOnShopCode` + `scripts/check-inventory-independence.mjs` + enforcer | ✅ 2026-10-29 | ✅ 临时加一行 `import ai.neargo.shop.common.BizException` 与一个指出目录的链接 → 脚本报 2 处、退出 1 |
| AC-23 | `DependencyTreeTest#no_redis_security_shop` | | |
| AC-24 | `SerialDocumentFlowTest#cabinetWith48PowerbanksGoesInAndOutByScanningOnlyTheCabinet`（柜 + 48 宝入库，只扫柜码出库，单据逐块 49 件，柜 −1、宝 −48）· `#disassembledPowerbankNoLongerTravelsWithItsCabinet` | ✅ 2026-10-29 | ✅ 去掉下级件展开 → 变红 |
| AC-25 | `ReservationAndFlipFlowTest#reservationIsAllOrNothingIdempotentAndExpiredByTheJobService`（同单号同内容同一预留、换内容 409、不够全拒、取消释放、到期由任务服务经 `/internal/job/*` 触发回收、密钥不对 401）· `#expirySweepOnlyTouchesOwnersThisProcessWritesFor` | ✅ 2026-10-29（服务侧） | ✅ 去掉回收的写入方过滤 → 变红 |
| AC-26 | ai-shop `OrderReservationOutboxTest#rollback_expires_and_commit_once` | | |
| 端到端：商城用独立进销存 | shop-app `InventoryStandaloneCutoverE2ETest`：同一 JVM 起真实库存服务、与商城内嵌连同一个库、签 `SHOP` 系统凭证配给商城客户端 —— 内嵌建账进货 → 无档案翻转被拒 → 装电商档案、翻转（对账平）→ 商城真实 `StockPort` 锁货落在服务（命令表记 `SYSTEM:order`）、内嵌直写被拒 → 付款确认经系统级接口实扣 → 后台库存页转发看到同一本账 → 翻回内嵌后商城照常走内嵌 | ✅ 2026-10-29 | — |
| T8.3 运营端与开放接口 | `ReservationClientContractTest#opsAndOpenApiSurfacesGoThroughTheService`（不限库位余额、凭证签发 / 列表 / 吊销、别家凭证 404、开放同步别家库位 403、本家落盘点单并进流水）· shop-inventory `OpenInventoryControllerRoutingTest`（认出的业主已翻走即转发、幂等号作操作人、不碰领域服务） | ✅ 2026-10-29 | ✅ 吊销不核归属 → 变红 |
| T8.3 后台其余 | `ReservationClientContractTest#merchantConsoleCatalogReportsAndValuationGoThroughTheService`（库位列表、供应商建 / 停用 / 列表、月报期末、CSV 导出、估值同键重放同结果）· shop-inventory `BizCatalogControllersRoutingTest` | ✅ 2026-10-29 | ✅ 导出不分流 → 变红 |
| T8.3 后台单据 | `ReservationClientContractTest#merchantConsoleDocumentsHonourTheStaffStoreScope`（入库落当前门店库位、别家门店员工过账 403、本店员工可以、操作人原样、盘点开单录数过账）· shop-inventory `BizStockDocControllerRoutingTest`（转发路径与范围参数、不碰领域服务） | ✅ 2026-10-29 | ✅ 去掉服务侧范围判定 → 变红 |
| T8.3 后台库存页 | `ReservationClientContractTest#merchantConsoleReadsAndWritesGoThroughTheService`（总览、余额、按 SKU 自己的有账别人的 null、单件改数落盘点并进流水、别家库位号 403）· shop-inventory `BizStockControllerRoutingTest`（已翻商家转发且不碰领域服务、内嵌商家照旧） | ✅ 2026-10-29 | ✅ 去掉入口分流 → 变红 |
| T8.3 传统下单 | `ReservationClientContractTest#systemLevelActionsByOrderNoTouchOnlyThisSystemsServiceWrittenMerchants`（系统级付款分配 / 出库只动服务侧商家、同单号的内嵌商家不动；回补、改库存按 SKU / 门店；业主凭证调系统级 403）· shop-app `InventoryStockPortRoutingTest`（跨商家分流、服务侧一家失败撤回已占、翻转中拒、纯内嵌订单不调服务）· `InventoryEmbeddedWriterGuardTest`（按 SKU 进来的写也拒、按单号释放不碰服务侧商家） | ✅ 2026-10-29 | ✅ 领域守卫不拦 → 变红；按单号不过滤写入方 → 变红；锁货失败不补偿 → 变红 |
| T8.3 预留客户端 | `ReservationClientContractTest`（客户端经 MockMvc 打真实控制器：系统凭证 + 商家号、按 SKU / 门店预留、回包带 SKU、缺货原样回来且不计熔断、未翻转业主 409、不存在的业主不被当成「没有预留」）· `CircuitBreakerTest` · shop-app `RoutingInventoryReservationPortTest`（按写入方路由、翻转中拒、`SVC` 没配客户端不回落内嵌、引用与错误码映射） | ✅ 2026-10-29 | ✅ 路由不看写入方 → 2 例变红；系统凭证不查写入方 → 变红 |
| AC-27 | `ReservationAndFlipFlowTest#flipReconcilesFirstAndRollsBackWhenTheBooksDoNotBalance`（翻到内嵌再翻回账不变、余额被改坏时翻转失败并保持原写入方且列出差异、翻转中两边拒写、翻转中再翻 409）· shop-app `InventoryEmbeddedWriterGuardTest`（业主为 `SVC` / `FLIPPING` 时内嵌解析业主即拒、内嵌回收不碰它） | ✅ 2026-10-29（服务侧 + 内嵌守卫） | ✅ 翻转不看对账结果 → 变红；去掉内嵌守卫 → 变红 |
| AC-28 | `InstanceGuardTest`（4 例）+ `ServicePlatformFlowTest#shopCredentialIsRejectedByTheDeviceInstance`（经过滤器）+ 生产形态演练（M6） | ✅ 2026-10-29（演练待 M6） | ✅ 去掉过滤器里的放行检查 → 变红 |
| I5 | `StandaloneContextTest`（空库、只连库存库、进程内 0 个 `ai.neargo.shop.*` Bean） | ✅ 2026-10-29 | |
| M1 零行为变化 | 商城进销存相关 199 例 + 后端全量（`mvn -o test`，全部模块 SUCCESS、0 失败） | ✅ 2026-10-29 | |
| M1 错误码 | `InventoryErrorsTest`（映射逐个与搬迁前相同、Advisor 翻译并保留参数） | ✅ 2026-10-29 | ✅ 把 `STOCK_SHORT` 映到 `CONFLICT` → 2 例变红 |
| M1 复制规则 | `DomainRuleParityTest`（规范哈希、凭证哈希、精确数量、物料规则与原件逐一比对） | ✅ 2026-10-29 | |
| T0.1 档案 | `ProfileCodecTest`（四份示例档案通过并可往返；出库池缺能力包、可选目标没挂在必填目标下、未知上级、未知字段四种写错被拒并说清规则） | ✅ 2026-10-29 | |
| T2.4 物料 | `CatalogTargetsHoldsFlowTest#itemsFollowTheProfileAndFreezeTrackingOnceTheyHaveLedger`（SERIAL 需档案能力包、放行凭证类型须登记、BATCH 拒绝、有流水后跟踪方式不可改、改名照常） | ✅ 2026-10-29 | |
| T2.4 外部目标 | `#targetsUseProfileTypesHierarchyAndSourceVersion`（档案外类型拒绝、站点须挂已同步商家、旧版本忽略） | ✅ 2026-10-29 | |
| T2.4 仓库停用 | `#warehouseCannotBeDisabledWhileItStillHoldsStockOrFreezes`（一次列全 BALANCE、HOLDS） | ✅ 2026-10-29 | |
| T2.5 冻结 | `#holdsReduceAvailabilityCountEachUnitOnceAndBlockDeduction`（不可用随冻结 / 解冻变化、冻不进余量、解冻幂等、扣减不进冻结） | ✅ 2026-10-29 | ✅ 扣减守卫改回旧写法 → 变红 |
| T2.5 修侵占预留 | `#ordinaryDeductionNoLongerEatsReservedStock`（报废扣不动预留；销售「先释放、后扣减」照常） | ✅ 2026-10-29 | ✅ 同上 → 变红 |
| T6.1 迁移 | `MigrationAndMetricsFlowTest#dryRunReportsThenApplyImportsThenRerunIsANoOp`（预演不落库、执行按 `OPENING` 入库、目标先上级后下级、重复执行报告为空）· `#batchBelowBookIsAConflictNotASilentLoss` | ✅ 2026-10-29 | ✅ 去掉「有冲突整批拒绝」→ 变红 |
| T6.2 监控 | `#metricsExposeEventBacklogAndErrorsByCode`（积压随拉取清零、未确认随之上升、错误按码计数，均带 `instance` 标签） | ✅ 2026-10-29 | |
| T6.3 演练 | `ResilienceDrillTest`（回包丢失同键重发只过账一次、失败命令不占键、未确认事件重拉同一批同一序号）；库停与重启为人工演练，步骤见手册 §四 | ✅ 2026-10-29（人工部分待上线前） | |
| AC-29 | `OrgBoundaryPairedTransferFlowTest#ownersOfDifferentHostLevelsMayShareANumberAndTheTypeHeaderPicksOne`（同号不同类型可开、同类型重复 409；系统凭证只给编号 409 `owner_type_required`，带类型命中） | ✅ 2026-10-30 | |
| AC-30、31 | `#shippingToALinkedStoreCreatesItsPendingInboundAndReceiptReportsTheDifference`（A 扣在手、B 待收草稿与 `PairedInboundCreated`；直接过账 / 作废 409；收 9 / 5 → B 在手 9 / 5、RECEIVED、A 有 `PairedTransferReceived`；重复收货 409） | ✅ 2026-10-30 | |
| AC-32 | `#shippingIsRefusedWhenTheStoreIsNotLinkedOrItsBookIsNotServiceWritten`（未关联建单 400；对方 EMBEDDED 过账 409 `not_writer`、A 在手不动） | ✅ 2026-10-30 | |
| AC-33 | `#systemCredentialReadsBalancesAcrossOwnersAndReportsEachFailureSeparately`（SVC 账本有余额、EMBEDDED 报 `NOT_WRITER`、不存在报 `NOT_FOUND`；账本凭证 403） | ✅ 2026-10-30 | |
| AC-34 | `#warehousesCarryHostRefsAndFilterByHolder`（按持有方列、编号重复 409、补丁改持有方） | ✅ 2026-10-30 | |
| AC-35 | `#receiptHandoverNeedsExactlyOneTargetAndARegisteredReceiptPurpose`（收货用途未登记 / 两个必填对象 / 非 RECEIPT 带收货用途 → 400） | ✅ 2026-10-30 | |
| M9 回归 | `mvn -o -f inventory/pom.xml test`：59 例、0 失败（3 例原生 MySQL 跳过）；V1 ~ V26 在本机 MySQL 9.7.4 空库逐个执行无错（排序规则按适配器改写） | ✅ 2026-10-30 | |
| AC-36 | `OrgBoundaryPairedTransferFlowTest#purposesAsLongAsTheProfileAllowsCanBePostedEndToEnd`（32 字符入库、出库用途建单过账，单据记下完整用途码） | ✅ 2026-10-30 | M9 时同样的 18 字符用途在 16 字符列上建单即失败（`Value too long for column "purpose"`），即本条的失败复现 |
| AC-37、38 | `#inTransitListsPairedShipmentsAndInBookTransfersAndZeroReceiptsLeaveTheInbound`（无出库池能力包的账本：两行 PAIRED + 一行 TRANSFER、带单号与目标；梨收 0 → 不在入库单上、已过账；收完只剩 TRANSFER）；M9 的 AC-31 用例原样通过 | ✅ 2026-10-30 | |
| M10 回归 | `mvn -o -f inventory/pom.xml test`：61 例、0 失败（3 例原生 MySQL 跳过）；V1 ~ V27 在本机 MySQL 9.7.4 空库逐个执行无错，两列为 `varchar(32)` | ✅ 2026-10-30 | |
| AC-39、40 | `TransferAndPoolImportFlowTest#transferMovesQuantitiesAndWholeKitsThroughTransitKeepingAssemblyAndGates`（数量 2 件 + 扫柜带出宝；发运后 A 少 2、柜宝离开 A、在途有 TRANSFER 行、已发运不能作废；收货后 B 多 2、宝仍挂在柜下且凭证为 `QC-P1`、在途清零、重复收货 409；草稿作废、空单与同库位 400） | ✅ 2026-10-30 | |
| AC-41、42 | `#importPutsDispatchedButUnclaimedKitsIntoThePoolOnceAndReportsConflicts`（预演只报告、执行后柜与宝待签收挂在商家下、不在仓；再跑为空；在仓 SN 与无 SN 池行报冲突、执行 409 不落） | ✅ 2026-10-30 | |
| M11 回归 | `mvn -o -f inventory/pom.xml test`：63 例、0 失败（3 例原生 MySQL 跳过）；本批不动表结构 | ✅ 2026-10-30 | |
| AC-43、45 | `TransferAndPoolImportFlowTest#hostNumbersWorkWhereverInternalIdsDoAndQueriesReturnBoth`（只用宿主编号入库、调拨、冻结、开盘点；余额 / SN / 流水按编号过滤、响应带编号与内部号；不存在的编号 404 带 `locationRef:` / `itemRef:`，库位没给 400 `locationId`） | ✅ 2026-10-30 | |
| AC-44 | `OrgBoundaryPairedTransferFlowTest#inTransitListsPairedShipmentsAndInBookTransfersAndZeroReceiptsLeaveTheInbound`（收货改为按宿主物料号 `SKU-APPLE` 确认） | ✅ 2026-10-30 | |
| M12 回归 | `mvn -o -f inventory/pom.xml test`：64 例、0 失败（3 例原生 MySQL 跳过）；本批不动表结构 | ✅ 2026-10-30 | |
| AC-46 | `InventoryClientContractTest#ecommerceUsesOneSystemCredentialAcrossBooksWithHostNumbers` | ✅ 2026-10-30 | |
| AC-47、48 | `#sharehubUsesAnOwnerCredentialWithStableKeysThatReplay` | ✅ 2026-10-30 | 首跑时用例错把「已签收」当在外，服务行为正确（在外只算待签收），已改用例 |
| M13 回归 | `mvn -o -f inventory/pom.xml test`：66 例、0 失败（3 例原生 MySQL 跳过）；`shop-app` 及依赖编译通过 | ✅ 2026-10-30 | |
| M13 商城接入 | `InventoryStandaloneCutoverE2ETest`（商城经统一客户端：翻转 → 下单锁货 → 付款确认 → 后台库存页 → 回滚）1 例；`RoutingInventoryReservationPortTest` 3、`InventoryEmbeddedWriterGuardTest` 4、`OpsGoodsChainFlowTest` 2、`OpsMerchantChainFlowTest` 3，全部通过 | ✅ 2026-10-30 | `InventoryEmbeddedWriterGuardTest#embeddedExpirySweepSkipsOwnersWrittenByTheService` 原先失败：夹具造的预留没有行，合并 `586a1f5e5` 后「无行预留回收」按坏数据拒绝；夹具补一行与对应余额后通过（不改业务规则） |
| M13 本机部署验证 | 本机库存服务（8086，放行 SHAREHUB、SHOP）+ ai-shop（8081，api，`stock-authority=INVENTORY`）：商家后台在内嵌期改数 → 翻到服务（对账平）→ 同一操作落在服务（停服务时商城报错、余额不动，起服务后成功）→ 翻回内嵌照常；ShareHub（8080）同时在线不受影响。`InventoryStockPortRoutingTest#settingOnHandForASkuNotYetOnTheBooksIsANoOp` 通过 | ✅ 2026-10-30 | **发现并修复缺陷**：以进销存为准的商家新建商品整单 500 —— 商品保存先写库存（`InventoryStockPort.setOnHand`），此时新 SKU 尚未由 `SkuUpserted` 投影成物料，空业主被拿去建默认库位。改为 SKU 未上账时不落盘点单 |

## §6 对账二 · 设计 → 实现（实现完再填）

> **迁移编号（2026-10-30 合并统一分支后）**：统一分支在同一目录占用了 V16 ~ V18（原单处置、执行留存、餐饮库存投影），独立服务的迁移顺延 +3。下文各里程碑写的 V16 ~ V22 依次对应文件 V19 ~ V25。


按里程碑贴 `git show --stat <提交>`，与 §2.15 逐行比；差异与偏差写在这里。

### M1 · 脱离 ai-shop（2026-10-29，T1.1 ~ T1.6）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| `backend/inventory/` 五模块，父 `neargo-build-parent` | 已建：`inventory-{api,domain,guard,svc,client}`；`backend/pom.xml` 只聚合 | — |
| 领域代码改包移入 `inventory-domain` | 79 个类 + 15 个迁移 `git mv`，包 `ai.neargo.inventory.domain.*`；`inv_flyway_history` 不变 | — |
| §1.3 的 28 个外部类逐类替换 | `BizException / ErrorCode` → `InventoryException / InventoryError`（`inventory-api`）；`PricingSnapshotHash`、`InventoryDemandPlanFacts.quantity`、`MaterialCatalog*` 的校验、`PasswordHasher` → 本服务 `support` 下的复制品；`JobSupport` → SPI `InventoryJobRunner`；`UnifiedOutboxFacade` → SPI `InventoryEventRelay`；`RetryPolicy` → `RetryBackoff` | **复制而非依赖**：四条规则与原件逐字节一致由 `shop-inventory` 的 `DomainRuleParityTest` 守住。`SecretHasher` **不认一期占位哈希**（凭证从来都是 BCrypt；占位哈希只准留在商城口令哈希里，`ArchitectureTest#legacyPasswordHashIsContained`） |
| `MaterialCatalogQueryPort` 反转为商城推送 | 未做 | 搬迁时发现领域里只用到它的**静态校验**，不是反向调用；推送改造归 M2 T2.4 |
| 错误码在边界翻译 | `shop-inventory` 的 `InventoryEmbeddingConfiguration`：基础设施 Advisor 包在领域 service 外层，`InventoryException` → 原商城码 | 用 Spring 自带 Advisor 而不是 AspectJ（ai-shop 没引 AspectJ）；`InventoryErrorsTest` 守映射与翻译 |
| 配置改 `inventory.*`，旧键兼容 | `shop-app/application.yml` 一对一桥接 `shop.inventory.*`、`shop.job.*` → `inventory.*` | 商城侧开关仍认 `shop.inventory.enabled`：恢复了商城自己的 `ConditionalOnInventory`（菜单门控 `gated_by` 与部署都是这个键） |
| 内嵌装配 | 领域经 `InventoryDomainAutoConfiguration`（自动装配）进入 shop-app；`ShopInventoryJobRunner`、`UnifiedOutboxEventRelay` 接商城的任务记录与统一出站表 | — |
| `inventory-guard` 凭证解析 | 只做了 `InstanceProperties` + `InstanceGuard`（AC-28 的判定） | 凭证模型升级在 M2 T2.1，届时接进过滤器 |
| `inventory-svc` | 启动类、`/actuator/info` 报实例代号与放行系统、`StandaloneContextTest`（I5） | — |
| systemd 两个单元 | 一个模板单元 `neargo-inventory@.service`，`@shop / @device / @test` | 同一程序包按实例名起，比三个几乎相同的单元文件少一处漂移 |
| 闸门 I1 ~ I4 | I2 `InventoryArchitectureTest`（字节码）+ `check-inventory-independence.mjs`（源码，含 I3、I4，已挂 pre-push）；I3 enforcer；I5 `StandaloneContextTest` | I1「删本地 shop 构件后构建」未自动化：enforcer 已在构建期禁 shop 构件，删 `.m2` 的做法会破坏共享机器的本地仓库 |
| I6 核心用例两种装配各跑一遍 | 未做 | 归 M2：先有独立形态的 HTTP 入口才有第二种装配可跑 |
| 路径类引用 | 脚本与棘轮里 9 处 `backend/shop-inventory/.../db/inventory` 改为新路径（`known-sql-dialect.txt` 两条只是改名，条数不变）；新增 `inventory-svc` 的 H2 测试库生成登记 | — |

### M2 · 平台层（2026-10-29，T0.1、T2.1 ~ T2.5）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| T0.1 档案 schema + 四份示例 | `inventory-api` 的 `BusinessProfile` / `Capability`；示例在 `inventory-domain` 测试资源 `profiles/{shop,food,sharehub,charging}.json`；`ProfileCodec` 保存时一次校验完 | — |
| V16 迁移 | `inv_client_system`（种子 SHOP / SHAREHUB / CHARGING）、`inv_business_profile`、`inv_command`、`inv_audit`；`inv_owner` 加 `system_code / write_authority / profile_version`，外部引用唯一键改「系统 + 外部引用」；`inv_open_credential` 加 `system_code / capabilities` | 存量业主默认 `SHOP` + `EMBEDDED`，无需数据迁移 |
| 商城侧按主体号找业主 | ACL 两处、`shop-app` 三处查询加系统码条件（`ShopInventorySystem.CODE`） | 测试环境共用一个库时，ShareHub 的运营方号可能与商城主体号相同 —— 不加就会认错账 |
| 服务凭证（T2.1） | 一把凭证绑一个系统、一个业主；`Authorization: Bearer <appKey>:<appSecret>`；五种失败同一个 401 | 设计里「可访问业主」写的是复数，实现为单个：一个宿主多个业主就多签几把，换来「业主取自凭证」没有歧义 |
| 档案（T2.2） | `BusinessProfileService`：只追加、版本递增、锁业主行防并发；`requireCapability` | 能力包开关已有，但还没有能力包端点用它（出库池在 M4），AC-16 的端点级用例随 M4 补 |
| 幂等与审计（T2.3） | `CommandService`：先占键再执行，同事务；同键并发靠唯一索引排队 + 锁定读；`AuditService` 强制在业务事务内 | — |
| 入口守卫 | `InventoryAuthFilter`：凭证 → 实例放行 → 写请求查写入方 → 透传操作人 / 幂等键 / 链路号；`AdminTokenFilter`：每套一把运维令牌，没配即关闭 | — |
| 独立进程首批端点 | 运维：开通业主、签凭证、装档案、翻写入方；宿主：读档案、按键查命令、仓库列表与新建（完整写路径） | 「仓库」先于主方案其它主数据落地，用来打通整条写路径 |
| T2.4 物料 | V17 给 `inv_item` 加跟踪方式、放行策略与类型、宿主物料号、展示属性；`HostCatalogService` 按宿主物料号推送，规则取自档案 | 物料走「宿主推送」新入口；商城的 `ItemService` 不动（它的物料仍由商城同步链路建） |
| T2.4 库位 | `inv_location` 加区域、停用时间；`WarehouseService` 停用守卫逐项列 `BALANCE / OPEN_DOCUMENTS / HOLDS` | — |
| T2.4 外部目标 | 新表 `inv_target_ref`；`ExternalTargetService`：类型取自档案、按上级类型校验挂靠、`sourceVersion` 旧版本忽略、并发首推按已存在重走 | — |
| T2.5 不可用与冻结 | `inv_stock_balance.unavailable_quantity`；新表 `inv_stock_hold`；`StockHoldService` 按「单件去重 + 数量按原因取最大」重算；余额、预留、按需计划预留的 SQL 守卫都减去不可用 | **数量冻结按原因取最大**：设计只说「同一件至多计 1」，数量物料无法逐件识别，取最大是不重复计的最保守解释 |
| T2.5 修「普通扣减侵占预留」 | `applyDelta` 守卫由 `on_hand + delta >= 0` 改为 `delta >= 0 OR on_hand + delta >= reserved + unavailable` | 销售出库先释放预留再扣减，不受影响；后端全量回归见 §7.3 |
| 商城侧可用量展示 | 未改 | `StockQueryServiceImpl` 等处仍按 `on_hand − reserved` 展示：商城业主今天不会有冻结（冻结只能经独立服务下），切流（M8）前补 |
| 定时任务接共用任务服务 | 未做 | 独立进程仍 `inventory.jobs.enabled=false`；接入随 M3 的出站投递一起做 |

### M3 · SN 与放行（2026-10-29，T3.1 ~ T3.4）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| T3.1 SN 档案与在库周期 | V18：`inv_serial`、`inv_stock_episode`（生成列 `open_serial_id` 唯一）；过账时 SN 按号升序加锁、条件更新 `active_episode_id` + 唯一索引双保险；回仓永远开新周期 | — |
| T3.2 入库 | `HostInboundService`：用途取自档案、`CORRECTION` 不能手建、期初要依据与附件；放行凭证缺的一次列全（`inventory.gate.ref_missing`）；SN 问题一次列全（`inventory.serial.conflict`，`SN:原因`）；同一张凭证不能放行第二件 | **凭证唯一性只对逐件物料查**：数量物料的一张质检单可能覆盖多批到货，查了会误伤 |
| T3.3 处置出库 | `HostOutboundService`：用途与收货方规则取自档案、目标须已同步且未停用、名称快照进 `inv_document_target`；过账时 SN 必须在本库位在仓且未冻结；已过账的不作废；`handover = POOL` 的用途拒绝（M4） | 主方案 `inv_outbound_order` 上的 merchant / site / receiver 三列不加，统一走 `inv_document_target` |
| T3.3 查询 | `GET /serials`（只返回在仓）、`/ledger`（按 id 游标，单页 ≤ 500）、`/inbounds/{no}`、`/outbounds/{no}` | — |
| T3.4 组装与展开 | 入库时 `parentSerialNo` 登记组装（同单或本库位在仓的件）；`/serials/{sn}/assemble`、`/disassemble`（只一层、要 SERIAL 能力包）；出库扫上级件带出当前挂着的下级件，单据逐件记；单据 SN 上限 2000（含展开）、草稿可分批追加 | **拆装不写流水**：流水的唯一键是「单号 + 行号」、每行一个非零变动，拆装不改数量，记审计 |

### M4 · 出库池（2026-10-29，T4.1 ~ T4.7）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| V19 | `inv_dispatch_item`、`inv_dispatch_target`、`inv_dispatch_claim`（生成列唯一）、`inv_dispatch_adjust`、`inv_event_pending`、`inv_event_log`、`inv_event_subscription` | 主方案的 `inv_event_delivery` 改为「待排序 + 日志」两张：序号在提交后分配，不需要逐订阅的投递行 |
| T4.1 交接出库 | `handover = POOL` 的用途要 DISPATCH_POOL 能力包；过账在同一事务里建池记录（逐件一条、数量一行一条），收货方顶层目标 = 用途的第一个必填目标 | 「顶层目标」取第一个必填目标（ShareHub 档案里是商家）；档案里把顶层目标写在第一位即可 |
| T4.2 查询 / 调整 / 撤回 | 多值过滤（状态、顶层目标、任一目标类型的多个编号、单号、SN、物料）；调整按用途规则整体校验新目标、整套随动、留快照、版本 +1；撤回整套标已撤回 + 纠正入库（回发出库位、新周期、组装还原） | **数量物料撤回的放行依据**：发出时没有逐行凭证可沿用，用 `REVOKE:<记录号>` 作依据 |
| T4.3 签收与释放 | 整批固定锁序、一次列全、全成全败；领取行生成列唯一兜底；按幂等键查批次；只有原领取系统能释放 | — |
| T4.4 退货 | `RETURN` 入库过账时，每件 SN 最近一条未结池记录标已退回、关闭有效领取；签收过的加「退货待确认」冻结；`/inbounds/{no}/business-clearance` 解冻 | 数量物料的退货不关联池记录（无法逐件识别是哪一条） |
| T4.5 禁止作废 | 已过账且有池记录的出库单作废 → `inventory.issue.void_forbidden` | — |
| T4.6 事件 | 业务事务写待排序；拉取时持订阅行锁把已提交的待排序按 id 搬进日志分配序号；确认只前进；运维清理已确认部分，游标早于清理点返回 410 | 排序在拉取时顺带做，不另起定时任务：拉取方是唯一需要序号的人 |
| T4.7 成套 | 从属记录随主记录调整 / 撤回 / 签收；单独操作从属 409 `inventory.dispatch.child_locked` | 出库时清空已发出件的组装关系（回仓按实收重登；撤回由池记录主从关系还原），免得退回的宝被下次扫柜码误带出 |
| 在途 | `GET /in-transit`：待签收按顶层目标 × 物料汇总 | 主方案归 T5.2，顺手在 M4 做了 |
| 内嵌装配撞名 | 进销存领域组件扫描改用全限定类名做 Bean 名 | 内嵌进 ai-shop 时 `DispatchServiceImpl` 与商城履约域同名类冲突，第一次全量回归 526 例因此起不来；改名生成器一次杜绝这类问题 |

### M5 · 盘点与汇总（2026-10-29，T5.1 ~ T5.2）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| 范围冻结持久化 | 开着的盘点单就是冻结（V20 给 `inv_stock_count` 加内容版本与复核列）；`CountFreezeGuard` 先锁库位行、再按盘点行的物料判断；宿主入库过账、出库过账（含撤回走的纠正入库）都接入；盘点自己的盘盈 / 盘亏单豁免 | **冻结不写进 `inv_stock_hold`**：冻结是「不许进出」，不是「数量不可用」—— 算进不可用会让开盘时余额守卫与预留互相打架；盘点单状态本身就持久 |
| 开盘拒绝 | 同库位已有开着的盘点（宿主或商城的）拒绝；范围内有预留（reserved > 0）拒绝 | 主方案还写了「未结命令」拒绝开盘：草稿不动库存，过账时会被冻结挡住，不必在开盘时拒 |
| SN 实盘 | `inv_count_scan`（唯一键：盘点单 × SN），重扫不重计；判定 IN_SCOPE / OUT_OF_SCOPE / NOT_IN_STOCK / UNKNOWN；只有 IN_SCOPE 计数，其余列为异常 | — |
| 复核 | 提交 → 批准（档案要求时复核人 ≠ 提交人）→ 过账；驳回回到录数并清掉批准；批准绑定内容版本，过账时版本不等拒绝；档案不要求复核时提交即可过账 | — |
| 过账 | 逐件：账面在仓未扫到的 SN 走盘亏出库（不展开下级件）；未知 / 已出库 SN 不自动盘盈；数量：差额生成盘盈入库 / 盘亏出库；数量物料没录实盘数拒绝过账 | 盘盈数量物料的放行依据记为 `COUNT:<盘点单号>` |
| T5.2 期间汇总 | `GET /reports/period-summary`：按 `occurred_at` 取期间，期初 = 期间前全部变动之和，入 / 出按用途分组，期末 = 期初 + 入 − 出 | **期初用变动之和，不用流水结存**：单据发生时间可回填，按 id 的最后一行未必是按时间的最后一行；单次最多扫 20 万行流水，超出要求按仓或物料拆开 |

### M6 · 上线就绪（2026-10-29，T6.1 ~ T6.4 代码与手册部分）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| T6.1 迁移工具 | `POST /admin/v1/owners/{ownerId}/imports?apply=`；一个事务：仓库按 `external_ref`、物料按宿主物料号、外部目标先上级后下级，在仓按仓合成一张 `OPENING` 入库（依据 `MIGRATION`、附件 `migration:<批次号>`）并过账；审计 `migration.apply` | **只补不减**：账面多于批次、SN 已在别的仓都列为冲突，执行时整批 409，不自动盘亏 —— 迁移不该静默抹掉账；数量物料放行依据缺省记 `MIGRATION:<批次号>`，SN 的放行凭证由 ShareHub 在批次里给（Q3） |
| T6.2 监控 | `InventoryMetrics`：事件积压、未确认、最久未关盘点、最久退货待确认四个计量，`ApiErrorAdvice` 按错误码计 `inventory.errors`；全部带 `instance` 标签；`/actuator/metrics` 暴露 | **「预留过期」没做**：设备套不开 `RESERVATION`，随 M8 电商套补；告警阈值写在手册里，由云监控配置，不进代码 |
| T6.3 演练 | 自动化三例（见 §5）；库停、重启写成手册里的人工步骤 | 「P95 写 < 500 ms 压测」（§4）未做，生产形态演练时一并测 |
| T6.4 部署与回滚 | [设备套上线与回滚手册](../进销存独立服务-设备套上线与回滚手册.md)；systemd 模板与 env 样例 M1 已有 | **`backup-to-cos.sh` 的 `DBS` 暂不加 `neargo_inv_device`**：库还不存在，加了当晚备份会失败；手册第 1 步要求建库同一步加上 |

### M8 · 商城切流 —— 第一段：服务侧（2026-10-29，T8.1、T8.5）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| T8.1 预留对外 | `/api/inventory/v1/reservations`（预留 / 查询 / `accept-unpaid` / `allocate-paid` / `issue` / `cancel`），要 `RESERVATION` 能力包，经命令幂等；动作与商城 `InventoryReservationPort` 一一对应，用的是服务自己的物料号与库位号（商城侧映射在客户端做） | 设计只写了 `commit`；现有预留协议还有先货后款受理、付款分配、按履约单出库，按协议原样对外，不另造一套 |
| T8.1 到期回收 | `InventoryJobEndpoint`：`/internal/job/declarations`、`/internal/job/{handlerName}/run`，`X-Job-Token`，契约与商城的任务端点相同；任务名带实例代号（`inventory-shop-reservation-expiry`、`…-daily-snapshot`） | 名字带实例：任务服务按名登记，与内嵌时期的 `inv-reservation-expiry` 同名会互相顶掉；`InvOutboxDispatchJob` 不在独立服务里跑（独立形态的事件走拉取） |
| 回收只管自己的业主 | `ReservationServiceImpl.expireOverdue` 只挑写入方等于本进程 `inventory.write-mode` 的业主；独立服务配 `SVC`，商城默认 `EMBEDDED` | 过渡期两边都有回收任务，不过滤就是两个写入方 |
| T8.5 翻转 | `POST /admin/v1/owners/{id}/write-authority/flip`：置 `FLIPPING`（两边拒写）→ 等在途写入（`inventory.flip.drain-millis`，默认 2 秒）→ 对账 → 平则翻到目标，不平则翻回原值并返回差异；`GET …/reconciliation` 只对账。对账：余额在手 = 流水之和、逐件物料在仓件数 = 余额在手 | **预留占用未纳入对账**：预留有十种生命周期状态，「占用 = 未结行之和」要按状态逐一推，留到 T8.3 联调时补 |
| T8.5 内嵌侧拒写 | 商城解析业主的唯一入口（`InventoryAclServiceImpl` 的 `ownerIdOf` / `findOwner`）：业主不是 `EMBEDDED` 即抛 `NOT_WRITER`（商城码 `CONFLICT`）。现有商城业主默认都是 `EMBEDDED`，翻转前零行为变化 | **读也拒**：切流后的商城对这个业主应走客户端，内嵌还在读说明调用点漏切了。也因此：**T8.3 落地之前不得翻转任何商城业主** |
| T8.2 / T8.3 / T8.4 | 见下「第二段」 | — |
| T8.6 | **不做**：要全部业主翻完并过 2 周观察期 | — |

### M8 · 商城切流 —— 第二段：预留经客户端（2026-10-29，T8.3 预留一条线）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| 系统凭证（D7） | `POST /admin/v1/systems/{systemCode}/credentials` 签系统凭证（V22：`inv_open_credential.owner_id` 可空）；入口守卫对系统凭证按 `X-Inventory-Owner-Ref` 找本系统业主，不存在 404、写入方不是 `SVC` 409 `not_writer`（读也拒） | 原设计「业主不信请求体」只对业主凭证成立 |
| 按宿主编号调用 | 预留行可给 `itemRef` / `locationRef`（商城：SKU 号 / 门店号），由服务换号（`HostReferenceService`：物料先认 `external_ref` 再认商城 SKU 映射，门店落到共用货源库位）；回包行带 `itemRef` | 商城切流后不该还连库存库去换号；T8.6 删内嵌后照样成立 |
| `inventory-client` | `InventoryReservationApi`（`@HttpExchange`）+ `InventoryReservationClient`：错误体翻回 `InventoryException`（4xx 业务错误不计熔断），传输失败与 5xx 归为新码 `UNAVAILABLE`；`CircuitBreaker` 连续 5 次失败断开 10 秒、到点放一个试探 | 商城侧 `UNAVAILABLE` 暂落 `INTERNAL_ERROR`，不新增三语文案；「熔断即拒单」成立，提示文案待定 |
| 商城路由 | `RoutingInventoryReservationPort`：每次现查 `acl.writeAuthorityOf(商家号)`（唯一不受内嵌守卫限制的业主查询）—— 内嵌 / 未开账走内嵌实现，`SVC` 走 `ServiceInventoryReservationPort`，`FLIPPING` 或 `SVC` 但没配客户端 → 拒单；客户端只在配了 `shop.inventory.service.base-url`（及 `app-key` / `app-secret`、超时、熔断参数）时装配 | — |
| 仍走内嵌、**翻转前必须切完**的面 | 传统下单 `StockPort`（锁 / 确认 / 释放 / 退款回补）、需求计划端口、生产扣料端口、物料目录端口、商城库存后台 12 个控制器、`invbridge` 的镜像 / 回填 / 健康 / 对账二十余处 | **一个商家只有在它用到的这些面都切完后才能翻**；目前只有「行业订单 + 预留端口」这条线能在服务上跑通。T8.2（`confirm` 出事务）在摸底里已大半成立：行业路径本就在事务外，传统路径 v2 已经经 outbox |

### M8 · 商城切流 —— 第三段：传统下单路径（2026-10-29，T8.2 / T8.3 的 `StockPort`）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| 单一写入方补洞 | 第一段的内嵌守卫只在「商家号解析」入口；传统下单锁货、商品镜像、商品页改库存是**按 SKU 反查业主**，绕过了它。改为守在领域写方法上：`OwnerWriteGuard.require`（预留的按业主写方法、盘点调整）—— 业主写入方不是本进程 `inventory.write-mode` 即 `NOT_WRITER`；按单号 / 履约单号的跨业主动作（释放、确认、付款分配、按履约单出库 / 释放）只挑写入方是本进程的业主 | 入口守卫保留（读也拒）；领域守卫是兜底，哪条路进来都一样 |
| 系统级接口 | `/api/inventory/v1/system/reservations/{ref}/release|commit|allocate-paid`、`/system/fulfillments/{ref}/issue|release-allocated`：只认系统凭证、不带业主头，动作只碰本系统、写入方为 `SVC` 的业主；业主凭证调 403 | 商城传统路径的释放 / 确认只有订单号（一张父单可跨几个商家），没有业主 |
| 按商家的其余动作 | `POST /reservations/{ref}/release-allocated-to`（部分退款，按 SKU 给累计量）、`POST /reservations/restores`（退货回补）、`POST /stock/on-hand`（商品页改库存，落成盘点单）；不给门店号 = 商家默认库位（与内嵌一致） | 给了门店号但服务上没有这个门店：404（内嵌会静默落默认库位，这里更严） |
| 商城 `InventoryStockPort` | 能按 SKU 分组的动作（锁货、带明细释放、回补、部分释放、改库存）按商家写入方分两堆：内嵌照旧，服务经客户端；锁货跨商家**全成全败** —— 服务上任一家失败，撤回已占的几家（撤不掉交给到期回收），抛出让内嵌那几家随事务回滚。只有单号的动作（释放、确认、付款分配、出库、释放分配）两侧各做一遍，**本系统没有任何服务侧商家时不调服务**；释放失败只记日志（有到期回收兜底） | 原单回补、退货收货（`restoreOriginal` / `receiveReturn`）服务上还没有对应接口：涉及服务侧商家就拒（409） |
| T8.2 确认出事务 | v2 生命周期的确认本来就是写 outbox 命令、事务提交后由 `InventoryMirrorConsumer` 执行；消费者对按单号的五种命令补上服务一侧，失败抛出由 outbox 重投（按单号幂等） | v1 生命周期的确认仍在订单事务里同步调用（与内嵌时期同样不原子）；生产订单为 0，按 v2 推进 |
| 仍走内嵌、翻转前必须切完的面 | 需求计划端口、生产扣料端口、物料目录端口、商城库存后台 12 个控制器、`invbridge` 的回填 / 健康 / 对账 / 线下销售等 | 一个商家用到的面都切完才能翻；领域守卫保证漏切的面只会报错，不会写坏账 |

### M8 · 商城切流 —— 第四段：商家后台读写全切（2026-10-29，起步：库存页）

裁决（2026-10-29，用户）：商家后台**读写全切** —— 已翻商家的 48 个后台端点全部改调服务，不走「读同库、只切写」。

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| 服务侧 | 每个商城后台控制器对应一个 `/api/inventory/v1/console/...` 控制器，复用同一批领域服务、返回同一批 VO；`storeRef` = 商城当前门店号，经 `HostReferenceService.storeLocationOf`（与内嵌 `locationIdOf` 共用 `StoreLocations.ensure`：门店库位没有就建、默认从主体默认仓发货）落到实际扣库存的库位；端上传来的库位号校验归属 | — |
| 客户端 | `InventoryConsoleApi`（动态 URI 的通用 GET / POST / PUT / DELETE）+ `InventoryConsole`（按商家号与操作人取得，类型由调用方给，熔断与错误翻译同一套） | 后台端点几十个、返回就是领域 VO，逐个写 `@HttpExchange` 没有收益；VO 目前在 `inventory-domain`，T8.6 删内嵌时整体移到 `inventory-api`（搬家不重写） |
| 商城 | `InventoryConsoleRoute`：每次现查当前商家写入方 —— 内嵌照旧，`SVC` 转发，翻转中或没配客户端 409；控制器每个端点入口一行分流 | 判权、数据域照旧在商城 `@PreAuthorize` 上做完 |
| 已切 | `BizStockController` 10 个端点（总览、余额、跨店、可拣、条码、按 SKU、物料详情、流水、单件改数、安全库存）；`BizStockDocController` 17 个端点（入库、出库、盘点、调拨的建单 / 改单 / 过账 / 作废 / 详情）；`BizLocationController` 3、`BizSupplierController` 4、`BizStockReportController` 4（含 CSV 导出：服务回原文，文件名与审计仍在商城）、`BizInventoryValuationController` 2（估值配置的幂等键原样透传）—— 商家后台 40 个端点全部已切；运营端 `OpsInventoryController` 2、`OpsOpenCredentialController` 3（按请求里的商家号分流；吊销按凭证所属业主分流）、旧开放接口 `OpenInventoryController` 3（AppKey 仍在商城认，认出的业主已翻走就转发，幂等号作操作人）—— 商城库存的 48 个端点全部已切 | 服务侧吊销多一道「凭证是这本账的」（内嵌只按凭证号）；开放同步对库位做归属校验（内嵌不校验）。凭证本身仍在商城认，T8.6 前要随业主数据一起迁到服务 |
| 单据的数据范围 | 只管部分门店的员工：商城在请求上附 `scopeStores`（门店号），服务按与内嵌 `requireLocationAccess` 相同的规则判单据库位（`acl.locationsOfStoresOf` 与内嵌按商家号的版本共用一份实现）；店主不带 | 操作人原样透传商城用户号（与内嵌写进单据的值相同），不加 `STAFF:` 前缀 |
| 待切 | 需求计划 / 生产扣料 / 物料目录端口；`invbridge` 其余 | — |

### 合并统一分支（2026-10-30）

| 事项 | 处理 | 遗留 |
|---|---|---|
| 统一分支在旧目录（`shop-inventory`）新增的库存逻辑 | 纯库存规则进领域层：`ExecutionStockRetentionGuard` / `ExecutionStockRetentionSchemaVerifier`（及描述文件）、两张执行留存实体、预留 / 过账 / 出库 / 退货 / 原单回补的改动；改用库存错误码，新增 `DEPENDENCY_UNAVAILABLE`（商城边界翻回 `BEAUTY_DEPENDENCY_UNAVAILABLE`）。实现商城 SPI 的三块（原单处置、执行留存、餐饮库存投影）留在 `shop-inventory` 适配层，引用改指领域类型 | — |
| 领域层不认商城 SPI | 新增 `SourceStock`（来源行 + `STOCK_MANIFEST_V1` 清单哈希，照抄商城 `StockDispositionContract`），`DomainRuleParityTest#sourceManifestHashMatchesShopContract` 逐例比对两份实现；商城适配器把 `StockPort.SkuQty` 映射过去 | — |
| 两边都改的核心类 | `ReservationServiceImpl`：按单号 / 履约单号沿用统一分支的加锁顺序与留存检查（`fencedByRef` / `lockFulfillment`），锁到的行再按「写入方是本进程、可选限定系统」过滤；按业主写方法先过写入方守卫再过留存检查；到期回收用对方的查询加写入方过滤；余额更新 SQL 两边的约束都保留 | — |
| 回补语义 | 统一分支规定不带原单来源的回补一律拒绝。服务的 `/reservations/restores` 改为按原单回补（必带原订单号，核对原单与 SKU 属于本商家后调原单回补服务）；服务预留在带履约单时冻结来源 SKU / 门店（与内嵌同一规则）；商城路由按售后单查原订单号后转发 | **已翻到服务的商家，退货回补暂不可用**：原单回补要求原单出库先经处置确认（`StockDisposition` 协议，`STOCK_ORIGINAL_POSTING_UNCONFIRMED`），该协议还只在商城内嵌里跑，服务上未开放 —— 翻转前必须补 |
| 执行留存、餐饮库存投影 | 只在内嵌一侧可用 | 已翻商家用不到美业执行留存与餐饮投影；对应端口待切 |
| H2 测试结构 | 统一分支的 `h2-fixture-policy.json` 与生成器、测试里的旧迁移路径与校验器类名改到新位置（文件内容未变，哈希不变）；两份 H2 结构重新生成（54 张表，执行留存表按策略不建） | 原单回补在 H2 上走不到成功路径，真实回补在原生 MySQL 集成测试里 |
| 服务的错误回包 | 领域里用 `IllegalStateException` 表达的协议状态（如原单未确认）按 409 冲突回、带原因；客户端对 5xx 也识别错误码原样带回（仍计熔断失败） | — |
| 模块 POM 版本 | `inventory-svc` → `inventory-client`、`shop-app` → `inventory-svc` 的版本挪进父 POM 依赖管理（术语表生成器的闸门） | — |

### M7 · 第二业态：充电桩（2026-10-29，T7.1 ~ T7.3）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| T7.1 成套行 | 出库数量行可带 `parentSerialNo`（V21 `inv_outbound_line.parent_serial_no`）；必须是同一张单上扫到的**顶层件**（不能挂在被带出的下级件下，成套只有一层），追加行时也可挂到之前扫过的件；交接出库生成出库池时成为上级件记录的从属记录，随它调整 / 撤回 / 签收，单独动 409 `child_locked`，撤回时按数量一并回仓 | **指向上级件 SN，不指向行号**（设计写的是 `parent_line_no`）：逐件物料按物料合成一行，一行里可能有多根桩，行号分不出枪线挂在哪一根下。入库侧不加：退货回仓的数量附件按普通数量入库 |
| T7.2 `CONSUME` | 无代码改动：用途、必填领用人、`NONE` 交接全由档案给；工单号走单头 `reasonCode` | — |
| T7.3 充电桩档案 + 端到端 | 用领域层夹具 `charging.json` 原文件接入，见 §5 AC-17 | — |
| 不良品库位（§2.18 M7 行） | **不写代码**：同仓另开一个仓库作不良品库位（§2.5 表「不新增库存状态维度」），坏件退回时直接入它、离开走 `SCRAP` / `RETURN_SUPPLIER` | **在仓发现的坏件从良品仓挪到不良品仓**需要宿主侧移库，宿主 API 目前没有；执行方案 M7 出口要求领域层只多 T7.1、T7.2，故不在 M7 做，列为后续 |

### M9 · 组织边界与成对单据（2026-10-30，T9.1 ~ T9.7）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| T9.1 迁移 | `V26__org_boundary_paired_transfer.sql`；两份 H2 结构重新生成（55 张表） | 成对记录的明细列叫 `line_items`，不叫 `lines`：`LINES` 是 MySQL 保留字。顺带修正 `h2-fixture-policy.json` 中执行留存描述文件的哈希：合并 `450267b3d` 改了描述文件却没同步哈希，生成器在 HEAD 上就跑不动 |
| T9.2 外部类型 | `ServicePlatformService.openOwner/ownerByRef` 加类型；过滤器读 `X-Inventory-Owner-Type`；内嵌商城 `InventoryAclServiceImpl` 与 `invbridge` 三处按 `ENTITY` 查询 | 开账本**不强制**给类型：不给时按系统取缺省（SHOP=ENTITY、其他=PLATFORM），与存量回填同一规则，现有 12 处开账本调用不用改。档案声明允许的 `ownerTypes`（组织边界文档 §8）未做：服务不解释类型，暂无校验需求 |
| T9.3 仓库 | `LocationService.createWarehouse` 增加带 `externalRef/holderRef` 的重载；`WarehouseService.update` 增加 `holderRef`，改为补丁语义（与此前 `updateById` 跳过空字段一致） | — |
| T9.4 档案 | `Handover.RECEIPT` + `OutboundPurpose.receiptPurpose`；`ProfileCodec` 校验；`ExternalTargetService.Link` | 用途码受单据表 16 字符列宽限制（档案正则允许 32，存量问题，本次不改列）：夹具用 `STORE_OUT/STORE_IN`，不用 `STORE_TRANSFER_OUT` |
| T9.5 成对单据 | `PairedTransferService(Impl)`、`InvPairedTransfer`；`HostOutboundServiceImpl` 建单查结构、过账调 `ship`；`InboundController` 增加 `receive`，并在接口层拒绝直接过账或作废成对入库单；`PairedTransferController` | 在途**不进 TRANSIT 库位**（组织边界文档 §4 原写法）：发货方在手扣掉、收货方未入，「已发未收」由成对记录 `SHIPPED` 表达，少一次库位移动、两本账各自只动一次。收货方物料按 `externalRef` 匹配，缺失时自动建档（数量管理、放行 NONE）；同一物料多行合成一行；B 侧入库不带单价 |
| T9.6 批量余额 | `BalanceQueryService.acrossOwners` + `SystemBalanceController` | — |
| T9.7 夹具与文档 | `profiles/shop.json` 增加 `STORE` 对象与 `STORE_OUT/SUPPLY_OUT`；API 文档按实现对齐 | — |
| 未做 | 账本归档、并账、拆账（C6）；ai-shop 侧 `StockOrgResolver`（C8） | 后置，见组织边界文档 §7 |

### M10 · 评审第一批（2026-10-30，T10.1 ~ T10.3）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| T10.1 D1 | `V27__purpose_width.sql`；两份 H2 结构重新生成 | — |
| T10.2 K2 | `HostInboundService.replaceLines`；`PairedTransferServiceImpl.receive` 改为「全 0 作废，否则改写后过账」，去掉对入库单行、单头 Mapper 的直接依赖 | — |
| T10.3 A3 | `InTransitService(Impl)`、`InTransitController`；`DispatchController` 去掉 `/in-transit` | 响应字段名保留 `rootTargetType / rootTargetRef`，为了不破坏 ShareHub 已有的解析；PAIRED、TRANSFER 行沿用这两个字段名表示「去向」 |

### M11 · 宿主调拨与「在出库池」导入（2026-10-30，T11.1 ~ T11.2）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| T11.1 宿主调拨 | `HostTransferService(Impl)`、`TransferController`；`HostOutboundService.transferDraft/transferOut`、`HostInboundService.transferIn`（系统用途，与盘亏、纠正同一做法，`countLoss` 改为复用同一个内部建单方法）；事件 `TransferShipped` / `TransferReceived` | 与商家后台的调拨共用 `inv_transfer_order`，但宿主调拨的在途是**真实的在途入库单**（SN 随件进在途库位），后台调拨仍按原实现。同一张调拨单只应由建它的那一侧推进。成套数量行（`parentSerialNo` 挂在柜下的数量件）到调入仓后变成普通数量行：入库侧本来就不支持数量行挂上级件（M7 记录） |
| T11.2 导入进池 | `MigrationImportService.Pool/PoolSerial`；`issue()` 以 `OPENING` 入库后立即按 `purpose`（缺省 `ISSUE`）出库进池；`inPool` 识别已导入 | 池行没有 SN 的报 `pool.serials_required`（TDD 原写 `pool.quantity_unsupported`，按实现改）。出库的业务时间是导入时刻，不是宿主原发货时间 |

### M12 · 宿主编号直通（2026-10-30，T12.1）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| 解析与反查 | `HostReferenceService.locationIdOf / itemRefsOf / locationRefsOf`；接口层 `HostRefs` | — |
| 请求 | `InboundController`、`OutboundController` 的建单与追加改用接口层请求体（字段与原领域草稿同名，另加 `*Ref`）；`TransferController`、成对收货、冻结、开盘点、余额 / SN / 流水查询 | 原来直接以领域记录 `Draft` 作请求体，现在多一层接口请求体做翻译。JSON 字段只增不改，现有宿主不用改 |
| 响应 | 余额、在仓 SN 带 `itemRef / locationRef` | 在仓 SN 的响应从领域记录换成接口记录 `Serial`，字段只增 |

### M13 · 统一客户端（2026-10-30，T13.1）

| 设计 | 实现 | 偏差与原因 |
|---|---|---|
| 声明与门面 | `InventoryHostApi`、`InventoryClient(.Session)`；`InventoryReservationClient.spec / create(spec, breaker)` | 单据详情、目标、出库池、成对单据、事件、命令的响应用 `JsonNode`：结构多、宿主各取所需，固化成记录会让每次加字段都要发客户端 |
| 商城接入 | `InventoryReservationConfiguration` 改为建 `InventoryClient` 一个 Bean，`InventoryReservationClient` 由 `client.reservations()` 派生；预留路由、按单号的系统级动作、镜像消费、商家后台转发都不改调用代码，共用一个连接与熔断器。新功能直接注入 `InventoryClient` | 配置键不变（`shop.inventory.service.*`） |





### M14 · 商城远程模式（2026-12-03，T14.1 ~ T14.4）

- 与 §2.24 一致：形态条件 3 个类 + `InventoryConsoleSwitch`（`shop-inventory/config`，`META-INF/spring.factories` 登记）；客户端拆到 `InventoryServiceClientConfiguration`；`InventoryConsoleRoute` 无 ACL 时一律 SVC；6 个商家后台控制器 + `OpsInventoryController` 改形态条件与 `@Lazy`；餐饮投影 5 个类改形态条件；`ServiceItemProjectionConsumer`；`InventoryDeploymentGuard` + `InventoryStockPort` 补 `@ConditionalOnInventory`，基线删 4 行。
- 偏差：同事要求「INVENTORY 时开内嵌**或**配了 base-url」，实现为**只认内嵌** —— 远程形态没有经服务扣减的 `StockPort`，放行会在启动时缺 bean；等期初导入那一步一并做。DUAL 不在校验内（.80 是否以 DUAL + 未开内嵌运行未核实，避免误伤）。
- 测试：`InventoryRemoteAssemblyTest` 3 例、`InventoryRemoteModeTest` 4 例通过；进销存相关 249 例（含 `ArchitectureTest`、`ConditionalBeanWiringTest`、`PayStandaloneAssemblyTest`）仅 `OriginalRestoreWiringTest` 2 例失败，原因是 `GoodsMappers$GoodsMapper` 缺 bean（D6 既有，与本轮无关）。

### M16 · 线下卖出走服务（2026-12-03，T16.1 ~ T16.2）

- 与 §2.26 一致：`OfflineSaleDocService`（+ `impl`）、`ConsoleDocController` 3 个端点（卖出包 `CommandService`，命令摘要含门店号）、`InventoryConsole.postKeyed`、`invbridge.OfflineSaleRemote`、`BizOfflineSaleController` 改形态条件 + 按 `route.remote()` 分流、门店归属改用 `MerchantQueryPort`。内嵌 `OfflineSaleService` 只把 `sha256` 放宽到包内可见。
- T16.3（AC-61）：2026-12-03 用户定「日期统一按 UTC+x、系统统一设置」，取代原按市场时区的做法。`BizOfflineSaleController` 不带日期时用 shop-base `BusinessCalendar.today()`；内嵌 `OfflineSaleService.list` 按 `BusinessCalendar.startUtc/endUtc` 换到进程时区查、服务 `OfflineSaleDocServiceImpl.list` 按 `InvBusinessDay.start/end` 查（发生时间由 `LocalDateTime.now()` 写，生产 UTC；商城测试 JVM 跑 Asia/Shanghai，不换会按钟点误判）；inventory-domain 新增 `InvBusinessDay` 读同一键 `shop.business-zone`；`InvBusinessDayTest` 2 例。`InvDailySnapshotJob`（03:30 UTC 取前一天）在 +08:00 下日期一致，本次不动。
- 不再需要给 SHOP 档案加 `OFFLINE_SALE` / `OFFLINE_RETURN`：console 路径不按档案校验用途（与内嵌同一套领域服务），.81 无需重装档案。
- 测试：服务 `OfflineSaleFlowTest` 3 例（卖出 / 列表 / 撤销 / 跨店 404 / 重复撤 400、同键只扣一次与冲突、未知 SKU 整单不扣）；商城 `OfflineSaleRemoteTest` 2 例、`InventoryRemoteAssemblyTest` 3 例（远程形态有端点与远程分支、无内嵌那份）；内嵌回归 `StockSyncWritebackTest` 18、`StoreLevelAccessFlowTest` 7、`BizEndpointPermTest` 12、`StoreScopedDailyRoutesFlowTest` 29、`NoIdPathAliasFlowTest` 3、`OfflineSaleInFlightTest` 1 通过。

### M17 · 远程：切成记库存时在服务上建账（2026-12-03，T17.1）

- 与 §2.27 一致：`ServiceItemProjectionConsumer` 多消费 `SKU_INV_MODE_CHANGED`（`managed=true` 建 / 更新物料，命令键 `sku-mode:<事件号>`；`false` 跳过）；顺带把空串规格当没有，单规格商品名称不带「 · 」尾巴。
- T17.2：`deploy/ume/inventory-svc-shop/07-goods-items-81.sh`（plan 只读；apply 待用户批准）。
- 测试：`InventoryRemoteModeTest` 6 例（新增改成记库存 / 不记 / 空规格）。

### M18 · 远程：商品投影补齐在售 / 退役 / 启停（2026-12-03，T18.1 ~ T18.2）

- 与 §2.28 一致：`HostItemStateService`（+ `impl`，规则照内嵌四个方法）、`ItemController` `POST /items/by-ref/{ref}/state`（`item.state` 命令去重）、`InventoryHostApi.itemState` + `Session.itemState`、`ServiceItemProjectionConsumer` 四种事件分派（`managed=true` 先 upsert 再 `ACTIVATE`）。
- 测试：服务 `ItemStateFlowTest` 2 例（退役有数留 ACTIVE / 空的归档、空则归档不碰有数、在售 / 启停、没有的物料 found=false、同键重放只执行一次）；商城 `InventoryRemoteModeTest` 7 例、`InventoryRemoteAssemblyTest` 3 例、`ConditionalBeanWiringTest` 1 例通过。

### M19 · 远程：库存同步回写线上额度（2026-12-03，T19.2）

- 与 §2.29 一致：`invbridge.StockFacts`（`stockAt` / `stockAtBatch` / `stockLocationOf`，按 `InventoryConsoleRoute.remoteFor` 选：内嵌读 ACL，远程读 `Session.stockAt`，每段 ≤ 100 件，服务错误经 `InventoryErrors` 翻成商城码）；`InventoryWritebackService`、`StockReconcileService`、`StockSyncAppService`、`StockAlignmentService`、`InventoryOverviewQuery`、`OnlineQuotaPortImpl`、`BizStockSyncController` 改 `@ConditionalOnInventoryConsole`，镜像送达守卫 / `StockCountService` / `LocationService` 改 `ObjectProvider`（远程为空即不守、不用）；`StockSyncSweepJob` 改 `shop.job.enabled` + 形态条件，同一键 `SWEEP:日期`；新增 `@ConditionalOnInventoryRemote` `InventoryFeedPullJob`（每分钟，`inventory-feed-pull` 锁与 `JobDeclaration`；按开了同步的主体从上次确认处拉，每页 100、一轮最多 20 页，`DocumentPosted` → `InventoryWritebackService.onFeedDocument`，`sourceRef` = 事件号，整页处理完确认最后序号；出错该主体停下不确认）。`InventoryWritebackConsumer` 仍只内嵌。
- 偏差：① 服务的 `DocumentPosted` 载荷没有 `locationRef`（T19.1 实际为 `{docNo, docKind, itemRefs}`），远程按「本主体开了同步的每家店 × 事件里每个 SKU」重算，多算的店结果不变；② 共用货源校验（`requireExclusiveSource`）远程不做 —— 服务不给库位编号，`stock-at` 已按共用货源落到货源仓取数；③ 对齐「以商城为准」（`stock-alignment/confirm` 与批量 `preview` / `batch/confirm` 的 `MALL`）远程回 403，未接服务 `POST /stock/on-hand`；「已实地盘点」（`COUNT`）远程可用。
- 开关（AC-73a，2026-12-03 补）：`StockFacts.writebackAllowed(entityNo)` = 账在本地 ∨ `shop.inventory.remote-stock-sync.enabled`（默认 false）；`StockReconcileService.syncRaw`、`InventoryWritebackService.syncStore` / `quotaOne`、`StockSyncAppService.setEnabled(true)` 都先问它；`InventoryFeedPullJob` 加 `@ConditionalOnBooleanProperty`。81 / 166 不配此键 → 写回链只读可用、不写线上额度。
- 测试：`StockFactsTest` 4（含开关）、`InventoryFeedPullJobTest` 4（两条过账 × 两家开了同步的店、事件号作来源、确认最后序号；回写失败 / 拉取失败不确认；空页不确认）、`InventoryRemoteAssemblyTest` 4（新增写回链在远程装配；开关默认关 → 拉取作业不装、`writebackAllowed` 为假；内嵌消费者与镜像守卫不在；上下文开 `shop.job.enabled`）；回归 `StockSyncWritebackTest` 18、`InventoryRemoteModeTest` 7、`InventorySharedSourceTest` 2、`InventoryOverviewQueryTest` 6、`StockReconcileProtectionTest` 3、`StoreLevelAccessFlowTest` 7、`StoreScopedDailyRoutesFlowTest` 29、`BizEndpointPermTest` 12、`EndpointSnapshotTest` 1、`ControllerProfileTest` 2、`InventoryDisabledContextTest` 1、`ConditionalBeanWiringTest` 1（基线未变）、`ScheduledJobConventionTest` 6，全部通过。

### M20 · 远程：线上下单走服务预留 + 退货收货 / 原单回补 / 处置（2026-12-04，T20.1 ~ T20.2）

- 与 §2.30 落点表逐行一致（`git diff --stat e9448d784..` 23 个文件，无表外文件）：服务 `OriginalDispositionService`（+ `impl`）、`OriginalReservationController`；客户端 `InventoryStockApi`、`InventoryReservationClient`；商城 `RemoteInventoryStockPort`、`RemoteInventoryLifecycleConsumer`、`RemoteReservationDisposition`、`RemoteInventoryAvailabilityPort`、`InventoryRemoteReservationConfiguration`、`ServiceStockRoute`（稳定键 + 收货）、`OriginalStockReturnPortImpl` / `OriginalStockDispositionPort`（setter 注入远程端口兜底，构造器不变）、`InventoryProductPort.entityOfSkus`、`InventoryDeploymentGuard`、`StockFacts` / `InventoryFeedPullJob`（只改说明）。
- 偏差：① 稳定幂等键用「类别 + 自然键 SHA-256 前 48 位」（服务键列 64 字符，订单号 + 商家号 + 行原文会超长）；处置的释放 / 确认仍用随机键 —— 领域按原单幂等，固定键会把第一次的 REJECTED 永远回放给重试；② 处置端点对「本商家名下没有这张原单」回 404 而不是带别家行的判定，商城把 404 译成与内嵌「预留头为空」相同的结局；③ 收货状态 `returnReceiptStatus` 只有收货单号，按 `RR-` 前缀（`AfterSaleServiceImpl` 的派生规则）反查售后单的商家，其它单号回 `NOT_TRACKED`；④ 加购可售量（`sellable`）内嵌 INVENTORY 不实现，远程实现为 `stock-at.available`，取不到不拦；⑤ `RemoteInventoryAvailabilityPort` 的证据里放宿主编号（服务不给内部物料 / 库位号），`unit` 为空 —— 目前没有调用方。
- 待定：① 内嵌 `ReservationDispositionServiceImpl` 与领域 `OriginalDispositionServiceImpl` 是两份同规则实现，建议内嵌改为调领域实现（要跑柜台单 / 服务执行 IT），本轮未动；② 远程 + INVENTORY 上线前要做期初导入（`prd_store_sku` → 服务期初），否则切换当刻线上可卖为 0；③ 同一父单跨商家时，原单回补 / 收货的领域查询按订单号跨业主锁原单（内嵌同样如此），某家取消而另一家退货会被判「原单对不上」—— 既有领域语义，未改；④ `shop.inventory.remote-stock-sync.enabled` 默认值维持关，部署时在切 INVENTORY 之后再开（AC-81）。
- 测试：服务 `RemoteOrderStockFlowTest` 3（v1 预留同键重放只占一份 → 提交出库 → 按原单回补同售后单只回一次、超量 409 → 取消释放；v2 分配 → 出库 → 退货收货可售 / 不可售分库位、同收货单重放幂等、换内容 409、非本商家原单 404；处置 RESERVED / PENDING → 确认 APPLIED + CONSUMED、重放仍 APPLIED、换号冲突、清单不符拒、补偿释放 RELEASED、没有的原单 404）；回归 `ReservationClientContractTest` 7、`InventoryClientContractTest` 2、`InventoryArchitectureTest` 3。商城 `RemoteInventoryStockPortTest` 9（分组锁货 + 稳定键、全成全败与服务不可用拒单、生命周期动作、按原单回补、退货收货与状态、加购可售、付款分配命令、处置映射与 404、冻结来源商家）、`InventoryRemoteModeTest` 7（守卫按新规则 2 例）、`InventoryRemoteStockAuthorityAssemblyTest` 1（远程 + INVENTORY 起得来、各端口是远程实现、写回开关仍关）、`InventoryRemoteAssemblyTest` 5（新增远程 + PLATFORM 仍扣商城库存）；回归 `ConditionalBeanWiringTest` 1（基线未变）、`ScheduledJobConventionTest` 6、`BizEndpointPermTest` 12、`EndpointSnapshotTest` 1（基线未变）、`ControllerProfileTest` 2、`InventoryDisabledContextTest` 1、`ArchitectureTest` 27（1 跳过）、`InventoryStockPortRoutingTest` 4、`RoutingInventoryReservationPortTest` 3、`StockFactsTest` 4、`InventoryFeedPullJobTest` 4、`FulfillmentStockIssueConsumerTest` 9，全部通过。`OriginalRestoreWiringTest` 2 例失败：mock 的 `StockPortImpl` 仍走 `setGoodsMapper` 注入、测试上下文缺 `GoodsMapper`；在起点 `e9448d784` 上同样 2 例失败（已切回起点复跑确认），与本节无关，未改。

### M21 · 远程：订单库存轨迹与开放凭证校验（2026-12-04，T21.1 ~ T21.2）

- 与 §2.31 一致：`InventoryOrderTraceServiceImpl.trace(orderNo, ownerId, systemCode)`；服务 `OrderTraceController`、`OpenCredentialSystemController`；客户端 4 个方法；商城 `InventoryConsoleRoute.remoteOnly()` / `viaSystem()`，四个控制器改 `@ConditionalOnInventoryConsole`，远程轨迹由服务 JSON 反序列化成同一个 `InventoryOrderTrace` 记录（`syncEvents` 为空）。
- `InventoryTraceSyncProjection` 远程不装（理由见 §2.31「不做」）。
- 偏差：① 内嵌混合期（内嵌形态里有商家已翻到服务）运营轨迹仍只读本地 —— 运营只有订单号、不知道是哪个商家；商家后台轨迹已按商家号分流。② 远程形态线上下单仍扣商城自己的库存、预留不进服务（§2.29 AC-73a），所以远程下商城订单的服务轨迹在线上扣减走服务之前通常为空，端点可用、结构对。
- 待定：上面 ①（内嵌混合期运营轨迹是否要「本地 + 服务系统级」合并）—— 先保守不合并，等内嵌退役即消失。
- 测试：服务 `OrderTraceAndOpenCredentialFlowTest` 2（账本内 / 系统级范围、出库流水、空单号、账本凭证调系统级 403；校验回商家号、范围不够 / 钥匙错 / 缺头 / 账归内嵌写都 401、非开放范围 400、吊销非本系统 404、吊销后 401 且列表 `REVOKED`、输出里没有密钥）；回归 `ReservationClientContractTest` 7、`InventoryClientContractTest` 2、`ServicePlatformFlowTest` 7、`InventoryArchitectureTest` 3、`StandaloneContextTest` 3。商城 `InventoryRemoteTraceAndOpenApiTest` 4（运营 / 商家轨迹走服务、服务不可用翻码；开放接口校验后转发、401；吊销走服务）、`InventoryRemoteAssemblyTest` 5（新增轨迹与凭证管理在远程装配、投影不在、开放接口形态条件；`gapFeaturesAreAbsent` 移出这两项）、`InventoryTraceSyncProjectionTest` 2（lambda 改三参）；回归 `InventoryOpenApiTest` 5、`InventoryOpsEndpointTest` 7、`InventoryFlowTest` 37、`InventoryRemoteModeTest` 7、`StockFactsTest` 4、`InventoryFeedPullJobTest` 4、`BizEndpointPermTest` 12、`EndpointSnapshotTest` 1（基线未变）、`ControllerProfileTest` 2、`InventoryDisabledContextTest` 1、`ConditionalBeanWiringTest` 1、`ScheduledJobConventionTest` 6，全部通过。

### M22 · 远程：物料目录 / 精确需求计划 / 生产扣料（2026-12-04，T22.1 ~ T22.2）

- 与 §2.32 一致：领域三服务照搬内嵌实现（状态机、余额 SQL、批次成本、幂等记录同一套持久层）；`ExactStockController` 15 个端点；`InventoryHostApi` 三个 `{action}` 交换 + `Session` 三方法；商城三个远程端口 + `ServiceExactCalls`，内部端点改 `@ConditionalOnInventoryConsole`。
- 偏差：① 内嵌「不带计划的非整数量」回 `ENTITLEMENT_FEATURE_UNAVAILABLE`，服务没有该码，回 403 `CAPABILITY_DISABLED`；商城远程端口本地先判，仍回原码。② 计划 / 扣料不经命令表（`Idempotency-Key` 可不带），按 operationRef / 事件号幂等 —— 命令表只回首次快照，重放要回当前进度。③ 服务业主由凭证定，请求里的商家号只用来核对（不等 403），内嵌时期是「商家号找业主、找不到 404」。④ 配方叶子 / 物料目录的物料号是服务自己的物料号（宿主从 `materials/by-sku` 拿到），成品叶子与 SKU 查询用宿主 SKU 号 —— 与内嵌「配方叶子用库存物料号」同形。
- 待定：内嵌形态下已翻到服务的商家（`remoteFor=true`）餐饮精确计划仍走内嵌端口（当前 `@ConditionalOnInventoryRemote`，内嵌形态不装远程端口；按路由选需要 `IndustryStockOwnerRouter` 等五处 `orderedStream().limit(2)` 的调用方改成路由选择）。远程形态下的餐饮下单 / 出品端到端（含 `FoodChannelVerticalNativeIT` 一类 food-embedded 场景）未跑，只有服务端流测 + 商城端口单测。
- 测试：服务 `ExactStockFlowTest` 4（目录 / 门店无库位 403 / 他家商家号 403；预留→受理→带计划扣料→重放→异内容 409→冲回；不带计划扣料幂等 + ABSENT；能力包关 403 + 撤回墓碑）、`InventoryClientContractTest` 2（新增客户端 `materials("by-sku")`）；服务模块全部 21 个测试类通过。商城 `ServiceExactStockPortsTest` 4（目录转发与摘要核对、计划转发与错误翻译、扣料回执摘要核对与本地「功能不可用」、领域与商城计划 / 生产 / 物料定义摘要逐位相同）、`InventoryRemoteAssemblyTest` 5（新增三端口唯一且为远程实现、三个内部端点在；`gapFeaturesAreAbsent` 移出两项）；回归 `ConditionalBeanWiringTest` 1、`ScheduledJobConventionTest` 6、`BizEndpointPermTest` 12、`EndpointSnapshotTest` 1（基线未变）、`ControllerProfileTest` 2、`InventoryDisabledContextTest` 1、`InventoryRemoteModeTest` 7、`StockFactsTest` 4、`MaterialCatalogQueryPortTest` 6、`InternalMaterialCatalogApiTest` 4；`shop-inventory` `InventoryProductionPortTest` 4、`InventoryDemandPlanPhaseTest` 2、`InventoryDemandWithdrawalTest` 3、`DomainRuleParityTest` 5；`inventory-domain` 全部通过。

### M23 · 远程：美业执行留存 + 运营健康 / 报表事实（2026-12-04，T23.1～T23.4）

- 报表事实与健康（T23.1 / T23.2）：服务新增 `HostOpsFactsService` 与 `OpsFactsController`：`GET /report-facts`（`fromDay,toDay` 按 `InvBusinessDay` 换成区间，或直接给 `from,to`；`limit` ≤ 20000，超出置 `truncated`），`GET /digest`（`summary` + 流水条数 + 最近发生时间），`GET /system/health?kind&limit`（≤ 500；`NEGATIVE` / `ZERO_ON_SALE` / `RETIRED_WITH_STOCK` / `STALE`）。`InvBusinessDay` 补 `stored(Instant)`、`covers(from,to)`。客户端 `health`、`Session.reportFacts` / `digest`。商城 `RemoteInventoryReportFactsPort`（`@ConditionalOnInventoryRemote`，与内嵌适配器同一组指标与错误码 `REPORT_INVENTORY_SCOPE_NOT_READY` / `REPORT_SOURCE_ROW_LIMIT` / `REPORT_INVENTORY_EVIDENCE_UNAVAILABLE`）、`RemoteInventoryHealthService`（补商户名）、`RemoteMerchantStockDigestService`（服务回 NOT_FOUND → null）；`OpsInventoryHealthController` 改 `@ConditionalOnInventoryConsole`。
- 回填 / 修投影 / 对账（AC-33.8）：`InvManagedBackfillRunner`、`repair-projection`、`recon` 都是内嵌本地库的一次性迁移或自检，远程不需要；新增 `OpsInventoryRemoteUnavailableController`（`@ConditionalOnInventoryRemote` + `ops` profile，权限码同原端点）对 `repair-projection` / `recon` / `link-health` 明确回 403（`ErrorCode.FORBIDDEN`）。
- 执行留存（T23.3 / T23.4）：服务新增 `HostExecutionRetentionService` 与 `ExecutionRetentionController`：`POST /execution-retentions/observe`（只读，按期望锁原单头、核链接完整、复用内嵌原因码证明，回事实 + 事实摘要（JSON 的 SHA-256）+ 现有留存头与链接）、`/retain`（命令 `execution-retention.retain`，幂等键去重；已有头原样返回；否则依次核 `ORPHAN_COMPONENT_LINKS` / `FACTS_CHANGED` / `PERMANENT_EXECUTION_ASSOCIATION` / `CLAIM_IDENTITY_CONFLICT` / `PERMANENT_COMPONENT_COVERAGE` 后插入头与逐行链接，唯一键冲突翻成 CONFLICT）、`/issued`（命令 `execution-retention.issued`；`COMPONENT_UNKNOWN` / `ORIGINAL_NOT_CONSUMED` / 摘要核对后写入或比对出库观察，不同 → `ISSUE_OBSERVATION_CONFLICT`）。客户端 `Session.retentionObserve / retentionRetain / retentionIssued`。商城 `RemoteInventoryExecutionStockRetentionPort`（`@ConditionalOnInventoryRemote`）：前置（执行证据、镜像、兼容、当前操作人）与内嵌一致；清单哈希（`PER_HEAD_MANIFEST_CONFLICT` / `FULL_MANIFEST_CONFLICT`）、头/行证明、回执哈希在商城按 `StockDispositionContract` / `InventoryExecutionStockRetentionContract` 算；留存键 `RT-` + sha256(组件号|摘要) 前 48 位，出库键 `RI-…`。`FACTS_CHANGED` → PENDING；服务 CONFLICT → 现查，仍 UNKNOWN 则 CONFLICT `PERMANENT_EXECUTION_ASSOCIATION`；其余服务错误 → PENDING `INVENTORY_SERVICE_UNAVAILABLE`；`release` 回 UNAVAILABLE `RESOURCE_SEAL_PROVIDER_UNAVAILABLE`。预留端点与 `StockPort` 未动；服务库无新迁移（沿用 V17 表）。
- 偏差：① 结构核对在服务、清单核对在商城，多个冲突同时成立时回的原因码顺序可能与内嵌不同；② 商城对链接与头的 `commonMatches` 只核一组子字段，其余信服务；③ `ZERO_ON_SALE` 用服务的 `sourceOnSale`（为空视为不在售，存量在售状态未回填）；④ 运营端菜单仍按 `shop.inventory.enabled` 显示健康页，前端未动。
- 测试：服务 `OpsFactsFlowTest` 4、`ExecutionRetentionFlowTest` 4（留存已分配原单、已出库观察、冲突与不可用、留存幂等；H2 用 `execution-retention-h2.sql` 建 V17 表形，`ExecutionStockRetentionSchemaVerifier` 打桩）；商城 `RemoteInventoryOpsTest` 4、`RemoteExecutionRetentionPortTest` 4、`InventoryRemoteAssemblyTest` 5（新增 `opsFactsAssemble`：报表事实 / 健康 / 摘要 / 留存端口远程装配、内嵌 `ReservationExecutionRetentionService` 不在）；回归 inventory-svc / domain / client 全量 0 失败，`ConditionalBeanWiringTest` 1、`BizEndpointPermTest` 12、`EndpointSnapshotTest` 1（基线未变）、`ControllerProfileTest` 2、`InventoryDisabledContextTest` 1、`ScheduledJobConventionTest` 6、`InventoryRemoteModeTest` 7、`StockFactsTest` 4、`ExecutionStockRetention*` 10，全部通过。
- 待定：① 远程形态下服务预留从未写 `confirmationOperationNo` / `dispositionRevision`（内嵌只由 `ReservationDispositionServiceImpl` 写），且线上下单远程目前走 PLATFORM 口径 —— 留存组件端到端到不了 RETAINED，需等并行任务「线上预留走服务」把处置落到服务后再联调；② `link-health` 远程 403：其「库存 → 平台」方向读内嵌 `inv_outbox`，远程是事件流拉取，是否改成看拉取游标待定；③ 报表事实单次上限 20000 行，超出由商城报 `REPORT_SOURCE_ROW_LIMIT`，是否分页待定。

### M24 · 库存服务的配方（2026-12-04，T24.1）

- 与 §2.34 一致：服务库 `V28__recipe.sql` 三表（H2 等价脚本重放生成，`inventory-svc` 与 `shop-app` 两份同步）；`HostRecipeService` / `HostRecipeServiceImpl`；`ExactFacts.recipeHash`；`RecipeController` 6 个端点；`InventoryHostApi` 6 个交换 + `Session` 6 个方法。商城不动（无配方 SPI 端口）。
- 偏差：① 08 DDL 的 `tenant_no` / `entity_no` → `owner_id`，不要 `deleted` / `version`，`adjustment_no` 不建（调整按「配方号 + 选项 + 目标行」唯一，宿主不需要单独的调整号），行号由宿主给、同一版内唯一（DDL 是全局唯一）；头表加 `definition_hash`。② 工作头唯一键 `(store, sku, code)` 改成每一版一行 `(owner, store, sku, code, version_no)`；「一个门店 + SKU + 变体同时只有一份草稿」由服务判（409），没有落成唯一键。③ 状态只有 `DRAFT` / `ACTIVE`：被新版顶掉的旧版仍是 `ACTIVE`，靠 `effectiveTo` 区分；没有 `DISABLED`（停用一个 SKU 的配方不在本节）。④ 版本摘要只看定义内容（SKU、变体、产出、行含物料定义摘要、调整），不含配方号 / 门店 / 时间 / 选项身份摘要 —— 同内容同摘要；和生产扣料对上的是**行**上的 `materialDefinitionHash`（扣料行 `definitionHash` 直接取它），计划分支的 `recipeRevisionNo` 填 `recipeNo`。⑤ 时间按 UTC 存、秒级截断；`effectiveFrom` 缺省取服务当前时刻。
- 待定：① 餐饮现有 `fnb_recipe*` 数据迁到服务（物料号换成服务物料号、`published_revision_no` 对应哪一版）—— 等餐饮会话 / F1 第 8 步。② 服务库若直接指向已有 `n_inventory`（08 DDL 建过同名三表、列不同），V28 会撞表；当前服务库是独立库，未遇到。③ 标准成本 `std_cost_minor` / `currency` 留列不算。④ 用量仍由宿主按 `ProductionDemandPolicy` 算；要不要服务出「按配方 + 选项 + 份数算扣料行」的端点，等餐饮接入后再定。
- 测试：服务 `RecipeFlowTest` 4（建草稿→改草稿→发布 v1→已发布不可改 / 不可再发布 409→新草稿发布 v2→起点不晚于上一版 409→旧时点取 v1、新时点取 v2、更早无→历史倒序；同键同参回原结果、同键异参 409、已有草稿 409、别的变体不冲突、发布同键重放；选配增减校验 400、同内容同摘要、物料不在 404、单位不是基本单位 409；他家业主 404 / 取空、没开 `PRODUCTION` 403）；服务三模块（`inventory-domain` / `-client` / `-svc`）全部测试通过（121）。商城回归 `InventoryRemoteAssemblyTest` 5、`ConditionalBeanWiringTest` 1、`ScheduledJobConventionTest` 6、`BizEndpointPermTest` 12、`EndpointSnapshotTest` 1（基线未变）、`ControllerProfileTest` 2、`InventoryDisabledContextTest` 1、`DesignTableNameTest` 1、`MaterialCatalogQueryPortTest` 6、`ServiceExactStockPortsTest` 4；`SchemaGeneratorTest` 6 中进销存那条（`inventoryGeneratorPreservesLegacySchemaWithoutNativeInstallation`）通过，平台那条 `generatorReproducesCommittedSchema` 失败 —— 比对的是平台迁移与 `schema-test.sql`，本节没动这两样，非本节引入。

**给餐饮会话的端点清单**（前缀 `/api/inventory/v1`，凭证 = 商城系统凭证 + `X-Inventory-Owner-Ref` 商家号；业主要开 `PRODUCTION`；写命令带 `Idempotency-Key`）：

| 方法 路径 | 请求 | 回 |
|---|---|---|
| `POST /recipes` | `{storeNo, skuNo, recipeCode?(缺省 DEFAULT), yieldQty, yieldUnit, lines:[{lineNo, itemRef, qty, unit, lossRate}], adjustments?:[{optionItemNo, targetLineNo, action: SET\|ADD\|REMOVE, qty?(REMOVE 不带), unit, optionIdentityHash?}]}` | `Recipe`（`DRAFT`） |
| `PUT /recipes/{recipeNo}` | `{yieldQty, yieldUnit, lines, adjustments?}` | `Recipe`；已发布 409 |
| `POST /recipes/{recipeNo}/publish` | `{effectiveFrom?}`（ISO 时刻，缺省当前） | `Recipe`（`ACTIVE`、`versionNo`） |
| `POST /recipes/effective` | `{storeNo, skuNos:[≤256], recipeCode?, at?}` | `[Recipe]`，每 SKU 至多一版，没有的不在 |
| `GET /recipes?storeNo&skuNo&recipeCode?` | — | `[Recipe]`，草稿在前、版本号倒序 |
| `GET /recipes/{recipeNo}` | — | `Recipe` |

`Recipe = {recipeNo, storeNo, skuNo, recipeCode, yieldQty, yieldUnit, status, versionNo, effectiveFrom, effectiveTo, definitionHash, lines:[{lineNo, itemRef, qty, unit, lossRate, materialDefinitionHash}], adjustments:[{optionItemNo, targetLineNo, action, qty, unit, optionIdentityHash}]}`。
`itemRef` 是服务物料号（`POST /materials/by-sku` 回的 `material.itemId`），`unit` 必须是该物料基本单位。错误：400 定义不合法、404 物料 / 配方号不在（他家的也是 404）、409 已发布 / 已有草稿 / 起点不晚于上一版 / 物料定义已变 / 单位不对、403 没开 `PRODUCTION`。

样例：

```json
POST /api/inventory/v1/recipes
{"storeNo":"S1","skuNo":"SKU-NOODLE","yieldQty":1,"yieldUnit":"EA",
 "lines":[{"lineNo":"L1","itemRef":"ITM20261204...","qty":120,"unit":"G","lossRate":0.05},
          {"lineNo":"L2","itemRef":"ITM20261204...","qty":10,"unit":"G","lossRate":0}],
 "adjustments":[{"optionItemNo":"OPT-LARGE","targetLineNo":"L1","action":"ADD","qty":40,"unit":"G"},
                {"optionItemNo":"OPT-NO-OIL","targetLineNo":"L2","action":"REMOVE","unit":"G"}]}

POST /api/inventory/v1/recipes/RCP20261204.../publish
{"effectiveFrom":"2026-12-05T00:00:00Z"}

POST /api/inventory/v1/recipes/effective
{"storeNo":"S1","skuNos":["SKU-NOODLE"],"at":"2026-12-06T12:00:00Z"}
→ [{"recipeNo":"RCP20261204...","storeNo":"S1","skuNo":"SKU-NOODLE","recipeCode":"DEFAULT","yieldQty":1,"yieldUnit":"EA",
    "status":"ACTIVE","versionNo":1,"effectiveFrom":"2026-12-05T00:00:00Z","effectiveTo":null,"definitionHash":"9f…",
    "lines":[{"lineNo":"L1","itemRef":"ITM…","qty":120,"unit":"G","lossRate":0.05,"materialDefinitionHash":"3a…"}, …],
    "adjustments":[{"optionItemNo":"OPT-LARGE","targetLineNo":"L1","action":"ADD","qty":40,"unit":"G","optionIdentityHash":null}, …]}]
```

### M25 · 生产冲回的处置（2026-12-04，T25.1）

- 与 §2.35 一致。LOSS 不动叶子进度与预留（`reverseLeaf` / `restoreReservation` 都不调），只 `markReversed`，所以同计划不能再按 RESALE 冲回同一次出库。
- 回执状态仍为 `REVERSED`，`documentNo` 仍是原叶子单号（报损单号不进回执）；报表从流水里分得出生产耗用与报损。
- 测试：`ExactStockFlowTest` 6（新增 `lossReverseKeepsStockOut`、`resaleReverseRestores`）。

## §7 确认与完成

### 7.1 已裁决（2026-10-29，用户）

| # | 事项 | 裁决 |
|---|---|---|
| D1 | 依赖边界 | 独立部署；不含业务的基础代码以 Maven 包依赖（§2.1 白名单） |
| D2 | 实例与库 | ~~共用一个实例、一个库~~ → **2026-10-29 改判**：同一构件按配置部署；**测试环境共用一套**（验证通用性），**生产两套**（电商套连 `ai_shop_inv` 原地升级；设备套新库） |
| D3 | 充电宝 | 柜、宝都按 SN（§2.6 组装配套） |
| D4 | 商城形态 | 商城也走独立服务；内嵌只作切流过渡与回滚 |
| D5 | 定时任务 | 走共用任务服务 |
| D6 | 命名与位置 | 名称不带 shop；代码暂留 ai-shop `backend/inventory/`，按可整目录迁出写 |
| D7 | 商城调用凭证（2026-10-29） | 系统凭证 + 业主头：给 `SHOP` 签一把系统凭证，调用时以 `X-Inventory-Owner-Ref`（商家号）指定业主；只放行同系统、写入方为 `SVC` 的业主。商城是可信的多商家 BFF，判权在商城做完；不逐商家签凭证 |

### 7.2 待确认（未提异议即按建议）

| # | 事项 | 建议 | 卡住 |
|---|---|---|---|
| Q1 | 签收（领取）时机 | 内部接收人签收即领取 | T4.3 |
| Q2 | 撤回是否要求重新出具放行凭证 | 默认沿用原凭证，物料级可配 | T4.2 |
| Q3 | ShareHub 旧仓储数据如何导入 | 仓内设备按 `OPENING` 入库，依据「迁移」，放行凭证由 ShareHub 出具；已投放设备不入库 | T6.1 |
| Q4 | 档案谁来改 | 平台管理员经运维接口，宿主只读，变更走审批 | T2.2 |
| Q5 | 何时整目录迁出为独立仓库 | M8 后；判据 = I1 ~ I4 连续绿 + `inventory-api` / `-client` 已发布 Nexus + `job-api` / `svc-client` 以 Nexus 版本引用 | 后置 |
| Q6 | 旧配置键兼容多久 | 一个发布版本 | T1.5 |
| Q7 | 进销存不可用时商城下单 | 熔断即拒单；是否对「不纳入进销存的商品」放行待定 | T8.3 |
| Q8 | 宝的组装关系由谁出 | 宿主质检单附柜内宝清单，入库时登记；仓内拆装由仓管在宿主界面操作 | T3.4 |

### 7.3 记录

| 日期 | 事件 |
|---|---|
| 2026-10-29 | 由 ShareHub 方案 + 三轮改造计划合成；D1 ~ D6 裁决；ADR-046 接受；待实施 |
| 2026-10-29 | D2 改判为「测试一套、生产两套」；新增 AC-28 与 [进销存独立服务-执行方案](./进销存独立服务-执行方案.md) |
| 2026-10-29 | M1 完成（`1759f58fa`）；M2 T0.1、T2.1 ~ T2.3 完成（`fc682c4e9`）；T2.4、T2.5 完成（`6f2d5d717`） |
| 2026-10-29 | M3 完成（`99159b93c`），后端全量 6982 例 0 失败 |
| 2026-10-29 | M4 完成（`973b6d717`），后端全量 6987 例 0 失败 —— 可交付 ShareHub 联调 |
| 2026-10-29 | M5 完成（T5.1 ~ T5.2），后端全量 6991 例 0 失败 |
| 2026-10-29 | M6 代码与手册完成（T6.1 ~ T6.4），后端全量 6997 例 0 失败；生产形态演练、设备套建库上线、库停 / 重启人工演练待执行 |
| 2026-10-29 | M7 完成（T7.1 ~ T7.3），AC-17 绿，后端全量 6999 例 0 失败 |
| 2026-10-29 | M8 第一段（服务侧 T8.1、T8.5）完成，后端全量 7004 例 0 失败；T8.2 ~ T8.4 商城侧待第二段，T8.6 待生产观察期 |
| 2026-10-29 | M8 第二段：D7 系统凭证；预留一条线经客户端跑通（T8.3 部分），后端全量 7011 例 0 失败。其余商城面见 §6 M8 第二段表末行 |
| 2026-10-29 | M8 第三段：传统下单 `StockPort` 按商家切流，单一写入方守卫下沉到领域写方法，后端全量 7017 例 0 失败 |
| 2026-10-29 | 裁决：商家后台读写全切；M8 第四段起步，库存页 10 个端点已切，后端全量 7020 例 0 失败 |
| 2026-10-29 | M8 第四段：单据 17 个端点已切，后端全量 7022 例 0 失败 |
| 2026-10-29 | M8 第四段：商家后台 40 个端点全部已切（库位、供应商、报表、估值），后端全量 7024 例 0 失败 |
| 2026-10-29 | M8 第四段：运营端与旧开放接口已切 —— 商城库存 48 个端点全部按商家写入方分流。针对性回归（库存各模块 + shop-inventory 88 例、shop-app 库存与架构相关 259 例）0 失败；后端全量待复跑（当晚积分两例按北京日期取统计、本机 20~24 点必挂，与本改动无关） |
| 2026-10-29 | 端到端用例通过：电商商家翻到独立服务后，商城下单锁货、付款确认、后台库存页都落在服务上，回滚可用。发现并修掉：翻向服务要求先装业态档案（内嵌时期建的业主没有档案，否则翻过去预留全被拒）。`inventory-svc` 可执行包改挂 `exec` 分类器，普通 jar 供测试引用。餐饮的需求计划 / 生产扣料端口未切：餐饮商家暂不能翻 |
| 2026-10-30 | 合并统一分支 `codex/ai-shop-codex`（158 个提交）：统一分支在旧目录新增的库存逻辑拆入领域层 / 适配层，迁移顺延 V19 ~ V25；遗留：已翻商家的退货原单回补（需服务开放处置确认）、执行留存与餐饮投影 |
