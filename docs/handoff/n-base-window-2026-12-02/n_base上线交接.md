# n_base 上线交接

状态：2026-12-02。代码、SQL 与一键脚本都已在 `origin/v2`（最新 `ffa3b8532`），脚本和 SQL 已放到 db61；`.61` 上的 `n_base` 仍是空库，**一条 SQL 都没执行**，各应用都没有切换。
下一步：接手的会话（或 DBA）在 db61 上跑 `run-window.sh check`，把输出交回（见第五节）。

## 一句话

`n_base` 是商户、账号、权限、公共能力共用的一个基础库：上线后共 **102 张业务表**，另有 5 张迁移备份表，等观察期结束后删除。所有应用只连这一个库。要做的是在一个停机窗口里把表和存量数据放进 `n_base`，按四域新模型改造数据，然后各应用切过去。

---

## 一、n_base 完整表清单（上线后）

清单里的类别分三种：「设计」表示长期留在 `n_base`；「过渡」表示设计上会迁出或退役，现阶段先放在这里；「暂住」表示属于独立领域「订阅与套餐」，暂时放在这里。
「窗口里改」一栏为空的表，结构和数据都原样不动。

### 1.1 商户组织（39 张）

| 表 | 类别 | 窗口里改 |
|---|---|---|
| `mch_group` 商户集团 | 设计 | 为没有集团的老板**新建集团**（见二、2.1） |
| `mch_entity` 经营主体 | 设计 | `status` 增加 `EVICTED` 已清退、`CANCELLED` 已注销；`tenant_no`、`entity_no` 改为 NOT NULL；加索引 `(tenant_no, management_no)`；**回填 `management_no`** |
| `mch_brand` 品牌 | 设计 | 只剩对外招牌的职责（名称、标志、商标权利人），`legal_entity_no` 改为可空 |
| **`mch_chain` 连锁** | 设计·**新建** | 每个品牌生成一个同名连锁（见二、2.2） |
| **`mch_chain_franchise` 连锁加盟** | 设计·**新建** | 空表 |
| `mch_chain_store` 连锁成员 | 设计 | **由 `mch_brand_store_binding` 改名而来**；加 `chain_no`（NOT NULL）和索引；`brand_no` 废弃 |
| **`mch_store_group` 门店分组** | 设计·**新建** | 空表 |
| **`mch_store_group_member` 分组成员** | 设计·**新建** | 空表 |
| `mch_store` 门店 | 设计 | 状态拆成三维：`status`（PENDING_OPEN / ACTIVE / DISABLED / CLOSED）+ `business_state`（OPEN / PAUSED）+ `pause_reason`、`paused_at`、`offline_violation_no`；生成列 `accepting_orders`、`default_entity_no`；`tenant_no`、`store_no`、`entity_no` 改为 NOT NULL；加 CHECK、唯一键；**改写旧状态**（见二、2.4） |
| `mch_store_setting` | 设计 | `store_no` 为空的行改成空串；加唯一键 |
| `mch_store_code` | 设计 | 生成列 `active_store_code`；加三个唯一键 |
| `mch_category_license` | 设计 | 生成列 `active_key`；加两个唯一键 |
| `mch_settlement_designation` 结算指定 | 设计 | `subject_type` 改成 CHAIN / ISSUER；生成列 `active_subject`、唯一键、CHECK；**每个连锁补一条生效指定** |
| `mch_hq_release` 总部下发 | 设计 | 加 `chain_no`（NOT NULL）、`group_nos`、`payload`、`dispatch_scope`、`keep_local_price`；`release_no` 设为唯一；`brand_no` 废弃 |
| `mch_hq_release_store` | 设计 | 加 `kept`、`nudged_at`；`(release_no, store_no)` 设为唯一 |
| `mch_role` 角色 | 设计 | 唯一键改为 `(tenant_no, entity_no, role_code)`；**补 6 个预置角色** |
| `mch_role_point` 角色权限点 | 设计 | **为没有权限码的预置角色补码** |
| `mch_grant` 授权 | 设计 | `resource_type` 增加 `CHAIN`；身份列改为 NOT NULL；CHECK `ck_grant_kind`；**改挂连锁并补 `chain.manage`** |
| **`mch_device_binding` 设备当前门店** | 设计·**新建** | 空表 |
| `mch_account` `mch_session` `mch_login_log` `mch_trusted_device` `mch_pos_staff_pin` `mch_attendance` `mch_personnel` `mch_personnel_position` `mch_personnel_store` `mch_qualification` `mch_store_fulfillment` `mch_store_service_area` `mch_store_end_grant` | 设计 | 不改 |
| `mch_operating_entity` `mch_service_area` `mch_service_area_cell` `mch_entity_apply` `mch_store_opening_request` `mch_brand_financial_change` `mch_end_schedule_event` | 过渡 | 不改（以后并入 `mch_entity`，或改由审核工单服务承担，或退役） |

