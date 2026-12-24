# 交易库 `n_trade_full`：按设计重建，美业与餐饮代码对齐方案

> 2026-11-29。依据：用户「按照表设计方案，重新创建 n_trade_full，然后基于标准的设计，调整美业和餐饮的代码」。
> 这份方案取代「在 `n_trade_v2` 上逐批删冗余表」的做法：`n_trade_v2` 原样保留，作为过渡期旧表的落脚处。
> `n_trade_full` 建好以后，代码一簇一簇地改到设计表上；某个句柄用到的表都在 `n_trade_full` 里了，就把这个句柄切过去。

## 1 已完成

| 项 | 结果 |
|---|---|
| 建库 | .61 `n_trade_full`（UTC 11-29 01:50，脚本 `10-trade-full-create.sql`）：设计稿 [05-n_trade.sql](../../../docs/technical/design/schema/ddl/05-n_trade.sql) 原样执行、只改库名，**69 张空表**，`utf8mb4_0900_ai_ci`。没有改动 `n_trade_v2`、`n_trade`、`n_trade_retail` |
| 与 `n_trade_v2` 的差别 | 69 张设计表的列只有 `ord_payment` 不同：设计稿 `biz_no` 是 64 位，另有 `offline_history`、`offline_request_hash` 两列，`n_trade_v2` 是旧版。`n_trade_v2` 另外多 107 张旧表：餐饮 105 张（含迁移历史）、`bty_appointment_operation`、`sys_idempotent` |
| 授权 | **还没做**。`n_trade_v2` 现在只授给 `shop80_retail_45f2@192.168.3.80`；等句柄要切时再照样授权 `n_trade_full`，届时先给出 SQL |
| 美业测试的设计副本 | `beauty-core/src/test/resources/db/n_trade/V1__trade_design.sql` 已和设计稿同步：此前缺 `prd_goods` 的 4 个总部来源列和索引，`ord_payment` 也是旧版。`BeautySchemaMigrationIT` 5 条、`BeautyIndustryDatabaseIT` 1 条已在本机 MySQL 9.7 上通过 |

## 2 切换的硬约束：交易句柄三业共用

`trade` 句柄只有一个，零售、餐饮、美业共用（`ModuleDataSources.MODULES`）。把它切到 `n_trade_full`，三业经交易句柄读写的表都必须已经在设计里。

| 业务 | 现在经交易句柄碰的非设计表 | 能否随句柄切换 |
|---|---|---|
| 美业 | 无。美业自己的交易表只有 `ord_appointment`、`ord_appointment_item`、`ord_appointment_revision`、`ord_appointment_command`，都在设计里 | **能**。另外 1 张旧表在主库（见 §3 B-1） |
| 餐饮 | **45 个 Mapper**（`FoodMappers` 39 个，另外 6 个文件）标了 `TradeTableMapper`，读写 `fnb_*` 旧表，包括菜品、菜单、购物车、批次、账单、退菜、订位等；`FoodBusinessOperationsMapper`、`ServiceFormMapper` 也绑在交易数据源上 | **不能**，要先做 §4 的 F-0 |
| 零售 | 零售那条线负责（[TDD-零售域对齐门店交易库](../../../docs/technical/TDD-零售域对齐门店交易库.md)） | 切换前要和零售线对一次 |

**过渡办法（F-0）**：餐饮还没改到设计表的旧表 Mapper，先改挂到**主库句柄**。主库仍连 `n_trade_v2`，旧表都在那里。这样交易句柄可以先切到 `n_trade_full`，之后餐饮每改完一簇，就从主库搬回交易句柄。
代价是：同一个业务操作里，既写旧表又写设计表（例如账单与 `ord_sub_order`）会跨两个句柄。按 [TDD-餐饮域迁移新库 §2.3](../../../docs/technical/TDD-餐饮域迁移新库.md) 的耦合簇规则处理：同簇内的表一起搬，不引入分布式事务。

## 3 美业（优先）

> 11-29 按功能清单重新整理，以 [美业-功能清单与交易库行业库对齐](../../../docs/technical/美业-功能清单与交易库行业库对齐.md) 为准：到店登记改放行业库 `ind_guest_registration`（用户定），下表 B-5a 作废；对齐动作按该文 §4 的 ①–⑤ 执行。

美业自己的表已经全部是设计表。剩下的问题都在美业调用的宿主能力上，以及主库里那 1 张旧表。

| # | 内容 | 改动面 | 依赖 |
|---|---|---|---|
| B-1 | `bty_appointment_operation` 退役：4-7 恢复改为按修订到期扫描；4-8 防重 | 美业 core | **要你定防重方案**：A，统一防重包住受理；B，变更号确定化 |
| B-2 | 宿主的资源预约 `mch_resource*`、`mch_schedule*`、`mch_personnel_skill` 换成 `rsv_resource`、`rsv_schedule_rule`、`rsv_personnel_skill`、`rsv_booking*`、`rsv_resource_bucket`；归属改用 `rsv_booking.current_key` | 宿主商户模块（零售也用） | 三张纯改名，三张有列差；要和零售线对齐 |
| B-3 | 服务执行、手工准入并进 `ord_execution` | 美业 core＋宿主 | B-2 |
| B-4 | 结账改到 `ord_price_quote*`、`ord_payment`、`ord_item` | 宿主交易模块 | 和零售共用，和零售线一起做 |
| B-5a | 宿主会员模块的到店登记 `MemberGuestRegistrationMapper` 改挂会员营销句柄（加 `MemberMarketingTableMapper` 标记，扫描加会员包，服务改用会员营销事务）。**11-29 核对**：`n_member.mbr_guest_registration` 少旧表的 `key_hash`、`request_hash`、`claim_token_cipher`、`claim_key_hash`、`claim_request_hash`，还少唯一键 `uk_mbr_guest_key`，而且 `uk_mbr_guest_no` 在设计里只是普通索引。代码靠这些防止重复登记和重复认领，要按 ADR-068 第 4 条补到 `n_member` 的补充脚本 | 宿主 shop-core | **作废**：散客登记迁行业库，见 [TDD-散客登记迁行业库](../../../docs/technical/TDD-散客登记迁行业库.md) |
| B-5b | 会员码与顾客识别票据 `mbr_identity_ticket`：新库里没有这张表，设计去向是平台库 `auth_ticket`（`MEMBER_CODE`、`CUST_REF` 两种用途，登录票据已在用）。按品牌选顾客所需的 `operator_scope_type`、`issuer_no`、`brand_scope_revision`、`scope_member_no` 4 列不在设计里 | 宿主 shop-core | 要补列，或者把品牌范围收进票据载荷，需要确定 |
| B-6 | `ManualSourceBindingIT`、`ManualSourceV8Driver` 按新结构改写（这两个原生用例默认不跑） | 测试 | B-3 |

