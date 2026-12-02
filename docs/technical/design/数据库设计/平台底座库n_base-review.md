# 平台底座库 `n_base`：合并前设计 review

状态：review 稿。创建：2026-12-02。上一层：[数据库设计](README.md)。方案：[TDD-平台基础库与基础能力库合并为n_base](../../TDD-平台基础库与基础能力库合并为n_base.md)。
对象：把平台基础库 `n_platform`（设计 39 张）与基础能力库 `n_common`（设计 21 张）合成新库 `n_base`（用户 2026-12-02 定名）。
方法：只读比对三样东西——设计 DDL（`schema/ddl/01-n_platform.sql`、`02-n_common.sql`）、.61 上已执行的补充脚本（`V2__platform_supplement.sql`、`V3__mall_end_activation.sql`、`04-common-outbox.sql`、`05-platform-runtime-support.sql`）、.61 表清单（2026-12-01 快照）与代码→句柄→表对账（`代码与81库对账/detail.tsv`）。没有连任何库。
前一轮：[平台基础库与基础能力库-review](平台基础库与基础能力库-review.md)（2026-11-26）。

## 1 结论

1. **两库合并本身没有冲突。** 60 张设计表名两两不重；表前缀（`mch_` `usr_` `ops_` `auth_` `agr_` `sys_`）各管一块，合并后不用改名。唯一重名的是现场两库各有一张 `sys_event_consumed`（§3.3）。
2. **设计 DDL 落后于现场，不能拿它直接建 `n_base`。** 现场结构 = 设计 DDL + 四个补充脚本；11-26 review 指出的唯一键缺失，现场已用 ALTER 补了 22 条（平台 17、发件箱 5），设计 DDL 里一条都没有。`n_base` 的建表应**以现场结构为准**整体搬入，再单独套剩余修复（§2）。
3. **现场 `n_platform` 上有 40 张设计外的表，37 张代码在用。** 它们必须随迁，否则 .80/.81 主库切到 `n_base` 当天就报 10500。其中 16 张在任何一份设计里都没有归宿——这是设计缺口，要在合并时一起定（§4）。
4. **剩余要修的有三组：唯一键 16 组、列宽 7 列、创建防重键 2 张表**，都与合并无关、但合并后改是最后一次「改一个库就够」的机会（§5）。建议放在搬表之后的独立一步，带重复数据预检。

## 2 设计 DDL 与现场的差距

| 来源 | 作用 | 设计 DDL 里有没有 |
|---|---|---|
| `V2__platform_supplement.sql`（.61 已执行 103 条） | 平台：ALTER 补唯一键 17 条、新表 3（自带唯一键）、新列 4、列定义与默认值 | 无 |
| `V3__mall_end_activation.sql` | `mch_store_end_grant` 加 `client_id`、放宽 4 列、改写 2 条唯一键 | 无 |
| `04-common-outbox.sql`（.61 已执行） | 发件箱四表：唯一键 5 条、号码列恢复 64、非空与默认值 | 无 |
| `05-platform-runtime-support.sql`（.61 已执行） | 在平台库建 `sys_idempotent`、`sys_event_consumed`、`mkt_coupon`、`payment_collection_*`（`LIKE` 旧库） | 无 |

**处置**：搬表用 `RENAME TABLE`，结构原样带走；`n_base` 的设计 DDL 在演练库上从搬完的结果导出（`SHOW CREATE TABLE`），取代 01/02 两份。字段文档的「由字段数据生成」链条对这两个库停止，后续以 `n_base` 的 DDL 为真源。

## 3 合并本身

### 3.1 设计表（60 张）

| 原库 | 张数 | 去向 |
|---|---:|---|
| `n_platform` | 39（含连锁补的 `mch_settlement_designation`） | 全部进 `n_base` |
| `n_common` | 21 | 20 张进 `n_base`；`sys_event_consumed` 见 3.3 |

### 3.2 两组「同一件事分在两库」在合并后自然收口

