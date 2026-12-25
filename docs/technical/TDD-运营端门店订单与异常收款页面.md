# TDD-运营端门店订单与异常收款页面

状态：草稿
关联需求：`docs/technical/零售-任务清单.md` T1.7；`docs/technical/零售-功能清单.md` RTL-E14、RTL-F02；`docs/technical/零售-节点清单与流程.md` R39、R60
创建：2026-12-22 · 最后更新：2026-12-22

运营端给三个已有的只读接口补页面：门店订单、终端收款、异常收款。接口一个都不改，新增的契约只有三个菜单功能点和三语词条。

## 验收标准

需求文档里没有这三页的验收条目，按 T1.7 原文补：

- AC1：有 `pay:order:view` 的运营登录后，「订单中心」下看得到「门店订单」「终端收款」「异常收款」三条菜单；没有这个码的看不到。
- AC2：门店订单页能按商家、门店、付款状态、订单类型、收款入口、单号、结帐日期筛选，上一页、下一页翻页；点一行能看到这张单的商品、每次收款尝试、收款流水、退款和状态记录。
- AC3：终端收款页能切「待退回 / 已退回」，每行看得到门店、门店订单号、支付单号、终端、金额、卡号末四码和最近一次退回申请；点门店订单号能打开那张门店订单的详情。
- AC4：异常收款页能切「待退回 / 已退回」，每行看得到原因（重复、多收、晚到）、到账金额、应退金额、处理状态；已退回的看得到退款号、退回时间、经办人。
- AC5：三页都只读，页面上没有任何会改数据的按钮；`POST /ops/abnormal-payments/return` 不接。
- AC6：简体、繁体、英文三种语言下，菜单名与页面文字都是对应语言。
- AC7：界面清单 `docs/technical/design/ui-catalog.json` 里有这三条。

不做：

- 异常收款在运营端确认退回（接口已有，本次不接，页面只看）。
- 给终端收款、异常收款两个接口加门店、时间、单号筛选和服务端翻页（见 §1「接口现状」）。
- 把这三页放进支付中心页签。

## §0 对账一 · 需求 → 设计

| AC | 需求原文（一句话） | 落点 |
|---|---|---|
| AC1 | 三条菜单，按 `pay:order:view` 显示 | `ops-web/lib/nav.ts` 三个叶子；`lib/platform-nav.ts` 订单中心；功能点迁移 `V788`；现场脚本 `27-ops-store-order-menu.sql` |
| AC2 | 门店订单列表与详情 | `ops-web/app/store-orders/orders-tab.tsx`、`order-detail.tsx`；`GET /ops/store-orders`、`POST /ops/store-order/detail` |
| AC3 | 终端收款列表，能跳门店订单 | `ops-web/app/store-orders/terminal-tab.tsx`；`GET /ops/terminal-payments` |
| AC4 | 异常收款列表，看原因与处理状态 | `ops-web/app/store-orders/abnormal-tab.tsx`；`GET /ops/abnormal-payments` |
| AC5 | 只读 | 三个页签不引任何写接口；契约里不加 `return` |
| AC6 | 三语 | `app/store-orders/copy.ts`（简体与英文，繁体由简体转换）；`lib/i18n/nav-labels.ts`、`lib/i18n/nav-zh-TW.ts` |
| AC7 | 界面清单 | `python3 scripts/gen-ui-catalog.py` 重新生成 |

**孤立项**：没有。

## §1 现状与影响面

### 接口现状（2026-12-22 核对，提交 `99c84df30`）

| 接口 | 权限码 | 筛选 | 翻页 | 详情 |
|---|---|---|---|---|
| `GET /ops/store-orders` | `pay:order:view` | 商家、门店、付款状态、订单类型、收款入口、单号（完整的订单号或支付单号；选了门店再认本地单号）、结帐日期起止 | 游标，每页 1–100 | `POST /ops/store-order/detail`：商品、收款尝试、收款流水、退款、状态记录 |
| `GET /ops/terminal-payments` | `pay:order:view` | 只有状态：`EXCEPTION` 待退回、`RETURNED` 已退回 | 没有，最多 200 条，最近的在前 | 没有单独的详情，行上字段已经是全部 |
| `GET /ops/abnormal-payments` | `pay:order:view` | 只有状态：`PENDING` 待退回、`RETURNED` 已退回 | 没有，最多 200 条 | 没有单独的详情，行上字段已经是全部 |

三个接口都在 `backend/shop-core/.../trade/api/ops/`，查询按登录人的数据域给。