B-1、B-5 是美业自己能独立做完的。B-2 到 B-4 动的是宿主里零售也在用的代码，要先和零售线约好先后。

## 4 餐饮

105 张旧表逐表的设计去向在 [餐饮交易库旧表-设计去向.tsv](餐饮交易库旧表-设计去向.tsv)，取自 `food-kds-cutover/legacy-table-inventory.tsv` 的定稿。「文件数」统计的是生产代码中直接写出表名的文件，不算启动校验和数据范围登记；实体类与服务类经 Mapper 间接用到的不算在内。

| 阶段 | 簇（旧表数 / 直接引用文件数） | 目标 |
|---|---|---|
| F-0 ✅ | ✅ 2026-12-03 已完成：餐饮主代码不再引用交易句柄（旧表 Mapper 挂 `foodSqlSessionTemplate`，事务管理器全换 `transactionManager`，`FoodBusinessOperationsMapper`、`ServiceFormMapper` 改用主库数据源；只剩启动自检在交易句柄上查 `prd_goods`、`ord_order`）。核对结论：所列 6 处早已在餐饮事务外调宿主（`outside()` / `isActualTransactionActive` 守卫，10-23、10-25 起），不需要新拆补偿。守卫 `FoodTradeHandleGuardTest`；`FoodFirstTradeMapperDatabaseTest` 证明交易句柄绑别库时三张旧表在主库写入、回滚。 | 交易句柄可切 |
| F-1 退役 ✅ 11-29 | 代码已完成：`FoodIndustryTables.DROPPED`，启动校验不再要求这 13 张；`FoodIndustryDatabaseTest` 在主库删掉它们以后校验通过。**13 张生产与测试代码都不读写**，直接从校验清单去掉：边缘旧协议 4、并台旧关系、寄存旧流水、客房挂账，以及现金 4、报表 2（后两类设计上有去向，但当前代码不用，日后承接时直接写新表）。库存镜像 6 张（7 个文件引用）要先关掉同步入口；迁移历史 `fnb_flyway_history` 到 F-5 再退 | 无 |
| F-2 商品 | 商品 10 / 11、可售 11 / 13 | `prd_goods`、`prd_sku`、`prd_store_catalog*`、`prd_bundle_*`、`prd_sales_quota`、`prd_sellable_rule` |
| F-3 订单 | 订单 7 / 14、购物车与结账 7 / 8＋1 / 3、到店 9 / 7、售后 3 / 6、渠道 4 / 5、订单绑定 1 / 4、收款 3 / 3、订位 1 / 1 | `ord_*`、`chn_*`（代码并回交易模块：ADR-068 P2，随零售簇乙一起切） |
| F-4 其他库 | 库存 11＋1 / 15 → `n_inventory`；平台身份 8 / 8 → `n_platform`；现金 6 / 2 → `n_pay`；日结 2 / 2 → `n_settle`；报表 2 → `n_report`；审计、通知、会员各 1 | 各归属模块 |
| F-5 收口 | 餐饮私有迁移 V1–V37 与 `FoodSchemaValidator` 退役，改为像美业第 15 项那样按句柄核对设计表；`n_trade_v2` 不再被任何句柄使用 | — |

F-2、F-3 是餐饮的主体，规模接近重写：`FoodMappers` 一个文件就有 39 个交易 Mapper，§1.3 列出的 25 个服务类同时用两个句柄。每一簇都要先补 TDD §2 的计划，再按「先测后改」进行，一簇一个提交。

## 5 执行顺序（建议）

1. **B-1、B-5a**（防重类，用户 11-29 定暂缓）与 **B-5b**（票据补列，待定）：美业主库清零后，美业可以整体切到 `n_trade_full`。
2. **F-1**（✅ 已完成）、**F-0**（✅ 2026-12-03，只换句柄，6 处本来就在事务外调宿主）：餐饮旧表已挂主库，交易句柄具备切换条件（切前确认 .61/166 上交易句柄的库与账号）。
3. 和零售线对一次；在 .61 授权 `n_trade_full` 并把交易句柄切过去。切换前要决定 `n_trade_v2` 里设计表的现有数据是否搬过去：预约 10 条、修订 12 条、订单 31 条、收款 34 条、商品 5 个等，看起来都是联调数据。
4. **B-2 到 B-4** 与零售簇乙一起做；**F-2 到 F-5** 一簇一个提交。

## 6 不做的

- 不在 `n_trade_v2` 上继续删表。它是过渡期旧表的落脚处，F-5 之后整库停用。
- 不改设计稿。代码确实需要、而设计里漏掉的列，走各库的 `V2__*_supplement` 补充脚本，并逐条写明依据（ADR-068 第 4 条）。
