# TDD-餐饮角色权限与待授权入桌

状态：已实现（未部署）
关联需求：`docs/technical/design/餐饮系统-功能清单与代码对齐.md` §6 T04、T05，§7.2 第 2 项（用户已同意按建议做）
创建：2026-12-22 · 最后更新：2026-12-24（三个角色加打印，店长加商品、库存与处理打印异常；再照零售补发票与收款记录，店长加打印设备。都是用户 12-24 定）

## §0 对账一 · 需求 → 设计

| AC | 需求（一句话） | 落点 |
|---|---|---|
| AC1 | 服务员能开台、点菜、上菜、申请退菜 | 模板 `FNB_WAITER`；五个读取接口与退菜申请放宽权限 |
| AC2 | 服务员不能批准退菜，也不能改菜单、工位、沽清、门店设定，不能看打印任务、不能让打印机补打 | 批准与写入接口的权限不动；`FNB_WAITER` 的打印只有「提交」 |
| AC3 | 收银员能结账收款 | 模板 `FNB_CASHIER` |
| AC4 | 原来凭 `biz:goods`、`biz:store`、`biz:aftersale` 能用的人照旧能用 | `canAnyBiz(原权限, 新权限)` |
| AC5 | 顾客扫码后，店员看得到谁在等入哪张桌 | `session/waiting/list` |
| AC6 | 授权后能点菜；拒绝后不能点菜，也不能再授权 | `session/authorize`（不动）、`session/reject` |
| AC7 | 重复拒绝返回同一结果 | 会话的 `scope` 记为已拒绝 |
| AC8 | 过期的不显示；别的门店、别的主体看不到也拒绝不了 | 查询与更新都带主体、门店条件 |
| AC9 | 推送信号带会话号，不带个资 | `SESSION:<会话号>` 放进桌面信号的 `refs` |
| AC10 | 餐饮店长能做服务员与收银员的全部，另加退菜审核、作废未收、折扣与赠菜授权、门店设定、日结、看他人交班 | 模板 `FNB_MANAGER` |
| AC11 | 店长能关账、能提出与同意结转（要两个人）；服务员、收银员不能；更正仍只给财务 | `BizBusinessCloseController` 五个接口认 `biz:finance` 或 `biz:store` |
| AC13 | 三个角色都打得出预结单；看打印任务、补打只给收银员与店长 | 模板加 `biz:print:submit`；后两个另加 `biz:print:read`、`biz:print:reprint` |
| AC14 | 店长能标停售、改菜单、报损、扣料；服务员、收银员不能 | `FNB_MANAGER` 加 `biz:goods`、`biz:stock` |
| AC15 | 店长能处理打印异常，能设打印主机、换手机接手、加打印机、改地址；服务员、收银员不能 | `FNB_MANAGER` 加 `biz:print:resolve`、`biz:print:device` |
| AC12 | 全店用桌记录只给店长；只查一张桌不变 | `table/occupancy/list` 不带桌号要 `biz:store` |

| AC16 | 收银员能查、能开发票，能看本店收款记录；店长另能作废发票、发起原路退款、更正与作废场外收款；服务员都不能 | `FNB_CASHIER` 加 `biz:invoice:read`、`biz:invoice:issue`、`mch:pay:order:view`；`FNB_MANAGER` 再加 `biz:invoice:void`、`mch:pay:refund`、`mch:pay:offline:manage` |
| AC17 | 发票设置、跨税别开票只归老板 | 三个模板都不带 `biz:invoice:setup`、`biz:invoice:tax-override` |
| AC18 | 店长能并台、拆单；服务员、收银员不能 | `FNB_MANAGER` 加 `pos:dine:merge`；App 与后端 `check/merge`、`check/line/split` 都按它挡（后端 12-26 补，丙18），没有的回 70006，桌台、账单不变 |

**孤立项**：无。

## §1 现状与影响面