终端收款这个接口只给**核对不过、没记进订单**的刷卡收款，不是全部终端收款；页面说明里写清。

后两个接口没有门店、时间、单号筛选，也不翻页。本次不加：它们列的是「钱收了但没记进订单」的待办，量本来就小，接口实现里也按这个前提写（按状态走索引取最近 200 条）。页面在取回的这批里按门店号、单号做本地筛选和本地翻页，取满 200 条时提示「只显示最近 200 条」。要加服务端筛选得改交易域的两个服务，那批文件别的会话正在改，另立任务。

### 与此前约定的关系

`ops-web/known-orphan-endpoints.txt` 12-17 的登记写「重复付款与门店订单两页做在 near-pay 的 ops-web，本仓库的运营端不再做支付类页面」。之后 near-pay 的运营页面已经搬进本仓库 `ops-web/app/payment-center/`，`../near-pay/ops-web` 里也查不到这几个接口的调用；T1.7（2026-12-22）定在本仓库补。那四条登记连同 12-14 的 `GET /ops/terminal-payments` 随本次删除，留下 `POST /ops/abnormal-payments/return`（本次不接）。

### 为什么不放进支付中心页签

`app/payment-center/module.ts` 的规矩是只列 near-pay v2 有接口的页面，模块内不调本仓库别的接口。这三个接口在 ai-shop，与电子发票同样处理：单独一个路由。

- 相关现有模块：`ops-web/lib/nav.ts`（菜单）、`lib/platform-nav.ts`（一级入口的编排）、`lib/api/`（接口封装）、`app/e-invoices/page.tsx`（同类只读页签页的写法）、`app/mall/platform-order-list.tsx`（游标翻页的写法）。
- 可直接复用：`TabHeader`、`DataTable`、`Pagination`、`Drawer`、`DrawerSection`、`Field`、`StatusBadge`、`HelpNote`、`useNavTabs`、`usePageTab`、`useCopy`、`money`、`fmtTime`。
- 会被改到的：订单中心菜单多三条；`订单履约` 的路径归属多一个 `/store-orders`。
- 明确不受影响的：后端全部 Java 代码；`/orders` 订单管理页；支付中心；商家端与 Pocket。

## §2 方案

### 契约变更

- 端点：不变。
- 库表 / 字段：不变，**不带 DDL**。
- 功能点数据（`sys_function_point`、`sys_role_point`，只新增行）：

| 功能点码 | 所属功能 | 名称 | 分组 | 地址 | 权限码 | 排序 |
|---|---|---|---|---|---|---|
| `OPS_FINANCE__STORE_ORDERS` | `OPS_ORDER` | 门店订单 | 门店订单 | `/store-orders` | `pay:order:view` | 25 |
| `OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL` | `OPS_ORDER` | 终端收款 | 门店订单 | `/store-orders?tab=terminal` | `pay:order:view` | 26 |
| `OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL` | `OPS_ORDER` | 异常收款 | 门店订单 | `/store-orders?tab=abnormal` | `pay:order:view` | 27 |

  授权：超管，以及库里已经持有任一 `pay:order:view` 功能点的角色（按 `sys_role_point` 实际数据）。这些角色本来就调得通这三个接口，只是没有入口；不新增能力，所以不是「新增能力默认不授予」那种情况。
  - 迁移 `backend/shop-app/src/main/resources/db/migration/V788__ops_store_order_menu.sql`（菜单对账测试读这条链）。
  - 现场脚本 `deploy/ume/n-base-four-domains/27-ops-store-order-menu.sql`（平台基础库 `n_base`，内容同上，可重复执行）。应用不会自己跑它，要有人在现场执行。
- 权限码：不新增，复用 `pay:order:view`。
- i18n 词条：
  - 菜单（`lib/i18n/nav-labels.ts` 英文、`lib/i18n/nav-zh-TW.ts` 繁体）：

| 简体 | 繁体 | 英文 |
|---|---|---|
| 门店订单 | 門店訂單 | Store orders |
| 终端收款 | 終端收款 | Terminal payments |
| 异常收款 | 異常收款 | Abnormal payments |

  - 页面文案 `app/store-orders/copy.ts`：简体与英文各一份，键一致；繁体由简体经 `lib/i18n/zh-tw.ts` 转换（运营端页面文案的统一做法）。
