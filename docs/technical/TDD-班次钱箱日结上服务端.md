# TDD-班次钱箱日结上服务端

状态：已实现（后端；分支 `claude/retail-b2-shift-d2d576`，已合入本地 v2@9ad43e80c 的内容，本分支未推送、未合回 v2；下面十项口径待用户定）
关联需求：`docs/technical/零售-任务清单.md` T2.4、T3.1、§14 第 3、5 项；功能 RTL-I01–I06；节点 R20、R70–R72、R97；评审 D4
创建：2026-12-22 · 最后更新：2026-12-22

班次、钱箱、日结现在只存在收银机本机（Pocket 的 DataStore），换机即丢、多台机各算各的。用户 12-22 定：上服务端，表建在门店交易库。本篇只做后端和设计，不改 Pocket，不改设计库表文件（`docs/technical/design/schema/`，要改的内容列在 §2.8）。

## 需要用户定的（按建议先做了）

十项都是**待用户定，已按建议实现**。用户改了哪一项，按「另一种做法」那一列返工。

| # | 事项 | 建议（已按此实现） | 另一种做法 |
|---|---|---|---|
| 1 | 班次按人还是按机 | 一个班次 = 一位收银员在一台收银机上的一段当班。一台机同时只有一个未交的班，一位收银员在一家店同时只有一个未交的班 | 只按机（Pocket 现状）：换人登录沿用上一个人的班，钱算不到人头上 |
| 2 | 换人不交班 | 不允许。第二个人在同一台机上开班会被拒，要先交班，或由有「看别人的班次」权限的人代交 | 允许多人共用一班，差异不追到人 |
| 3 | 现金怎么归班 | 按「收银员 + 实收时间落在当班时间内」归，交班时把班次号写到收款记录上。收款链一行不改 | 收款时由收款链直接写班次号（更准，能覆盖店长在别人机上退现金；要等收款链空出来，见 §2.4） |
| 4 | 代交别人的班用哪个权限码 | 不新增码，用现有 `pos:shift:others`（现名「看别人的班次」，店长默认有） | 新增一个「代交班」码，看和交分开授权 |
| 5 | 交班是否必须清点 | 必须给实点金额（Pocket 现在可以不点就交） | 允许不点，差异记空 |
| 6 | 日结后当天还能不能开班 | 不能，回「今天已日结」。收款、退款服务端不拦（线上订单、扫码付不该被日结卡住），这段时间的现金在下一次日结里列为「不属于任何班次的现金」 | 顺延到下一个营业日；或提供撤销日结 |
| 7 | 开班是否强制 | 服务端不强制（不改收款链）。建议 Pocket 切换后把开班改成收现金的前置 | 服务端在收现金时拦没开班的人 |
| 8 | 营业日切点 | 零售按门店时区的自然日（0 点切日）。门店已有餐饮开出的营业日行时直接沿用它的起止 | 给零售也配切日时间 |
| 9 | 接口里的金额字段名 | 沿用现有商户接口的 `…Minor`（Pocket 全部接口都是这个写法）；库表列按 12-22 的规定用 `_amount` | 接口也改成 `…Amount` |
| 10 | 刷卡批次结算 | 不做，见 §2.7 | — |

## 验收标准

- AC1：Given 收银员没有未交的班 When 开班（带备用金）Then 得到班次号，班次为当班中，钱箱流水里有一笔备用金，门店当天的营业日行存在且为营业中。
- AC2：Given 收银员已有未交的班，或这台机上有别人没交的班 When 再开班 Then 被拒（80201）；同一台机用同一个本机班次号重发，得到原来那个班。
- AC3：Given 当班中 When 这位收银员收了现金、退了现金 Then 读当前班次时应有现金 = 备用金 + 现金收款 − 现金退款 + 存入 − 取出；别人收的现金、非现金、已作废的记录不算。
- AC4：Given 当班中 When 存入、取出 Then 各记一笔钱箱流水，应有现金相应增减；取出超过应有现金被拒。
- AC5：Given 当班中 When 交班并给出实点金额 Then 班次变已交班，记一条交班清点（应有、实点、差异、面额张数、原因）；差异不为零时钱箱流水多一笔长款或短款；班内的现金收款记录写上班次号；现金收款、退款合计定格在班次上。
- AC6：Given 别人的班 When 没有 `pos:shift:others` 的人去交班、存取、查看 Then 被拒（70006）；有这个权限的人可以代交，交班人记的是他。
- AC7：Given 某营业日所有班次都已交 When 日结 Then 生成一张日结单（班次数、备用金、现金收款、现金退款、存入、取出、应有、实点、差异、不属于任何班次的现金），营业日变已日结并指向这张日结单；重复日结返回同一张。
- AC8：Given 还有没交的班 When 日结 Then 被拒（80203）。Given 营业日已日结 When 当天再开班 Then 被拒（80202）。
- AC9：Given 班次已交 When 实收时间落在这一班里的现金后来才补传进来 Then 班次的定格数字不变，查看班次时「交班后补入」等于这笔钱；日结时这笔钱写上该班次号并计入日结单的「交班后补入」。
- AC10：Given 一个空的门店交易库 When 跑模块迁移 `db/n_trade` Then 四张新表建出来，上面每条都在这个库上用真实 Mapper 跑通。

