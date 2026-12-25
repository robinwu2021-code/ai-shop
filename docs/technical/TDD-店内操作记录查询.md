# TDD-店内操作记录查询

状态：已实现，未部署
档位：1（新增一个端点、一个 Port 方法；不动库表）
关联：[TDD-美业关键动作审计与金额权限](TDD-美业关键动作审计与金额权限.md) §9 · [TDD-审计按设计表读写](TDD-审计按设计表读写.md) · [美业-任务清单](美业-任务清单.md) 6.5、6.7、6.13
创建：2026-12-24 · 最后更新：2026-12-24

店里谁换了技师、谁撤了单、谁批了退款，审计里都有，但只有运营端查得到。这里让店主和店长查自己这家店的。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 只看得到本店的：别的商家、别的店都看不到；商家和门店取自登录身份，参数改不了 | `BizStoreAuditController`、`AuditLogPort#storePage` |
| AC2 | 没有「看订单与金额」权限的人不能查 | `StoreAuditServiceImpl` |
| AC3 | 能按动作、单号、时间筛，从新到旧分页 | 同上 |
| AC4 | 不带金额字段，也不带登录号、顾客编号、IP、原始快照 | `StoreAuditVO` |
| AC5 | 只出美业自己记的动作，运营端、支付对这家店做的事不混进来 | `BeautyAudit#CODES` |
| AC6 | 审计表的两种结构都能查 | `AuditLogPortImpl#storePage` |
| AC7 | 看得到这份记录的人，直接看得到换技师前后两位的称呼，不另要权限；一页只查一次；查不到留空，不影响整页；不带电话、账号（6.13） | `StoreAuditServiceImpl`、`DisplayNames#people` |
| AC8 | 旧 App 连新后端、新 App 连旧后端都照常能看（6.13） | `StoreAuditVO` 只加可空字段；Pocket `StoreAuditController` |
| AC9 | 店长没有权限看的目标，那一行不能点（6.13） | Pocket `AuditLinks` |

**孤立项**：无。

## §1 现状与影响面

- `sys_audit_log` 两种结构（`shop.audit.table-shape`）**都没有门店列**。
- 美业的 24 个动作都经 `BeautyAudit#record` 写，快照（设计表 `after_masked`，旧表 `after_json`）顶层**一定有** `entityNo`、`storeNo`。所以不加列也能准确认出是哪家店的。
- 零售、支付、运营端写的审计没有这两项，查不到。要给店里看，先让写入方把两项放进快照。
- 设计表有索引 `(tenant_no, occurred_at)`，按时间段查用得上；段内再逐行比快照。旧表没有这个索引，正式环境用的是设计表。

## §2 方案

### 端点

`GET /biz/x/beauty/audit-log/list`，在 api 进程。

| 参数 | 说明 |
|---|---|
| `action` | 动作码，如 `BEAUTY_TASK_ASSIGN`；不是美业的动作回 10400 |
| `refNo` | 服务单号、预约号或售后号 |
| `from` / `to` | ISO 8601 带偏移，左闭右开，最长 31 天；都不给是最近 31 天 |
| `page` / `size` | 从 1 起；一页最多 50，默认 20 |

一条返回：`action`、`detail`（做了什么和原因）、`critical`、`operatorName`、`refNo`、`workOrderNo`、`appointmentNo`、`aftersaleNo`、`fromPersonnelNo`、`toPersonnelNo`、`fromPersonnelName`、`toPersonnelName`、`at`。

`operatorName` 用操作当时的姓名；当时没填的，现在再查一次，店主还是没填就显示「店主」。

技师的编号与称呼（6.13）：

- 24 个动作里只有「換技師」（`BEAUTY_TASK_ASSIGN`）的返回带技师编号：`fromPersonnelNo`、`toPersonnelNo`。
- 原来只给编号，端上用 `GET /biz/personnel` 换成姓名。那个接口要 `biz:store:admin`，预设店长没有，所以看不到姓名。美业的技师简表要看预约的权限，预设店长也没有。
- 现在后端直接给 `fromPersonnelName`、`toPersonnelName`，两个都可空。取自平台的任职资料（`PersonnelFactsPort`），整页的编号去重后一次取，一页最多 100 位，在它单次 200 位的上限内。
- 平台只给现在在本店任职的。已离店、已停用、门店停止接单，或平台那边暂时出错时为空，记录照给。

### 权限

复用 `biz:order:view`「看订单与金额」，默认只有店主和店长有。**没有新加权限码**（6.13 也没有）。用它而不用看预约的权限，是因为改价、退款的原因是店里随手填的，里面可能写到钱，没法逐条去掉。

### Port

`AuditLogPort#storePage(StoreQuery)`：按快照里的主体和门店查，动作必须点名，不判权限。别的行业要给店里看操作记录，快照里带上 `entityNo`、`storeNo` 就能用同一个方法。

### 点一行去哪（Pocket，6.13）