- 配置项：不变。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `ops-web/app/store-orders/page.tsx` | 一个路由三个页签：默认门店订单，`?tab=terminal` 终端收款，`?tab=abnormal` 异常收款；页签名取自菜单 |
| 新增 | `ops-web/app/store-orders/orders-tab.tsx` | 门店订单列表：筛选表单、游标翻页 |
| 新增 | `ops-web/app/store-orders/order-detail.tsx` | 门店订单详情抽屉；终端收款、异常收款两页点订单号也开它 |
| 新增 | `ops-web/app/store-orders/terminal-tab.tsx` | 终端收款列表与详情 |
| 新增 | `ops-web/app/store-orders/abnormal-tab.tsx` | 异常收款列表与详情 |
| 新增 | `ops-web/app/store-orders/copy.ts` | 页面文案 |
| 新增 | `ops-web/lib/api/contracts/store-order.ts` | `StoreOrderApi` 与返回结构（照后端 `OrderPageQueryService`、`StoreTerminalRefundService.ExceptionCase`、`AbnormalPaymentService.Item`） |
| 新增 | `ops-web/lib/api/https/store-order.ts` | 四个查询 |
| 新增 | `ops-web/lib/api/mocks/store-order.ts` | 演示数据 |
| 新增 | `ops-web/lib/store-orders-page.test.ts` | 见 §5 |
| 修改 | `ops-web/lib/api/contract.ts`、`http.ts`、`mock.ts` | 组合进 `Api` |
| 修改 | `ops-web/lib/nav.ts` | `订单履约` 加三个叶子，路径归属加 `/store-orders` |
| 修改 | `ops-web/lib/platform-nav.ts` | 订单中心加「门店订单」一组 |
| 修改 | `ops-web/lib/point-codes.ts` | 生成器追加三行 |
| 修改 | `ops-web/lib/i18n/nav-labels.ts`、`nav-zh-TW.ts` | 三条菜单名 |
| 修改 | `ops-web/lib/nav.test.ts`、`nav-migration.test.ts` | 登记新增的三条 |
| 修改 | `ops-web/known-orphan-endpoints.txt` | 删已接上的 4 条 |
| 新增 | `backend/shop-app/src/main/resources/db/migration/V788__ops_store_order_menu.sql` | 功能点与授权 |
| 新增 | `deploy/ume/n-base-four-domains/27-ops-store-order-menu.sql` | 现场脚本 |
| 重新生成 | `docs/technical/design/ui-catalog.json` | 界面清单 |

### 关键接口

```ts
interface StoreOrderApi {
  listStoreOrders(q: StoreOrderQ): Promise<{ items: StoreOrderOpsRow[]; nextCursor?: string | null }>;
  getStoreOrder(storeOrderNo: string): Promise<StoreOrderDetail>;
  listTerminalPaymentExceptions(q: { status: "EXCEPTION" | "RETURNED"; limit?: number }): Promise<TerminalPaymentException[]>;
  listAbnormalPayments(q: { status: "PENDING" | "RETURNED"; limit?: number }): Promise<AbnormalPayment[]>;
}
```

## §5 对账三 · 实现 → 需求（测试）

实现完再填输出。

| AC | 验证 |
|---|---|
| AC1 | `lib/nav.test.ts`（可见性基线、功能点冻结表）、`lib/nav-migration.test.ts`（迁移里的功能点与菜单逐条对上）、`lib/store-orders-page.test.ts#only roles holding pay:order:view see the three leaves` |
| AC2–AC4 | 本机起后端与运营端，三页实际打开查数据（见 §7） |
| AC5 | `lib/store-orders-page.test.ts#the pages call no write endpoint` |
| AC6 | `lib/page-copy.test.ts`（简体与英文键齐、英文无汉字、页面无裸中文）、`lib/store-orders-page.test.ts#menu labels exist in all three languages` |
| AC7 | `python3 scripts/gen-ui-catalog.py --check` |

## §6 对账二 · 设计 → 实现

实现完再填。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-22 | 按 T1.7 开工 |


## 8. 实现记录与偏差（2026-12-22，以本节为准）

