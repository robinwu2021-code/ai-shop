# TDD-会员储值账本迁入会员营销库

> 状态：**已确认（用户 2026-12-23：Q1–Q9 都按建议；同日又定「在原有功能上优化，不新增功能」），后端第 1–7 步已实现，测试写好未跑，未部署** · 创建 2026-12-22 · 档位：2（所属库变更，动库表和端点）
> 需求：[PRD-美业储值](../requirements/PRD-美业储值.md) §一至§六 · 决策：[ADR-073](./ADR/ADR-073-储值账本归会员营销库.md)
> 任务：[会员营销-任务清单](./会员营销-任务清单.md) 库-12、接口-09
> 代码基线：ai-shop `67ddff7f5`，near-pay `e5bc0c80f`（只读）。**没有连任何数据库**；现场数据一律写成待核项。

## 口径变更（2026-12-23，优先于下文）

用户定：卡和储值以前都有实现，在原有功能上优化，不新增功能；先做门店和商家的业务，平台的做不了可以暂停。
逐项对照旧实现（本仓库原有接口，以及 near-pay 提交 `d5d984657` 之前的代码）后：

| 事项 | 原来有没有 | 现在 | 下文相关处 |
|---|---|---|---|
| 撤销没用过的充值 | 没有 | **做**：用户 12-23 看过清单后单独恢复这一项；其余四项维持暂停 | Q6、AC22、§2.4 撤销 |
| 混合付款；没付清时退回余额 | 没有，原来整单付、整单退 | **暂停**；付款金额必须等于整单应付，且之前没收过钱 | Q4、AC13、AC14、AC16、§2.5、§2.6 |
| 付款过期任务 | 没有，原来也是读时判断 | **暂停**；过期在查看、确认、换方式收款时现判 | §2.11 |
| 人档合并搬余额 | 没有，合并也没有入口 | **暂停** | §2.2 第 2 条 |
| 每日对账任务 | 没有，只有按单个账户手动查的内部接口 | **暂停**；`checked_at`、`check_status` 不建 | AC21、§2.7、§2.11 |
| 店长授权单退储值 | 有 | **补回**：`payment/refund` 有权限直接退，没有的带 `grantNo` | §2.6、§2.9 |
| 充值小票 | 有 | **补回**：入账后写打印事实，一张充值单一张 | §2.4 |

下文写到上表「暂停」各项的地方保留作设计记录，不是现状；现状以代码和本表为准。

## 结论

1. **不是「搬代码」，是重写。** near-pay 在 2026-12-04 已经把储值代码删掉了（提交 `d5d984657`）。本仓库 119 个 B 端储值接口后面没有实现，调用会得到 404。
2. **余额归会员营销库，真钱仍归收款。** 储值付款是门店订单的一种收款方式，零售、餐饮、美业走同一个入口。
3. **两个库不共事务，以交易侧那一步的结果为准。** 付款时先占余额，订单收下才扣；订单不收就放开。中途断了由恢复任务继续。
4. **第一期新接口 24 个**（B 端 17、顾客端 7）。119 个旧接口里 26 个有去处，93 个删除。
5. 分 **8 步**实施。前 7 步在后端，可以逐个合并；第 8 步是 Pocket 和 H5。

## 要用户确认的事

| # | 问题 | 建议 | 理由 |
|---|---|---|---|
| Q1 | 支付那边的储值代码已删，改为在会员营销里重写，near-pay 不再参与储值。认可吗 | **认可** | 没有正在运行的旧写入方，不用双写和停机切换。代价是要重写，旧代码只作参考 |
| Q2 | 第一期只做门店账户，93 个品牌、发行方、额度、结算账单接口直接删，不留着「以后用」 | **删** | 三端没人调，后面也没有实现。连锁共用当初已定搁置，以后按新模型另做 |
| Q3 | 充值收的钱，第一期只支持店员确认已收现金或转账，还是同时支持刷卡、扫码自动入账 | **先只做现金和转账** | 刷卡扫码要让 near-pay 收一笔不属于订单的钱，牵涉回调、退款、手续费归属。账本先跑稳，再作第二期。**如果门店充值主要靠刷卡，要告诉我，它就得提前** |
| Q4 | 余额不够时，能不能先扣储值、剩下用别的方式付 | **能** | 订单本来就支持分次收款，不支持的话余额只剩零头就用不掉。代价是多做一个「订单没付清时退回储值」 |
| Q5 | 扣和退的规则：先充的先用；同一批里本金赠金按比例扣；只能整笔退；混合付款退款沿用现有规则，后付的先退 | **按此** | 与旧实现和现有退款顺序一致。部分退储值要先定「先退本金还是赠金」，第一期不做 |
| Q6 | 充值选错了怎么办。需求里把「充值退款」放在 P3 | **第一期就支持撤销「一分没用过」的那笔** | 不然录错只能改数据库。用过的充值退钱仍不做 |
| Q7 | 顾客没带手机、没网、没登录时，能不能让店员代为确认 | **不能，改用别的方式付** | 你已定要本人确认，留代确认入口等于没有这条规则。所以**储值付款要等 H5 登录和会员码（功能-13）上线后才能开放** |
| Q8 | 旧库里的余额怎么办。2026-10-24 的发布记录写着 2 个账户、合计 36000 最小货币单位 | **先只读核对；是测试数据就留档不搬，是真实顾客就逐笔搬** | 这是唯一不能猜的一项。见 §2.8 |
| Q9 | 发票在充值时开还是消费时开；预收款有没有监管要求 | **充值不开，消费时按订单开。上线前请会计和法务确认** | 两头都开会重复。我没有查证两岸的现行规定，这条不能当作合规结论 |

Q1–Q9 用户 2026-12-23 都按建议定了。Q9 上线前还要请会计和法务确认。

## §0 对账一 · 需求 → 设计

