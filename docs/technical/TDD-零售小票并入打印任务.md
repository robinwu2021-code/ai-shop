# TDD-零售小票并入打印任务

> 状态：后端已实现、测试通过，未合入 · 2026-12-22 · 档位 1 · 基线 v2@9ad43e80c、Pocket@531c9f00 · 分支 `claude/retail-b2-receipt-73fa6d`
> 七项口径（D1–D7）**待用户定，已按建议实现**；票面三语、多机门店按收银机路由**没有实现**，只有设计。
> 依据：[零售任务清单](零售-任务清单.md) T2.6 与 §14 第 4 项（用户 12-22 定：小票并到服务端打印任务，断网时怎么打在 TDD 里定）；节点 R12、R40；功能 H01、H02。
> 上游设计：Pocket 仓库《05-打印模块需求与设计》（12-08 已定，打印中心的模型、设备协议、容错都在那里）。本文不重写打印中心，只回答「零售小票怎么接上去」，并补它缺的四块。
> 范围：只做后端与设计，不改 Pocket。

## 需要用户定的（待用户定，已按建议实现）

| # | 事项 | 建议（本批按它做） | 不这样做的代价 |
|---|---|---|---|
| D1 | **断网时小票怎么打** | 收银端保留本机打印通道作兜底：付清后 5 秒内领不到服务端任务就本机打，联网后回报；服务端把那张任务记为「本机已打」并结束，不会再出一张。见 §2.5 | 断网即出不了小票，是营业事故 |
| D2 | **多台收银机的门店，小票打到哪台** | 现在订单上没有收银机号，服务端分不出是哪台机收的款。本批只保证「一店一台小票机」正确；多机门店要等建单带上设备号（要在门店交易库加一列，建议 `V10`，本批**没有做**）。在那之前多机门店停在切换第一步（本机出纸、服务端留记录）。见 §2.4 | 多机门店切到服务端出纸会打到别的机器上 |
| D3 | **退款小票一次退款出几张、原因栏放什么** | 每落帐一笔出一张（跟退款事件一一对应）。一次退款退到两种付款方式上会出两张。合成一张要等按商品退（T2.3）的退款单模型定下来。店员填的退款原因现在不落库（只传给支付侧），票上的原因栏先放落帐类别（退款 / 撤销）；要印店员填的原因，得让退款落帐把原因带进流水或事件，那是结算链的改动，本批没有碰 | 现在柜台不能混合收款，实际都是一张；原因栏暂时不是店员写的那句话 |
| D4 | **票面语言** | 跟门店走，不跟收银员的 App 语言：门店设「小票语言」，默认按市场（台湾繁体、大陆简体、其余英文）。本批**只写设计，没有实现**：服务端出的销售小票、退款小票现在只有简体，本批新加的退款小票事实里也有中文字面量（「整单退款」「部分退款」「笔」）。见 §2.2 | 台湾门店切到服务端出纸前必须先做，否则票面是简体 |
| D5 | **要不要为本机兜底打印加一张回报表** | 不加。回报记在打印域已有的投递记录上（`prn_attempt`）。代价：这张单没有服务端任务时（门店没配路由、离线收的单）回报只回 `NO_JOB`，服务端不留痕。离线收款打开（T3.1）之前要回来定 | 加表要先过新表确认 |
| D7 | **谁能看、能补打退款小票** | 现在只有带售后权限的人看得到退款小票。改成：能在收银台退款的人（现金退款 `mch:pay:cash:refund` 或原路退款 `mch:pay:refund`）也看得到、能补打。没有新权限码，只是放宽了打印侧的可见范围；售后退款的小票也随之对这些人可见 | 收银员退完款却补打不了退款小票 |
| D6 | **小票事实表与打印任务要不要合成一处** | 不合。事实归交易库、跟业务同一事务冻结；任务归打印库。两边用事实号相连，一份事实只有一个打印请求。见 §2.6 | 合表会让交易事务跨到打印库 |

## §0 对账一 · 需求 → 设计

