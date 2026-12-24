# TDD-店内操作记录查询

状态：已实现，未部署
档位：1（新增一个端点、一个 Port 方法；不动库表）
关联：[TDD-美业关键动作审计与金额权限](TDD-美业关键动作审计与金额权限.md) §9 · [TDD-审计按设计表读写](TDD-审计按设计表读写.md) · [美业-任务清单](美业-任务清单.md) 6.5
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

一条返回：`action`、`detail`（做了什么和原因）、`critical`、`operatorName`、`refNo`、`workOrderNo`、`appointmentNo`、`aftersaleNo`、`fromPersonnelNo`、`toPersonnelNo`、`at`。

`operatorName` 用操作当时的姓名；当时没填的，现在再查一次，店主还是没填就显示「店主」。技师只给编号，端上用已有的技师名单换成姓名。

### 权限

复用 `biz:order:view`「看订单与金额」，默认只有店主和店长有。**没有新加权限码**。用它而不用看预约的权限，是因为改价、退款的原因是店里随手填的，里面可能写到钱，没法逐条去掉。

### Port

`AuditLogPort#storePage(StoreQuery)`：按快照里的主体和门店查，动作必须点名，不判权限。别的行业要给店里看操作记录，快照里带上 `entityNo`、`storeNo` 就能用同一个方法。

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

## §6 对账二 · 设计 → 实现

与设计一致。

## §9 遗留

- Pocket 没有页面。
- 设计稿 `ddl-target/02-n_common.sql` 里 `sys_audit_log.action`、`resource_no` 是 32 位，代码按 64 位截。`BEAUTY_RECEPTION_EXCEPTION_RESOLVE` 有 34 位，若正式库真是 32 位，「了结接待异常」这一条写不进去。上线前按 §10 核对。

## §10 上线

1. 正式库只读核对：`SHOW CREATE TABLE sys_audit_log`，要有 `(tenant_no, occurred_at)` 索引，`action`、`resource_no` 不短于 64 位。
2. 核对 `SHOP_AUDIT_TABLE_SHAPE=design`。
3. 用店长账号查一次，再用店员账号查一次：店员应回 10403。