| AC | 需求（一句话） | 落点 |
|---|---|---|
| AC1、AC2 | 方案新建、启停 | `StoredValuePlanService`；`ent_template`（`kind=STORED_VALUE`） |
| AC3、AC4、AC5 | 充值入账一次，中断能补 | `StoredValueRechargeService`；`sv_recharge`、`sv_lot`、`sv_voucher`、`sv_entry`；§2.4 |
| AC6 | 充值现金进班次，不进销售额 | `ord_payment.biz_type=SV_RECHARGE`；§2.4 |
| AC7–AC11 | 顾客确认才扣，不多扣 | `StoredValuePaymentService`、`StoredValueTenderPort`；§2.5 |
| AC12 | 一单同时只有一笔在收 | `ord_terminal_payment.active_key`，加入口 `STORED_VALUE` |
| AC13、AC14 | 混合付款；未付清时退回储值 | §2.5、§2.6 |
| AC15–AC17 | 整单退，回原批次 | `StoreOrderRefundServiceImpl` 加一种腿；`StoredValueReturnPort`；§2.6 |
| AC18 | 查询 | `StoredValueQueryService` |
| AC19 | 台湾可用 | 不再有 CNY 限制；金额按整元校验 |
| AC20 | 餐饮、美业共用 | 只认门店订单，不认行业；行业不加接口 |
| AC21 | 对账 | `StoredValueReconcileJob`；§2.7、§2.11 |
| AC22 | 撤销没用过的充值 | `recharge/reverse`；待 Q6 |

**孤立项**：没有落点的 AC 无；挂不上 AC 的设计无。

## §1 现状与影响面

### 1.1 支付服务：代码已删，表脚本还在

| 事实 | 出处 |
|---|---|
| 2026-12-04 删除 `storedvalue/`、`entitlement/`、对应 Mapper、内部接口、运营端储值页 | near-pay `docs/database/v2/待迁移代码清单-2026-12-04.md` 271–290 行；提交 `d5d984657` |
| 「shop 调这些储值 / 卡券内部接口会得到 404」 | 同上，290 行附近 |
| 业务单收款汇总里的储值扣款固定为空 | 同上 |
| 旧 Flyway 里的 `sv_*` 建表脚本没删，共 29 张 `sv_*` | near-pay `V83__stored_value_domain_baseline.sql` |

旧实现还能从 `git show d5d984657^:<路径>` 读到。值得参考的只有四处：
`StoredValueAllocationPolicy`（先充先用、批内按比例）、`StoredValueRedemptionPostingServiceImpl`（加锁顺序）、
`StoredValuePostingServiceImpl`（入账）、`StoredValueAllocationPolicyTest`。
其余大半是发行方、额度、清算和迁移，不参考。

### 1.2 本仓库：只剩外壳

| 部分 | 位置 | 现状 |
|---|---|---|
| B 端接口 119 个 | `shop-gateway/.../portal/biz/BizStoredValue*Controller` 等 | 转发给支付服务，三端没人调（[接口清单](./会员营销-接口清单.tsv)） |
| 顾客端接口 7 个 | `MpStoredValueController` 等 | 只有旧顾客端在调，它已不算在用 |
| 远程客户端 | `shop-gateway/.../payclient/`，`pay-api` 的 `PayStoredValue*Requests` | 对应的服务端已删 |
| 端口 | `shop-base/.../spi/storedvalue/`，28 个文件 | 按旧模型设计，含发行方、额度、迁移 |
| 旧的储值消费 | `EntitlementServiceOrderServiceImpl` | 走单独的「服务单」，不挂在门店订单上；第 148 行限定只有中国大陆和人民币 |

旧消费链**不能沿用**：台湾用不了，零售和餐饮用不了，也不参与门店订单的收款、退款和小票。

### 1.3 交易侧：要接入的地方都已经有了

| 能力 | 位置 | 对储值的意义 |
|---|---|---|
| 付清判断 | `StoreOrderSettlementServiceImpl#settle`（668 行起） | 锁订单后把各笔收款相加，够了就付清。储值加一个来源即可 |
| 收款尝试互斥 | `ord_terminal_payment.active_key`（ADR-071） | 一单同时只有一笔在收 |
| 改记现金前自动撤回 | `OfflineRecordServiceImpl#revokeOpenCollection` | AC12 直接用 |
| 统一退款 | `StoreOrderRefundServiceImpl`，计划写 `ord_refund_obligation` | 注释里已列了 `STORED_VALUE` 这种腿 |
| 退款顺序 | `OfflinePaymentMapper#refundSources`（233–250 行） | 后付的先退 |
| 部分收款不能取消 | `StoreOrderServiceImpl#cancel`（862 行） | 所以混合付款必须配一个「退回储值」（AC14） |
| 班次现金 | `CashShiftMapper.CASH_ROWS` | 按 `ord_payment` 的现金行合计，**不看挂在什么单上** |

### 1.4 会员营销库：表的现状

`n_member` 的迁移只有 V1。里面有 `ent_template`、`ent_use_intent`、`ent_usage`、`sv_issuer`、`sv_issuer_store_access`；
**没有 7 张账本表**（`sv_account`、`sv_lot`、`sv_recharge`、`sv_voucher`、`sv_entry`、`sv_hold_allocation`、`sv_posting_line`）。
它们只写在目标形态 `design/schema/ddl-target/07-n_member.sql` 里（1148 行起）。

### 1.5 有没有真实余额

| 记录 | 说什么 |
|---|---|
| [ADR-门店储值账户隔离](./ADR/ADR-门店储值账户隔离.md)（2026-10-20） | 当时的联调实例有效账户 0 个，「上线前重查」 |
| near-pay `docs/archive/ai-shop/ba87494c6/docs/technical/delivery/P6-清分结算-兼容发布记录.md` 47 行（2026-10-24） | 发布前后账户 **2 个、余额合计 36000 最小货币单位**，已入账 4 笔，**已实收未入账 1 笔** |

两条记录对不上，多半是不同的实例或不同时间（推测）。是测试还是真实顾客，文档没写。**必须现场核对**，见 §2.8。

### 1.6 会被改到的 / 不受影响的

- **会被改到**：门店订单付清、取消、退款；收款尝试表的读取方；收款记录汇总和线下记录的更正、作废；小票的付款方式；班次现金。
- **删除时要小心**：连锁模块四个类用到 `BrandChangeImpactPort`、`StoredValueOrganizationImpactPort`（`ChainServiceImpl`、`ChainMembership`、`ChainFranchiseServiceImpl`、`ChainDefaultServiceImpl`），删储值治理时要一起改。次卡与储值共用旧「服务单」，只删储值那一支。
- **不受影响**：积分、券、活动；near-pay 的收款和结算；会员合并（库-08），因为储值账户记人档号，不记会员号。

## §2 方案

### 2.1 边界：谁负责什么

![储值账本与真钱收款的边界](diagrams/stored-value-ledger-boundary.svg)

> 图：真钱在交易库和支付服务，余额在会员营销库。`ord_payment` 里的储值行只说明「订单收到这么多」，不是第二本余额账。