- 可直接复用：`PermChecker.canAnyBiz`（桌台读取已在用）；角色模板表与发布投影（`TDD-商家角色模板与自主授权`）；`fnb_guest_session.revoked_at`，购物车、菜单、开台、授权都已检查它。
- 会被改到：`food-web` 五个控制器的注解；入桌服务、内部接口与远程实现；桌面同步消费者。
- 不受影响：退菜服务（T09 再改）、购物车、点单、收款、零售与美业；库表结构。

## §2 方案

### 契约变更

**权限**（注解里原权限写在前面，缺权限时的提示仍是原来那条）

| 接口 | 原来 | 现在 |
|---|---|---|
| GET `/biz/x/food/stores/{storeNo}/catalog` | `biz:goods` | `biz:goods` 或 `biz:order:view` |
| GET `/biz/x/food/stores/{storeNo}/stations`、`…/stations/{configNo}` | `biz:goods` | 同上 |
| GET `/biz/x/food/stores/{storeNo}/sales-restrictions` | `biz:goods` | 同上 |
| POST `/biz/x/food/store-policy/get`、GET `/biz/x/food/stores/{storeNo}/policy` | `biz:store` | `biz:store` 或 `biz:order:view` |
| POST `/biz/x/food/batches/{batchNo}/business-returns` | `biz:aftersale` | `biz:aftersale` 或 `biz:verify` |
| POST `/biz/x/food/business-day/open`、`close/preview`、`close/confirm`、`carry/create`、`carry/approve` | `biz:finance` | `biz:finance` 或 `biz:store` |
| POST `/biz/x/food/business-day/carry-owner/list`（新，结转时选负责人，只回编号与姓名） | — | `biz:finance` 或 `biz:store` |
| POST `/biz/x/food/business-day/carry/list`、`carry/check`（新，还没办完的与再查一次） | — | `biz:order:view`；没有 `biz:finance`、`biz:store` 的只到自己负责的 |
| POST `/biz/x/food/table/occupancy/list`，不带 `tableNo` 或传空 | `biz:order:view` | 另要 `biz:store`，没有回 70006；带桌号照旧 |

日结的更正 `close/adjust` 不放宽：动的是已经签过的账。结转 12-25 由用户定放宽，仍要两个不同的人（《TDD-餐饮日结收尾》§8）。
功能矩阵的 `FNB_REPORT` 管理权限跟着改成 `biz:finance` 或 `biz:store`。独立部署的内部接口不判权限，权限都在对外这一层判，两种部署一致。

旧路径 `stores/{storeNo}/policy` 与 `store-policy/get` 同义，Pocket 仍在调用，一起放宽。
退菜申请用 `biz:verify`：开台、送单用的就是它，能送单的人就能申请退菜。
批准（`:approve`）、撤回（`:cancel`）、关联替换单（`:link-replacement`）仍要 `biz:aftersale`。
批准接口不接收店长授权单，签发授权单时批准人自己必须持有该权限且不能是申请人，所以服务员走授权单也批不了自己的申请。

**端点**（都是 POST，门店取当前登录门店，请求体不带 `storeNo`，与 `session/authorize` 一致）

`POST /biz/x/food/session/waiting/list`，权限 `biz:order:view`
- 请求：`page`（默认 1）、`size`（默认 20，最多 100）
- 返回：`{records, total, page, size}`；每行 `sessionNo`、`version`、`tableNo`、`waitingSince`（UTC 时刻），先到的在前
- 「在等」指：扫过桌码、还没挂到预点单、没撤销、没过期，而且不是先付店的桌车会话（那种不用授权就能点）。扫码时桌上还没开台的也算

