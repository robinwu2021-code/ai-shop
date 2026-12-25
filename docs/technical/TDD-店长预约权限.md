# TDD-店长预约权限

状态：脚本与代码已写好并在本机验证，**已合入 v2（`f786f5fb3c`），没有在任何环境执行、未部署**
档位：1（预置角色的权限）
关联：[TDD-商家角色模板与自主授权](TDD-商家角色模板与自主授权.md) · [TDD-餐饮角色权限与待授权入桌](TDD-餐饮角色权限与待授权入桌.md)（同一种做法）· [美业-任务清单](美业-任务清单.md)
创建：2026-12-25 · 最后更新：2026-12-25

店长模板没有预约权限，用它的店长进不了预约和服务单页。用户 12-25 定：不动共用的「店长」，另发一个只给美业的「美业店长」。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 美业店长能看和管理预约、开服务单、结账收款、批退款、改价、管门店设置与服务项目、印单据 | `V12` 的 18 个码 |
| AC2 | 只有服务业门店选得到 | `applicability.industry = SERVICE` |
| AC3 | 共用的「店长」和其他角色不变，零售、餐饮照常能分配 | `V12` 只新增模板 |
| AC4 | 换成新角色后，原来有的权限和美业通知不少 | 含店长模板（V10 后）的全部四项；`BeautyNotices` 收件角色加 `SYS_BEAUTY_MANAGER` |
| AC5 | 重跑不变；运营端改过、关闭过的不覆盖；中途报错全部退回 | `V12` 一个事务，只写自己建的行 |
| AC6 | 角色名按语言显示 | `role.platform.beauty_manager` 四种语言 |

## §1 为什么不直接加给「店长」

分配角色时，模板里的码要在当前门店全部可用。预约两项只属于 `SVC_BOOKING`（权益码 `END_SERVICE`），没开通的门店用不了，整个模板就选不到。加给共用的店长，零售、餐饮和美业免费版门店都会选不到「店长」。`RoleTemplatePolicyTest` 守着这一条。

## §2 方案

模板 `BEAUTY_MANAGER`，投影后的角色码 `SYS_BEAUTY_MANAGER`。

| 来源 | 码 |
|---|---|
| 前台接待的全部（V9） | `biz:booking:view`、`biz:booking:manage`、`biz:customer`、`biz:order:view`、`trade:checkout:prepare`、`mch:pay:collect`、`pay:cash:receive`、`pos:shift:own` |
| 店长原有的（V7、V10） | `pos:shift:others`、`biz:stock`、`biz:stock:align`（另有 `biz:order:view`，上面已列） |
| 和餐饮店长一致的四项（用户 12-25 定） | `biz:aftersale` 批服务退款与补做；`biz:order:reprice` 结账改价；`biz:store` 预约规则、服务定义、停约请假、房间、排班与技能；`biz:goods` 服务项目建立、改价、上下架 |
| 打印单据三项（用户 12-25 定），与餐饮收银员的打印码相同 | `biz:print:read` 看打印任务，`biz:print:submit` 第一次印，`biz:print:reprint` 补打 |

**没给的**

- `biz:store:admin`：建技师要它，但它还管员工和收款号，归老板。
- `biz:print:resolve`、`biz:print:device`、`biz:print:config`：处理打印异常、管打印设备、改打印模板。用户只定了能印单据，这三项没有问过。

**印哪张要哪个码**：前台印服务单、任务单、消费凭条都走打印中心（`BizPrintTicketController`），读单要 `read`，第一次印要 `submit`，印过的要 `reprint`，三个缺一不可。美业自己的 `/biz/x/beauty/service-task-ticket/*` 只给技师印本人的任务单，不看打印的码，和店长无关。

**要知道的三点**

- **店长自己提的服务退款当场生效，不用第二个人批。** 有 `biz:aftersale` 的人提出即自动批准，金额上限是这项还能退的钱，没有另设限额。每一步都记在操作记录里。这是现有规则，这次没改。
- `biz:aftersale`、`biz:goods` 不只管服务：同一家店的零售商品和线上售后也能处理。
- **打印功能关着，整个角色就选不到。** 打印的码由打印功能提供，`SHOP_PRINT_ENABLED` 不是 `true` 时没有登记。已经分配的人不受影响。餐饮三个角色也一样。

**行业填 `SERVICE`，不是 `BEAUTY`。** `mch_store.business_type_code` 里美发、美甲都归 `SERVICE`，`BeautyStoreAdmission` 也按它判断。`BEAUTY` 是交易来源的写法，填了没有门店选得到。

**改动**