### 1.2 账号、会话、协议（11 张）

| 表 | 类别 | 窗口里改 |
|---|---|---|
| `usr_account` `usr_person` `usr_identity` `usr_session` `usr_guest_session` `usr_login_log` | 设计 | 不改 |
| `ops_staff` `ops_session` `ops_login_log` | 设计 | 不改（`ops_staff.roles` 以后退役） |
| `auth_ticket` | 设计 | 不改 |
| `usr_store_favorite` | 过渡 | 不改（以后归 `mbr_favorite`） |

### 1.3 权限与功能目录（9 张）

| 表 | 类别 | 窗口里改 |
|---|---|---|
| `sys_function` | 设计 | **补一个 B 端功能 `BIZ_ROLE_PERMS`** |
| `sys_function_point` | 设计 | `backend_status` 改为 NOT NULL；**补 67 个 B 端权限点，再加 1 个运营端「品牌数据」页签点** |
| `sys_role` `sys_role_point` | 设计 | 加 CHECK：`end_code <> 'BIZ'`，B 端角色不能写进运营表；`sys_role_point` **给有客户管理权限的运营角色补「品牌数据」页签** |
| `sys_grant` `sys_api_resource` `sys_api_resource_point` `sys_open_app` `sys_open_app_grant` | 设计 | 不改 |

### 1.4 公共能力（18 张）

| 表 | 类别 |
|---|---|
| `sys_outbox` `sys_outbox_stream` `sys_outbox_delivery` `sys_outbox_attempt` `sys_outbox_operation` `sys_event_consumed` | 设计（事件外发） |
| `sys_sequence`（带 near-pay 的触发器 `protect_pay_global_sequence`）`sys_document_number` | 设计（编号） |
| `sys_setting` `sys_dict_item` `sys_audit_log` `sys_approval` `agr_agreement_version` `agr_agreement_consent` | 设计 |
| `sys_idempotent` `sys_auth_captcha_state` `sys_auth_captcha_rate` `sys_app_version` | 过渡（以后退役，或改放缓存） |

窗口里都不改。

### 1.5 暂住与过渡的其他领域（25 张）

| 表 | 类别 |
|---|---|
| 订阅与套餐 14 张：`mch_entity_plan` `mch_subscription_account` `mch_subscription_period` `mch_subscription_reservation` `mch_subscription_conversion` `mch_subscription_conversion_item` `mch_subscription_credit_account` `mch_subscription_credit_ledger` `mch_subscription_credit_lot` `mch_subscription_migration_map` `sys_industry_plan` `sys_merchant_plan_def` `sys_plan_version_end` `mall_end_entitlement` | 暂住 |
| 商城 7 张：`mall_category` `mall_product` `mall_sku` `mall_sku_component` `mall_sku_version` `mall_catalog_change`（归属待定）；`mkt_coupon` | 过渡（设计在 n_mall / 营销） |
| 交易遗留 4 张：`commerce_outbox` `commerce_event_inbox` `payment_collection_receipt` `payment_collection_source` | 过渡（以后并入公共事件、订单支付、支付库） |