| 事 | 合并前 | 合并后 |
|---|---|---|
| 运营端认证 | `ops_staff`、`ops_session` 在平台库；`sys_role`、`sys_grant`、`sys_function*` 在基础能力库；`OpsServiceImpl` 13 个事务跨两库 | 同库，事务可以合一（另需 TDD Q1：事务管理器指向） |
| 发件箱 | 发件箱在基础能力库，平台源靠「同实例模式」写限定表名 | 平台源与发件箱同库 |

### 3.3 `sys_event_consumed` 两份

设计归基础能力库；现场代码用的是 `05` 在平台库建的那份（76 行），基础能力库那份 0 行。合并后只保留平台库那份，基础能力库那份留在原库存档。迁移预检要求它仍是 0 行。

### 3.4 留在原库、不进 `n_base` 的

| 原库 | 表 | 理由 |
|---|---|---|
| `n_platform` | `mch_store_device`（0 行） | 已搬到行业库 `ind_store_device` |
| `n_platform` | `sys_ops_staff`（0 行） | 已由 `ops_staff` 取代，代码不读 |
| `n_common` | `flyway_schema_history`（11 行） | 逐表对账已定「不迁入」 |
| `n_common` | `sys_event_consumed`（0 行） | 3.3 |
| `n_common` | `pay_form_mapping_version` `pay_platform_product` `sys_api_nonce` `sys_opskit_*`（3） `sys_subject_*`（3） `sys_wallet_*`（2），共 11 张 | 非设计、代码不用（逐表对账） |

两个原库合并后只剩存档，不再有应用写入。

## 4 设计外、代码在用的 37 张（随迁）

按设计去向分类。去向一列取自[逐表对账](../../../../deploy/ume/v2-166-release/数据库清单-逐表对账.tsv)的「拆库清单去向」。

| 类 | 表 | 设计去向 | 进 `n_base` 后 |
|---|---|---|---|
| A 设计在别的库 | `mall_category` `mall_product` `mall_sku` `mall_sku_component` `mall_sku_version` | `n_mall` | 过渡表。商城数据源绑 `n_mall` 后移出（.81 商城现绑平台库） |
| B 设计要并入别的表 | `commerce_event_inbox` `commerce_outbox` | `sys_outbox` 等 | 过渡表，随商城事件收敛删除 |
| | `mch_end_schedule_event` | `mch_store_end_grant` | 同上 |
| | `mch_operating_entity` | `mch_entity` | 同上 |
| | `mch_service_area` `mch_service_area_cell` | `mch_store_service_area`；格子表退役 | 同上 |
| | `payment_collection_receipt` `payment_collection_source` | `ord_payment`；支付库 `pay_merchant_source_link` | 同上 |
| | `usr_store_favorite` | 会员库 `mbr_favorite` | 同上 |
| | `mkt_coupon` | `ent_template`（兼容期保留） | 同上 |
| C 设计要退役、代码还在用 | `mch_entity_apply` `mch_store_opening_request` `mch_brand_financial_change` | 独立的审核与工单服务 | 过渡表 |
| | `sys_app_version` | App 项目自管 | 过渡表 |
| | `sys_auth_captcha_rate` `sys_auth_captcha_state` | 放缓存 | 过渡表 |
| | `sys_idempotent` | 应用层防重 + 业务唯一键 | 过渡表（同实例发件箱的前置核对也要它） |
| D **设计缺口**：去向是「保留」，但 60 张设计表里没有 | `mch_subscription_account` `mch_subscription_conversion` `mch_subscription_conversion_item` `mch_subscription_credit_account` `mch_subscription_credit_ledger` `mch_subscription_credit_lot` `mch_subscription_period` `mch_subscription_reservation` | 未写 | **要定归属**（R1） |
| | `mch_entity_plan` `sys_industry_plan` `sys_merchant_plan_def` `sys_plan_version_end` | 未写 | **要定归属**（R1） |
| | `mch_subscription_migration_map` | 退役（过渡） | 过渡表 |
| E 设计里完全没出现 | `mall_catalog_change` `mall_end_entitlement` | 无 | **要定归属**（R1） |

