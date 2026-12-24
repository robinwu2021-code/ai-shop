# TDD-美业我的任务拒绝原因

状态：已实现，未部署
档位：1（10403 的响应多一个原因字段；人员端口多三个状态值）
关联：[美业-任务清单](美业-任务清单.md) 5.43 · [TDD-美业服务执行开工完工](TDD-美业服务执行开工完工.md) · [TDD-店主兼任技师绑定](TDD-店主兼任技师绑定.md) · [TDD-美业旧柜台单收尾与明细码词条](TDD-美业旧柜台单收尾与明细码词条.md) §2.3
创建：2026-12-24 · 最后更新：2026-12-24

技师打开「我的服务任务」被拒时只收到 10403。技师本人又读不到人员名单，App 只能列几种可能让他猜。让后端说清卡在哪一步。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 没有「做自己的服务任务」权限 → `NO_PERMISSION` | `ServiceExecutionAccess#requireSelf` |
| AC2 | 登录账号没绑到技师 → `ACCOUNT_NOT_LINKED` | 同上；状态由 `PersonnelOperatorFactsPort` 给 |
| AC3 | 绑了技师，不在当前门店任职 → `NOT_IN_STORE` | 同上 |
| AC4 | 在本店有任职，还没生效或已过期 → `ASSIGNMENT_NOT_EFFECTIVE` | 同上 |
| AC5 | 技师在本店暂停 → `STORE_PAUSED` | 同上 |
| AC6 | 开工、完工、任务单走同一判断，一起带原因 | 都调 `requireSelf`，不另写 |
| AC7 | HTTP 状态和 10403 不变，旧 App 不受影响 | 原因只加在 `data.reason` |
| AC8 | 不泄露其他技师、其他门店 | 只回原因码，不带人员号、门店号、日期 |
| AC9 | 正常的照旧通过 | 同上 |

**孤立项**：无。

## §1 现状与影响面

- **拒绝在哪里抛**：
  - 网关对 `/biz/x/beauty/.+` 只核登录和门店成员，不核这个权限。
  - 权限由宿主的 `PersonnelOperatorFactsPortImpl` 查，没有就抛 10403。它由插件调用，所以插件接得住、能补原因。
  - 绑定、任职由同一个端口查，查不到一律回 `UNLINKED`，几种情况混在一起。
- **判断已经只有一处**：`ServiceExecutionAccess#requireSelf`。我的任务、开工、暂停、完成步骤、完工、任务单（列表、打印、补打）、我的排班都调它。换技师、提前结束、延长、售后只在操作人不能管预约时才走到它。以上都会带原因。
- **可直接复用**：`BeautyReasons.of(code, reason)`，原因放 `data.reason`；`STORE_NOT_BEAUTY` 已经是 10403 加原因的写法。
- **会改到的宿主代码**：人员端口多三个状态值。只有美业用这个端口。原来判断「不是 `LINKED` 就拒绝」的旧插件照样拒绝。
- **不受影响**：网关、权限规则、权限判断的 SQL、库表、零售与餐饮。

## §2 方案与计划

### 契约变更

- **端点、库表、权限码、配置**：不动，没有要执行的脚本。
- **响应**：上面这些接口回 10403 时，`data` 从 `null` 变成 `{"reason": "<原因码>"}`。`msg` 不变。

```json
{"code": 10403, "msg": "没有操作权限", "data": {"reason": "ACCOUNT_NOT_LINKED"}}
```

| `data.reason` | 什么时候 |
|---|---|
| `NO_PERMISSION` | 账号在本店没有「做自己的服务任务」权限 |
| `ACCOUNT_NOT_LINKED` | 有权限，账号没绑到任何技师 |
| `NOT_IN_STORE` | 绑了技师，他在当前门店没有任职，或已离职 |
| `STORE_PAUSED` | 在当前门店有任职，技师已停用 |
| `ASSIGNMENT_NOT_EFFECTIVE` | 在当前门店有任职，没停用，但任职还没生效或已过期 |

只回一个，按上表从上到下，先中先回。

**10403 且没有原因码，App 按没权限提示。** 会出现在：

- 登录身份不是商家、不是门店成员、切到没授权的门店：在进到本判断之前就被公共层拦下。不为它改公共层。
- 开工、完工的任务不是他本人的：身份没问题，是任务不对，五个原因都不适用。
- 后端是旧版。

另有一个已有的 10403 原因 `STORE_NOT_BEAUTY`（当前门店不是美业门店），不变。