需求没有成文的 PRD，按任务书与 T2.6 写成 AC：

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | 门店零售单付清后，服务端自动生成一条销售小票的打印请求与任务；事件重放不多出 | 现有链路（`recordCashierReceipt` → `ORDER_PRINT_FACT_READY` → `PrintFacade.onFact`，唯一键 `uk_prn_request_trigger`）；本批补测试守住 |
| AC2 | 门店订单退款每落帐一笔，生成一份退款小票事实并自动建任务；重放不多出 | 新增 `StoreRefundReceiptConsumer`（订阅 `STORE_ORDER_REFUNDED`）→ `BusinessPrintFactService.recordStoreRefund` |
| AC3 | 收银端按单号查这张单的小票：每份事实的请求状态、任务、补打链 | 新增 `GET /biz/print/ticket/list` |
| AC4 | 收银端按单号补打：生成补打任务，记原因、发起人、原任务 | 新增 `POST /biz/print/ticket/reprint`（复用 `PrintReprintService`） |
| AC5 | 自动没出时收银端可以显式要一张；同一份事实不会有第二个初打 | 新增 `POST /biz/print/ticket/print`（复用 `PrintFacade.submit`） |
| AC6 | 本机兜底打印可回报：任务还没送出 → 记为本机已打并结束；已出纸 → 只留一条重复出纸记录；同一回报重放不重复 | 新增 `POST /biz/print/ticket/local/report`；证据级别加 `LOCAL_FALLBACK` |
| AC7 | 发票证明联、设备拉取与回执的现有行为不变 | 不改 `DefaultPrintFacade`、设备协议、发票来源；现有测试照跑 |

## §1 现状与影响面

读代码得到的现状，和任务书写的有出入，先更正：

**服务端「付清 → 小票任务」这条链已经通了，不是只给发票证明联用。** 12-08 的打印 G1 已经做完：`StoreOrderSettlementServiceImpl` 付清时冻结 `CASHIER_RECEIPT` 事实并发事件，`PrintFactReadyConsumer` 交给打印中心，按门店的场景策略、路由、模板生成请求、批次、任务。`PaymentInvoicePrintEndToEndTest` 第 3 步就是这条链。它现在在线上不出纸，是因为三件事没到位：`shop.print.enabled` 没开、门店没配策略与路由、Pocket 没接设备协议。

| 项 | 现状 |
|---|---|
| 服务端模型 | 事实 `biz_print_fact`（交易库）→ 请求 `prn_request` → 批次 `prn_batch` → 任务 `prn_job` → 投递记录 `prn_attempt`（打印库 `n_service`）。打印机 `prn_printer`、代理 `prn_agent`、路由 `prn_route_catalog`、策略 `prn_scene_policy`、模板 `prn_template_catalog` |
| 小票内容 | 服务端：事实快照 → 模板 → 排好版的页面，冻结在任务上（`layout_snapshot`）；设备领到的是排好的版面，不自己排 |
| 设备拉取 | `/device/print/v1`：配对、开会话、心跳、领任务、回报结果。桌面代理在用，Pocket 没接 |
| 补打 | `PrintReprintService`：按任务号补打（记原因、原任务、根任务）、加印。只能按任务号，收银员手里只有订单号 |
| 发票证明联 | 发票域冻结事实 → 打印中心建任务并归档 PDF；Pocket 取 PDF 在本机转点阵打印，印完不回报 |
| 退款小票 | 售后退款（`RefundResultServiceImpl`、`AfterSaleServiceImpl`）记 `REFUND_RECEIPT` 事实；**柜台用的统一退款（`/biz/store-orders/refunds`）不记** |
| 交班条、日结条 | 场景 `HANDOVER`、`DAY_END` 在场景目录里，来源类型 `SHIFT_REPORT`、`DAY_REPORT` 没有实现 |
| Pocket | 销售小票、退款单、补印、交班报表、日结单、签购单全在本机排版、本机直连打印；打印队列只在内存，重启即清；没有任何打印结果回报服务端；票面文字写死繁体；补印没有次数、原因、补印人记录 |
| 订单上的设备 | 在线建的门店订单不带设备号（只有离线补传的带）；只有操作员号 `operator_no` |
| 离线收款 | Pocket 编译期常量关着；离线补传的单服务端不记小票事实 |

