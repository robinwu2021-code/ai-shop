# TDD-美业库表第二批

状态：已实现，未部署，正式库一份都没执行
关联：[美业-任务清单](美业-任务清单.md) 3.22 后半、3.16、3.23、3.21；[第一批](TDD-美业库表第一批.md)；[字段规范](design/数据库设计/02-命名与字段规范.md)
创建：2026-12-23 · 最后更新：2026-12-23

把已收金额切到新列，删掉没人用的列和表，每次都写的列改成必填。脚本分三份：第一份随时可退，后两份不可逆。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 旧行的已收金额补到 `trade_paid_amount`，代码只读写新列 | V8 的 `UPDATE`；`ServiceSubmissionMapper` 的 `casTradeState`、`observeTrade`；`BtyServiceSubmission.tradePaidAmount` |
| AC2 | 删 `trade_paid_minor` | V10 |
| AC3 | 删 3 张没人用的表和 5 个触发器 | V9；`BeautyDataScopeRegistration` 去掉 `bty_source_observation` |
| AC4 | 删 24 个没人用的列和失效的约束 | 21 列在 V9；另 3 列是下面两条的，在 V10。见 §2「删哪些列」 |
| AC5 | 代码每次都写的列改必填；库里有空值就停下，不替人填 | V8，43 列 |
| AC6 | 有意可空的列写清何时为空；`rsv_schedule_rule.local_date` 注释改正 | V8 |
| AC7 | 现在的包 `7e271b7e8` 在 V8、V9 之后照跑；分清哪一步之后不能退 | §2「执行顺序」 |
| AC8 | 美业的两处架构违规修好，行为不变 | `BeautyBookingServiceImpl`；`ArchitectureTest.isBeautyWebAdapter` |

**孤立项**：无。

## §1 现状与影响面

- .61 已执行美业 V2–V7，没有迁移历史表，脚本由 root 手工执行。V1–V7 一字不改，这一批从 V8 起。
- .81 现包 `7e271b7e8` 写新旧两列，读旧列；它的实体已经不认识要删的 21 列和 3 张表，但还映射 `trade_paid_minor`、`appointment_kind`、`item_kind`。
- 更早的包（`76886f7ab` 等）还在读写那 21 列和 3 张表。
- 会改到：美业插件、设计 DDL、美业和餐饮的测试建表脚本、几份库表清单。
- 不改：接口、权限码、词条、配置。

## §2 方案

### 三份脚本

| 脚本 | 做什么 | 可逆 | 与 `7e271b7e8` |
|---|---|---|---|
| `V8__required_columns.sql` | 补齐已收金额；43 列改必填；改注释 | 是，可重跑 | 共存 |
| `V9__drop_unused.sql` | 删 21 列、3 张表（5 个触发器随表删）；两条旧约束换成只收零售门店订单；`admission_kind` 去掉默认值 | 否 | 共存 |
| `V10__drop_replaced_columns.sql` | 删 `trade_paid_minor`、`appointment_kind`、`item_kind` | 否 | 不能共存，它会起不来 |

### 执行顺序

1. 备份 `n_industry`。
2. 跑 V8 的核对，执行 **V8**。旧包在跑着也可以。
3. 换新包。**V8 要在换包之前**：没有 V8 新包也起得来，但旧单的已收金额会显示为空。
4. 跑 V9 的核对，执行 **V9**。V8 之后随时可以，换包前后都行。
5. 新包跑稳，确定不再退回，跑 V10 的核对，执行 **V10**。

### 能退回哪个包

| 执行到 | 能退回 |
|---|---|
| V8 | 任何旧包 |
| V9 | 只到 `7e271b7e8`，更早的包起不来 |
| V10 | `7e271b7e8` 也不行 |

换了新包、还没执行 V10 时要退回 `7e271b7e8`，先补旧列。新包只写新列，不补的话换包后收的钱在旧包里看不到：