| 事情 | 谁负责 | 谁不能做 |
|---|---|---|
| 顾客有多少余额、怎么扣 | 会员营销 | 交易、行业、支付都不存余额 |
| 订单付清没有 | 交易 | 会员营销不改订单 |
| 收到的现金、转账 | 交易的收款记录 | 会员营销只引用收款记录号 |
| 刷卡、扫码及其退款 | near-pay | 不知道储值 |
| 充值和消费的结算 | 不结算：钱当场就在商家手里 | 账务结算库不进储值 |

### 2.2 库表

**`sv_*` 9 张逐张核：第一期建 6 张。**

| 表 | 第一期 | 结论 |
|---|---|---|
| `sv_account` | 建 | 改唯一键，见下；加 `checked_at`、`check_status`，记最近一次对账（§2.11） |
| `sv_lot` | 建 | 够用。去掉品牌列，加原始本金、原始赠金：按比例扣要用当初的比例，不能用剩余的 |
| `sv_recharge` | 建 | 加 `payment_record_no`（对应 `ord_payment.record_no`）；去掉品牌、活动、额度列；加索引 `(tenant_no, status, updated_at)` 给恢复任务用 |
| `sv_voucher` | 建 | 加 `store_no`、`order_no`、`title`、`operator_no`、`currency`。它就是流水列表，不加就要跨库去拼 |
| `sv_entry` | 建 | 不改 |
| `sv_hold_allocation` | 建 | 只留意图号、批次、本金、赠金。[清理清单](./清理清单-不用的表-2026-12-15.md) 33 行把它列为不用的表，**要从那份清单移出** |
| `sv_posting_line` | 不建 | 它记商家和发行方之间的债权。只有门店账户时，内容能从凭证直接推出来。[TDD-会员营销库收敛](./TDD-会员营销库收敛.md) AC8 要求写它，要同步改成「凭证和批次分录」 |
| `sv_issuer`、`sv_issuer_store_access` | 不动 | V1 已有，第一期不读写 |

品牌列以后要用再加，加可空列很便宜；现在建了没人写，反而看不出哪些有效。

**四处要改的设计：**

1. **账户唯一键**改成 `uk_sv_account_owner(tenant_no, customer_no, entity_no, store_no, currency)`，五列全部非空。
   `customer_no` 存人档号（`usr_person`）。目标形态现有两条键都含可空列，MySQL 里空值不算重复，挡不住同一个人开两个账户。
   不用 `user_no` 是因为柜台录入的会员可能还没注册。人档按手机号建，所以**没绑手机号的顾客不能办储值**。
2. **`ent_use_intent` 加唯一键** `uk_use_operation(tenant_no, operation_no)`，现在只是普通索引（V1 第 853 行）。它是付款防重的根据。加之前先查重复。
   换手机号不会换人档；但新号上原本有一份「商家录入、未注册」的人档时，会把那份并进来（`PersonServiceImpl#changePhone`）。
   两份人档在同一家店可能都有余额，所以人档合并时储值要跟着处理：对方没有账户就改 `customer_no`；两边都有，就把批次移过来，
   两个账户各写一张 `TRANSFER` 凭证，合计不变。
3. **`ent_use_intent` 加 `pay_amount`** 存储值金额，现在只有折扣金额列。
4. **方案不做多版本**。`ent_template` 注释写「每发布一次一行」，但目标形态的唯一键是单独的 `template_no`，两者矛盾，多版本写不进去。
   第一期方案建好后不能改内容，要改就停用再建一个。充值单和批次都存快照，历史不受影响。

`ent_grant`、`ent_instance`、`ent_ledger` 的注释也写了储值用法，与 `sv_*` 是两套。**定用 `sv_*`**，那几处注释删掉储值字样。

**不变式**（写在代码里，对账任务再查一遍）：余额和冻结都不小于 0；冻结不大于余额；账户 = 各批之和 = 凭证净额。

**迁移号**

| 库 | 号 | 内容 |
|---|---|---|
| `n_member` | **V11、V12** | V11 建 6 张表；V12 改 `ent_use_intent`。V8 是平台补贴，V9、V10 归次卡与生日 |
| `n_trade` | **V12** | `ord_payment`、`ord_terminal_payment` 只改列注释和取值。V11 是集单、求团迁表 |

Flyway 按号顺序执行。大号先上线，再补小号会被拒绝或跳过，所以一次发版要把号连着发完。
新表直接按规范写：时间 `datetime(3)`，金额 `_amount`。`ent_*` 旧列暂时还是 `_minor`，由库-14 统一改名。
建表要有建表权限的账号先执行，应用账号没有权限。

### 2.3 扣减与退回规则

- **扣**：批次按 `credited_at, lot_no` 排序，逐批用。批内赠金 = 向下取整（本次用额 × 原始赠金 ÷ 原始合计），其余算本金；某一项不够时由另一项补，最后一次用尽两项。
- **例**：第一批剩本金 1000、赠金 100，扣 550，得到本金 500、赠金 50。
- **退**：按那张扣款凭证的分录原样加回，不重新计算。
- **台币**：总额必须是整元。本金和赠金的拆分只在内部，可以有零头。

旧实现按商品范围匹配批次，用了一套网络流算法。第一期方案对全店通用，不需要它。

### 2.4 充值

| 步 | 库 | 做什么 | 防重 |
|---|---|---|---|
| 1 建单 | n_member | 冻结方案内容，状态 `WAIT_COLLECTION` | `request_id` 唯一；内容不同报冲突 |
| 2 确认收款 | n_member | 记下方式和金额，状态 `SUBMITTED`。从这里起不能取消 | 按当前状态更新 |
| 3 记真钱 | n_trade | 写一行 `ord_payment`：`source=OFFLINE`、`biz_type=SV_RECHARGE`、`biz_no=充值号` | `(entity_no, source, request_key)` 唯一 |
| 4 入账 | n_member | 一个事务里建批次、写凭证和分录、加余额，状态 `CREDITED` | 批次按充值号唯一；凭证按类型加单号唯一 |

停在第 2、3 步的，恢复任务**只往前做，不回退**：店员已经确认收到钱，回退会让钱有记录而顾客没余额。

`ord_payment` 多出这种行以后，要一起改的地方：