影响面：打印域（`print-api`、`print-core`、`print-web`）新增一个服务与一个入口类；交易域的打印事实包（`trade.order.printing`）加一个方法与一个只读 Mapper；`shop-gateway` 的打印桥接加一个事件消费者。不改结算链、不改 `DefaultPrintFacade`、不改设备协议。

## §2 方案

### 2.1 哪些票并进来

| 票 | 场景 | 来源 | 本批 |
|---|---|---|---|
| 销售小票 | `CASHIER_RECEIPT` | 门店订单付清（已有） | 补测试 |
| 退款小票 | `REFUND_RECEIPT` | 门店订单退款落帐（新） | 实现 |
| 补打 | 原场景，任务类型 `REPRINT` | 收银端按单号发起 | 实现 |
| 交班条 | `HANDOVER` | 班次交班确认 | 只留接口，见下 |
| 日结条 | `DAY_END` | 日结确认 | 只留接口，见下 |
| 刷卡签购单 | — | 刷卡成功 | 不并：是终端与卡组织的凭证，留在本机 |
| 价签 | — | 手动 | 不并：不是交易凭证，另排 |
| 钱箱 | — | 现金付清、手动 | 不并：现在随小票字节弹出；服务端出纸后由设备在打完现金小票时自己弹（版面不带设备指令） |

**给班次会话留的接口**：交班、日结确认的那个事务里，往交易库 `biz_print_fact` 写一份事实（`scene=HANDOVER` 或 `DAY_END`，`source_no` 用班次号或营业日，必填字段见场景目录 `report.shift-snapshot`），并发 `BUSINESS_PRINT_FACT_READY`；再实现一个 `PrintSourceFactsPort`（来源类型 `SHIFT_REPORT`、`DAY_REPORT`）。做完这两件，自动出票、`/biz/print/ticket/*` 的查询与补打、本机兜底回报都直接可用，打印域不用再改。

### 2.2 小票内容由谁生成

**服务端按模板出，设备只出纸。** 这是打印中心已有的做法：事实快照经模板编译、排版，页面冻结在任务上，补打用同一份，不按当前数据重算。设备领到排好的版面，按自己的打印机转成点阵或指令。这样换机、多机、补打的票面一致，也是并到服务端的意义所在。

断网兜底时（§2.5）票面由 Pocket 本机模板出，和服务端版面会有出入，票上不标「补印」；这张票在服务端的记录上标明是本机兜底。

**三语（只有设计，本批没有实现）**：现在服务端模板只有简体一套，下面三条都还没做。

- 票面语言是门店的属性：门店设置「小票语言」，取值简体、繁体、英文，默认按门店市场。不跟收银员的 App 语言，同一家店的票不能因为换了个人就换语言。
- 生成任务时解析一次，冻结在任务上；补打沿用。
- 模板按语言出变体；事实快照里只放代码（付款方式 `CASH`、单位代码），文字由模板按语言给。现在事实里写死的中文（「现金」「件」「退运费」）要改成代码，属于后续任务。

**台湾发票信息**：小票上不带发票号码、随机码和二维码。发票在付清事件之后才开立，小票事实冻结时还没有号码；发票信息由证明联（`INVOICE_PROOF`）和交易明细（`INVOICE_DETAIL`）这两张独立的票承载，它们已经走打印任务，同一路由可以指到同一台机，顺序在小票之后。

### 2.3 触发

- **自动**：付清、退款落帐时业务冻结事实并发事件，打印中心据此建请求。门店开了该场景的自动打印且配了路由，就建任务；没开则请求记为跳过，可手动要。
- **不重复**：一份事实只有一个请求（`uk_prn_request_trigger`），一个请求只有一个初打批次（`uk_prn_batch_generation`）。事件重放、对账补单、收银端再点一次，都落回同一个请求。
- **显式请求**（`POST /biz/print/ticket/print`）：只在自动没出的时候有用——事件还没到、策略没开被跳过。已经有初打的，原样返回，不会多一张。
- **补打**（`POST /biz/print/ticket/reprint`）：每次生成一张补打任务，记原因（必填）、发起人、原任务与根任务，票面带「补打副本」。原任务结果未明时不能从这个接口补打（有重复出纸风险，走打印中心的处置入口）。