`POST /biz/x/food/session/reject`，权限 `biz:verify`，要 `Idempotency-Key`
- 请求：`sessionNo`、`version`（列表给的）
- 返回：`sessionNo`、`version`（加一后）、`status`＝`REJECTED`
- 已拒绝过的会话再拒绝，不论换键还是换人，都返回同一结果，不再记审计、不再推送
- 不存在、别的门店、已过期、因其他原因已撤、先付桌车会话：10404；已经授权，或版本不符：10409
- 拒绝只针对这一次扫码。顾客重新扫码会得到新会话，再次出现在列表里

**库表**：不加列。拒绝时写 `revoked_at`，并把 `scope` 改为 `["REJECTED"]`，用来和其他撤销区分。

**角色模板**：`backend/shop-app/src/main/resources/db/n_base/V8__food_role_templates.sql`，全量开放，适用行业 `FOOD`。

| 模板 | 权限 | 用在哪 |
|---|---|---|
| `FNB_WAITER` 餐饮服务员 | `biz:order:view` | 看桌台、预点单、菜单、工位、沽清、门店设定、待入桌列表 |
| | `biz:verify` | 开台、点菜送单、清台、授权或拒绝入桌、申请退菜 |
| | `biz:receive` | 上菜、催菜、接收推送 |
| | `biz:print:submit` | 打印预结单（先 `check/print` 定下这张单，再提交打印）。这个码不分单据：也能提交别的单据，知道任务号就能取消还没打的任务（含厨房单） |
| | `mch:pay:collect` | 收刷卡与扫码（12-22 定：先付不付清不进厨房）；不收现金，没有 `pay:cash:receive`。与 `biz:verify` 合起来能发起结账（`checks/checkout`，12-23 用户定），先吃后付的桌也能在桌边收 |
| `FNB_CASHIER` 餐饮收银员 | `biz:order:view`、`biz:receive` | 看单、接收推送 |
| | `biz:order:create` | 结账建单（`checks/checkout`） |
| | `mch:pay:collect` | 电子收款 |
| | `pay:cash:receive` | 现金实收 |
| | `pos:shift:own` | 开班、交自己的班 |
| | `biz:verify` | 先付店由收银台开单送单；后付店收款后清台 |
| | `biz:print:submit`、`biz:print:read`、`biz:print:reprint` | 打印预结单；看打印任务；补打 |
| | `biz:invoice:read`、`biz:invoice:issue` | 查发票、开发票；重开也认开立 |
| | `mch:pay:order:view` | 看本店收款记录：支付列表与详情、场外收款列表与汇总。没有它只看得到自己收的 |
| `FNB_MANAGER` 餐饮店长 | 上面两个的全部 | 服务员、收银员能做的都能做 |
| | `biz:aftersale` | 退菜审核、重试退款、撤回；作废未收的单；外带没付款时取消 |
| | `biz:order:reprice` | 结账直接打折、直接赠菜；给店员签发店长授权单（PIN 认的也是这个码） |
| | `pos:dine:merge` | 并台、拆单（用户 12-26 定只给店长）。App 按它决定能不能按，后端两个接口也只认它（丙18）；老板不用配就有 |
| | `biz:store` | 桌台、区域、桌码、点餐设定、营业日历；日结；全店用桌记录 |
| | `pos:shift:others` | 看他人交班 |
| | `biz:goods` | 标停售、设限量；改菜单、口味、加料、套餐、工位、配方。它是整块的商品权限，**也能改价格、上下架**；商品资料按主体保存，连锁时会影响其他门店 |
| | `biz:stock` | 报损、手工扣料与冲正。同样是整块的：采购入库、出库、盘点、调拨、供应商、成本估值、线下销售登记都能做 |
| | `biz:print:resolve` | 处理打印异常：查没有结果的单、确认已印出、重试、补打「打没打出来不清楚」的单、看告警与回执 |
| | `biz:print:device` | 设打印主机、换手机接手、加打印机、停用启用、改名、试印；改地址与收回主机要再加 `biz:print:resolve`，店长两个都有 |
| | `biz:invoice:void` | 作废发票、开折让 |
| | `mch:pay:refund` | 在订单中心把刷卡、扫码、钱包收的钱原路退回 |
| | `mch:pay:offline:manage` | 更正、作废场外收款记录；挂在已付清的单上的不能改，要走退款 |

