# TDD-美业卡住的结账收场

状态：已实现（未部署）
关联：[美业-任务清单](美业-任务清单.md) §1.0 的 5.37；[TDD-美业结账改走零售门店订单](TDD-美业结账改走零售门店订单.md) 规则 1–3、8；[TDD-美业加项撤单与排班维护](TDD-美业加项撤单与排班维护.md)；[TDD-美业旧柜台单收尾与明细码词条](TDD-美业旧柜台单收尾与明细码词条.md) §2.3
代码基线：ai-shop `8c19baa2ec`
创建：2026-12-23 · 最后更新：2026-12-23

结账要先请零售建一张门店订单。零售一直建不成时，这次结账既续不了也取消不了，服务单撤不掉，技师的时段一直占着。本文定怎么收场：只改美业插件，不改零售，不加表和列。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 这次的内容建不成单时，店员撤单、撤项能成，时段放开 | §2 规则 3；`StoreSaleCheckout#giveUp` |
| AC2 | 建单请求还在路上时，取消被拒，什么都不改 | 规则 1；`beginPlacing` |
| AC3 | 续做与取消同时来，只成一个；不会多出没人认的单 | 规则 1、4 |
| AC4 | 零售已建成的：续做认回；没付的能取消；付了的不能取消 | 规则 3 |
| AC5 | 零售查不通、超时，一律不放开 | 规则 3 |
| AC6 | 续做永远会失败的，判定失败并放开，不无限重试 | 规则 2 |
| AC7 | 旧的 64 位行号换包后能续做 | 规则 5 |
| AC8 | 店员看得懂失败原因；日志能排查；取消留审计，只记一条 | §2 契约变更；`BeautyAudit.Action.CHECKOUT_ABANDON` |
| AC9 | 顾客线上付的预约同样能收场 | 同一条路径 |

## §1 现状与影响面

送审行的交易进度（`trade_state`）决定能做什么：

| 进度 | 怎么来的 | 续做、定时恢复 | 撤单、撤项、加项、改商品 |
|---|---|---|---|
| `PLACING` | 写下送审行，正在调零售 | 再调一次建单 | 先再调一次建单；仍没结果就拒绝 |
| `UNKNOWN` | 建单抛了业务码以外的错 | 同上 | 同上，回 10409 `PAYMENT_IN_PROGRESS` |
| `AWAITING_PAYMENT` | 建成未付 | 只查 | 取消零售那张单 |
| `CANCELLING` | 要取消时正在收款 | 再取消一次 | 再取消一次 |
| `PAID` | 已付 | 不动 | 拒绝，走退款 |
| `REJECTED`、`CANCELLED`、`REFUNDED` | 终态 | 不动 | 不占任务，可以撤 |

关单另有一处：只要服务单上还有没了结的项目就关不了，所以也被卡住的结账挡着。

**根因**

1. **取消以建单成功为前提**。`reverse` 先把建单推一遍，拿到单号才能取消。建单固定报错就永远拿不到，每次都被拒。
2. **没有失败的出口**。业务码以外的错都当作结果不明，恢复任务无限重试；而且结果不明再记一次结果不明不算前进，观察时刻不更新，每一轮都会挑到它。
3. **旧单换包后仍失败**：行号在送审时写进 `frozen_command`，换包只改了新送审的算法。旧单每次重送的还是那个 64 位行号。
4. 另外查出两个并发缺口：同一次结账可以有几个建单请求同时在路上；后到的一次被明确拒绝时会记成终态，这时先到的那次若建成了，那张单没有人认。

**零售这边能用什么**（只读，不改）：没有按 `clientOrderNo` 查询或作废的端口。但有两条现成的保证：

- 同一门店的 `client_order_no` 有唯一键（`ord_store_order.uk_store_client_no`）；`create` 先按它找，找到就送回原单，不看内容。
- 取消由零售在锁内判断，付了的、正在收的都不让取消。

影响面：美业插件的建单、恢复、取消。零售与餐饮的代码和行为不变。走试算引擎的结账不在这次范围，见 §4。

## §2 方案与计划

### 规则

1. **一次只有一个在建**。调零售之前先认领（按版本比较并交换，进度记 `PLACING`）；认领不到的只返回现状，要取消的回拒绝。结果不明的可以立即认领；还在 `PLACING` 的要过 30 秒，那是进程中途退出或特别慢。
2. **判定建不成**。同一次结账连续 5 次报业务码以外的错，就判定建不成，按规则 3 收场。店员撤单、撤项等要取消它时，这一次再失败就判定，不必等满 5 次。
3. **收场 = 占号再取消**。
   1. 先在送审行上记下 `failure_code=CHECKOUT_FAILED`。从这一刻起，原来的内容不再送，回来的单也不再绑任务。
   2. 用**同一个** `clientOrderNo` 送一张最简单的占号单：一项服务、一份，不带行号、优惠、顾客和商品。
   3. 按零售的答复：