- **功能点归属改到 `OPS_FINANCE`**（正文里写「订单履约 / OPS_ORDER、排序 25/26/27」的地方作废）：`nav.test.ts` 要求叶子权限码前缀属于所在分区的模块，`pay:order:view` 只在「经营财务」分区里成立。三个点码 `OPS_FINANCE__STORE_ORDERS`、`…__TAB_TERMINAL`、`…__TAB_ABNORMAL`，排序 142 / 144 / 146，分组「门店订单」；一级导航仍投影在「订单中心」（`lib/platform-nav.ts`）。
- 迁移 `V788__ops_store_order_menu.sql` 与现场脚本 `deploy/ume/n-base-four-domains/27-ops-store-order-menu.sql`：只新增行，不带 DDL，可重复执行。现场脚本未对着现场库结构核对，需人工执行。
- 新增 `app/store-orders/kit.tsx`（状态标签、本地筛选分页）、`lib/store-orders-page.test.ts`；两份测试建库脚本与界面清单为生成器重出。
- 已跑：`npx tsc --noEmit` 通过；`npx vitest run` 168 个文件 1509 条全过（之后新增的 3 条守护测试单独跑通过）；`check-ops-orphan.mjs --check`、`gen-ui-catalog.py --check`、`gen-mysql-test-schema.py --check` 通过；后端 `mvn -o -pl shop-app -am test-compile` 通过（在加迁移之前跑的，迁移只是数据）。
- **本机真实界面验证（2026-12-22 补做，通过）**：自己起的 MySQL 9.7.4（端口 3477，`SHOP_TEST_DB=mysql`，库由 `schema-mysql-test.sql` 建，含 V788 的三个功能点）+ 一个临时的整应用启动类（端口 18977，造 31 张门店订单、2 笔终端异常、2 笔异常收款，未提交）+ `next dev`（端口 3177，`NEXT_PUBLIC_USE_MOCK=0`）。`admin` 登录后在浏览器里逐页看过：
  - `/ops/menu` 返回三个叶子，侧栏「订单中心 › 门店订单」下出现三项。
  - 门店订单：首页 20 条、下一页 11 条（游标翻页）；按付款状态筛选只剩部分退款那一张；接口层另验过按商家 + 门店 + 未付、按支付单号查。详情抽屉显示订单字段、商品（含已退数量）、收款尝试、收款流水（收款与负数退款行）、状态记录。
  - 终端收款：待退回、已退回各一条；详情显示核对结果与退回进度；「查看门店订单」打开对应订单详情（只开一个抽屉）。
  - 异常收款：待退回（重复收款，应退全额）、已退回（多收，只退超出的 NT$10）各一条；详情显示原因说明、退款号与经办人。
  - 简体、繁體、English 三种语言下菜单与页面文案都切换正确。验证时发现并改掉两处：繁体把「堂食点菜单」转成了「堂食點選單」（源词改为「堂食点餐单」）；异常收款详情里空的退回时间显示成 `-`（改为 `—`）。
  - 浏览器控制台唯一的报错是 `/oms-api/pay-ops/v2/me/access` 404，那是既有的支付运营入口探测，本机没有 near-pay，与这三页无关。
- **仍未验证**：非超管角色登录后的可见性（只有单元测试与迁移语句覆盖）；现场脚本 27 没在现场库上跑过；`SchemaDriftTest` 与完整 pre-push 未跑。详情里部分取值（订单状态、流水用途与方式、行业）直接显示接口给的代码，没有做词条。

- **2026-12-24 对齐 v2**：合入本地 v2（a7c8d85630）。迁移号 V777 已被占用，改为 `V788__ops_store_order_menu.sql`；现场脚本仍是 27（未被占）。四个查询端点路径未变；返回结构只多了字段（订单行 `paymentMethods`、`refundedItemCount`，详情 `deliveries`、`paymentExceptions`），页面暂未展示。V782 只把「订单履约」改名「订单配送」，与本页的功能点（`OPS_FINANCE`）不相干。

## 9. 缺陷 D54 与新增字段（2026-12-24，以本节为准）

来源：`零售-核心链路验证-2026-12-23.md` §12.8、§12.10 的 D54；`零售-任务清单.md` §95.4、§97.4。
档位 1：两个查询的返回字段没有增减，三个字段的取值变了。§8 里「页面暂未展示」与「没有做词条」两句由本节取代。

### 9.1 根因与改法