- 班次现金**不用改**，它按现金行合计，充值现金自动算进应有现金（AC6）。
- 收款汇总、营业额要把 `SV_RECHARGE` 单独列出。
- `/biz/payment/offline-records/…/correct`、`/void`、`/refund` 要**拒绝**这种行，否则钱作废了、余额还在。
- 从收款记录开发票的入口（`OfflineRecordInvoiceSourcePortImpl`）要拒绝这种行（Q9）。

**撤销**（Q6）：条件是这一批没有冻结、没用过。先在 n_member 扣回余额并写 `RECHARGE_REVERSE` 凭证，状态改为 `REVERSING`；再在 n_trade 记冲正，改为 `REVERSED`。中断由恢复任务补后一半。

### 2.5 储值付款与顾客确认

![储值付款：顾客在 H5 上确认](diagrams/stored-value-payment-confirm.svg)

> 图：收银员发起后不扣钱也不冻结；顾客点确认才冻结，订单收下才扣。

**三步确认**

| 步 | 事务 | 做什么 |
|---|---|---|
| ① 占 | n_member | 核对登录人就是账户本人 → 锁意图 → 锁账户 → 锁批次 → 冻结；意图 `PREVIEWED` → `HELD` |
| ② 收 | n_trade | 锁订单 → 锁收款尝试；尝试仍是 `PENDING`、没过期、订单待付款、金额不超过还差的数，才写 `ord_payment` 并判付清，尝试改 `SUCCEEDED`。否则返回「不收」 |
| ③ 扣或放 | n_member | 收下：扣余额、写凭证，意图 `COMMITTED`，记一条 `ent_usage`。不收：解冻，意图 `RELEASED` |

第 ③ 步不会因为余额不足失败，因为钱已经冻结。账户在这期间被停用也照常扣完。

**为什么先占再收**：先收再扣，扣款失败时订单已经付清、货已拿走；先扣再收，订单不收时要倒回去，顾客会看到余额先少后多。

| 出了什么事 | 结果 |
|---|---|
| ① 之后断了 | 恢复任务每 30 秒找停住超过 30 秒的意图，重做 ②（§2.11） |
| ② 做成了，没收到回复 | 重做 ②，按收款尝试号查到已记，返回「收下」 |
| 顾客连点两次 | 第二次看到意图不是待确认，直接返回当前结果 |
| 两台收银机同时用一个账户 | 账户行锁排队，后一个余额不足就失败 |
| 收银员撤回、超时、取消订单 | 都先在订单锁内把尝试改成 `CANCELLED` 或 `EXPIRED`；之后 ② 不收 |
| 等确认时扫码的钱晚到 | ② 发现金额超过还差的数，不收，放开冻结 |

意图的 `source_type` 用新值 `STORED_VALUE_PAY`，**不能用 `ORDER`**：券的恢复任务会扫所有 `ORDER` 的占用（`CouponUseServiceImpl#recoverPending`），会把储值占用当成券处理。

**混合付款**：每次收款金额 = 指定金额，上限是「应付减已收」。储值不够时 Pocket 默认填全部余额，剩下的走原有收款方式。订单正在按人分账时，第一期不能用储值。

**顾客怎么收到确认**

| 项 | 做法 |
|---|---|
| 谁发起 | 收银员。顾客不能自己发起 |
| 认人 | 顾客出示 H5 会员码，或按手机号查会员。查到人只能看余额，不能扣 |
| 通知 | 会员码页面开着，每 2 秒查一次待确认，直接弹出。按手机号找的，Pocket 显示一个二维码，扫开就是确认页。二维码里只有收款尝试号，打开后仍要登录本人 |
| 顾客看到 | 店名、订单金额、本次扣多少、扣后剩多少 |
| 有效期 | 5 分钟，到点自动失效，收银员可以重新发起。时长做成配置 |
| 拒绝 | 有「不付」按钮，Pocket 立刻显示已拒绝 |
| 没手机、断网、没登录 | 不能扣，换别的方式付（Q7） |
| 收银机断网 | 不提供储值这个选项 |

第一期不发短信和推送。顾客就站在柜台前，页面查询够用。

### 2.6 退回

**付清后整单退**：走现有 `POST /biz/store-orders/refunds`，不加新接口。

1. 交易侧定计划，储值那笔收款得到一条 `STORED_VALUE` 腿，需要 `biz:sv:refund` 权限。
2. 会员营销按扣款凭证的分录加回余额，写 `REFUND` 凭证。`(biz_type, origin_voucher_no)` 唯一，保证只整退一次。
3. 交易侧记负数收款行，腿改成 `SUCCEEDED`。

中断后由现有的退款对账任务重做，2、3 都能重复执行。
如果按退款顺序分到储值腿的金额小于这笔储值的全额，整个退款在定计划时拒绝（AC17）。先退现金那一部分是可以的。

**没付清就不要了**（AC14）：`POST /biz/stored-value/payment/refund`。在订单锁内把储值收款行改为 `REVERSED`，**同一事务**写一条退款腿；再到会员营销加回余额。之后订单就能取消。

### 2.7 权限、开关、对账

- **权限码不新增**，沿用 `pay:sv:*` 七个和 `biz:sv:refund`（`BizPerms` 110–116、232 行），在服务内判。名字里的 `pay` 不改，改了要重新授权。运营端的 `pay:stored-value:view`（`Perms` 238 行）删除。
- **两个开关**，默认都关：`shop.stored-value.recharge-enabled` 管办理充值，`shop.stored-value.payment-enabled` 管付款。查询和退回不受开关影响。
- **对账任务**每天一次，只报警不自动改：账户、批次、凭证三者相等；每行储值 `ord_payment` 对应一张扣款凭证；每张充值凭证对应一行收款。占用太久没做完的，由恢复任务随时报（§2.11）。

### 2.8 旧数据

先由有权限的人在现场**只读**核对，每个可能的旧库都要查（166 旧支付库、旧主库 `ai_shop_ume`、`n_pay_*`）。
语句可照 `deploy/sandbox-unify/00-precheck.sql` 279–335 行改：

| 待核 | 为什么 |
|---|---|
| `sv_account` 有几行，本金、赠金、冻结各多少，按执行环境分 | 判断测试还是真实 |
| `sv_recharge` 有没有「已实收未入账」 | 记录里有 1 笔：顾客可能付了钱没拿到余额 |
| `sv_lot` 合计是否等于账户余额 | 对不上就不能直接搬 |
| `user_no` 能不能都对上人档 | 新账户按人档记 |
| `n_member.ent_use_intent` 的 `operation_no` 有没有重复 | 决定唯一键能不能加 |