窗口里都不改。

### 1.6 迁移备份表（5 张，观察期后删除）

`nf_bak_store` `nf_bak_entity` `nf_bak_grant` `nf_bak_designation` `nf_bak_setting`：保存改写前的旧值，回退脚本靠它们复原。观察期结束后用 `04-contract.sql` 删除，这个窗口里不执行。

### 1.7 不进 n_base 的表

15 张存档表留在原处，不再使用：`mch_store_device` `sys_ops_staff` `flyway_schema_history` `pay_form_mapping_version` `pay_platform_product` `sys_api_nonce` `sys_event_consumed`（旧副本）`sys_opskit_cutover_inventory` `sys_opskit_delivery_receipt` `sys_opskit_webhook_receipt` `sys_subject_contact` `sys_subject_material_revision` `sys_subject_material_workspace` `sys_wallet_domain` `sys_wallet_identity`。

总数核对：39 + 11 + 9 + 18 + 25 = **102 张业务表**，加 5 张备份表，共 **107 张**。

---

## 二、要迁移的数据

以下 97 张表的存量数据**原样进入 `n_base`**，行数不变；表名只改了一个：`mch_brand_store_binding` 改为 `mch_chain_store`。在此基础上，按四域新模型改写下面这些数据。所有改写都可以回退；生成的行都带前缀，回退时按前缀删除。

| # | 数据 | 怎么改 | 生成 / 影响的行 | 检查（不满足就整步停） |
|---|---|---|---|---|
| 2.1 | **主体归属集团** | 还没有 `management_no` 的经营主体：取它的老板账号作为集团所有人；这个老板还没有集团的，就新建一个 | 新集团号 `MGSMIG…`；`mch_entity.management_no` 回填 | 没有老板账号的主体回填不出集团，会列出清单但不阻断 → 计数 `entities_without_group` |
| 2.2 | **品牌 → 连锁** | 每个未删除的品牌生成一个同名连锁，**连锁号沿用原品牌号**，所以储值、会员、营销库里存的号都不用改；连锁成员和总部下发的 `chain_no` 也取原品牌号 | `mch_chain` 每个品牌 1 行 → 计数 `chains`；`mch_chain_store` → 计数 `members` | 每个品牌都要有连锁 |
| 2.3 | **结算指定** | 原来挂在 `GROUP` 上的改挂到 `CHAIN`；还没有指定的连锁补一条：第一版就是原来的品牌总部主体 | 新指定号 `SDMIG…` | 每个连锁有且只有一条生效 |
| 2.4 | **授权改挂连锁** | 原来挂在 BRAND 上的连锁运营码（`chain.goods.release`、`settlement.designate`、`settlement.accept`）改挂到 CHAIN；持有 `brand.manage` 的人另外配一条 `chain.manage` | 新授权号 `GCMIG…` | — |
| 2.5 | **门店状态三维** | `READONLY` + 套餐停用 → `ACTIVE`（只读由 `plan_suspended` 表达）；其余 `READONLY` → `DISABLED`；`SUSPENDED` + 审核中 / 驳回 → `PENDING_OPEN`；其余 `SUSPENDED` → `ACTIVE` + 强制下线（`offline_violation_no='LEGACY'`） | `mch_store` 中状态是 READONLY 或 SUSPENDED 的行 → 计数 `accepting_stores` | **每家店迁移前后能否接单必须一致**，有任何差异就停 |
| 2.6 | **门店设置** | `store_no` 为空的行改成空串，表示「主体下各店的默认值」 | — | — |
| 2.7 | **B 端预置角色与权限点** | 补功能 `BIZ_ROLE_PERMS` 和 67 个权限点；补 6 个预置角色：老板、店长、店员、理货员、配送员、客服。**只给一个码都没有的角色补码**，被运营改过的不覆盖 | 角色码：老板 `*`、店长 33、店员 16、客服 3、理货员 2、配送员 2 | 在用的角色都要有码。如果漏了，发布后那个角色的员工会变成零权限 |
| 2.8 | **运营端「品牌数据」页签**（`07-ops-brands-tab.sql`，内容同 V728） | 补页签点 `OPS_CUSTOMERS__TAB_BRANDS`；超级管理员，以及已有客户管理权限的运营角色，都授上这个页签 | `sys_function_point` 1 行；`sys_role_point` 若干行 | 可重复执行 |