| 现象 | 根因 | 改法 |
|---|---|---|
| 直接显示英文代码 | 页面没有给这些栏位做词条：订单状态、行业、履约方式、付款方式、流水的用途 / 来源 / 方式 / 状态、状态记录的事件 / 状态 / 执行者。收款尝试少 `FAILED`、`REPLACED`，收款入口少 `STORED_VALUE`，退款方式少 `STORED_VALUE`、`EXTERNAL`，退款状态少 `PENDING` 等 | `copy.ts` 按「前缀_取值」补齐三语；不认识的仍显示原值 |
| 商家名是「—」 | `ord_store_order.entity_name` 是下单快照，柜台建单（`StoreOrderServiceImpl.insert`）从不写它；查询照实返回空 | 查询里没有快照的，按商家编号经 `OpsCustomerDirectoryPort.entityNames` 取平台基础库 `mch_entity.name`；一页一次，不跨库联表，已建的单也补得上 |
| 「收款码」筛出 0 条 | 筛选的取值本来就与后端一致。筛选不算建失败（`FAILED`）、被换掉（`REPLACED`）的尝试，已付的单只认付成的那次；列表却显示最近一次尝试，不管成没成 | 运营端列表与详情的 `order.entry` 改用筛选的口径（`countsAsEntry`），筛不出来的就不显示；详情「收款尝试」仍逐次列出 |

### 9.2 返回值的变化（只有 `GET /ops/store-orders`、`POST /ops/store-order/detail`）

- `merchantName`：有快照给快照，没有给现名。
- `order.entry`：建失败、被换掉的不算，都不算时为空。`payOrderNo`、`collectState` 不变。商家端 `GET /biz/order` 不变。
- `payments[].method`：店员自己收的换成对外的词（`EXTERNAL_POS`、`BANK_TRANSFER`），与 `paymentMethods` 同一套；此前外接刷卡机与终端刷卡都是 `CARD`，分不出来。

### 9.3 展示的四个字段（只加列和区块，页面结构不变）

| 字段 | 位置 |
|---|---|
| `order.paymentMethods` | 列表「付款方式」列；详情「订单」区块 |
| `order.refundedItemCount` | 列表与详情「已退」金额旁的件数，0 件不显示 |
| `deliveries` | 详情「服务交付」区块：已做 / 应做、每一份的状态、完成时间与工单号。它记的是服务做了几份，不是送货，所以不叫「配送记录」 |
| `paymentExceptions` | 详情「异常收款」区块：原因、金额、处理结果、退款号、发现与处理时间 |

### 9.4 取值只有一份来源

筛选项由 `valuesOf(c, 前缀)` 从词条取，页面里不再另写名单。`ops-web/lib/store-orders-codes.test.ts` 读后端源码里的枚举与常量，与词条逐组比对，多一个少一个都红。

### 9.5 验收与测试

| 验收 | 测试 |
|---|---|
| 后端每个取值都有三语词条，不认识的显示原值 | `store-orders-codes.test.ts` |
| 没有快照的单显示商家现名，有快照的不查 | `OpsStoreOrderRowTest#aStoreOrderWithoutASnapshotShowsTheCurrentName`、`#theSnapshotWins` |
| 列表显示的入口拿去筛都筛得出来 | `OpsStoreOrderRowTest#theShownEntryIsOneTheFilterFinds`、`#anEarlierLiveAttemptIsShownInsteadOfAFailedOne` |
| 收款待确认的标记不受影响，商家端列表不变 | `OpsStoreOrderRowTest#anUnbookedPaymentStillFlagsAPaidOrder`、`#theMerchantListIsUnchanged` |
| 详情分得出外接刷卡机与终端刷卡 | `OpsStoreOrderRowTest#theDetailTellsTheTwoCardMachinesApart` |

后端 6 个类 82 条：0 失败，跳过 1（`ArchitectureTest` 里原有的）。`StoreOrderMysqlTest` 只改了构造参数、编译通过，没有跑（要真 MySQL）。
运营端：类型检查通过；全部 185 个测试文件 1687 条通过。
浏览器：模拟数据模式，三页各开一遍、三种语言各切一次，列表与详情都看过；没有接真后端看。

### 9.6 没做

- 核对结果 / 失败码、渠道显示原值，状态记录的说明只有简体：这两条由 §11 取代。
- 退款原因：`ord_refund_obligation` 没有存原因，只有终端执行的退款有。
- 登录后没回到原来要打开的页：模拟模式下复现了（`returnTo=/store-orders/`，登录后到了「地区配置」），在登录页，不在这三页。

## 10. 状态记录带固定代号（2026-12-25，以本节为准）

档位 1：`POST /ops/store-order/detail` 的 `timeline[]` 加两个返回字段，其余不变，不加迁移。§9.6 第二条（切到繁体、英文仍是简体）的后端部分由本节解决，页面改读代号另做。

| 字段 | 说明 |
|---|---|
| `action` | 固定代号 `OrderLogAction`，全表见 [TDD-线上单当面收款与备注取消](./TDD-线上单当面收款与备注取消.md) §2.10。交易库 V25 之前写的旧行为空；空的或不认识的，显示 `label` |
| `params` | 代号的参数，值一律是字符串；没有就是 `{}` |

