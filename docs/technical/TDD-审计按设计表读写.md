# TDD-审计按设计表读写：n_base 上 ai-shop 的审计写进与支付共用的 sys_audit_log

> 状态：已实现（2026-12-03）· 档位：1（新增配置项 `shop.audit.table-shape`）
> 依据：81 零售回归 12-03 04:28:42Z「Unknown column 'staff_no'」（action=BIZ_PAY_VIEW，商品訂單域转达）；用户 12-03「Go ahead」。
> 上游：TDD-基础能力库对齐（审计 1i：业务提交后才写）；[TDD-运营角色表名可配](TDD-运营角色表名可配.md)（同类：旧库 / n_base 两套表结构按配置选）。

## §0 需求 → 设计

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | Given `shop.audit.table-shape=design`，When 记审计，Then 写设计列：`source_system='SHOP'`、`record_type='OPERATION'`、`result='SUCCEEDED'`、`tenant_no='MAIN'`，旧字段按 §1 对照表落位；超长值截到列宽；非 JSON 的前后快照存成 JSON 字符串 | `AuditLogPortImpl.toDesign` / `write` |
| AC2 | Given 同上，When 按对象查历史、按动作计数、运营端审计列表，Then 只读 `source_system='SHOP'` 的行（支付写的行不混进来），出参结构与原来一致 | `AuditLogPortImpl.byTarget / countSince`、`AuditLogServiceImpl.designPage` |
| AC3 | Given 不配或配 `legacy`，Then 行为不变（166 旧库）；配其他值拒绝启动 | `AuditLogPortImpl.design(shape)` |

## §1 设计

**判断**：不是表缺列。n_base 的 `sys_audit_log` 已是设计结构（12-03 核对：34 列，448 行，几乎全是 PAY 写的），
是 ai-shop 的实体还停在旧结构。往共用表补旧列会让两套结构混在一张表里，所以改代码。

| 旧列（`SysAuditLog`） | 设计列（`SysAuditRecord`） | 说明 |
|---|---|---|
| `staff_no` | `operator_ref` varchar(128) | 无登录人时 `SYSTEM` |
| `staff_name` | `operator_name` varchar(64) | |
| `op_action` | `action` varchar(64) | |
| `target` | `resource_type`='SHOP_TARGET' + `resource_no` varchar(64) | 本仓库的对象是不分类型的字符串（如 `门店号/支付单号`）；固定类型使按对象查询走 `(tenant_no,resource_type,resource_no,occurred_at)` 索引 |
| `detail` | `reason` varchar(255) | 超长截断 |
| `at`（毫秒） | `occurred_at` datetime(3)，UTC | |
| `ip` / `client_type` | `client_ip` / `client_type` | |
| `critical` | `critical` | |
| `before_json` / `after_json` | `before_masked` / `after_masked`（JSON 列） | 合法 JSON 原样，否则包成 JSON 字符串 |
| — | `source_system`='SHOP'、`record_type`='OPERATION'、`result`='SUCCEEDED'、`tenant_no`='MAIN' | 审计只在业务提交后写，故 SUCCEEDED |

- 两套之间的换算只在 `AuditLogPortImpl`（审计组的唯一实现，`CommonTableAccessTest` 登记的两处之一），列表查询在 `AuditLogServiceImpl`。
- 截断是有损的：超过 64 字的对象号按对象查不到原值。现有调用最长是 `门店号/支付单号` 一类，远小于 64；截断时记 `audit.value_truncated` 日志。
- 运营端审计列表暂不显示支付写的行（保持原来「只看本系统」的口径）；要做统一审计视图另议。

## §2 计划（改哪些文件）

| 文件 | 改什么 |
|---|---|
| `backend/shop-core/.../platform/entity/SysAuditRecord.java` | 新增：设计结构实体 |
| `backend/shop-core/.../platform/mapper/PlatformMappers.java` | 新增 `AuditRecordMapper`（公共句柄） |
| `backend/shop-core/.../platform/port/AuditLogPortImpl.java` | 读配置；设计结构的写、按对象查、计数；新旧换算 |
| `backend/shop-core/.../platform/impl/AuditLogServiceImpl.java` | 设计结构的列表查询 |
| `backend/shop-core/src/test/.../platform/port/AuditDesignTableTest.java` | AC1–AC3（H2 按 n_base 实库列建表，真跑 MP 的 SQL） |

## §5 验证

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `AuditDesignTableTest#recordWritesTheDesignColumns` | 通过 |
| AC2 | `AuditDesignTableTest#readsSeeOnlyShopRowsInTheLegacyShape` | 通过 |
| AC3 | `AuditDesignTableTest#unknownShapeIsRejected`；旧结构行为由原有审计测试覆盖（见下） | 通过 |

```
AuditDesignTableTest               tests=3, failures=0
AuditLogAfterCommitTest            tests=4, failures=0   （旧结构，默认配置）
BizPaymentReadAuditTest / GroupAuditFlowTest / LoginFailureAuditFlowTest / LoginAuditWiringTest / PayAuditTrailTest
PointsConfigurationAuditTest / StoredValueMigrationAppAuditTest / CommerceStoreCreationFlowTest   全部通过
ArchitectureTest                   tests=27, failures=0, skipped=1
CommonTableAccessTest              tests=1,  failures=0
```

## 部署

1. 81 env 加 `SHOP_AUDIT_TABLE_SHAPE=design`，部署含本改动的版本。
2. 166 不配（旧库是旧结构）；166 切到 n_base 时再配。
3. 复测：商家端查看一笔支付单（BIZ_PAY_VIEW）后，`n_base.sys_audit_log` 多一行 `source_system='SHOP'`；运营端「审计日志」能看到它。