预设店长只有 `biz:order:view`、`pos:shift:others`、`biz:stock`、`biz:stock:align`，没有预约权限，所以每一行都不能点，画面上也没有可点的样子。这一点原来就对，补了用例守住。

改了一处：店长兼技师（多了 `biz:service:task:self`）时，售后那几行原来能点，但后端只给看本人提的售后，点别人的会报错。现在要有看预约的权限才能点。

### 配置、库表、词条

都不动。

### 量大了怎么办

现在每查一次，要在时间段里逐行比快照，列表和总数各一遍，段里包括全平台的审计。审计表到几百万行时会变慢，那时给设计表加两个生成列和一个索引（未做，要走平台库的审查）：

```sql
ALTER TABLE sys_audit_log
  ADD COLUMN scope_entity_no varchar(32) GENERATED ALWAYS AS (JSON_UNQUOTE(JSON_EXTRACT(after_masked, '$.entityNo'))) VIRTUAL,
  ADD COLUMN scope_store_no varchar(32) GENERATED ALWAYS AS (JSON_UNQUOTE(JSON_EXTRACT(after_masked, '$.storeNo'))) VIRTUAL,
  ADD KEY idx_scope_time (tenant_no, scope_entity_no, scope_store_no, occurred_at);
```

### 美业独立部署时

独立的美业进程没有平台审计，本来就不记，也就没有可查的。

## §5 测试

2026-12-24 本机，都通过：

| 测试类 | 条数 | 证明什么 |
|---|---|---|
| `AuditStorePageMysqlTest` | 6 | 真 MySQL 9.7 上两种表结构：跨商家、跨门店、支付写的、没点名的动作、坏快照都不出来；单号、时间、分页；注入串查不到东西 |
| `StoreAuditServiceImplTest` | 5 | 别的商家、别的店、没有看订单权限都拒绝且不去查；超过 31 天、非美业动作拒绝；返回里没有金额、顾客编号、登录号；姓名补查 |
| `BeautyNoIdPathTest` | 29（新增 1） | 参数里写别的店不起作用，`X-Store-No` 写别的店回 10403；一页超过 50 拒绝 |
| `BeautyStoreScopeTest` | 1 | 商家端每个接口都核门店 |
| `BeautyAuditTest`、`AuditDesignTableTest`、`ServiceHistoryIT`、`BeautySourceWiringTest` | 4、3、5、1 | 原有的写入、读取、装配没坏 |
| `ArchitectureTest` | 36（跳过 1） | 分层 |

**没过、与本改动无关**：`CommonTableAccessTest` 报 `InvoiceRefundAdjustConsumer` 直接访问事件表；`check-url-naming.py` 报 `/biz/funds/*` 六条。两处本次都没碰。

**没验证的**：没有用真登录从接口一路走到审计表；没用正式环境的数据量量过耗时。

2026-12-24 本机，6.13：

| 测试类 | 条数 | 证明什么 |
|---|---|---|
| `StoreAuditServiceImplTest` | 7（新增 2） | 25 笔换技师、50 位技师只查一次；不在名单里的留空；平台出错时整页照给；没有换技师的那一页不去查 |
| `BeautyNoIdPathTest` | 30 | 接口带出两个姓名字段，空的是 null |
| `DisplayNamesTest`、`BeautySourceWiringTest`、`BeautyStoreScopeTest`、`BeautyArchitectureTest` | 4、1、1、19 | 取名、装配、核门店、分层没坏 |
| Pocket `StoreAuditTest` | 12（新增 3） | 解析姓名；给全了就不读名单；同一笔带不带姓名都不重复列；四种权限组合各能点什么 |
| Pocket `StoreAuditUiTest` | 15（新增 2） | 名单读不到时显示后端给的姓名；旧后端仍说明读不到名单 |

新增用例改之前跑过，会红的都红了；`oldBackendWithoutNamesStillSaysTheListIsUnreadable` 守的是原有行为，改前就过。没接真后端，没上真机。

## §6 对账二 · 设计 → 实现

与设计一致。

## §9 遗留

- 已离店、已停用的技师，预设店长看不到姓名（店主的 App 会用人员名单补上）。要补，平台得多给一个能查离职人员称呼的方法，没做。
- 设计稿 `ddl-target/02-n_common.sql` 里 `sys_audit_log.action`、`resource_no` 是 32 位，代码按 64 位截。`BEAUTY_RECEPTION_EXCEPTION_RESOLVE` 有 34 位，若正式库真是 32 位，「了结接待异常」这一条写不进去。上线前按 §10 核对。

## §10 上线

1. 正式库只读核对：`SHOW CREATE TABLE sys_audit_log`，要有 `(tenant_no, occurred_at)` 索引，`action`、`resource_no` 不短于 64 位。
2. 核对 `SHOP_AUDIT_TABLE_SHAPE=design`。
3. 用店长账号查一次，再用店员账号查一次：店员应回 10403。