**核对结果（2026-12-23，用户同意，只读）**：.61 上有 `sv_account` 的库都是 0 行——`ai_shop_ume`、`ai_shop_ume_bak`、`ai_shop_ume_rehearsal`、`nearpay_prod`、`nearpay_v2_test`
（两个测试副本 `prodqa81_*`、`shopqa81_*` 没查）；`n_member.ent_use_intent` 也是 0 行，唯一键可以直接加；12-22 删库前的 67 个备份文件里没有储值账户、批次、充值的数据。
当时那 2 个账户、36000 在哪个实例没有查到。**现有的库里没有要搬的余额，不写搬数脚本**；以后若找到那个实例，再按下面的办法处理。

- **全是测试数据**：不搬，旧表留档。
- **有真实余额**：在开放办理前用一次性脚本搬。每个旧批次建一个新批次，写 `OPENING` 凭证，保留原始本金、赠金和入账时间。搬前搬后总额逐账户相等才算完。旧流水不搬，留在旧库备查。
- **开放办理以后不再允许搬**，因为那时新旧余额会混在一起。

### 2.9 接口

命名按[接口路径规范](./TDD-接口路径不带参数-全量.md)：查询 GET 加 `?`，写操作 POST 加 body。只剩一套充值，所以叫 `recharge`，不再叫 `plan-recharge`。

**B 端 18 个（调用方：Pocket）**

| 组 | 接口 | 权限 |
|---|---|---|
| 方案 | `GET /biz/stored-value/plan/list` | `pay:sv:plan:read` |
| | `GET /biz/stored-value/plan/get?planNo=` | `pay:sv:plan:read` |
| | `POST /biz/stored-value/plan/create`（可带 `Idempotency-Key`） | `pay:sv:plan:manage` |
| | `POST /biz/stored-value/plan/status/update` | `pay:sv:plan:manage` |
| 充值 | `POST /biz/stored-value/recharge/create` | `pay:sv:recharge:create` |
| | `POST /biz/stored-value/recharge/receive` | `pay:sv:recharge:receive` |
| | `POST /biz/stored-value/recharge/cancel`（未收款） | `pay:sv:recharge:create` |
| | `POST /biz/stored-value/recharge/reverse`（未用过，Q6） | `biz:sv:refund` |
| | `GET /biz/stored-value/recharge/get?rechargeNo=` | `pay:sv:recharge:read` |
| | `GET /biz/stored-value/recharge/list?storeNo=&memberNo=&status=&size=` | `pay:sv:recharge:read` |
| 付款 | `POST /biz/stored-value/payment/create` | `pay:sv:consume:create` |
| | `GET /biz/stored-value/payment/get?paymentNo=` | `pay:sv:consume:create` |
| | `POST /biz/stored-value/payment/cancel`（顾客未确认） | `pay:sv:consume:create` |
| | `POST /biz/stored-value/payment/refund`（整笔退回） | `biz:sv:refund`，或店长授权单 `grantNo` |
| 查询 | `GET /biz/stored-value/account/list` | `pay:sv:account:read` |
| | `GET /biz/stored-value/account/get?accountNo=` 或 `?customerRef=` | `pay:sv:account:read` |
| | `GET /biz/stored-value/record/list?accountNo=` | `pay:sv:account:read` |
| | `GET /biz/stored-value/record/get?recordNo=` | `pay:sv:account:read` |

**顾客端 7 个（调用方：H5，须登录，只能看自己的）**

| 接口 | 用途 |
|---|---|
| `GET /mp/stored-value/payment/list` | 我的待确认，会员码页轮询 |
| `GET /mp/stored-value/payment/get?paymentNo=` | 确认页 |
| `POST /mp/stored-value/payment/confirm` | 确认 |
| `POST /mp/stored-value/payment/reject` | 不付 |
| `GET /mp/stored-value/store/list` | 我在哪些店有余额 |
| `GET /mp/stored-value/record/list?storeNo=` | 流水 |
| `GET /mp/stored-value/record/get?recordNo=` | 流水详情 |

**行业：0 个新接口。** 餐饮、美业的单子已经是门店订单，由 Pocket 调上面的付款接口。

关键请求：

```
POST /biz/stored-value/payment/create
{ storeOrderNo, customerRef, amountMinor, requestId }
→ { paymentNo, status, expireAt, confirmUrl }     paymentNo 就是收款尝试号

POST /mp/stored-value/payment/confirm
{ paymentNo, amountMinor }                        金额与请求不同就拒绝，防止页面看到的与实际扣的不一致
→ { status, balanceMinor }
```

**给 Pocket：找回待收款的单**

建单后离开页面，用列表找回，不要重新建。

```
GET /biz/stored-value/recharge/list?status=WAIT_COLLECTION
→ [ { rechargeNo, status, planNo, planTitle, principalMinor, bonusMinor, currency, createdAt, … } ]
```

| 入参 | 必填 | 说明 |
|---|---|---|
| `storeNo` | 否 | 不传就是当前门店（`X-Store-No`）；传了自己不能管的店返回 403 |
| `memberNo` | 否 | 只看这位会员。没绑手机号的会员报 80303，与建单一致 |
| `status` | 否 | `WAIT_COLLECTION` 待收款、`SUBMITTED` 正在入账、`CREDITED` 已入账、`CANCELLED` 已取消、`REVERSING` 正在撤销、`REVERSED` 已撤销；其他值拒绝 |
| `size` | 否 | 默认 20，1 到 100。没有翻页 |

- 返回数组，新的在前。每一项的字段与 `recharge/get` 完全一样；`balanceMinor` 是账户**现在**的余额，待收款的单为空。
- 返回里没有顾客姓名。要按顾客找，从会员页带 `memberNo` 进来。
- 找到后照常收款或取消。收款、取消只认当前门店的单，看别的店的单要先切过去。
- 建单页同一次办理，网络重试要用同一个 `requestId`，服务端返回原来那张。

**给 Pocket：建方案防重**

`plan/create` 以前每提交一次就建一个，连点两下会有两个一样的方案。现在请求头可带 `Idempotency-Key`（1 到 64 个字符，首尾不能是空格）：

- 进入建方案页时生成一个，提交失败重试用同一个；建成后换新的。
- 同一家店同一个键返回原来那个方案；键相同但名称或金额变了，返回「冲突」。
- 不带也能建，但不防重，所以页面必须带。

**119 个旧接口的处置**