| 动作 | 路径 |
|---|---|
| 新增 | `db/n_base/V12__beauty_manager_template.sql` |
| 新增 | `deploy/ume/n-base-four-domains/29-beauty-manager-check.sql`（只读） |
| 修改 | `MerchantStaffPort`、`BeautyNotices`：美业通知也发给美业店长 |
| 修改 | `messages*.properties` 四份 |

## §3 审查单

**改什么**：n_base 新增一个角色模板，触发器再投影出一个共享角色。不改任何现有角色、授权和员工。

**影响谁**：谁的权限都不会自动变。打印功能开着时，开通了预约和收款的服务业门店，角色列表里多一个「美业店长」，店主自己分配后才生效。

**执行后店主要做**：在员工页给现在的店长加上「美业店长」，再去掉「店长」。先加后去，中间不会断权限。改完不用重新登录。

**先后**

| 序 | 做什么 | 要等什么 |
|---|---|---|
| 1 | 只读检查 `29-beauty-manager-check.sql` | 批准 |
| 2 | 换上含本次代码的包 | 该包也要认识 `biz:stock:align` |
| 3 | V787、`28` 号 | 见[零售清单](零售-任务清单.md) §65 |
| 4 | 核对 `SHOP_PRINT_ENABLED` 是 `true` | [餐饮执行单](../../deploy/ume/food-release/README.md) 记着 `.81` 在 12-24 是 `true`，执行前再核对一次 |
| 5 | 备份，再跑 V12 | 前四步 |

- 早跑 V12 不会出错，也不影响别人，只是门店看不到这个角色，要等第 2 到 4 步做完才出现。
- 和 V10、V11 谁先谁后都行。

**备份**：`mch_role`、`mch_role_point`、`mch_role_template`、`mch_role_template_rev`、`mch_role_template_point`。

**退回**：在运营端把模板关闭。之后不能再分配，已分配的人权限还在，由店主改回「店长」。不要删模板和角色的行，也不要用备份整表还原。

**只读检查怎么看**

| 项 | 应当看到 | 不是的话 |
|---|---|---|
| 1 功能点 | 18 个码都是 `IMPLEMENTED` 或 `DONE`，`f_ok` = 1 | 少一个就选不到；缺 `biz:stock:align` 是 `28` 号没跑。打印三项登记了也还要看 `SHOP_PRINT_ENABLED` |
| 2 经营类型 | 美业门店都在 `SERVICE` | 填了别的或没填的，选不到 |
| 3 模板与同名角色 | 执行前都没有 | 有同码模板 V12 不会动它；有同名的共享角色会整份退回 |
| 4 触发器 | 有 `mch_system_role_publish` | 先跑 `25` 号 |
| 5 主体 | `registered` = 1 | 没登记在 `mch_role_local` 的主体看不到任何平台模板 |

## §4 已知缺口

- **没开通收款的美业门店选不到**：`mch:pay:collect` 要先开通收款才可用。餐饮店长也一样。
- **Pocket 还不认识这个角色码**：登录身份按最小的处理（服务员），角色名显示「員工」或服务器给的名字；按权限码判断的功能不受影响。要在 `loginRole`、`RemoteStaffRoster.role`、`RoleNames` 加 `BEAUTY_MANAGER`，照 `FNB_MANAGER` 的写法。
- **排班、房间入口美业店长看不到**：接口只要 `biz:store`，但功能表的 `SVC_SCHEDULE` 和 Pocket 首页的入口都只认 `biz:store:admin`。要改成认 `biz:store`，建技师那一步仍只给老板。
- **商城来单、售后、打印异常不通知美业店长**：这几处只认 `MANAGER` 和餐饮角色。这个角色能处理售后，但有新的线上售后申请时没有提醒，要自己去看。投影出来的 `SYS_MANAGER` 现在也收不到，不是这次新增的问题。美业自己的通知同样漏了 `SYS_MANAGER`，这次没改。

## §5 对账三 · 实现 → 需求（测试）

2026-12-25，自己开的一次性 MySQL 9.7 容器和独立的 Maven 仓库：

| AC | 测试 |
|---|---|
| AC1、AC3、AC4、AC5 | `scripts/test-role-catalog.sh` 的 `beauty manager template` 一段：重名时整份退回、重跑、关闭后不覆盖、其他角色逐行比对不变、25 号后装 |
| AC1、AC3 | 整库基线 V1 起逐份跑：全新到 V12；停在 V9 的先 12 后 10、先 10 后 12，结果一样 |
| AC2、AC3 | `RoleTemplatePolicyTest`（4 条），码与行业直接读迁移；含打印功能没开时选不到 |
| AC4 | `BeautyNoticesTest` |
| AC6 | `BackendI18nParityTest` |

**没验证**：线上库的任何现状；美业店长账号登录后的真实页面；从预约到收款完整走一遍。
