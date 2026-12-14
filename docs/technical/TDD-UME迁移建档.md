# TDD-UME迁移建档

状态：已实现、已上线 UME166（2026-11-19，用户要求「自动进行，不要人工干涉」并以同步门店与商户资料为核心任务；按「方案 B 迁移建档」实施）
档位：1（新增一个运营端点；near-pay 不改；不改库表、不加权限码）
关联需求：用户 2026-11-19「目前核心任务是同步门店和商户的资料并进行验证」。对账基线（`deploy/ume/sync-check/reconcile.sql`）：744 个 UME 商户中 739 户卡在「没有支付商户」，其门店在 near-pay 已有投影但 `UNLINKED_ENTITY`。
关联设计：[TDD-运营端申请支付服务]（`PayServiceApplyRequests` / `OpsPayServiceController`）；near-pay `SourceLinkService#apply`（不带 profile 合法）；[TDD-门店代码与商户渠道展示](TDD-门店代码与商户渠道展示.md)；交接 [oscar-ume-align-2026-11-19](../handoff/oscar-ume-align-2026-11-19.md)。
创建：2026-11-19

## 验收标准

- **AC1** Given UME 导入的主体（`MUME…`）没有支付侧支付商户，When 运营调用迁移建档，Then 支付侧建出支付商户与来源关联（资料为空、待商户补），该主体名下全部导入门店关联到它。
- **AC2** Given 同一主体同一版本再次迁移建档，When 调用，Then 返回同一支付商户，不重复建（事件号 `ais-migrate-<主体号>-<版本>` 固定，支付侧按事件号幂等）。
- **AC3** Given 非 UME 导入的主体，When 调用，Then 拒绝（400），只能走带资料的「申请支付服务」。
- **AC4** Given 迁移建档不提交任何证件号，When 支付侧收到，Then 不生成资料修订；之后商户或运营补资料走现有流程。
- **AC5** Given 无 `merchant:merchant:pay-apply`，When 调用，Then 拒绝（与申请支付服务同一权限）。

**不做**：证件资料迁移（不提交身分證字號 / 統一編號）；渠道账户（另由批量脚本按 UME 导出登记）；来源关联核验（由运营端 `source-links/{linkNo}/verify` 完成，批量脚本代运营调用）。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | ai-shop `PayServiceApplyRequests#migration`（新）→ `PayServiceApplicationService#migrate`（新）→ `POST /ops/merchant/{entityNo}/pay-service/migrate`（新）→ near-pay `/internal/pay/v2/source-links/apply`（不改） |
| AC2 | 固定事件号；near-pay 按 `sourceEventId` 重放 |
| AC3 | `migrate` 校验主体号前缀 `MUME` |
| AC4 | `profile=null`、`profileRevision=null` |
| AC5 | `@PreAuthorize(MERCHANT_PAY_APPLY)` |

## §1 现状与影响面

- 现有「申请支付服务」要求法定名称与登记证号（`PayServiceApplyRequests#build` 校验），个人主体须提交身分證字號，不适合批量迁移。
- near-pay `SourceLinkService#apply` 允许不带 profile（`profileRevision` 只在带 profile 时必填），门店随申请关联。
- 不受影响：现有申请支付服务、门店同步、支付侧其他接口。

## §2 方案

- **端点**：`POST /ops/merchant/{entityNo}/pay-service/migrate`，请求体 `{ requestNo }`，返回 near-pay 的 `Result`（`merchantRef`、`storeLinks`、`status`）。权限 `merchant:merchant:pay-apply`。
- **库表 / 权限码 / i18n / 配置**：无。

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend/shop-app/.../payclient/PayServiceApplyRequests.java` | `migration(entity, stores, operatorNo, props)`：同 `build` 组门店，profile 为空 |
| 修改 | `backend/shop-app/.../payclient/PayServiceApplicationService.java` 及 impl | `migrate(entityNo, realm, actorNo)` |
| 修改 | `backend/shop-app/.../portal/ops/OpsPayServiceController.java` | 新端点 |
| 新增 | 测试 `PayServiceMigrationRequestsTest` | AC1–AC4 的组装与校验 |
| 新增 | `deploy/ume/sync-check/migrate.py` | 批量：迁移建档 → 核验来源关联 → 回读；报告逐户结论 |

## §5 对账三 · 实现 → 需求

| AC | 测试 | 结果 |
|---|---|---|
| AC1、AC2、AC4 | `PayServiceMigrationRequestsTest#umeEntityIsAppliedWithItsStoresAndNoProfile`、`#theEventIdIsFixedPerEntityRevision` | ✅ 3/3 |
| AC3 | `PayServiceMigrationRequestsTest#nonUmeEntitiesAreRefused` | ✅ |
| AC5 | 运营角色×端点矩阵生成物登记 `POST /ops/merchant/{entityNo}/pay-service/migrate`（`merchant:merchant:pay-apply`）；回归 `OpsPayServiceControllerTest` 5/5 | ✅ |
| 端到端 | 166：试跑 1 户 + 5 户，再全量 739 户（734 新建、5 已有、0 失败）；对账 `5_NO_PAY_MERCHANT` 739 → 0 | ✅ |

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-11-19 | 草稿并按用户「自动进行」直接实施 |
| 2026-11-19 | 实现 `08a0025db`；覆盖部署 ai-shop `a43238a6ecc1 → dae705102e65`（备份 `shop-app.jar.before-ume-migrate-20261119-08a0025db`）；全量迁移完成，见 [交接](../handoff/ume-sync-2026-11-19/README.md) |

## 数据库选择 · 2026-11-27

### §0 验收

UME 批次计划、只读对账、主账号导入和测试运营账号维护从显式指定的库运行。缺少目标库时禁止继续执行。

### §1 业务归属

批次计划和只读对账沿用原 SQL 的表关系。ai-shop 表从 MySQL 客户端选择的 schema 解析，支付表继续指向原支付 schema。

### §2 执行入口

- `deploy/ume/batch-sync/build-plan-tables.sql` 和 `deploy/ume/sync-check/reconcile.sql` 由 MySQL 客户端的 `--database` 指定 ai-shop schema。
- `scripts/seed-ume-primary-accounts.py` 要求 `--database`，生成的 SQL 和计划记录使用同一个库名。
- `scripts/automation/set_test_staff_password.py` 要求 `V2_DB_NAME`，在输入密码前校验并传给 MySQL 客户端。

### §5 验证

本地 MySQL 9 用两个隔离 schema 验证批次生成和只读对账，未指定当前库时均报错。合成导入数据验证生成的 SQL 指向所选库，缺少库名或名称非法时拒绝生成。测试账号维护脚本用模拟 SSH 核对目标库传参和缺参退出。