| 节点 | 总数 | 有去处 | 删除 | 说明 |
|---|---|---|---|---|
| N36 方案与治理 | 76 | 5 | 71 | 留方案 4 个；`context` 并入方案列表。删品牌活动、审批、发行方、额度、结算账单、迁移 |
| N37 充值 | 23 | 10 | 13 | `plan-recharges` 8 个换成 `recharge`；选顾客 2 个改用会员码和会员查询。删 `recharges`、`issuer-recharges` 等 |
| N38、N39 消费与退回 | 6 | 6 | 0 | 换成 `payment`；付清后的退回并入统一退款 |
| N40 查询 | 14 | 5 | 9 | 换成 `account`、`record`。删品牌和发行方报表 |
| **合计** | **119** | **26** | **93** | 「有去处」是换成新接口，旧地址同样删掉，不保留兼容 |

另有顾客端 7 个由新的替换，内部 4 个删除。

### 2.10 模块设计与分步实施

新代码放 `shop-core` 的 `ai.neargo.shop.storedvalue`，不加 Maven 模块。它和 `trade` 只通过 `shop-base/.../spi` 的两个端口互调：
`StoredValueTenderPort`（交易实现：占位、收下、撤回、记充值收款、冲正）和 `StoredValueReturnPort`（储值实现：按凭证退回）。
用架构测试守住：`storedvalue` 以外不得读写 `sv_*`。

| 步 | 做什么 | 主要文件 | 依赖 | 怎么退回 |
|---|---|---|---|---|
| **1 清旧接口** | 删 93 个接口和它们独用的远程客户端、契约、端口；连锁模块去掉储值影响检查 | 删 `BizBrandStoredValueActivityController`、`BizBrandFinancialChangeController`、`BizStoredValue{Activity,BrandActivation,GovernanceCapability,Issuer,IssuerOperations,Migration,Policy,Report,Settlement,Wallet}Controller`；改 `BizStoredValueController`、`BizMemberScopeController`、`Chain*Impl`、`ShopStoreMemberRoutes` | Q2 | 还原提交 |
| **2 建表和方案** | 6 张表、`ent_use_intent` 两处改动、方案 4 个接口 | 新增 `db/n_member/V11`、`V12`；`storedvalue/{entity,mapper}`、`StoredValuePlanService`；改 `ddl-target/07-n_member.sql` | Q1、Q4、Q5、Q6 | 空表留着，不影响旧功能 |
| **3 充值** | 建单、收款、入账、撤销、恢复；人档合并时余额跟着走 | 新增 `StoredValueRechargeService`、`StoredValuePostingService`、`StoredValueRecoveryJob`；改 `OfflineRecordServiceImpl`、`OfflinePaymentMapper`、`OfflineRecordInvoiceSourcePortImpl` | 2 | 关充值开关 |
| **4 查询** | B 端 4 个、顾客端 3 个 | 新增 `StoredValueQueryService` | 3 | 还原提交 |
| **5 付款** | 发起、确认、撤回、恢复；付清判断加储值来源 | 新增 `StoredValuePaymentService`、`StoredValueAllocationPolicy`、`StoredValueTenderPortImpl`、`StoredValueConfirmExpireJob`；改 `StoreOrderSettlementServiceImpl`、`CollectionEntry`、`CollectionAttemptsImpl`、`ord_*` 列注释 | 3 | 关付款开关 |
| **6 退回** | 退款加储值腿；未付清退回 | 新增 `StoredValueReturnPortImpl`；改 `StoreOrderRefundServiceImpl`、`OfflinePaymentMapper#refundSources`、`BizStoreOrderRefundController` | 5 | **不单独退回**，见下 |
| **7 对账与收尾** | 对账任务；删三个旧任务（§2.11）、余下的旧接口、旧端口、服务单里的储值分支、`pay-api` 储值契约；旧数据按 §2.8 处理 | 新增 `StoredValueReconcileJob`；改 `EntitlementServiceOrderServiceImpl`、`Perms` | 6、Q8 | 还原提交 |
| **8 界面** | Pocket：方案、充值、付款、退回（功能-18）；H5：确认页、余额页 | `ai-shop-bapp`；功能-13 所在的 H5 | 7、功能-13 | 隐藏入口 |

- **第 1 步与账本无关**，Q2 定了就能先做，后面的改动会少很多。
- **第 5、6 步必须一起上线**，不能出现能扣不能退。
- 功能-19（餐饮、美业用储值）没有单独的后端步骤，第 8 步做完后逐个行业走一遍即可。

**上线顺序**：现场核对（§2.8）→ 备份 → 有权限的账号建表 → 发后端，开关全关 → 启用定时任务（§2.11）→ 需要时搬旧余额 → 对账通过 → 选一家店打开充值和付款 → 看几天对账 → 其他门店。

**有了真实余额以后怎么退回**：只能关掉充值开关，不能退回旧版本，旧版本不认识这些余额。**付款、退回和查询要一直开着**，否则顾客的钱用不了。这是整个方案的不可逆点，就在第一笔真实充值。

### 2.11 定时任务

用户 12-22 定：定时跑的都做成独立任务，由任务系统（`backend/job/`）按时间调 `POST /internal/job/{任务名}/run`。
储值照此做：只写 `JobHandler` 和 `JobDeclaration`，**不加 `@Scheduled`，不自己起线程**。样例是 `OrderPointsRecoveryJob`。

**原设计新增三个，都归会员营销；现在只做第一个，另两个暂停**

| | `stored-value-recovery` | `stored-value-confirm-expire` | `stored-value-reconcile` |
|---|---|---|---|
| 做什么 | 把停在中间的充值、撤销充值、付款做完 | 顾客超时没确认的付款改为已过期 | 核对余额与凭证、凭证与收款，只报不改 |
| 时间 | 每 30 秒，`0/30 * * * * *` | 每分钟，`45 * * * * *` | 每天 05:00，`0 0 5 * * *` |
| 一次上限 | 充值、付款各 100 笔 | 200 笔 | 2000 个账户 |
| 超时 / 持锁 | 60 秒 / 120 秒 | 50 秒 / 180 秒 | 600 秒 / 900 秒 |
| 处理位置 | `n_member`：`sv_recharge.status`、`ent_use_intent.status`，按 `updated_at` 从旧到新 | `n_trade`：`ord_terminal_payment.status`、`expire_at` | `n_member`：`sv_account.checked_at`（新加） |
| 日志 | 只记失败和状态变化 | 只记失败和状态变化 | 每次都记 |
| 不跑会怎样 | **最严重**：顾客付了钱没到余额；余额一直冻着；订单已付清而余额没扣 | 不会错账。没人再碰的订单一直显示「等顾客确认」 | 账错了没人知道 |