| 零售的答复 | 说明什么 | 怎么办 |
|---|---|---|
| 给了一张没付的单 | 原单早就建成，或占号单占住了这个号 | 取消它，记 `CANCELLED`，放开 |
| 给了一张已付的单 | 原单建成并收了钱 | 记 `PAID`，不放开，列进收退款异常待办 |
| 那张单正在收款 | 不能取消 | 记 `CANCELLING`，恢复任务接着取消 |
| 用业务码拒绝 | 零售先按号找过，没有；这次也没建 | 记 `REJECTED`，放开 |
| 报错、超时、暂时不可用 | 不明 | 不放开，回 10409 `CHECKOUT_UNCONFIRMED`；下次从 2 接着做 |

4. **晚到的单不留在外面**。认领过期被别人接手后，原来那次若又拿到了单，而这次结账已经是没有单号的终态，就把那张单取消。取消不成记 ERROR 日志并带单号。
5. **旧行号**：读冻结命令时，超过 32 位的行号截到 32 位。旧算法是 `BTSL` + 摘要前 60 位，新算法是前 28 位，截出来正好等于新算法的结果。

**为什么这样能保证「取消了就不会再有单」**：占号单和原单用同一个唯一键，零售只能存一张。原来的请求哪怕还没提交，占号单也会等它，然后拿回它那张；反过来原来的请求晚到，拿回的是已经取消的占号单。不靠「查不到」来判断。用业务码拒绝那一种没有占住号，靠的是规则 1（之前的请求已经结束）、规则 3 的第 1 步（以后不再送）和规则 4 兜底。

**为什么不靠报错类型判断**：零售可能提交之后才报错，单从异常看不出有没有建成。

**代价**：零售会多一张金额很小、立刻取消的单。只在建不成时才有。

### 契约变更

- 端点、库表、权限码、配置：不变，没有迁移。
- 原因码加两条（`BeautyReasons`、`beauty-reasons.txt`、ops-web；第一条顾客也会看到，H5 也加）：

| 码 | 出现在哪 | 说明 |
|---|---|---|
| `CHECKOUT_FAILED` | 送审返回的 `blockingReasons`；顾客去付款时的 10409 | 这次结账建不成订单，请重新结账 |
| `CHECKOUT_UNCONFIRMED` | 撤单、撤项、加项、改商品的 10409 | 还不确定有没有建成订单，暂时不能改，稍后再试 |

- 含义收窄一处：服务单上「单还没建好」原来回 `PAYMENT_IN_PROGRESS`（正在付款），改回 `CHECKOUT_UNCONFIRMED`。正在收款的仍是 `PAYMENT_IN_PROGRESS`；预约线上付的不变。

### App 要怎么接

- **不用加入口**：现有的「继续结账」「撤单」「撤项」直接可用。
- 撤单回 `CHECKOUT_UNCONFIRMED`：提示稍后再试，保留撤单按钮。旧 App 没有这条词条时显示通用提示，不影响操作。
- 送审返回 `tradeState` 为 `REJECTED` 或 `CANCELLED` 且 `blockingReasons` 含 `CHECKOUT_FAILED`：显示原因，重新读服务单，再让店员重新结账或撤单。重新结账要换新的请求键。
- `PLACING`、`UNKNOWN` 时也可能带 `CHECKOUT_FAILED`：表示正在收场，按处理中显示，不要让店员收款。
- Pocket 把 `beauty-reasons.txt` 拷过去，补两条繁体词条：`CHECKOUT_FAILED`「這次結帳建不成訂單，請重新結帳」，`CHECKOUT_UNCONFIRMED`「還不確定這次結帳有沒有建成訂單，請稍後再試」。

### 计划

| 步 | 内容 |
|---|---|
| 1 | 连库用例重现两种卡住 |
| 2 | 认领、收场、旧行号、审计、原因码与词条 |
| 3 | 受影响的单测与连库类、文档检查，回填 §5 §6 |

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `beauty-core/.../service/impl/StoreSaleCheckout.java` | 柜台与预约的建单合成一条路径，加认领与收场 |
| 修改 | `beauty-core/.../service/impl/ServiceSubmissionServiceImpl.java` | `FrozenTask` 截旧行号 |
| 修改 | `beauty-core/.../mapper/BeautyMappers.java` | `beginPlacing`、`markUnplaceable` |
| 修改 | `beauty-core/.../service/impl/BeautyAudit.java`、`entity/BtyServiceSubmission.java` | 审计动作；进度说明 |
| 修改 | `BeautyReasons.java`、`beauty-reasons.txt`、`ops-web/lib/beauty-reason.ts`、`checkout-h5/src/beauty-reason.ts` | 原因码与词条 |
| 新增 | `beauty-core/src/test/.../scenario/StuckCheckoutIT.java` | 本文的连库用例 |