不做：Pocket 改造；运营端查询接口（只出设计，§2.6）；刷卡批次；按日的营业统计（归报表模块，§2.5）；设计库表文件；`零售-*.md`；收款与退款的结算链。

## §0 对账一 · 需求 → 设计

| AC | 需求原文（一句话） | 落点（模块 / 接口 / 表） |
|---|---|---|
| AC1 | 开班 | `POST /biz/cash-shift/open` → `CashShiftService#open`；`ord_cash_shift`、`ord_cash_entry`、`ord_business_day` |
| AC2 | 重复开班被拒 | `ord_cash_shift` 两个生成列唯一键；`ErrorCode.SHIFT_ALREADY_OPEN` |
| AC3 | 现金归班、应有现金 | `GET /biz/cash-shift/current` → `CashShiftMapper#cash`（读 `ord_payment`） |
| AC4 | 存入、取出 | `POST /biz/cash-entry/create` → `CashShiftService#record`；`ord_cash_entry` |
| AC5 | 交班有差异 | `POST /biz/cash-shift/close` → `CashShiftService#close`；`ord_cash_count`；`ord_payment.cash_shift_no` |
| AC6 | 别人的班要权限 | `CashShiftServiceImpl#owned`；`BizPerms.POS_SHIFT_OTHERS` |
| AC7、AC8 | 日结 | `POST /biz/day-close/create` → `DayCloseService#close`；`ord_day_close`、`ord_business_day` |
| AC9 | 离线补传的现金 | `CashShiftMapper#cash` 的时间窗条件；`DayCloseServiceImpl` 日结时再归一次 |
| AC10 | 从零建库 | `backend/shop-core/src/main/resources/db/n_trade/V8__cash_shift.sql` |

**孤立项**

- 没落点的 AC：无。
- 挂不上 AC 的设计：`GET /biz/cash-shift/get`、`/list`、`GET /biz/cash-entry/list`、`POST /biz/cash-count/create`、`GET /biz/day-close/get`、`/list` 是 Pocket 报表页要读的查询与班中点钞（RTL-I03、I04），没有单列 AC。

## §1 现状与影响面

- **Pocket 本机怎么记**（只读核对，`../pocket` main@531c9f00）：班次是 DataStore 里的一个 `shift.current`，按机不按人，换人登录沿用上一个人的班；开班可以跳过且默认跳过；备用金、现金进出是整数元；现金进出只有存入、取出，原因是固定的中文选项；点钞可以不点；交班报表留最近 60 班，交班后进出明细和面额张数就丢了；日结只合并本机当天交的班，只存日期、时间、姓名、单号，合计每次现算；日结后没有任何拦截；刷卡批次是占位。本机设备号是一个 UUID，绑店、离线补单时以 `X-Device-Id` 或 `deviceId` 送上来，普通请求不带。
- **Pocket 现在的口径问题**（读代码推得，没实跑）：外接刷卡机、转账的记账被算进现金；本班退上一班的现金单不扣本班现金；多台机同时开班时各自把全店的单都算进去；单个接口最多读 500 笔，超了静默截断。
- **服务端现有的**：权限码 `pos:shift:own`、`pos:shift:others`、`pos:shift:dayend`、`pos:cash:drawer`、`pos:cash:out`（已在 `BizPerms` 和角色默认里）；`GET /biz/payment/shift-cash`（按收银员 + 开班时间合计本人现金，纯现金岗交班用）；门店交易库的 `ord_business_day`（实体与 Mapper 是生成的，零售没有代码用；餐饮用的是自己的 `fnb_business_day`）；`ord_payment.cash_shift_no` 这一列已经在（没有代码写它）。
- **会被改到的**：`ord_payment.cash_shift_no` 开始有值（只有班次服务写，不动别的列，不加版本号）；`ord_business_day` 开始有零售写入的行。
- **明确不受影响的**：`StoreOrderSettlementServiceImpl`、`OfflineRecordServiceImpl`、退款链一行不改；`GET /biz/payment/shift-cash` 保留，Pocket 切到新接口后再退役；餐饮的营业日与日结（`fnb_*`）不动。

## §2 方案

### 2.1 班次、营业日的定义