时间按东八区。处理位置就是业务行自己的状态和时间，不另建进度表，也不记在内存里；停几轮再跑，会从最旧的接着做。

**`stored-value-recovery`**

- 挑这几种，且 `updated_at` 已过 30 秒：充值单 `SUBMITTED`（重做记真钱和入账）、`REVERSING`（余额已扣回，补记收款冲正）；`source_type=STORED_VALUE_PAY` 且 `HELD` 的意图（重做 §2.5 的 ②③）。
- 每笔单独做。失败就只更新这一行的 `updated_at`，让它排到后面，坏的一笔不会堵住别的。
- 充值单收款确认已过 10 分钟、或意图过了有效期 10 分钟还没做完，本轮返回 `FAILED` 并写明笔数，运营端任务页会变红。**不等每天的对账才报**。
- 和正在进行的请求撞上也没关系：两边抢同一行锁，后到的看到状态已变就返回。

**`stored-value-confirm-expire`**

- 只挑 `entry=STORED_VALUE`、`PENDING`、`expire_at` 已过的。先在订单锁内把收款尝试改成 `EXPIRED`，再把 `PREVIEWED` 的意图改成 `RELEASED`。
- 意图已经是 `HELD` 的不在这里解冻：尝试过期后 ② 会答「不收」，由恢复任务放开。解冻只有一个地方做。
- 改完尝试就断了，留下的意图没有冻结余额，确认时又会查有效期，所以无害。
- **到期不靠这个任务才生效**。确认、发起新收款、取消订单时都先看 `expire_at`，过期的当场改掉。所以任务停了，收银员仍能换方式收款。
- 现有的 `store-terminal-payment-recon` 只处理刷卡和收款码两种入口，不会碰储值。

**`stored-value-reconcile`**

- **账户**：挑 `checked_at` 早于今天的，从旧到新。一次读出余额、各批之和、凭证净额，比完写 `checked_at` 和 `check_status`（`OK` / `MISMATCH`）。一天做不完的，第二天先做剩下的；账户超过 2000 个再把时间改密。
- **收款**：最近 7 天（到昨天为止），按门店、日期、业务类型，比较 `ord_payment` 和 `sv_voucher` 的笔数与金额。不等时再按单号逐笔找，跨零点的那种会在这一步消掉。这段每次整段重算，不需要记位置。
- 有任何一处不一致就返回 `FAILED`，说明里写处数和前几个单号，明细进程序日志。账户不一致会每天报到改好为止；收款不一致报 7 天。停超过 7 天要手动触发，用参数 `days` 指定范围。
- 不自动改账，也不因此停用账户。

**不做成任务的**

| 事 | 为什么 |
|---|---|
| 充值单建了没收款 | 没收钱，也没动余额，店员可以取消 |
| 储值退回中断 | 退款腿存在 `ord_refund_obligation`（`state`、`next_attempt_at`），由交易域的 `store-terminal-payment-recon` 重做，一次 200 笔。**第 6 步起储值依赖它**，它停了储值退款会卡住 |
| 余额到期 | 第一期余额不过期 |

`store-terminal-payment-recon` 现在自己起线程每 30 秒跑，也能被任务系统调。它同样不合「只由任务系统触发」的口径，但归交易域，不在储值里改。
统一时要先在任务系统里启用它，再去掉自带的线程；反过来会让刷卡、扫码和退款都没人补。

**现有三个任务**

| 任务 | 现在管什么 | 去向 | 归谁 |
|---|---|---|---|
| `stored-value-notification` | 每分钟发 `notify_stored_value_task` 里的微信订阅消息，来源是支付侧的旧事件 | **删**，先不启用。旧事件不会再来，第一期也不做消息。表按目标形态并入 `notify_message`、`notify_delivery` | 储值第 7 步删任务和写入方；表和以后的储值消息归通知，不再单设储值任务 |
| `entitlement-recovery` | 四类加一类：充值、服务单退款、服务单使用、订单使用；活动送权益 B 线正在删 | **删**。充值、付款由 `stored-value-recovery` 接替，旧表不迁。其余几类也是调支付侧已删的代码，恢复不了 | 储值第 7 步。活动送权益归 B 线；次卡重做时自带恢复，归 K 线 |
| `entitlement-target-refund` | 只管服务单退款，与上一个是同一段扫描，靠 `ord_service_refund_recovery_owner` 决定谁来做 | **删**，连同那张归属表。储值退回改走统一退款 | 储值第 7 步 |

三个都把旧 `@Scheduled` 一起删掉，不必先改造。删之前在现场只读查一次未完成的旧单（`pmt_recharge_intent`、`ord_ent_service_order`、`ord_ent_order_use`），
有就随 §2.8 逐笔处理，不能直接删任务了事。后两个任务的处理位置记在内存里，重启就从头扫，新任务不沿用。

**上线**

1. 三个新任务随第 3、5、7 步各自合入。任务首次登记时默认停用，要在运营端手动打开。
2. 打开充值和付款开关**之前**，三个新任务和 `store-terminal-payment-recon` 都要手动跑通一次并启用。任务系统没部署好，储值就不能开放。
3. 关掉充值、付款开关时，任务**不停**，已经开始的要做完。

任务系统本身的部署（任务库、令牌、调度进程）不归储值，见会员营销任务清单 §9.5（代码-17）。

## §3 选型

| 问题 | 采用 | 没采用 |
|---|---|---|
| 账本放哪 | 会员营销库 | 支付服务：代码已删，还要跨服务。见 [ADR-073](./ADR/ADR-073-储值账本归会员营销库.md) |
| 付款挂在哪 | 门店订单的一种收款方式 | 沿用「服务单」：要另做一套退款、小票、班次，台湾也用不了 |
| 跨库一致 | 先占、再收、后扣，加恢复任务 | 分布式事务：两个库各用自己的事务管理器，项目里没有这个设施。消息队列串起三步：顾客等着看结果，同步调用更直接；队列留给通知和报表 |
| 等确认时 | 不冻结，确认时才冻结 | 发起就冻结：收银员误点会锁住顾客的钱 |
| 顾客引用 | 人档号 | 会员号会随会员合并重发；用户号在柜台录入时可能为空 |