## §3 .61 上那张 QA1223A 怎么收场

**走正常取消，不要脚本。** 换包后二选一：

1. 店员直接在服务单上点撤单。系统用截短的行号把单建出来，随即取消，再撤单、放开 12/24 10:00。
2. 不去点它：恢复任务下一轮会把单建出来，变成待付款。之后照常撤单。

换包后核对（只读）：

```sql
SELECT submission_no, trade_state, store_order_no, failure_code, version
FROM bty_service_submission
WHERE deleted = 0 AND trade_state IN ('PLACING', 'UNKNOWN');
```

不应再有长期停在这两个进度的行。若撤单回 `CHECKOUT_UNCONFIRMED`，说明零售对最简单的单也报错，看日志里的 `[beauty-store-sale]`，先修零售那边的错，不要手工改库。

## §4 做不到的

- **零售对任何单都报错时仍取消不了**（库坏了、单号发不出来）。这时没法确认有没有建成，按要求拒绝。零售恢复后，恢复任务会自动收场。
- **走试算引擎的结账**（门店启用了试算才有）不走这条路径，维持原规则：试算单过期后被明确拒绝才放开。它建的单用另一套键，占号办法不适用。
- 没有占住号、进程又恰好在晚到的单返回后、取消之前退出时，那张单会留在零售待付款列表里。要先有一次认领超过 30 秒仍没结束，再叠加进程退出。
- **零售连着坏几分钟，坏之前发起的结账会作废**：恢复任务试满 5 次（约 3 分钟）就判定建不成，零售恢复后这次结账被取消，店员要重新结账。不会多收钱，也不会留单。次数是 `StoreSaleCheckout.PLACE_ATTEMPTS`。

## §5 对账二 · 验收 → 测试

用例都在 `StuckCheckoutIT`（连真 MySQL，零售端口用夹具，按「同一单号只有一张单」模拟）。

| AC | 用例 | 结果 |
|---|---|---|
| AC1、AC8 | `checkoutThatCanNeverBeBuiltIsClosedWithTheVisit`、`refusedStandInAlsoReleasesTheCheckout` | 通过 |
| AC2 | `cancelIsRefusedWhileTheOrderIsBeingPlaced` | 通过 |
| AC3 | `cancelIsRefusedWhileTheOrderIsBeingPlaced`、`resumeDoesNotRevivePlacementBeingCancelled`、`orderArrivingAfterTheCheckoutEndedIsCancelled` | 通过 |
| AC4 | `builtOrderIsRecognisedByResume`、`builtAndPaidOrderCannotBeCancelled`、`paidOrderFoundWhileGivingUpIsKept` | 通过 |
| AC5 | `nothingIsReleasedWhileRetailCannotAnswer` | 通过 |
| AC6 | `repeatedFailureEndsTheCheckout` | 通过 |
| AC7 | `frozenLongLineRefsCanBeResumed` | 通过 |
| AC9 | `customerCanCancelWhenThePrepaidOrderCannotBeBuilt` | 通过 |

改实现之前，这 12 条在旧代码上有 11 条不过（只有 `builtOrderIsRecognisedByResume` 通过），改完全过。

| 范围 | 条数 | 结果 |
|---|---|---|
| `StuckCheckoutIT` | 12 | 通过 |
| 受影响的连库类 15 个（结账、送审、试算结账、收退款、服务单、预约、开工） | 202 | 通过 |
| `beauty-core`、`beauty-api` 单元测试 | 160 | 通过 |
| `BeautyArchitectureTest` | 19 | 通过 |
| ops-web、checkout-h5 的原因词条测试 | 5 | 通过 |

没验证的：没有接真实的零售服务跑（唯一键与「先按号找」是读零售代码确认的），没有部署，没有在 App 上点过。

## §6 对账三 · 设计 → 代码

改动文件与 §2 模块设计一致，另改了测试夹具 `StoreSaleFixture`（行号超过 32 位时按库的行为报错，并能模拟建不成和请求在路上），以及重新生成的 `docs/technical/README.md`。没有新增端点、表、列、迁移、配置。