- **班次**：一位收银员在一台收银机上、一家门店里的一段当班，从开班到交班。记下门店、收银机（`X-Device-Id`）、收银员、币种、开班与交班时间。
- **唯一**：同一家店里，一位收银员同时只有一个未交的班；一台收银机同时只有一个未交的班。两条都用「状态为当班中时才有值」的生成列加唯一键保证，并发开班由数据库挡。
- **重发与离线开班**：开班请求带收银机本机的班次号（Pocket 现在的 UUID）。同一台机同一个本机班次号只建一个班，重发、离线后补传都得到同一个班；开班时间可以由收银机给（不晚于现在、不早于 30 天前），不给就是服务器时间。
- **营业日**：用现成的 `ord_business_day`，一家门店一天一行。班次归开班那一刻所在的营业日（跨零点的班整班算开班那天）。开班时没有当天的行就建一行：零售没有切日规则，按门店市场的时区取自然日，切日规则号写常量 `NATURAL`；门店当天已有行（比如餐饮开的）就沿用。
- **多台机怎么合**：每台机各有各的班，都挂在门店当天的营业日上；日结按营业日把所有班次合起来。日结因此是门店级的，任何一台机上有权限的人都能做，看到的是全店的班。

### 2.2 库表（门店交易库，迁移 `V8__cash_shift.sql`）

列写法按 12-22 的规定：时间 `datetime(3)`，金额列 `_amount`（整数，最小货币单位），业务编号非空且有唯一键，状态列写明取值。四张表都带租户、主体、门店和审计列。

| 表 | 一行是什么 | 主要列 | 唯一键 |
|---|---|---|---|
| `ord_cash_shift` | 一个班次 | `shift_no`、`day_no`、`business_date`、`device_no`、`device_shift_id`、`cashier_no`、`currency`、`status`（`OPEN` 当班中、`CLOSED` 已交班）、`opened_at`、`closed_at`、`closed_by`、`close_count_no`、`cash_sale_amount`、`cash_refund_amount`（后两列交班时定格） | `shift_no`；门店 + 收银机 + 本机班次号；当班中的收银员；当班中的收银机 |
| `ord_cash_entry` | 钱箱里一笔不是销售的进出 | `entry_no`、`shift_no`、`kind`（`OPENING` 备用金、`PAY_IN` 存入、`PAY_OUT` 取出、`OVER` 长款、`SHORT` 短款）、`amount`（恒为正，方向由类别定）、`reason_code`、`note`、`operator_no`、`device_entry_id`、`count_no`、`occurred_at` | `entry_no`；班次 + 本机流水号 |
| `ord_cash_count` | 一次清点 | `count_no`、`shift_no`、`purpose`（`SPOT` 班中点钞、`CLOSE` 交班清点）、`expected_amount`、`counted_amount`、`variance_amount`（实点减应有）、`pieces`（面额 → 张数）、`reason`、`counted_by`、`counted_at` | `count_no` |
| `ord_day_close` | 一张日结单 | `close_no`、`day_no`、`business_date`、`currency`、`shift_count`、`opening_amount`、`cash_sale_amount`、`cash_refund_amount`、`pay_in_amount`、`pay_out_amount`、`expected_amount`、`counted_amount`、`variance_amount`、`late_cash_amount`、`unassigned_cash_amount`、`closed_by`、`closed_at` | `close_no`；`day_no` |

说明：

- 任务里说的「钱箱流水（备用金、存入、取出、找零差异）」对应 `ord_cash_entry` 的五个类别。找零找错、漏记造成的长短款不在收款时记（现金按应收记，服务端不知道实收和找零），在交班清点时体现为差异，差异不为零就记一笔 `OVER` 或 `SHORT`，指回那次清点。
- 现金销售和现金退款不抄进钱箱流水，事实只在 `ord_payment` 一处；班次上只在交班那一刻定格两个合计，用来和之后补进来的钱对比。
- `ord_business_day` 不改结构。日结时状态改 `CLOSED`，`current_close_refs` 写 `{"币种":"日结单号"}`。
- 状态与类别的取值只在 `ai.neargo.shop.trade.service.CashShiftCodes` 一处定义，Java 与注解 SQL 都引用它。
- 没有建幂等表、事件表：防重靠业务唯一键（本机班次号、本机流水号、营业日一张日结单）。

### 2.3 应有现金、清点差异

```
应有现金 = 备用金 + 存入 − 取出 + 长款 − 短款        （ord_cash_entry）
         + 现金收款 − 现金退款                        （ord_payment）
```

- **现金收款**：`ord_payment` 里方式为现金、金额为正、状态是已收或已冲正的行。已冲正的也算，是因为钱当时确实进了钱箱；退出去的那一笔是另一行。
- **现金退款**：方式为现金、金额为负、状态是已收的行（现在的现金退款就是这样落的一条负数行）。
- 已作废的记录（状态已撤销）不算。更正过金额的按现在的金额算。
- **清点差异** = 实点 − 应有。交班时把应有、实点、差异、面额张数、原因记进 `ord_cash_count`；差异不为零再记一笔长款或短款，记完之后账面等于实点。差异原因超过多少要填由 Pocket 管（现在是 50 元），服务端只存。
- 班中点钞（`SPOT`）只留记录，不动账。