## §4 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| 旧库里有真实余额而没发现 | 顾客的钱「不见了」 | §2.8 核对写进上线前置条件，没核完不打开开关 |
| 功能-13 没做完 | 后端做好也不能开放付款 | 可以先只开充值吗？**不建议**：能充不能用，会引起投诉。两个开关一起开 |
| 改了门店订单的付清和退款 | 影响所有收款 | 储值是加一个分支；现金、刷卡、扫码原有测试必须全部通过 |
| 充值行混进现有报表 | 营业额虚高 | 第 3 步逐个检查读 `source='OFFLINE'` 的地方，AC6 的测试要覆盖汇总 |
| 顾客注销账号时还有余额 | 人档手机号被让出，重新注册会是新的人，找不到旧余额 | 有余额时先提示并拦住注销，处理办法随 Q9 一起问法务 |
| 与库-08、库-14 同时改 `n_member` | 迁移号和列名冲突 | 按清单储值排在第三批，在两者之后；新表自带新命名 |

## §5 对账三 · 实现 → 需求（测试）

都已编写并编译通过，**一个都没运行**。需要真实 MySQL 的已标出：行锁和唯一键在内存库里测不出来。

| AC | 测试方法 | 环境 |
|---|---|---|
| AC1 | `StoredValuePlanServiceTest#plan_is_visible_only_in_its_store` | 单元 |
| AC2 | `StoredValuePlanServiceTest#disabled_plan_blocks_recharge_but_keeps_balance` | 单元 |
| AC3 | `StoredValueRechargeServiceTest#receive_credits_principal_bonus_and_one_lot` | 单元 |
| AC4 | `StoredValueRechargeMysqlTest#concurrent_receive_credits_once` | MySQL |
| AC5 | `StoredValueRechargeMysqlTest#recovery_credits_when_cash_recorded_but_not_credited` | MySQL |
| AC6 | `StoredValueRechargeCashTest#recharge_cash_counts_in_drawer_not_in_sales`、`#recharge_record_cannot_be_voided_or_corrected` | 单元 |
| AC7 | `StoredValuePaymentServiceTest#create_does_not_hold_or_deduct` | 单元 |
| AC8 | `StoredValuePaymentMysqlTest#confirm_twice_deducts_once` | MySQL |
| AC9 | `StoredValuePaymentServiceTest#other_user_cannot_see_or_confirm` | 单元 |
| AC10 | `StoredValuePaymentServiceTest#confirm_after_cancel_expiry_or_order_cancel_releases_hold` | 单元 |
| AC11 | `StoredValuePaymentMysqlTest#two_payments_on_one_account_never_overdraw` | MySQL |
| AC12 | `StoredValueCollectionTest#stored_value_attempt_excludes_other_collections`、`#cash_revokes_pending_stored_value` | 单元 |
| AC13 | 暂停；只收整单由 `StoredValueCollectionTest#only_pays_a_whole_unpaid_order` 守 | 单元 |
| AC14 | 暂停 | — |
| AC15 | `StoredValueReturnMysqlTest#whole_refund_restores_original_lots_once` | MySQL |
| AC16 | 混合付款暂停；整单退由 `StoredValueRefundTest#unified_refund_returns_balance`、`#payment_refund_returns_balance_once`、`#without_permission_needs_manager_grant` 覆盖 | 单元 |
| AC17 | `StoredValueRefundTest#unified_refund_returns_balance` | 单元 |
| AC18 | `StoredValueQueryServiceTest#consumer_view_hides_principal_and_bonus`、`#merchant_cannot_read_other_store` | 单元 |
| AC19 | `StoredValuePaymentServiceTest#twd_requires_whole_yuan` | 单元 |
| AC20 | `StoredValuePaymentServiceTest#food_and_beauty_orders_use_same_entry` | 单元 |
| AC21 | 暂停 | — |
| AC22 | `StoredValueRechargeServiceTest#reverse_only_untouched_lot` | 单元 |

2026-12-24 加的两项：`StoredValueRechargeServiceTest#list_finds_uncollected_newest_first`、`BizStoredValueRechargeControllerTest`（储值单列表）；`StoredValuePlanServiceTest#same_key_creates_one_plan`（建方案防重）。

另外五条不对应 AC，但必须有：
`StoredValuePaymentMysqlTest#failed_row_moves_to_back_and_does_not_block_others`、`StoredValueRecoveryJobTest#reports_failed_when_stuck_over_ten_minutes`、
`StoredValuePaymentMysqlTest#recovery_finishes_each_interrupted_step`（三步各断一次）、
`StoredValueAllocationPolicyTest#fifo_and_original_ratio_with_rounding`、
`StoredValueBoundaryArchTest#only_storedvalue_touches_sv_tables`。

## §6 对账二 · 设计 → 实现

2026-12-23 实现，除「口径变更」表外，与设计不同的地方：

| 设计 | 实际 | 原因 |
|---|---|---|
| 第 1 步只删 93 个，其余随后续步骤换 | 第 1 步把旧储值接口、三个旧任务、服务单的储值分支、通知一次删完 | 后面都没有实现，分两次删要反复改同一批文件 |
| 删运营端 `pay:stored-value:view` | 没删 | 权限已入库，删除牵涉运营端 |
| 充值请求号按租户唯一 | 加上 `entity_no` | 不同商家的请求号可能相同 |
| 只收 `customerRef` | 也收 `memberNo`，二选一 | 店员按手机号查到会员时没有会员码 |
| `StoredValuePostingService` | 叫 `StoredValueLedger` | 只是改名 |
| 对账的边界测试 | `StoredValueBoundaryArchTest` 扫源码 | ArchUnit 看不见 SQL 字符串 |

迁移：`n_member` V11（6 张 `sv_*` 表）、V12（`ent_use_intent` 加唯一键和 `pay_amount`），`n_trade` V12（只改列注释）。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-22 | 用户定：账本归会员营销库，开放办理前搬；顾客在 H5 上点确认 |
| 2026-12-22 | 本设计写成，等用户确认 Q1–Q9 |
| 2026-12-23 | 用户确认 Q1–Q9；同日定「不新增功能」，见「口径变更」；撤销充值随后由用户恢复。后端第 1–7 步写完，编译通过，测试未运行 |
| 2026-12-24 | 加储值单列表（离开页面后找回待收款的单），建方案可带 `Idempotency-Key` 防重。不加表、不加迁移 |