- **与商家端同一份来源**：取 `ord_status_log` 的 `action_code`、`action_params`，参数由 `StatusLogStore#params` 还原，与 `/biz/order/full` 读状态记录是同一处代码，字段名与含义相同。
- **柜台单两端的行不一样，不是缺陷**：商家端的柜台单把收款、退款流水编进操作纪录；运营端仍只列状态记录，收款与退款在 `payments`、`refunds` 里各有一栏。两边用的是同一套代号。
- 状态记录的 `label` 不变。
- 依赖交易库 V25 的两列；没执行 V25 的库，这个详情会报错。

| 验收 | 测试 |
|---|---|
| 带代号与参数；旧行代号为空、参数是空对象 | `OpsStoreOrderRowTest#theTimelineCarriesTheSameActionCodesAsTheMerchantDetail` |

没有验证：这条查询没有连库跑过（同一个详情里收款流水的 SQL 用了 `IF()`，H2 跑不了，要真 MySQL）；页面还没读这两个字段。

## 11. 状态记录按代号翻译，失败码与渠道出文案（2026-12-25，以本节为准）

只加词条与展示，端点、库表、权限码都没动，页面布局不变。

### 11.1 后端还差两个字段

> 合入时注：这两个字段已由 §10（提交 `98f6dd7c58`）补上，本小节保留作为当时的交接记录。

`POST /ops/store-order/detail` 的 `timeline[]`（`OrderPageQueryService.OpsEvent`）还没有下面两个字段，`OpsStoreOrderMapper.timeline` 的 SQL 也没有查这两列：

| 字段 | 取自 | 没有时 |
|---|---|---|
| `action` | `ord_status_log.action_code` | 空，显示原文 `label` |
| `params` | `ord_status_log.action_params` | `{}` |

商家端详情（`MerchantOrderServiceImpl`）已经返回同样的两个字段，可照它的取法。**补上之前，真实环境的状态记录仍显示简体原文**；补上后前端不用再改。

### 11.2 状态记录

代号与参数以 [TDD-线上单当面收款与备注取消](TDD-线上单当面收款与备注取消.md) §2.10 的代号表为准。词条是 `copy.ts` 的 `action_代号`，翻译只有 `logText` 一处：

- 有代号：出对应语言的句子并填参数；参数里的状态、方式、种类等也翻译；原因、备注是人写的，照原样接在句后。缺参数填「—」。
- 没有代号的旧行，或代号不认识：显示 `label`；`label` 也没有时显示「其他：代号」。

### 11.3 失败码与渠道

| 项 | 规则 |
|---|---|
| 失败码 | 来源有三个：收款与退款服务里的字面量；被拒时记下的 `ErrorCode` 名；支付服务或渠道给的原因码。前两种有完整词条；第三种是开放的，没有清单，显示「其他：原代码」 |
| 渠道 | 扫码与付款链接记的是渠道码（`NEWEBPAY`），终端收款记的是产品码（`NEWEBPAY_POS_CARD_ONETIME`）。产品码以渠道码开头，一律归到渠道名；测试渠道标「（测试）」 |
| 卡组织 | 出文案，没给时只显示末四码 |
| 不认识的值 | 三页统一显示「其他：原代码」，不显示空白（取代 §9.5 的「显示原值」）；人员编号照原样显示 |

### 11.4 测试

| 验收 | 测试（`ops-web/lib/store-orders-codes.test.ts`） |
|---|---|
| 每个代号有三语文案，参数与代号表一致 | 「代号表里每个代号都有词条，用到的参数都在表里」 |
| 失败码、渠道、卡组织等与后端取值正好相等，后端多一个就红 | 「%s：词条与后端取值一一对应」 |
| 填参数、缺参数、旧行、不认识的代号 | 「参数填进句子…」「没有的参数不留占位符」「旧行没有代号…」 |
| 产品码归到渠道 | 「产品码归到渠道…」 |
| 渠道码与 near-pay 一致 | 「near-pay 的渠道码都在」，要设 `NEAR_PAY_DIR`，没设就跳过 |

类型检查通过；`store-orders-codes`、`store-orders-page`、`page-copy` 三个文件 158 条通过（设了 `NEAR_PAY_DIR`）。模拟数据模式下三页的列表与详情、三种语言都看过。

没跑、没验：运营端全量测试、后端测试；没有接真后端看。