### 2.4 现金怎么归到班次

规则只有一条：**一笔现金归给「收款人是这位收银员、实收时间落在他当班时间内」的那个班**。因为一位收银员在一家店同时只有一个班，这条规则对每笔现金最多指到一个班。收款人、退款人与收银员都记员工号（店主也一样），由 `CounterOperator` 一处取，不各自取登录号。

- 当班中：读当前班次时按这条规则现算，不写库。
- 交班时：把规则命中的收款记录写上班次号（`ord_payment.cash_shift_no`），规则从此变成记下来的事实；同时把现金收款、现金退款合计定格到班次上。
- 已经写了班次号的记录只认班次号，不再按规则判。

**为什么不在收款时写班次号**：收款、退款的结算链别的会话正在改，本任务不动它；而且普通收款请求现在不带设备号。按规则归，收款链完全不用知道班次。代价是：店长用自己的账号在收银员的机上退现金，这笔钱会归到店长自己的班（没有班就归「不属于任何班次的现金」），不归那位收银员。

**留给收款链的接法**（收款链空出来之后，一行就够）：`CashShiftService#openShiftNo(entityNo, storeNo, cashierNo)` 返回这位收银员当班中的班次号（没有返回空）；`OfflineRecordServiceImpl` 落现金行时把它写进 `cash_shift_no`。写了之后本篇的规则自动让路（只补没写班次号的行），不会算两遍。要覆盖「店长在别人机上退现金」，还得让 Pocket 在收款请求里带 `X-Device-Id`，按机取班次号。

**离线期间的现金**（T3.1 打开离线收款之后）：

- 离线收的现金补传时带原来的实收时间，按同一条规则归到实收时间所在的那个班。
- 班是离线时开的：先补传开班（带本机班次号和开班时间），再补传订单与收款，再补传钱箱进出，最后补传交班。服务端都接受收银机给的发生时间。
- 补传到的时候那个班已经交了：班次的定格数字不改。查看班次时现算一次，多出来的就是「交班后补入」；日结时再归一次，把这些记录写上班次号，合计进日结单的「交班后补入」。
- 实收时间不在任何班里（没开班就收了现金）：不归任何班，日结单里列为「不属于任何班次的现金」。
- 日结之后才补到的：日结单不改。查看日结单时现算，和定格数字的差就是「日结后补入」。
- 所以 Pocket 要保证的只有一条：**交班、日结之前先把离线的补传完**（日结前补传 Pocket 已经有，交班前要补上）。

### 2.5 日结

- 门店一个营业日一张日结单。前提：这个营业日的班次都已交班。可以补结过去没结的日子，不能结未来的。
- 日结做三件事：对当天每个班再按 §2.4 归一次补进来的现金；合出日结单；营业日改已日结并指向日结单。重复请求返回同一张。
- **日结后还能不能收款退款**：能，服务端不拦。能拦的只有开班：营业日已日结后，当天不能再开班（80202）。这段时间收的现金在下一次日结里列为「不属于任何班次的现金」。
- **哪些是事实、哪些是统计**：

| 数字 | 性质 | 放哪 |
|---|---|---|
| 班次数、备用金、存入、取出、现金收款、现金退款、应有、实点、差异、交班后补入、不属于任何班次的现金；谁在什么时候结的 | 现金交接的事实，结了就定格 | 门店交易库 `ord_day_close` |
| 营业额、订单数、各付款方式合计与笔数、退款笔数与金额、折扣、客单价、商品排行 | 按日统计，可以重算 | 报表模块（`shop-report`），按营业日取数；本篇不做 |

Pocket 的日结页因此要读两处：现金部分读日结接口，营业统计读报表接口（现有 `/biz/report/daily`，按班次、按付款方式的口径要报表模块补，并入 T5.5）。

### 2.6 接口

商户端（`ai.neargo.shop.trade.api.biz`）。路径固定不带参数，查询 `GET`、写 `POST` + JSON；门店、主体、操作人取登录上下文，请求里不收；收银机编号取请求头 `X-Device-Id`。金额字段是整数最小货币单位。