退款小票的事实：订阅 `STORE_ORDER_REFUNDED`（每个退款号一次），在交易事务里读这笔退款的流水（`ord_payment` 的退款行：金额、付款方式、被退的收款行；用新增的只读查询 `StoreRefundReceiptMapper`）冻结一份，事实身份是退款号，重放返回已有的那份。没有改结算链，只是多了一个事件消费者。按金额退没有商品行，票上列一行「整单退款」或「部分退款」；按商品退落地后（T2.3）再换成商品行。整单现金退款（旧入口）不写退款行，事件里的退款号就是原现金收款的记录号，这时取原收款行。流水行找不到时事实照记但标为不可打印（`print.sourceRefundEvidenceMissing`），不会印出一张残缺的票。

### 2.4 路由：一台收银机对哪台打印机

- 打印机、路由都在打印域（`prn_printer`、`prn_route_catalog`），不进行业库的门店设备表（12-08 已定：打印代理归打印域自己登记）。
- 谁来配：店主或店长，在商户端的打印设置里（权限 `biz:print:device`、`biz:print:config`）。Pocket 的 K06「哪种票走哪台」改成读写服务端路由，本机只留缓存。
- 一台 Pocket 在打印域里是一个安卓代理（`prn_agent`），它的内置打印机和它连的蓝牙、网口机是挂在它名下的打印机。
- **一店一台小票机**：`CASHIER_RECEIPT`、`REFUND_RECEIPT` 各一条默认规则指到这台机。本批已经可用。
- **多台收银机**：票要打在收款的那台机上，路由规则要能按收银机匹配，而事实里现在没有收银机号——在线建单不带设备号。要补的是：建单请求带 `X-Device-Id`（Pocket 已有这个头，现在只在三处用），记到门店订单上（门店交易库加一列，建议迁移 `V10`），冻结事实时带上，路由条件加「收银机」。这要改建单入口，和算价会话在改同一批文件，**本批没有做**。在那之前多机门店不要切到服务端出纸（见 §2.8 第 2 步）。

### 2.5 断网

离线收款现在关着，所以收款一定联网；会遇到的断网是「付清了，但收银机领不到打印任务」——网刚好断了、服务端打印这一段出了问题、门店没配路由。离线收款以后打开，还会有「整笔单都在本机」的情况。

**方案：本机通道留着做兜底，服务端任务是正本。**

1. 付清后 Pocket 等服务端任务，最多 5 秒。领到就按服务端版面打。
2. 5 秒内领不到（或本来就断网）：用本机模板打，本机记下这次打印（单号、场景、时间、打印机、原因、一个本机生成的键）。这个记录要落盘——现在 Pocket 的打印队列只在内存，要借离线同步的那套队列（`pos_sync.db`）。
3. 联网后回报 `POST /biz/print/ticket/local/report`。服务端按单号和场景找到那张任务：

| 服务端任务当时的状态 | 服务端怎么记 | 回给 Pocket |
|---|---|---|
| 还没送出（待投递、等重试、已过期） | 任务结束，记为已打印，证据级别 `LOCAL_FALLBACK`；加一条投递记录，写明哪台设备、何时、为什么走了本机 | `RECORDED` |
| 已经结束（打完、失败、已取消） | 任务不动；加一条投递记录，里面记着回报时任务的状态——是「已打完」就说明两边都出了纸 | `TRACE_ONLY` |
| 正在送（已交给某台打印机，结果没回来） | 任务请求取消（还没出纸的会停下）；加一条投递记录 | `IN_FLIGHT` |
| 没有任务（门店没配路由、策略没开、这张单没有小票事实） | 不记 | `NO_JOB` |
| 同一个键回报过 | 不记 | `REPLAYED` |