窗口结束时要交回四个数：`chains`、`members`、`accepting_stores`、`entities_without_group`。冒烟测试时，**能接单的门店数必须等于 `accepting_stores`**。

---

## 三、现状

| 项 | 状态 |
|---|---|
| 代码 | 已在 `origin/v2`：`c35ee58b2` 起含 n_base，最新 `ffa3b8532`（一键脚本、05 / 07 修正）。**从 `c35ee58b2` 起构建的任何包都只能连 n_base** |
| 验证 | MySQL 集成测试通过；vue-tsc 两端 0 错误；vitest：b-app 418、c-app 642 全部通过；pre-push 只剩 v2 原有的 6 个红项 |
| 接口路径 | 不带编号的新路径已上线到代码，旧路径保留 15 条别名（pocket 8、bapp 6、near-pay 1）。映射表：[n_base 路径对齐](https://claude.ai/artifact/ChDCE4U3TXurrHKMeyQ7vM)，已发给 pocket；bapp、near-pay 还要人工转交 |
| `.61` | `n_base` 是空库（用户 2026-12-02 建）。db61 的 `~/n-base-20261202/` 已放好全部 SQL 和 `run-window.sh`，SHA-256 在 db61 上校验通过。**一条 SQL 都没执行** |
| 演练 | 本机 MySQL 9.7、.61 同源结构（空数据）：`check` → `migrate` 一次跑通，`moved 97`、n_base 107 张；中途停下再跑能续上。修掉两处在 n_base 上会报「没有默认值」的错误（05 补 `ui_kind`；V728 换成 `07-ops-brands-tab.sql`） |
| 166 | ~~发布分支 `release/166-live-20261117`~~ 不再使用（用户 12-03「没有发布分支，统一用v2」）：窗口前从 `v2` 干净构建 |
| 81 | 包和切换脚本由商品訂單域备好，现在跑旧版 `73e35b30d`，等「81 stop」「81 start」 |
| 卡点 | 基礎功能域会话无权在 `.61` 执行 SQL（Unauthorized Access）。由有权限的接手会话或 DBA 执行；或用户在设置里给本会话放行 |

## 四、开窗前要定的事

| 事项 | 由谁定 |
|---|---|
| **.80（线上）**：它的主库也在 `.61`，跑的分支 `573d7c1fe` 不在 v2 里。要么同窗口换成能连 n_base 的版本，要么用预检名单证明它不连这些表 | 用户 / .80 负责人 |
| **应用账号**：每个要连 n_base 的账号都要授 `n_base` 的增删改查。已知 `shop80_retail_45f2`（.80、81 共用），其余看预检名单 | DBA |
| **near-pay**：用的是 `sys_sequence`，数据源改连 n_base。重启 nearpay-prod 会让 ume-breakfast 502 约 40 秒，事先通知 Oscar 会话 | 会话 |

## 五、现在要执行的动作

**接手的会话直接执行**：db61 上 `~/n-base-20261202/` 已放好全部 SQL 和一键脚本 `n-base-four-domains/run-window.sh`（SHA-256 已核）。脚本每步核对期望输出，对不上就停；可断点续跑；不含任何口令，默认用 db61 上现有的 `mysqlw` / `mysqldumpw`。

```sh
ssh ume-db61
cd ~/n-base-20261202
./n-base-four-domains/run-window.sh check            # 只读，不停服：SHA-256、空库与字符集、预检、连接与授权名单
# —— 按名单停应用（第 4 行）——
GRANT_USERS="'shop80_retail_45f2'@'%' …" ./n-base-four-domains/run-window.sh migrate --i-have-stopped-apps
./n-base-four-domains/run-window.sh verify           # 应用切过去后，冒烟时数据库侧核对
```

日志在 `~/n-base-20261202/logs/`，备份在 `/data0/mysql9/backups/n-base-<时间>/`（没权限写时落在 `~/n-base-20261202/backups/`）。
演练是空数据，**真实数据只有 .61 上才看得到**：存量重复、无老板主体等要看 `check` 的输出。

| # | 动作 | 谁 | 交回 |
|---|---|---|---|
| 1 | `run-window.sh check`（只读，不停服） | 接手会话 / DBA | 整段输出：`preflight passed`、连接名单、授权名单 |
| 2 | 按名单定停机范围（.80 在不在内）、要授权的账号、窗口时间 | 用户 + 基礎功能域会话 | — |
| 3 | 开窗：通知 Oscar 会话并等回复 → 给商品訂單域发「81 stop」→ 停 166、near-pay（.80 按第 2 步结论） | 基礎功能域会话 | — |
| 4 | `GRANT_USERS=… run-window.sh migrate --i-have-stopped-apps`：停写核对 → 备份 → 授权 → 表与数据进 n_base → 四域改写 02 / 05 / 06 / 07 / 08 | 接手会话 / DBA | 整段输出：备份目录与 SHA-256、`moved 97`、四个数 |
| 5 | 166、near-pay 的配置改连 n_base；部署 `v2` 的干净构建（12-03 改）；重启 | 基礎功能域会话 | — |
| 6 | 发「81 start」 | 基礎功能域会话 → 商品訂單域 | — |
| 7 | 冒烟（[RUNBOOK-166](../../../deploy/ume/n-base-four-domains/RUNBOOK-166.md) 第 6 步）+ `run-window.sh verify` | 基礎功能域会话 + 接手会话 / DBA | 能接单门店数 = `accepting_stores`；旧库连接为空；旧路径别名能通 |
| 8 | 在 [HANDOFF-DB](../../../deploy/ume/n-base-four-domains/HANDOFF-DB.md) 第五节登记执行记录，提交 v2，由商品訂單域推送 | 基礎功能域会话 | — |
| 9 | 通知 pocket、ai-shop-bapp、near-pay 换新路径，附映射表 | 基礎功能域会话 / 人工 | — |

回退：先停应用，再按 HANDOFF-DB 第四节执行，用备份表复原旧值、删掉带 `MIG` 前缀的行；这一步不成，就用第 5 步的备份恢复。

## 相关文件

- 表与数据的逐条依据：[n-base-merge/tables.tsv](../../../deploy/ume/n-base-merge/tables.tsv)（每张表的类别）、[02-migrate.sql](../../../deploy/ume/n-base-four-domains/02-migrate.sql)、[05-seed-biz-roles.sql](../../../deploy/ume/n-base-four-domains/05-seed-biz-roles.sql)、[06](../../../deploy/ume/n-base-four-domains/06-device-binding.sql)、[07](../../../deploy/ume/n-base-four-domains/07-ops-brands-tab.sql)、[08](../../../deploy/ume/n-base-four-domains/08-hq-dispatch.sql)
- 设计：[06-数据库清单](../../technical/design/数据库设计/n_base/06-数据库清单.md)、[08-数据库设计](../../technical/design/数据库设计/n_base/08-数据库设计.md)、[TDD-n_base四域落地](../../technical/TDD-n_base四域落地.md)
- 执行：[run-window.sh](../../../deploy/ume/n-base-four-domains/run-window.sh)（一键脚本）、[HANDOFF-DB](../../../deploy/ume/n-base-four-domains/HANDOFF-DB.md)（逐条命令、SHA-256、回退、执行记录）、[RUNBOOK-166](../../../deploy/ume/n-base-four-domains/RUNBOOK-166.md)