| 方法与路径 | 权限码 | 做什么 |
|---|---|---|
| `POST /biz/cash-shift/open` | `pos:shift:own` | 开班。体：`deviceShiftId`、`openingMinor`、`openedAt`（可选） |
| `POST /biz/cash-shift/close` | `pos:shift:own`（别人的班另要 `pos:shift:others`） | 交班。体：`shiftNo`、`countedMinor`、`pieces`（可选）、`reason`（可选）、`closedAt`（可选） |
| `GET /biz/cash-shift/current` | `pos:shift:own` | 本人当班中的班次与应有现金；没有返回空 |
| `GET /biz/cash-shift/get?shiftNo=` | `pos:shift:own`（别人的班另要 `pos:shift:others`） | 一个班次的详情 |
| `GET /biz/cash-shift/list?businessDate=` | `pos:shift:own` | 本店某营业日的班次；没有 `pos:shift:others` 只列自己的 |
| `POST /biz/cash-entry/create` | `pos:cash:out` | 存入或取出。体：`shiftNo`（可选，默认本人当前班）、`kind`、`amountMinor`、`reasonCode`、`note`、`deviceEntryId`、`occurredAt`（可选） |
| `GET /biz/cash-entry/list?shiftNo=` | `pos:shift:own`（别人的班另要 `pos:shift:others`） | 一个班次的钱箱流水 |
| `POST /biz/cash-count/create` | `pos:shift:own` | 班中点钞，只留记录。体：`shiftNo`（可选）、`countedMinor`、`pieces`、`reason` |
| `POST /biz/day-close/create` | `pos:shift:dayend` | 日结。体：`businessDate` |
| `GET /biz/day-close/get?businessDate=` | `pos:shift:dayend` | 某营业日：没结时是当前合计的预览和没交的班，结了是日结单 |
| `GET /biz/day-close/list?from=&to=` | `pos:shift:dayend` | 一段日期内的日结单 |

存入的原因码：`CHANGE_FUND` 零钱补充、`OWNER_DEPOSIT` 老板存入；取出：`BANK_DEPOSIT` 银行存款、`EXPENSE` 杂支、`WITHDRAW` 取款；两边都有 `OTHER`。

**权限码**：五个码都是现有的，不新增。库里的固定权限规则要求权限码有一条已实现的功能点，缺了规则作废、接口人人被拒。`pos:cash:out`、`pos:shift:dayend` 的功能点不在迁移链里，生产库靠部署脚本 `deploy/ume/n-base-four-domains/14-pos-unified-auth-perms.sql` 补，测试库靠 `schema-test-extra.sql` 补；`V778` 照 V766 对 `pos:shift:own` 的做法各补一条，库里已有就跳过，没跑过那份部署脚本的库上接口也能用。缺的是「代交别人的班」，建议不加新码，让 `pos:shift:others` 兼管（待定 4）。存入与取出同用 `pos:cash:out`，与 Pocket 现在的页面门槛一致。`pos:cash:drawer`（只开钱箱不收款）是本机动作，服务端不记。

**错误码**（新增三个，三份文案同步）：`SHIFT_ALREADY_OPEN` 80201 你或这台收银机还有没交的班；`SHIFT_DAY_CLOSED` 80202 今天已日结，不能再开班；`DAY_CLOSE_SHIFT_OPEN` 80203 还有没交的班，不能日结。其余用通用的：70006 没有权限、10404 找不到、10409 状态不对（如对已交的班再存取）、10400 参数不对。

**运营端（只出设计，不实现）**：`GET /ops/cash-shift/list?entityNo=&storeNo=&businessDate=`、`GET /ops/cash-shift/get?shiftNo=`、`GET /ops/day-close/list?entityNo=&storeNo=&from=&to=`、`GET /ops/day-close/get?closeNo=`，只读，返回与商户端相同的结构，多带主体与门店。运营端加接口要五处登记，等用户确认要这几页再做。

### 2.7 刷卡批次结算

建议不做。理由：刷卡的钱不进钱箱，不影响应有现金和清点差异；批次是收单机构和刷卡终端之间的事，终端号、批次号、结算结果都在 near-pay 那一侧，门店交易库里没有这些事实；Pocket 现在返回「不支持」，交班照常，界面提示收单机构会自动结账。要做的话入口留在这里：交班接口成功之后由 Pocket 另调支付侧的批次结算接口（near-pay 提供），按 `shiftNo` 关联；班次表不需要为它加列。

### 2.8 设计库表文件要跟着改的（本篇不动文件，交给改设计的会话）