```sql
UPDATE bty_service_submission SET trade_paid_minor = trade_paid_amount, updated_at = updated_at
WHERE NOT (trade_paid_minor <=> trade_paid_amount);
```

### 执行前的核对

**V8 前**：先跑脚本开头的空值核对，7 行 `null_rows` 都应为 0；有空值时 `ALTER` 报 1138 停下，先查来历再定怎么填。再跑下面这句，应为 0，不为 0 说明两列写岔了：

```sql
SELECT COUNT(*) FROM bty_service_submission
WHERE trade_paid_minor IS NOT NULL AND trade_paid_amount IS NOT NULL AND trade_paid_minor <> trade_paid_amount;
```

**V9 前**：前两行应为 0，不为 0 时 `ALTER` 报 3819 停下，这时还没删任何表。后五行是要丢的数据，不为 0 就先确认不要了：

```sql
SELECT 'binding' AS what, COUNT(*) AS n FROM bty_trade_binding
 WHERE admission_kind <> 'STORE_SALE' OR source_kind <> 'STORE_ORDER' UNION ALL
SELECT 'guard', COUNT(*) FROM bty_source_allocation_guard
 WHERE admission_kind <> 'STORE_SALE' OR source_kind <> 'STORE_ORDER' UNION ALL
SELECT 'appointment', COUNT(*) FROM bty_appointment
 WHERE COALESCE(contact_ref, deposit_minor, deposit_status, check_no) IS NOT NULL UNION ALL
SELECT 'item', COUNT(*) FROM bty_appointment_item
 WHERE cutoff_at IS NOT NULL OR selection_snapshot IS NOT NULL OR sub_order_no IS NOT NULL UNION ALL
SELECT 'fence', COUNT(*) FROM bty_service_execution_fence UNION ALL
SELECT 'stock_intent', COUNT(*) FROM bty_service_execution_stock_intent UNION ALL
SELECT 'observation', COUNT(*) FROM bty_source_observation;
```

**V10 前**：三行都应为 0：

```sql
SELECT 'paid' AS what, COUNT(*) AS n FROM bty_service_submission
 WHERE trade_paid_minor IS NOT NULL AND trade_paid_amount IS NULL UNION ALL
SELECT 'appointment', COUNT(*) FROM bty_appointment WHERE appointment_kind <> 'SERVICE' UNION ALL
SELECT 'item', COUNT(*) FROM bty_appointment_item WHERE item_kind <> 'SERVICE';
```

执行后核对行数没变、中文注释没有乱码。

### 新包能不能启动

启动核对看两样：有迁移历史表时，版本要恰好是最新（`BeautySchemaCheck.LATEST` 改为 10）；没有历史表时，按实体把每一列查一遍，缺列就拒绝启动。

| 库 | 停在 V7、V8、V9 | 到 V10 |
|---|---|---|
| 没有历史表（.61 现状） | 能 | 能 |
| 有历史表，只核对 | 不能，版本不符 | 能 |
| 有历史表，自动迁移 | 会一次跑完 V8–V10 | 能 |

**打开自动迁移之前要想好**：它会把不可逆的两份一起执行。.61 执行完哪一份，以后让程序接管时基线就记到几。

### 删哪些列

生产代码逐列搜过，24 列都没人用。

| 表 | 列 | 原来做什么 |
|---|---|---|
| `bty_trade_binding` 8 列 | `source_revision`、`source_snapshot_hash`、`customer_kind`、`guest_no`、`identity_revision`、`buyer_no`、`manual_source_revision`、`manual_source_hash` | 旧准入方式的来源版本、摘要、顾客 |
| `bty_source_allocation_guard` 8 列 | 同上，摘要列名为 `source_hash` | 同上 |
| `bty_appointment` 5 列 | `contact_ref`、`deposit_minor`、`currency`、`deposit_status`、`check_no` | 订金归交易，不放预约 |
| `bty_appointment_item` 3 列 | `cutoff_at`、`selection_snapshot`、`sub_order_no` | 餐饮预点菜 |