4. Pocket 接了设备协议之后，回网第一件事是先回报、再领任务，这样本机打过的单不会再出一张。

**两边怎么对上**：对账的键是「单号 + 场景」。服务端这一侧，一份事实只有一个请求、一个初打任务，这张任务最终只有一种结局：服务端出纸，或者本机兜底（`result_evidence=LOCAL_FALLBACK`）。本机每打一次在投递记录里有一行（键是设备号加本机键的摘要，重放不重复）。查一张单的小票（`GET /biz/print/ticket/list`）能看到它是哪种结局。

**断网时补打**：本机照打，回报时带 `kind=REPRINT` 和原因；服务端先生成一张补打任务，再按上表记成本机已打。这样补打次数、原因、谁打的，联网后都在服务端。

**没覆盖的**：

- 没有服务端任务时回报不留痕（D5）。门店切到第 2 步之前必须配好策略与路由，这个前提成立时不会出现。
- 离线收的单没有小票事实，所以也没有任务。离线收款打开（T3.1）之前要补：离线单补传时冻结事实，并且不自动建任务（票已经在本机打过了），只接受回报。本批不做。
- 回报之前换了设备或清了数据，本机记录就没了，服务端那张任务会留在「待投递」直到过期。任务过期不会自己出纸。

### 2.6 小票事实与打印任务的关系

不合成一处，各管各的：

| | 小票事实 `biz_print_fact` | 打印请求、任务 `prn_*` |
|---|---|---|
| 在哪个库 | 门店交易库 | 服务库（打印） |
| 谁写 | 交易，在付清、退款的那个事务里 | 打印中心，事务外异步 |
| 记什么 | 这张凭证当时的内容，不可变 | 该不该打、打到哪、长什么样、送没送到、补打了几次 |
| 没开打印时 | 照样记 | 请求记为跳过，或没有 |

连接：`prn_request.biz_no` = `biz_print_fact.print_fact_no`，一份事实只有一个请求。合到一处会让交易事务写打印库，打印故障就会拖住收款，和「打印失败不回滚业务」冲突。

### 2.7 契约变更

**端点（新增 4 个，都在 `/biz/print/ticket` 下；准入沿用 `/biz/print/.+` 那条，不用另登记）**

| 方法与路径 | 权限 | 入参 | 说明 |
|---|---|---|---|
| `GET /biz/print/ticket/list` | `biz:print:read` | `sourceNo`（门店订单号；班次接入后也可以是班次号）、`scene`（可空） | 这张单的每份小票：事实号、场景、请求状态、受阻原因、任务列表 |
| `POST /biz/print/ticket/print` | `biz:print:submit` | `sourceNo`、`scene`、`factNo`（可空） | 自动没出时要一张；已有初打则原样返回 |
| `POST /biz/print/ticket/reprint` | `biz:print:reprint` | `sourceNo`、`scene`、`factNo`（可空）、`reason`、`printerNo`（可空） | 补打 |
| `POST /biz/print/ticket/local/report` | `biz:print:submit` | `sourceNo`、`scene`、`factNo`（可空）、`localKey`、`deviceId`、`kind`、`reason`、`printedAt`、`printerName`（可空）、`reprintReason`（补打时必填） | 本机兜底打印回报 |

`factNo` 只在一张单同一场景有多份事实时要传（一张单退了几次款）；不传而有多份时报 `print.ticketAmbiguous`。门店号取 `X-Store-No`。

返回的任务字段：`jobNo`、`jobKind`（`INITIAL` / `REPRINT` / `EXTRA`）、`status`、`printerNo`、`rootJobNo`、`parentJobNo`、`reprintReason`、`requestedBy`、`resultEvidence`、`createdAt`、`confirmedAt`。

**取值**