1. `10-n_pay.sql`：删掉 `pay_cash_shift`、`pay_cash_entry` 两张表；`pay_transaction.cash_shift_no` 的注释改成指向门店交易库 `ord_cash_shift.shift_no`。
2. `01-n_base.sql` 第 601 行附近「B 端会话」的表注释里提到「由支付库的收银班次 `pay_cash_shift` 承担」，改成门店交易库的 `ord_cash_shift`。
3. `05-n_trade.sql`：加 `ord_cash_shift`、`ord_cash_entry`、`ord_cash_count`、`ord_day_close` 四张表，照 `V8__cash_shift.sql`；`ord_payment.cash_shift_no` 的注释补上「交班时由班次服务写入」。
4. `db-module-tables.csv`「交班与日结」一组现在只有 `ord_business_day`，补这四张，并把这一组里支付库的 `pay_cash_shift`、`pay_cash_entry` 两行去掉。补上之后从 `backend/known-legacy-table-names.txt` 删掉这四个表名（现在登记在那里是为了让 `DesignTableNameTest` 不因它们变红）。
5. `ord_business_day.policy_no` 的注释补一句：零售按自然日时写 `NATURAL`。
6. 加进设计之后重跑 `backend/scripts/gen-trade-design-test-schema.py`，测试库里才有这四张表；在那之前 `python3 scripts/check-ddl-vs-flyway.py --lib n_trade` 会多报四处「迁移有、设计没有」。

### 2.9 给 Pocket 的对接说明

**本机数据怎么迁上来**

| 本机数据 | 怎么办 |
|---|---|
| 没交的当前班次（`shift.current`） | 升级后第一次联网时调开班接口，`deviceShiftId` 用本机的 UUID，`openedAt` 用本机开班时间，`openingMinor` = 备用金元数 × 币种最小单位换算。拿到 `shiftNo` 存本机 |
| 当前班的现金进出（`shift.cio.*`） | 逐笔调存取接口，`deviceEntryId` 用本机单号（`CM…`）或本机 id，`occurredAt` 用本机时间；原因从中文选项换成原因码 |
| 当前班的点钞（`shift.count.*`） | 不迁，交班时重新点 |
| 已交的班次报表（`shift.closed`，最近 60 班）、日结记录（`shift.dayend.*`） | 不迁，留在本机只读。这些报表只有合计，没有流水和面额，口径也有 §1 说的问题，传上来会成为对不上的历史数据 |

**上线切换那天**

1. 后端先上（带建表的迁移，166 一类环境要 root 先执行 `V8__cash_shift.sql`）。新接口上线不影响旧版 Pocket。
2. Pocket 新版发布前一天晚上，各店用旧版照常交班、日结，本机不留未交的班。留了也行，按上表迁。
3. 新版 Pocket：开班、现金进出、交班、日结都改调服务端；本机只留缓存。读不到服务端时不要退回本机合计。
4. 一家店里新旧版本混用的那几天：旧版的机不会在服务端开班，它收的现金在日结单里落到「不属于任何班次的现金」，不会丢也不会算进别人的班。全店升级完这一项应当为零。
5. `GET /biz/payment/shift-cash` 在所有店升级后退役。

**对接要点**

- 普通请求现在不带设备号。班次相关的四个写接口要带 `X-Device-Id`（就是绑店时用的那个）。
- 开班不再能跳过（待定 7）；换人要先交班（待定 2）。
- 交班、日结之前先把离线的补传完；补传顺序是开班、订单与收款、钱箱进出、交班。
- 交班报表里的销售额、各付款方式合计不在班次接口里，读报表接口。
- 金额一律是最小货币单位的整数，不是元。

### 契约变更

- 端点：§2.6 的 11 个商户端接口。
- 库表 / 迁移号：门店交易库 `V8__cash_shift.sql`（建四张表）；主库 `V778__cash_shift_actions.sql`（两条功能点、11 个接口资源与权限规则，只有数据；合入 v2 时 V777 已被占用，让到 V778）。
- 权限码：不新增。
- i18n 词条：`err.shift.already_open`、`err.shift.day_closed`、`err.day_close.shift_open`，三份文案。
- 配置项：无。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `backend/shop-core/src/main/resources/db/n_trade/V8__cash_shift.sql` | 四张表 |
| 新增 | `backend/shop-core/src/main/java/ai/neargo/shop/trade/service/CashShiftCodes.java` | 状态、类别、原因码常量 |
| 新增 | `…/trade/mapper/CashShiftMapper.java` | 班次、流水、清点、营业日、日结单的注解 SQL，读写 `ord_payment` 的现金行 |
| 新增 | `…/trade/service/CashShiftService.java`、`…/service/impl/CashShiftServiceImpl.java` | 开班、存取、点钞、交班、查询 |
| 新增 | `…/trade/service/DayCloseService.java`、`…/service/impl/DayCloseServiceImpl.java` | 日结、预览、查询 |
| 新增 | `…/trade/service/impl/BusinessDays.java` | 取或建门店当天的营业日行并加锁，开班和日结共用 |
| 新增 | `…/trade/api/biz/BizCashShiftController.java` | `/biz/cash-shift`、`/biz/cash-entry`、`/biz/cash-count` |
| 新增 | `…/trade/api/biz/BizDayCloseController.java` | `/biz/day-close` |
| 修改 | `backend/shop-base/src/main/java/ai/neargo/shop/common/BizKey.java` | 五个编号前缀 |
| 修改 | `backend/shop-base/src/main/java/ai/neargo/shop/common/ErrorCode.java`、`backend/shop-app/src/main/resources/i18n/messages*.properties` | 三个错误码与文案 |
| 修改 | `backend/shop-gateway/src/main/resources/gateway/biz-p0-legacy.tsv`、`…/commercebridge/ShopStoreMemberRoutes.java` | 接口登记 |
| 新增 | `backend/shop-app/src/main/resources/db/migration/V778__cash_shift_actions.sql` | 功能点、接口资源与权限规则 |
| 修改 | `backend/shop-app/src/test/java/ai/neargo/shop/arch/BizEndpointPermTest.java`、`…/config/TradeSchemaMysqlTest.java` | 权限对照表、已知码白名单、P0 清单条数；迁移条数 |
| 修改 | `…/gateway/BizP0PolicyTest.java`、`…/gateway/BizResourceIndexTest.java` | 加载 V778；旧策略条数 89→100、规则数 102→113、对照用例 364→408、受管接口 87→98 |
| 修改 | `docs/technical/三组账号与权限/执行计划-接口.tsv`、`P0-接口迁移与对比.tsv` | P0 评审清单各补 11 行（A1017–A1027） |
| 修改 | `backend/shop-app/src/test/resources/schema-test.sql`、`schema-mysql-test.sql` | 按迁移重出（多出 V778 的数据） |
| 修改 | `backend/known-legacy-table-names.txt` | 四张新表在设计表清单补上之前先登记在这里 |
| 新增 | `backend/shop-app/src/test/java/ai/neargo/shop/config/CashShiftMysqlTest.java` | 模块迁移建出的库上走全流程 |