**另外多删 `appointment_kind`、`item_kind`**：两张表只存美业预约，餐饮订位在 `fnb_reservation`，这两列永远是 `SERVICE`，只写不读。它们和 `trade_paid_minor` 一样被 `7e271b7e8` 映射，放进同一份 V10，不增加退回的代价。加上 `trade_paid_minor`，总共删 27 列。

`remark` 留着，以后给顾客备注用。

### 哪些列改必填

任务清单估约 36 列，逐个对过写入点，是 43 列。多出来的主要是占用、单元、时段的来源、资源、时段编号。

| 表 | 列 |
|---|---|
| `bty_appointment` 6 | `entity_no`、`appointment_no`、`store_no`、`status`、`start_at`、`end_at` |
| `bty_appointment_item` 4 | `entity_no`、`appointment_item_no`、`appointment_no`、`status` |
| `bty_appointment_revision` 5 | `entity_no`、`store_no`、`status`、`start_at`、`end_at` |
| `rsv_booking` 6 | `entity_no`、`hold_no`、`store_no`、`source_type`、`source_no`、`status` |
| `rsv_booking_unit` 9 | `entity_no`、`unit_no`、`hold_no`、`store_no`、`resource_no`、`bucket_no`、`start_at`、`end_at`、`status` |
| `rsv_resource_bucket` 6 | `entity_no`、`bucket_no`、`resource_no`、`start_at`、`end_at`、`status` |
| `rsv_schedule_rule` 7 | `entity_no`、`rule_no`、`store_no`、`start_minute`、`end_minute`、`valid_from`、`status` |

有意可空、只改注释的：

| 列 | 何时为空 |
|---|---|
| `rsv_resource_bucket.store_no` | 技师的时段跨店共用 |
| `bty_appointment.work_order_no` | 还没开单 |
| `bty_work_order.appointment_no` | 不经预约开的单 |
| `bty_appointment_revision.preview_no` | 只有早先的行；现在每次都写 |
| `bty_appointment_revision.request_key_hash` | 草稿没受理，或系统发起 |
| `rsv_booking.current_key` | 不是当前占用 |
| `rsv_resource.personnel_no` | 房间、设备 |
| `rsv_personnel_skill.store_no` | 各店通用 |
| `rsv_schedule_rule.local_date`、`valid_to` | 每周规则；长期有效 |

`frozen_plan`、`snapshot`、`qualification_json`、`remark` 按任务不动。

### 两处架构违规

- `BeautyBookingService` 是实现类，却叫接口的名字。改名 `BeautyBookingServiceImpl`，移到 `booking.service.impl`，接口仍是原来的 `BeautyBooking`。
- `BeautyStoreAdmission` 是接口层的拦截器，不是领域逻辑，本来就要用网页运行时。照餐饮、支付的先例，在 `ArchitectureTest` 里只放行 `beauty.api` 包，和 `beauty.config` 里的自动配置类；美业其他包照旧禁止，由新用例 `beautyWebIsTheOnlyBeautyWebException` 守住。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `beauty-core/.../db/industry/beauty/V8`、`V9`、`V10` | 三份脚本 |
| 移动 | `booking/service/impl/BeautyBookingServiceImpl.java` | 原 `BeautyBookingService`，`BeautyBookingConfiguration` 随改 |
| 修改 | `BeautyMappers`、`BtyServiceSubmission`、`StoreSaleCheckout`、`ServiceHistoryServiceImpl` | 已收金额只用新列 |
| 修改 | `BtyAppointment`、`BtyAppointmentItem`、`BtyTradeBinding` | 去掉两列；改注释 |
| 修改 | `BeautySchemaCheck`、`BeautyDataScopeRegistration` | 最新版本；去掉删掉的表 |
| 修改 | `ArchitectureTest` | 放行美业接口层 |
| 修改 | 美业测试与夹具 | 填上新必填列，去掉删掉的列和旧准入用例 |
| 修改 | 美业、餐饮测试的 `db/n_industry/V1__industry_design.sql`、`06-n_industry.sql` | 与 V10 之后的结构一致 |
| 删除 | 美业测试的 `V2__beauty_supplement.sql` | 里面只剩删掉的触发器 |
| 修改 | `scripts/ddl-standard.py`、`backend/known-legacy-table-names.txt` | 去掉删掉的表 |
| 修改 | 库表清单、接口清单、领域对象清单、旧库调用清单、`services.tsv` | 表数、类名 |