| 取值域 | 新增 |
|---|---|
| 证据级别 `PrintEvidenceLevel`（`prn_job.result_evidence`、`prn_attempt.evidence_level`） | `LOCAL_FALLBACK` 本机兜底，收银机自报 |
| 投递记录来源 `prn_attempt.source_type` | `LOCAL` 收银机本机打印回报 |
| 本机打印原因（新枚举 `LocalPrintReason`） | `OFFLINE` 断网、`CLAIM_TIMEOUT` 等任务超时、`NO_JOB` 服务端没有任务、`PRINTER_FAULT` 服务端指的那台机坏了 |
| 回报结果（新枚举 `LocalPrintOutcome`） | `RECORDED`、`TRACE_ONLY`、`IN_FLIGHT`、`NO_JOB`、`REPLAYED` |

**库表**：没有新表、新列，没有迁移。两个新取值写进已有的列（都是 `varchar`，长度够）；设计库表的列注释要补这两个取值，随 T7.4 一起补。

**错误码**：`print.ticketNotFound`（这张单这个场景没有小票事实，404）、`print.ticketAmbiguous`（422）、`print.ticketNoJob`（要补打但还没有打过，422）、`print.localReportInvalid`（回报的类型不是初打或带原因的补打，422）。打印域的错误码不走 i18n 词条。

**权限码、配置项、i18n 词条**：不动。打印侧的数据范围 `SOURCE_REFUND_READ` 原来只给有售后权限的人，现在有现金退款或原路退款权限的人也有（D7）。

### 2.8 给 Pocket 的对接说明与切换步骤

服务端先上，Pocket 后改。每一步都能单独停住。

| 步 | 做什么 | 出纸在哪 | 服务端记录 |
|---|---|---|---|
| 0 | 现在 | 本机 | 只有事实 |
| 1 | **记录并轨**。门店在打印域登记小票机、配 `CASHIER_RECEIPT` 与 `REFUND_RECEIPT` 的路由和策略；Pocket 照旧本机打，每打一次（含补印）回报 `local/report`。Pocket 的本机打印记录落盘 | 本机 | 每张单有任务，结局是本机兜底；补打有次数、原因、人 |
| 2 | **出纸并轨**。Pocket 接设备协议（配对、开会话、心跳、领任务、回报），按服务端版面出纸；本机模板降为兜底（§2.5）。只开给一店一台小票机的门店 | 服务端任务，断网时本机 | 完整 |
| 3 | 多机门店：等建单带设备号、路由能按收银机匹配之后再开 | 同上 | 完整 |
| 4 | 交班条、日结条：班次上服务端后按 §2.1 接入 | 同上 | 完整 |

Pocket 要改的（在 Pocket 仓库另立任务）：

1. 打印记录落盘，键 `<场景>:<单号>[:<序号>]`，借离线同步队列补传；补传任务用独立的单据键，别让它挡住日结。
2. 第 1 步：每次本机打印后调 `POST /biz/print/ticket/local/report`。初打 `kind=INITIAL`，补印 `kind=REPRINT` 并带原因——补印现在没有原因输入，要加。
3. H11、H12 的补印：联网时改调 `POST /biz/print/ticket/reprint`；订单详情里的打印状态读 `GET /biz/print/ticket/list`。
4. 第 2 步：实现 `/device/print/v1` 的安卓代理；把服务端版面转成 ESC/POS 或点阵；打完现金小票自己弹钱箱。
5. H10、H16 手动再印一张，现在不带「補印」也没有记录，改成走补打。
6. 带上 `Idempotency-Key` 不是必须的：`print`、`local/report` 靠事实与本机键去重；`reprint` 每调一次就是一张，前端要防连点。

上线前提：`shop.print.enabled=true`；`n_service` 的打印表按设计建好（Pocket《05-附》的 M7，还没做，要单独批准）。

### 2.9 模块设计