**行记录而不是实体类**：测试库的结构是从设计库表文件生成的，新表进设计之前，带 `BaseMapper` 的实体会让 `MapperSmokeTest` 找不到表。本篇和云端挂单一样用注解 SQL 加行记录，设计补上之后可以换成生成的实体。

## §5 对账三 · 实现 → 需求（测试）

`CashShiftMysqlTest`（`backend/shop-app/src/test/java/ai/neargo/shop/config/`）：在本机 MySQL 9.7.4 上建一个空库，跑模块迁移 `db/n_trade` V1–V8，用真实 Mapper 和服务走完流程；现金行直接写 `ord_payment`，不经收款链。

| AC | 测试方法 | 结果 |
|---|---|---|
| AC1 | `openingAShiftCreatesTheShiftItsFloatEntryAndTheBusinessDay` | 过 |
| AC2 | `aSecondOpenShiftForTheSameCashierOrTheSameRegisterIsRejected` | 过 |
| AC3 | `expectedCashCountsOnlyThisCashiersCashInsideTheShift` | 过 |
| AC4 | `payInsAndPayOutsMoveTheDrawerAndAreRecordedOnce` | 过 |
| AC5 | `closingWithAVarianceRecordsTheCountTheShortageAndStampsTheCashRows` | 过 |
| AC6 | `someoneElsesShiftNeedsThePermissionAndAManagerCanCloseItForThem` | 过 |
| AC7、AC8 | `dayCloseNeedsEveryShiftHandedOverThenFreezesTheStoreTotalsOnce` | 过 |
| AC9 | `cashUploadedAfterHandoverIsShownAsLateWithoutChangingTheFrozenNumbers` | 过 |
| AC10 | `TradeSchemaMysqlTest`（迁移 8 条、四张新表存在）；上面 8 条都跑在迁移建出的库上 | 过 |

合入本地 v2（9ad43e80c）之后、在提交 `4f4eea60e` 上跑的真实输出（2026-12-22，`mvn -o -pl shop-app -am test -Dtest=…`，共 133 条，红 9，跳过 1）：

