# TDD-本地代理连续打印

状态：已实现（分支 `claude/food-job-store-a82655`，未合入 v2；没有在 Windows 和真打印机上验过）
关联需求：[餐饮-上线开关清单](./餐饮-上线开关清单.md) §3「放开打印机」；协议 [打印中心-API设计](./design/打印中心-API设计.md) D04、D06
创建：2026-12-24 · 最后更新：2026-12-24

门店 Windows 代理打完一张后，打印机一直被占着，第二张领不到。用户 2026-12-24 定：放开本地代理。
本篇把放开的条件从「确认出纸」改成「本机系统队列已收下整张票」。

## 验收标准

- AC1：Given 同一台打印机排着两张票 When 代理报第一张已进系统队列 Then 当场放开打印机，第二张马上领得到，不等定时任务。
- AC2：Given AC1 的第一张 Then 任务是 `COMPLETED`，凭证记 `QUEUE_ACCEPTED`，不冒充设备或服务商确认。
- AC3：Given 只打出一部分、或结果不明 Then 仍不放开、不自动重打。
- AC4：Given 代理随后又报一次「结果不明」 Then 不改已完成的票，不动下一张占着的打印机。
- AC5：Given 一台打印机卡住 Then 同一代理的其他打印机照常领票。
- AC6：Given 排着多张 Then 代理一轮打完，每张只打一次。
- AC7：Given 网关用 HTTP 转来代理请求 Then 只有来源是配置里的可信网关、且它写的 `X-Forwarded-Proto` 是 `https` 才收；没配置时和以前一样全拒。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | `PrintAgentProtocolServiceImpl#reportResult` 收到回执当场处理；失败的由 `print-lifecycle` 补 |
| AC2 | `PrintEvidenceLevel.QUEUE_ACCEPTED`；`PrintStatePolicy#decide` |
| AC3、AC4 | `PrintStatePolicy#decide` 原有规则（部分出纸优先判、终态不改） |
| AC5、AC6 | `AgentExecutionLoop#drain`；`SqliteLocalDispatchStore` |
| AC7 | `PrintAgentAuthenticationFilter#https` |

**孤立项**：没有。

## §1 现状与影响面

代理用 Java 打印服务，只能知道系统队列收没收下，之后查什么都是「结果不明」（`JavaPrintServiceExecutor#query`）。原来的规则要确认出纸才放开，所以每台只能打一张，而且每张都告警。

| 影响到 | 怎么变 |
|---|---|
| 任务状态、批次、补打 | 收下即完成，批次能了结，可以补打和加印 |
| 告警 | 「正在提交」不再算结果不明，正常打印不再告警 |
| Pocket 小票 | `printedByServer` 对新凭证为真，不会再在收银机上重印。不用改 |
| 飞鹅云打印、人工确认、收银机兜底 | 不变 |

**代价**：缺纸、卡纸时系统仍显示已完成，票留在 Windows 队列里，装纸后会接着打。发现靠店员看打印机。要真正确认出纸，得换能回读状态的打印通道，不在本篇。

## §2 方案

### 契约变更

- 对外 JSON：`resultEvidence` 多一个取值 `QUEUE_ACCEPTED`。列宽 24，够用，不改库。
- 设备协议字段不变。代理仍只能报 `evidenceLevel=NONE`，凭证级别由服务端定。**`ACCEPTED` 的含义固定为「整张票已交给本机队列」**，以后别的代理（如 Pocket）也照此。
- 新配置 `shop.print.agent.trusted-proxies`（`SHOP_PRINT_AGENT_TRUSTED_PROXIES`），默认空。只管 `/device/print/`。**不开全局 `forward-headers`**：那会改变全站看到的来源和协议，牵动支付。仓库里取客户端 IP 的 `ClientMeta` 信任整个内网、写死在代码里，没有可复用的配置，用在这里也太宽。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `print-api` `PrintEvidenceLevel` | 加 `QUEUE_ACCEPTED` |
| 修改 | `print-web` `PrintAgentAuthenticationFilter`；`shop-app` `PrintSecurityConfiguration` | 认可信网关写的协议头 |
| 修改 | `print-core` `PrintStatePolicy` | 收下即完成并放开；`RECEIVED`、`SUBMITTING` 只是进度 |
| 修改 | `print-core` `PrintAgentProtocolServiceImpl` | 定凭证级别；当场处理回执 |
| 修改 | `print-core` `PrintReceiptServiceImpl` | 完成的投递记 `PRINTED`，维护任务不再反复查它 |
| 修改 | `print-core` `PrnAttempt`、`PrnJob` | 字段注释 |
| 修改 | `print-agent` `AgentExecutionLoop` | 逐台领票；领到就打、回报、再领，直到领空或 20 秒；见过的票不再打 |
| 修改 | `print-agent` `SqliteLocalDispatchStore` | 已进队列的算了结；只有刚收到的票能提交 |

旧版代理不升级也能连续打，但每 15 秒最多一张，而且一台卡住会挡住别台。

## §5 对账三 · 实现 → 需求

| AC | 测试 | 结果 |
|---|---|---|
| AC1、AC2、AC4 | `PrintDatabaseAcceptanceTest#agentEnrollmentSessionFenceAndClaimAreDurable` | H2 与 MySQL 9.7 都过。整类 17 条在 H2 全过；MySQL 上另有 2 条旧测试不过，是断言拿 `true` 比 MySQL 返回的 `1`，与本篇无关 |
| AC2、AC3 | `PrintStatePolicyTest#agentQueueAcceptanceCompletesAndReleasesThePrinter`、`#uncertainOrPartialOutputNeverAutomaticallyRetries` | 8 条全过 |
| 正常打印不告警 | `PrintStatePolicyTest#submittingIsProgressNotAnUnknownResult` | 同上 |
| AC5、AC6 | `AgentDurabilityTest#oneTickPrintsTheWholeQueueOnceAndAStuckPrinterDoesNotBlockTheOthers` | 10 条全过 |
| AC7 | `PrintAgentHttpsTest`；`PrintEnabledAssemblyTest#configuredGatewayMayReportHttps`（配置真的接上） | 5 条、4 条全过（H2） |

零售小票流程 `RetailTicketPrintFlowTest` 6 条全过（H2）。

没验：Windows 上的安装、驱动、真打印机。代理空闲时每 15 秒问一次，第一张票最多等 15 秒，本次没改。