A、B、C 三类 22 张，加上 D 类里的订阅迁移映射，共 23 张过渡表：进 `n_base` 只是「不在切换当天弄坏线上」，各自按设计去向退出，过渡表清单写进 `n_base` 的库说明，只准变短。

## 5 合并后要修的（与合并无关，建议搬表后独立一步）

### 5.1 唯一键：现场仍缺

设计 DDL 与补充脚本都没有的。前四行是代码靠唯一性兜底的表。

| 表 | 建议唯一键 | 依据 |
|---|---|---|
| `sys_dict_item` | `(tenant_no, dict_type, item_code, market)` | 11-26 R3 |
| `sys_sequence` | `(seq_name, scope_key)` | 11-26 §3.2 |
| `mch_pos_staff_pin` | `(tenant_no, store_no, staff_no)` | 11-26 §4 |
| `sys_setting` | `setting_key` | 11-26 §3.1 |
| `sys_document_number` | `document_no`、来源键 | 11-26 §3.1 |
| `sys_open_app` | `app_no` | 11-26 §3.1 |
| `sys_approval` | `(subject_type, subject_ref, revision)` | 11-26 §3.1 |
| `mch_store_code` | `code_no`、`token_hash` | 11-26 §3.2 |
| `mch_store_end_grant` | 排期事件号；门店 + 权益 + 版本；操作来源 + 权益 | 11-26 §3.2（V3 只改写了 2 条） |
| `mch_category_license` | `(entity_no, license_code)` | 11-26 §4 |
| `mch_store_setting` | `(entity_no, store_no, domain, item)` | 11-26 §4 |
| `mch_trusted_device` | `(account_no, device_fingerprint)` | 11-26 §4 |
| `mch_hq_release` / `mch_hq_release_store` / `mch_attendance` | 下发编号；下发 + 门店；打卡编号 | 11-26 §4 |
| `agr_agreement_version` / `agr_agreement_consent` | 协议 + 版本；协议 + 版本 + 人 | 11-26 §4 |
| `sys_outbox_attempt` | `(delivery_id, attempt_no)` | 11-26 §4 |
| `sys_open_app_grant` | `(app_no, scope_type, scope_no)` | 本轮新增 |

列名以现场为准，迁移脚本里逐条核对；每条加之前先查重复，有重复整批停。

### 5.2 列宽：11-26 实测装不下、现场未见放宽脚本

`mch_qualification.qual_no`（32，实测 44）、`sys_api_resource_point.perm_code`（32，实测 36）、`sys_audit_log.resource_no`（32，实测 38）、`sys_audit_log.action`（32，实测 34）、`sys_audit_log.created_by/updated_by`（32，实测 33）、`sys_function_point.backend_status`（10，实测 15）。
发件箱号码列已由 `04` 恢复 64，不再列。迁移预检直接读 `information_schema.columns` 确认现场长度，已放宽的跳过。

### 5.3 创建防重键（11-26 R2）

`ManagementRepository`、`BrandServiceImpl`、`ManagementScopeServiceImpl`、`OperatingEntityServiceImpl` 仍读写 `create_key`/`bootstrap_key`；设计 DDL 的 `mch_brand`、`mch_entity` 没有这两列，`mch_group` 只有 `bootstrap_source_account_no`。现场有没有，预检时读列清单确认；没有就在 5.1 那一步补列与唯一键。

## 6 要你定的

| # | 问题 | 建议 |
|---|---|---|
| R1 | §4 D、E 两类 14 张（订阅 8、套餐 4、商城变更与端权益 2）归哪个库 | **已定（用户 2026-12-02）：订阅与套餐是独立领域，不归 `n_base`**，在它有自己的库之前暂住；`mall_end_entitlement` 随订阅；`mall_catalog_change` 建议归 `n_mall`（待定） |
| R2 | §5 的修复与搬表是否同一窗口 | 不同窗口：先纯搬（零结构变化、可整批回退），观察一天再做 §5 |
| R3 | 过渡表（§4 A–C 加订阅迁移映射，23 张）在 `n_base` 里是否要单独标记 | 是：库说明里列清单并写去向，守卫只准变短（照 `known-platform-schema-gaps.txt` 的做法） |