| 模块 | 文件 | 改动 |
|---|---|---|
| `print-api` | `PrintTicketService`（新）、`dto/PrintTicketDtos`（新）、`LocalPrintReason`（新）、`LocalPrintOutcome`（新） | 接口与数据结构 |
| `print-api` | `PrintEvidenceLevel` | 加 `LOCAL_FALLBACK` |
| `print-core` | `printing/center/service/impl/PrintTicketServiceImpl`（新） | 查询、显式请求、补打、本机回报 |
| `print-web` | `portal/biz/BizPrintTicketController`（新） | 4 个端点 |
| `shop-core` | `trade/order/printing/BusinessPrintFactService`、`…/impl/BusinessPrintFactServiceImpl` | 加 `recordStoreRefund` |
| `shop-core` | `trade/order/mapper/StoreRefundReceiptMapper`（新） | 只读：`ord_payment` 上的退款行与被退的收款行。放在已被扫描的交易 SQL Mapper 包里，不改任何 Mapper 登记（`ord_payment` 的实体 Mapper 没有登记成 Bean，不能直接注入） |
| `shop-core`（测试） | `BusinessPrintFactServiceTest` | 构造参数跟着加两个 Mapper |
| `shop-gateway` | `printbridge/StoreRefundReceiptConsumer`（新） | 订阅 `STORE_ORDER_REFUNDED` |
| `shop-gateway` | `printbridge/PrintActorFactory` | 退款小票可见范围放宽（D7） |
| `shop-app`（测试） | `scenario/RetailTicketPrintFlowTest`（新） | AC1–AC6 |
| 生成物 | 接口清单、端点到表、文档索引 | 重出 |

不改：`StoreOrderSettlementServiceImpl`、`StoreOrderRefundServiceImpl`、`DefaultPrintFacade`、`PrintAgentProtocolServiceImpl`、`DevicePrintController`、发票来源端口。

## §5 对账三 · 实现 → 需求（测试）

2026-12-22 在分支 `claude/retail-b2-receipt-73fa6d`（已合入 v2@9ad43e80c）上跑，H2 测试库，`mvn -o -pl shop-app,print/print-agent -am test -Dtest=…`。

| AC | 测试方法（`RetailTicketPrintFlowTest`，6 条全过） | 结果 |
|---|---|---|
| AC1 | `paidSaleGetsExactlyOneReceiptJob`：事件重投后仍是 1 份事实、1 个请求、1 张任务；跑两轮打印只出纸一次 | 过 |
| AC2 | `refundGetsItsOwnReceiptJobOnce`：退款事件重投仍是 1 份事实 1 张任务；再退一笔得第二张；销售小票不受影响 | 过 |
| AC3 | 上面各条都用 `GET /biz/print/ticket/list` 断言；一张单退两次后列出 3 份小票 | 过 |
| AC4 | `reprintCreatesATraceableJob`：补打任务带原任务、根任务、原因、发起人；同一幂等键重放不多出 | 过 |
| AC5 | `explicitPrintNeverAddsASecondInitial`：连要两次是同一张任务；这张单没有的票不会凭空建 | 过 |
| AC6 | `localFallbackReportClosesThePendingJob`（`RECORDED`、之后服务端不出纸、重放 `REPLAYED`、无单 `NO_JOB`）、`localReportAfterServerPrintOnlyLeavesATrace`（`TRACE_ONLY`、服务端结果不被改写、断网补打联网后补出任务并记为本机已打） | 过 |
| AC7 | 见下表 | 过 |

回归（都没有红）：

| 范围 | 测试类 | 条数 |
|---|---|---|
| 发票证明联端到端 | `PaymentInvoicePrintEndToEndTest` | 2 条：1 过，1 跳过（发票开立与折让那条只在 `SHOP_TEST_DB=mysql` 时跑，H2 下走到收银小票为止） |
| 订单打印流程 | `PrintOrderSoftwareFlowTest` | 5 过 |
| 设备拉取与回执 | `AgentDurabilityTest` 9、`PrintDatabaseAcceptanceTest` 17 | 26 过 |
| 打印域其余单测与验收 | `print-core` 6 个类 17 条、`print-channel` 其余 4 个类 47 条 | 64 过 |
| 打印桥接与装配 | `PrintEnabledAssemblyTest` 3、`PrintNotifyBridgeTest` 7、`BusinessPrintReceiptConsumerTest` 2、`PrintActorFactoryScopeTest` 4、`PrintFactBrokerTest` 2、`PrintNotifyOutboxRegistrationTest` 1 | 19 过 |
| 交易侧打印事实 | `BusinessPrintFactServiceTest` 9、`OrderPrintFactRecorderTest` 4 | 13 过 |
| 只在 MySQL 上跑的 | `PrintSnapshotJsonMysqlTest` 1、`PrintApplicationMigrationAcceptanceTest` 2 | 3 跳过 |
| 架构 | `ArchitectureTest` | 35 条：32 过，1 跳过，2 红——`implsMustLiveInDedicatedPackage`、`serviceMustBeInterface`，都是存量，违反的类不是本批的 |