店长**不给 `biz:finance`**：它还管结算与收款进件。因此下面这些店长现在做不了，要不要给由用户定，代码没有扩权：

| 做不了的事 | 还要的码 |
|---|---|
| 经营报表（日报、趋势、收款、利润等） | `biz:finance` |
| 报表导出 | `biz:finance` 与 `biz:report:export` |
| 登记厨房屏与语音设备、改提醒规则 | `biz:store:admin` |
| 改打印模板、路由（哪种票出到哪台）、场景开关 | `biz:print:config`；要找老板 |
| 在订单中心直接退现金、退场外收的钱（退菜审核后的退款不用） | 现金 `mch:pay:cash:refund`，场外收的 `mch:pay:external:refund`。一张单混着收时，每一种都要有权限，缺一种整笔不退 |
| 发票设置、跨税别开票 | `biz:invoice:setup`、`biz:invoice:tax-override`；用户 12-24 定只给老板 |
| 日结的更正 | `biz:finance` |

现有商家不用做什么：n_base 执行 V8 后，发布触发器（`25-shared-roles.sql`）把三个模板投影成共享内置角色 `SYS_FNB_WAITER`、`SYS_FNB_CASHIER`、`SYS_FNB_MANAGER`，餐饮门店的角色列表直接出现，分给员工即可。

`checks/checkout` 的条件：有 `biz:order:create`，或同时有 `biz:verify` 和 `mch:pay:collect`；只有其中一样不行。取消结账（`/biz/store-order/cancel`）与零售共用，仍要 `biz:order:create`，服务员不能用；服务员发起后要加菜，一分钱没收过的可以自己取消（`/biz/x/food/settlement/cancel`，条件同发起结帐，见 `TDD-餐饮服务员取消结帐.md`），收过钱的由收银员或店长取消。
门店的角色列表只列「全部权限在这家店都可用」的角色，少一个码，整个角色就不出现：
- 判断看的是：码在 `sys_function_point` 里且后端已实现、商家角色可持有、所属功能在这家店可用。目录里的 `ui_ready` 不参与，所以 `mch:pay:order:view`、`mch:pay:offline:manage` 是 0 也不影响；它只影响自定义角色的勾选。
- 发票的码不挂任何功能，没开通发票的店也看得到角色；`mch:pay:order:view`、`mch:pay:refund` 随收款功能，与 `mch:pay:collect` 同一个条件。
- `mch:pay:collect` 随收银台功能开通，没开通收款的门店看不到这三个角色。
- 打印的码由打印功能登记，**`SHOP_PRINT_ENABLED` 没开时，这三个角色都看不到**（12-24 加打印权限后才有）；中台的 `sys_function_point` 里也要有这三个码，正式库 12-24 由主会话只读查过，已有。
- 要开商家服务（`commerce.enabled=true`），否则认不出门店行业；主体要在 `mch_role_local` 里（新主体自动有）。

**推送**：入桌变化的桌面信号 `refs` 增加 `SESSION:<会话号>`，事件动作增加 `REJECTED`。会话号不是访问凭证，也不含个资。