```
Tests run: 8, Failures: 0, Errors: 0, Skipped: 0 -- in ai.neargo.shop.config.CashShiftMysqlTest
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0 -- in ai.neargo.shop.config.TradeSchemaMysqlTest
Tests run: 13, Failures: 0, Errors: 0, Skipped: 0 -- in ai.neargo.shop.arch.BizEndpointPermTest
Tests run: 3, Failures: 0, Errors: 0, Skipped: 0 -- in ai.neargo.shop.gateway.BizP0PolicyTest
Tests run: 5, Failures: 0, Errors: 0, Skipped: 0 -- in 网关 · B 端资源索引
Tests run: 4, Failures: 0, Errors: 0, Skipped: 0 -- in ai.neargo.shop.gateway.ApiActionGuardTest
Tests run: 3, Failures: 0, Errors: 0, Skipped: 0 -- in 门店准入 · 路由表可读
Tests run: 32, Failures: 0, Errors: 0, Skipped: 0 -- in ai.neargo.shop.commercebridge.StoreScopedDailyRoutesFlowTest
Tests run: 6, Failures: 0, Errors: 0, Skipped: 0 -- in ai.neargo.shop.arch.BackendI18nParityTest
Tests run: 7, Failures: 0, Errors: 0, Skipped: 0 -- in ai.neargo.shop.infra.SchemaDriftTest
Tests run: 35, Failures: 2, Errors: 0, Skipped: 1 -- in ai.neargo.shop.arch.ArchitectureTest
Tests run: 4, Failures: 1, Errors: 0, Skipped: 0 -- in ai.neargo.shop.arch.BizKeyConventionTest
Tests run: 1, Failures: 1, Errors: 0, Skipped: 0 -- in ai.neargo.shop.arch.DesignTableNameTest
Tests run: 6, Failures: 1, Errors: 0, Skipped: 0 -- in ai.neargo.shop.arch.FunctionPointPermAlignmentTest
Tests run: 2, Failures: 1, Errors: 0, Skipped: 0 -- in 架构 · 每个 mapper 都能查它自己的表
Tests run: 1, Failures: 1, Errors: 0, Skipped: 0 -- in 架构 · 零售域状态取值只在所属表的常量上写字面量
Tests run: 2, Failures: 2, Errors: 0, Skipped: 0 -- in ai.neargo.shop.arch.TableHasProducerTest
```

红的 9 条都不是本篇带出的，明细里没有本篇的类、表、接口：

| 测试 | 红的是什么 |
|---|---|
| `ArchitectureTest` 2 条 | `implsMustLiveInDedicatedPackage`、`serviceMustBeInterface`，v2 上的存量 |
| `BizKeyConventionTest` 1 条 | `ActivityOrderQuota.java` 自己拼预留号 |
| `DesignTableNameTest` 1 条 | 17 个不在设计表清单里的表名（`fnb_notice_*`、`mch_login*`、`mch_role_*`、`ord_pay_group`、`ord_pos_hold`、`ord_store_order` 等）；本篇四张已登记，不在其中 |
| `FunctionPointPermAlignmentTest` 1 条 | 这条测试只认方法上写明权限码的接口，凡是改用 `@apiActionGuard.check()` 的接口，权限码都被它算成「没有接口」。名单里有 `pos:cash:out`、`pos:shift:dayend`、`pos:shift:own`，三个码在本篇之前就在名单里（功能点来自 `schema-test-extra.sql`） |
| `MapperSmokeTest` 1 条 | `prn_device_log` 表不存在、专题两个 Mapper 的列不存在 |
| `RetailStatusLiteralGuardTest` 1 条 | 11 处状态字面量，都在订单、配送、餐饮的文件里 |
| `TableHasProducerTest` 2 条 | 24 张没有写入方的表、登记表里的陈行 |

没验证的：没有启动应用发真实 HTTP 请求（接口层只过了权限对照、路由准入、资源索引这几条测试，请求体校验和序列化没有实跑）；没有跑 `pre-push` 全套；Pocket 没有对接，§2.9 的迁移步骤没有实测；166 一类环境没有执行迁移。

## §6 对账二 · 设计 → 实现

提交（分支 `claude/retail-b2-shift-d2d576`，未推送）：`41169a6b2` 方案草稿；`ec0884337` 实现（22 个文件，+1806 −5）；`b06dc14f3` 合入本地 v2、主库迁移改号 V778；`8ed8a81c4` 功能点、P0 清单、闸门；`4f4eea60e` 生成物（19 份）。

「模块设计」表里的文件都在这几个提交里，表外没有新增或修改的源码文件。与起草时的设计不一样的地方：

- 没有单独的 `DayCloseMapper`：营业日和日结单的 SQL 都放在 `CashShiftMapper`，日结要和班次在同一个事务里读写，分两个 Mapper 没有好处。
- 多了 `BusinessDays`（包内辅助类）：开班和日结都要「取或建当天营业日行并加锁」，收到一处。
- 主库迁移号从 V777 改成 V778（v2 上 V777 已被 `V777__risk_and_counter_currency_align_live.sql` 占用），并多了两条功能点。
- 实体用行记录，不是生成的实体类（原因见「模块设计」表下）。
- 起草时没列的登记：P0 评审清单两份、`BizP0PolicyTest`、`BizResourceIndexTest`、两份测试库结构文件、`known-legacy-table-names.txt`。新接口用 `@apiActionGuard.check()` 就必须进这几处。
- 没接收款链：`CashShiftService#openShiftNo` 已提供，暂无调用方（§2.4）。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-22 | 起草；待定项按建议先做 |
| 2026-12-22 | 后端实现完成，合入本地 v2（9ad43e80c）的内容后测试通过；十项口径仍待用户定；未推送、未合回 v2 |