闸门：`node scripts/check-generated-docs.mjs --check`（29 个生成器的产物都是最新的）、`python3 scripts/check-no-id-paths.py --check`（865 条都在基线里，没有新增带编号的路径）。

**没有验证的**：

- 退款落帐到退款小票这一段的衔接没有用真实的落帐服务跑通。落帐服务的 SQL 是 MySQL 写法（`UPDATE … JOIN`），H2 测试库跑不了；测试用落帐那条写入语句写出退款行、再发同一个事件来接着测。本机没有 MySQL 测试容器（没有 docker），没在 MySQL 上跑。
- 终端刷卡退款、收款码原路退的退款行只读了代码，没有测试覆盖（测试只测了现金）。
- 没有真机、没有 Pocket 联调；`shop.print.enabled` 线上没开，线上没有验证。
- 其余架构测试类（表名、Mapper 冒烟、功能点对齐等）这次顺带跑了 9 个类，有 9 条红，报出的文件都不是本批改的，和会话五记下的存量是同一批；没有在 v2 上重跑对照逐条数。

## §6 对账二 · 设计 → 实现

| 设计（§） | 实现 | 提交 |
|---|---|---|
| 2.3 自动、不重复 | 沿用现有链路，没有改代码；`RetailTicketPrintFlowTest` 守住 | `b50848225` |
| 2.3 显式请求 | `PrintTicketServiceImpl.print` → `PrintFacade.submit(EXISTING_FACT)` | `b50848225` |
| 2.3 补打 | `PrintTicketServiceImpl.reprint` → `PrintReprintService.reprint` | `b50848225` |
| 2.3 退款小票事实 | `StoreRefundReceiptConsumer` → `BusinessPrintFactServiceImpl.recordStoreRefund`，读流水用 `StoreRefundReceiptMapper` | `b50848225`、`d33862507` |
| 2.5 本机兜底回报 | `PrintTicketServiceImpl.reportLocalPrint`；`PrintEvidenceLevel.LOCAL_FALLBACK`、`LocalPrintReason`、`LocalPrintOutcome` | `b50848225` |
| 2.7 四个端点 | `BizPrintTicketController` | `b50848225` |
| 2.7 退款小票可见范围（D7） | `PrintActorFactory.merchant` | `b50848225` |
| 2.2 三语、2.4 多机路由 | **没有实现** | — |
| 2.1 交班条、日结条 | **没有实现**，只留了接入办法 | — |
| 生成物 | 接口清单、端点到表、网关接口清单、分层清单、权限矩阵、旧库调用清单、词汇表、文档索引 | `26f9dc3fb` |

和初稿不一样的地方：回报结果 `DUPLICATE_OUTPUT` 改成 `TRACE_ONLY`（任务已结束的都只留痕，是不是重复出纸看留痕里记的任务状态）；退款流水的读法从「新 Mapper → 实体 Mapper → 新的只读查询」改了两次，最后落在 `StoreRefundReceiptMapper`；没有服务端事实时回报回 `NO_JOB` 而不是报错。

## 不做

- Pocket 的任何改动。
- 多机门店按收银机路由（建单带设备号，门店交易库 `V10`）。
- 票面三语。
- 交班条、日结条的事实与来源端口（班次会话做）。
- 离线单的小票事实。
- 签购单、价签、钱箱并入。
- 运营端 `/printing` 的任务列表、详情、重打页面（H01、H02 的运营列）。