i18n、配置项：无。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `food-web/…/api/biz/Biz{Catalog,Station,SalesRestriction,StoreOperationPolicy,BusinessReturn}Controller` | 放宽注解 |
| 修改 | `food-web/…/api/biz/BizTableTokenController` | 两个新端点，与 `session/authorize` 同处 |
| 新增 | `food-api/…/dto/{WaitingSessionVO,SessionRejectionVO}` | 返回结构 |
| 修改 | `food-api/…/dto/SessionCommands`、`service/DiningSessionService`、`spi/DiningSessionInternalApi` | 契约 |
| 修改 | `food-core/…/DiningSessionServiceImpl` | 列表与拒绝 |
| 修改 | `food-web/…/RemoteDiningSessionService`、`food-server/…/InternalDiningSessionController` | 独立部署的远程调用 |
| 修改 | `food-web/…/FoodTableSyncConsumer` | 信号带会话号 |
| 新增 | `db/n_base/V8__food_role_templates.sql` | 三个模板（店长 12-23 加，处理打印异常 12-24 加，都在 V8 没在正式库执行过的时候） |
| 修改 | `food-web/…/api/biz/{BizBusinessCloseController,BizTableController}`、`shop-gateway/…/StoreFeature` | 日结五个接口放宽；全店用桌记录收紧；功能矩阵 |

列表只看最近一天更新过的会话（会话最长 30 分钟），让 `(entity_no, store_no, updated_at)` 索引用得上。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 | 结果 |
|---|---|---|
| AC1 AC2 | `FoodRolePermissionTest#waiter`：权限取自 V8 种子，经真实安全链与控制器注解，能与不能两个方向 | 通过 |
| AC2 | 授权单不能自批、批准人须有权限：`BizManagerGrantFlowTest` | 通过 |
| AC3 | `FoodRolePermissionTest#cashier`：开单、结账走真实注解；收款、现金、交班核对权限码齐全 | 通过 |
| AC1 AC3 | `scripts/test-role-catalog.sh`：V8 执行、投影成共享角色、重跑、不覆盖运营改动（MySQL 9） | 通过 |
| AC4 | `FoodRolePermissionTest#originalPermissionsStillWork` | 通过 |
| AC5 AC8 | `DiningSessionTest#waitingListShowsOnlyThisStoresLiveUnseatedGuestsOldestFirst`、`#prepayGuestsNeedNoApprovalSoTheyAreNeitherListedNorRejected` | 通过 |
| AC6 | `CartServiceTest#approvedGuestCanOrderWhileRejectedGuestCannot` | 通过 |
| AC6 AC7 AC8 | `DiningSessionTest#rejectedGuestCannotBeSeatedAndRepeatedRejectionReturnsTheSameResult`、`#onlyALiveWaitingSessionCanBeRejected` | 通过 |
| AC7 | 授权与拒绝并发只成一个、两人同时拒绝结果相同：`DiningSessionTest#approvalRacingRejectionHasOneWinner`、`#twoStaffRejectingAtOnceGetTheSameResult`（只在 MySQL 跑） | 通过 |
| AC9 | `FoodTableSyncTest` 信号含 `SESSION:`；远程调用 `RemoteDiningSessionTest`、`InternalDiningSessionApiTest` | 通过 |
| AC10 | `FoodRolePermissionTest#manager`；`scripts/test-role-catalog.sh`：店长含另两个的全部、没有 `biz:finance` | 通过 |
| AC11 | `FoodRolePermissionTest#closingTheDay`、`StoreFeatureMatrixTest` | 通过 |
| AC13 | `FoodRolePermissionTest#waiter`、`#cashier`、`#manager`：三个角色都过得了 `check/print`；整链 `FoodPostpayBaseCapabilityNativeIT#seededRolesPrintThePreBillAndOnlyTheManagerStopsSales`：照种子建三个员工，各自结账、定单、提交打印，打印任务真的生成；服务员看任务、补打回 70006，另两个补得了 | 通过 |
| AC14 | 同上两处：店长标停售、再恢复都成功，服务员与收银员回 70006；报损与扣料只核对了权限码 `biz:stock` | 通过 |
| AC13 AC14 AC16 | `scripts/test-role-catalog.sh`：投影后服务员 5 个、收银员 13 个、店长 24 个权限，重跑仍是 42 条；中途失败全部退回，重跑成功 | 通过 |
| AC15 | `FoodRolePermissionTest#manager`、`#cashier`、`#waiter` 核对权限码；`scripts/test-role-catalog.sh`：投影后只有店长有 `biz:print:resolve` 与 `biz:print:device` | 通过 |
| AC16 | 同上两处：收银员、店长的发票与收款权限逐个核对，服务员一个都没有 | 通过 |
| AC17 | `FoodRolePermissionTest#invoiceSetupStaysWithTheOwner`；另核对三个角色的码都在商家角色可持有的范围内 | 通过 |
| AC12 | `FoodRolePermissionTest#wholeStoreTableHistoryIsForTheManager` | 通过 |