- **明细码词条**：五个码登记到 `BeautyReasons` 和 `beauty-reasons.txt`，ops-web 补中英词条（`BeautyReasonsTest` 要求）。只有商家端会遇到，H5 不用补。Pocket 要拷一份 `beauty-reasons.txt` 并补繁体词条。
- **内部端口** `PersonnelOperatorFactsPort.LinkState`：加 `NOT_IN_STORE`、`SUSPENDED`、`NOT_EFFECTIVE`，消息结构不变。美业单独部署时，宿主和美业服务要一起换包，否则旧美业服务不认识新值，会回「暂时不可用」；现在用的内嵌部署是同一个包，没有这个问题。

### 说明

- **「暂停」取的是技师停用。** 人员只有主体级的停用，没有「只在某家店暂停」。所以 `STORE_PAUSED` 的条件是：他在本店有任职，且已停用。
- **员工技师一般看不到 `STORE_PAUSED`。** 停用员工会连带停掉登录账号，他先登录不上。会看到它的是兼任技师的店主。
- **门店暂停营业时回 `NO_PERMISSION`。** 权限 SQL 把门店没在接单、主体停用和没有权限一起算作拒绝，分不开。要分开得改公共权限代码，这次不改。
- 任职改过一次，旧的那条会置为停用，不算数。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `shop-base/…/spi/personnel/PersonnelOperatorFactsPort.java` | 状态加三个值 |
| 修改 | `shop-merchant/…/port/PersonnelOperatorFactsPortImpl.java` | 没有在岗人员时，在同一个快照里再查绑定和本店任职，给出状态 |
| 修改 | `shop-merchant/…/entity/MchPersonnelStore.java` | 加状态常量 |
| 修改 | `beauty-core/…/policy/ServiceExecutionAccess.java` | 状态换成原因码；接住端口的 10403 |
| 修改 | `beauty-api/…/BeautyReasons.java`、`beauty-reasons.txt`、`ops-web/lib/beauty-reason.ts` | 五个码与词条 |

### 计划

1. 端口加状态，宿主实现给出状态。
2. 插件把状态换成原因码。
3. 登记码与词条。
4. 单元测试、连库用例、宿主加插件的真实接口用例。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1–AC5、AC8、AC9 | `OwnerTechnicianBeautyIT#everyRefusalSaysWhy`：宿主装上插件、真 MySQL，走 `GET /biz/x/beauty/service-task/mine`。五个原因各一条，没生效和已过期分开试，绑好后正常通过；`data` 里只有 `reason` |
| AC1–AC5、AC9 | `ServiceExecutionAccessTest`：每个状态对应的码；查完刚好到期；端口连不上时不会说成没权限 |
| AC6 | `ServiceTaskWorkflowIT#onlyTheAssignedTechnicianStarts`：我的任务、开工、完工都带 `ACCOUNT_NOT_LINKED`。`ServiceTaskTicketIT`：任务单列表、打印同样 |
| AC7 | 同 `everyRefusalSaysWhy`，断言 10403；原有用例的 10403 断言没改 |
| 停用后的状态 | `OwnerTechnicianLinkFlowTest`：店主的技师停用后，端口回 `SUSPENDED` |

2026-12-24 本机，MySQL 9.7.4 临时实例：

```
beauty-core  BeautyReasonsTest 5 · ServiceExecutionAccessTest 7 · MyTaskAssignmentTest 3
             ServiceTaskWorkflowIT 7 · ServiceTaskTicketIT 1 · OwnerTechnicianIT 1 · ServiceTaskStartGateIT 5   全过
shop-app     OwnerTechnicianBeautyIT 2 · OwnerTechnicianLinkFlowTest 5 · PersonnelOperatorProtocolTest 3        全过
beauty-channel  RemotePersonnelOperatorFactsPortTest 7（跳过 1）                                           全过
```

`OwnerTechnicianBeautyIT` 收到的响应：

```json
{"code":10403,"msg":"没有操作权限","data":{"reason":"NO_PERMISSION"}}
{"code":10403,"msg":"没有操作权限","data":{"reason":"ACCOUNT_NOT_LINKED"}}
{"code":10403,"msg":"没有操作权限","data":{"reason":"NOT_IN_STORE"}}
{"code":10403,"msg":"没有操作权限","data":{"reason":"ASSIGNMENT_NOT_EFFECTIVE"}}
{"code":10403,"msg":"没有操作权限","data":{"reason":"STORE_PAUSED"}}
```

**没验证到的**：

- 开工、完工、打印没有走 HTTP，只在服务层测过。
- `PersonnelOperatorFactsIT` 的断言已按新状态改好并能编译，但没跑：它的建表夹具还是旧结构，缺现在查询要的列，要单独修。
- 美业单独部署的形态、Pocket 的提示。