## §5 对账三 · 实现 → 需求（测试）

都在本机一次性 MySQL 9.7.4 上跑，没有连正式库。

| AC | 怎么验 | 结果 |
|---|---|---|
| AC1 | 演练：旧行 `NULL` 补成 70，更新时间不变；`StoreSalePersistenceIT`、`StoreSaleCheckoutIT` | ✅ |
| AC2、AC3、AC4 | `BeautySchemaMigrationIT`：从 V1 跑到 V10，与设计建表脚本逐列比对，触发器为 0；`storeSaleGuardAndBindingAcceptOnlyStoreOrders` | ✅ 20 张表，列一致 |
| AC5 | 演练：放一行空值，V8 报 1138 停下；重跑一次 V8 通过 | ✅ |
| AC6 | `ddl-standard.py --alter` 比对 V10 之后的库与设计 DDL，含注释 | ✅ 剩 0 条 |
| AC7 | 演练：有旧准入的行时 V9 报 3819 停下，一张表都没删；`7e271b7e8` 实体映射的 210 列在 V9 之后都在；`untrackedDatabasePassesTheStartupCheckAtEveryStepOfTheSecondBatch` | ✅ |
| AC8 | `ArchitectureTest`（带 `-Pbeauty-embedded`） | ✅ 美业的违规为 0，仍红两条，见下 |

- 美业单元测试 327 条，0 失败，跳过 1。
- 美业核心的 39 个 `*IT` 都跑了，471 条。第一遍红 13 条，都是夹具没填新必填的列；补上后只重跑了那四个类，全过。
- 餐饮读这份建表脚本的 4 个测试类，40 条，0 失败。
- 从 V1 顺序执行到 V10 通过；§2 的四段 SQL 都在对应的版本上跑过。

**仍红的，都不是这次引起的**

| 测试 | 原因 |
|---|---|
| `ArchitectureTest.serviceMustBeInterface` | 零售的 `OnlinePaymentService`；改前也红，美业那一处已修 |
| `ArchitectureTest.implsMustLiveInDedicatedPackage` | 宿主收款桥接的 3 个类和零售的 `SaleRestrictionBook`；改前也红 |
| `DesignTableNameTest` | 餐饮、商家、储值等表和 `bty_service_aftersale` 没登记进 `db-module-tables.csv`；这次没有新增表名 |
| `RetiredBeautyMigrationRefTest` | 点名 `BeautyIndustrySharedTables`、`BeautyPolicyEndToEndIT`，这次没动 |
| `BeautyStandaloneEndToEndIT` | 独立部署缺 `SqlSessionFactory`，早已登记 |

**没跑的**：宿主的 `BeautyPolicyEndToEndIT`、`BeautyReceptionIdentityIT`，以及宿主、零售、会员的其他测试，留给统一测试。

## §6 对账二 · 设计 → 实现

**与设计一致**：没有改接口、权限码、词条、配置。

**留着没删的**：`WorkOrderBillServiceImpl` 和 `WorkOrderQuery` 里还有识别旧准入方式的分支。V9 之后库里不会再有这种行，分支走不到；这次只动库表，没有顺手删。

**没有验证的**

- 没有连过 .61，现场有没有空值、旧准入的行，要靠上面的核对 SQL 查。
- 没有拿 `7e271b7e8` 的包在 V8、V9 之后的库上启动过。能共存的依据：它的美业代码与这次改动的起点完全相同，写必填列的语句这次没改，集成测试跑过；它映射的列在 V9 之后都在。正式执行前仍应在演练库上启动一次。