权限与入桌服务的用例先在实现前跑红；推送与远程调用的用例是与实现一起补的。`DiningSessionTest`、`CartServiceTest` 在 H2 与本机 MySQL 各跑一遍。

消融（改坏后变红，已还原）：
- 列表去掉到期条件，过期会话那条红；拒绝去掉「已拒绝先返回」，重复拒绝那条红。
- 退菜申请改回只认 `biz:aftersale`，`FoodRolePermissionTest#waiter` 红。

2026-12-24：加权限前先补了 `check/print` 的断言，三个角色都红；改 V8 后转绿。整链在本机单库 MySQL 9.7 跑，没有真打印机，补打前把任务状态直接改成已完成。

没有验证：真实商家在角色列表看到并分配三个模板、独立部署联机、推送到真机。

## §6 对账二 · 设计 → 实现

| 差异 | 说明 |
|---|---|
| 设计没列、实际改了 `scripts/test-role-catalog.sh` | 模板种子的 MySQL 验证接在原脚本后面 |
| V8 原来各段自动提交 | 独立审查实跑发现：写到一半失败后，重跑报主键重复，三个角色停在关闭的草稿，运营端也发布不了。改成整份一个事务，`scripts/test-role-catalog.sh` 加了失败后重跑 |
| 设计没列、实际改了 `docs/api/网关接口清单*.md`、`docs/technical/README.md` | 生成物 |

### V8 独立审查（2026-12-24）

由没参与编写的一方审查，在本机一次性 MySQL 9.7 库实跑，没连正式库。

- 权限内容与批准一致：新旧两版实跑比对只多 9 行，服务员 5、收银员 10、店长 16，没有重复，权限码都存在、都可分配。审查之后又给店长加了 `biz:print:resolve`（用户 12-24 同意），之后照零售补发票与收款 9 行、店长加 `biz:print:device` 1 行（用户 12-24 定），现在是 5、13、24，共 42 行。这 11 行没有再送审，用脚本测试复验。
- 全新执行、成功后重跑、`25` 先装或后装、运营端已建同码模板，结果都对。运营端已建同码的那个角色不会带上这次的权限。
- 要改一处：中途失败后不能重跑。已改（见上表），改完用脚本测试复验，没有再请审查方看。
- 提醒一处：连接字符集不是 utf8mb4 时，角色名会写成乱码。已在脚本里加 `SET NAMES utf8mb4`。
- 旁及：`/biz/print/ticket/local/report` 只要 `biz:print:submit`，却能登记一笔「补打」（只是记录，不出纸），服务员也能调。是打印模块原有的问题，不在这里改。

### 上线步骤

1. 在 `n_base` 执行一次 `V8__food_role_templates.sql`（V7 与 `25-shared-roles.sql` 之后）。先确认打印功能要开（`SHOP_PRINT_ENABLED=true`），不开就看不到这三个角色。整份在一个事务里，报错会全部退回；排除原因后重跑，不要加 `--force`。
2. 发布餐饮插件。先执行 SQL 后发布也没有副作用：三个角色只是暂时打不开放宽后的读取接口。

### 需要知道

- `docs/api/food/*` 由固定部署基线的脚本生成，本次不更新。
- 三个模板只给行业为 `FOOD` 的门店；门店没填行业时看不到。
