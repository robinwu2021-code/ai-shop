# v2 上 UME 166（线上验收环境）· 补缺的增量脚本

总清单见 [数据库更新清单](数据库更新清单.md)。本目录只放 RobinWu 的 [`industry-release`](../industry-release/README.md) 套件里没有、而 v2 在验收库上启动又需要的增量。是否已在 .61 执行看各行；执行前先把 SQL 给用户看、先备份、root 执行（经 .61 `~/deploy/*/mysqlw`），执行后在本文末尾登记。

| 文件 | 目标库 | 内容 | 可重复执行 | 前置 |
|---|---|---|---|---|
| `01-beauty-tenant-default.sql` | `n_industry` | `bty_service_step.tenant_no` 默认 `MAIN`（只改默认值） | 是 | — |
| `02-industry-commission-rule.sql` | `n_industry` | 补建设计 DDL 有、.61 没有的 `ind_commission_rule`（无代码读写，只为与设计一致） | 是（`IF NOT EXISTS`） | — |
| `03-food-remaining-tables.sql` | `n_trade_v2` | 餐饮校验要求、但不在 `industry-release/02-food-trade.sql`（2026-12-24 已作废）里的 60 张餐饮表，从 `ai_shop_ume` 取定义、不搬数据 | 否（执行一次） | 02 已执行；旧库这 60 张为 0 行（11-29 只读核对）；目标库无同名表 |
| `04-food-flyway-history.sql` | `n_trade_v2` | 建 `fnb_flyway_history` 并补登基线 + V1–V37，校验和取自按冻结脚本真实执行的结果 | 否 | 03 已执行 |
| `05-beauty-private-schema.sql` | `n_trade_v2` | 美业私有迁移 V1–V11（含 V9.1）的结果：30 张私有表、5 个触发器、`bty_flyway_history` 12 行 | 否 | 目标库无 `bty_` 表；含 DELIMITER，用 mysql 客户端 |
| `07-platform-supplement-pending.sql` | `n_platform` | 平台换表第 2 步补充里 .61 上未满足的 103 条（逐条判定见 `07-platform-supplement-report.tsv`） | 否（执行前重新判定） | 先执行 `industry-release/03-store-role-backfill.sql` |
| `14-trade-full-audit-columns.sql` | `n_trade_full` | 4 张表补审计列（`prd_sku_barcode.version`；`ord_split_share`、`ord_visit_attendee` 的 `deleted`；`ord_refund_obligation` 的 `tenant_no`/`deleted`/`version`），使交易库实体统一继承 `BaseEntity` | 否（列已存在会报错） | 已于 2026-12-01 在 .61 执行（见执行记录） |
| `09-beauty-retire-private-tables.sql` | `n_trade_v2` | 美业私有迁移退役后删 05 建的 30 张（保留预约操作） | 否 | 包含美业第 15 项的包；29 张业务表为空 |
| `06-trade-request-receipt.sql` | `n_trade_v2` | 主库自己的请求回执表 `sys_idempotent`（结构取 `n_platform`），空表 | 是（`IF NOT EXISTS`） | `n_platform.sys_idempotent` 已存在 |
| `19-trade-full-beauty-operation.sql` | `n_trade_full` | 美业预约操作表（过渡表，空表），结构照 `n_trade_v2`；取代作废的 13 号（主库 `n_platform` 版） | 是（`IF NOT EXISTS`） | 包含 `75499fe45` 的包；81 交易库为 `n_trade_full` |
| `46-merchant-login-schema.sql` | `n_base` | 商家端独立登录：建 `mch_login`、`mch_login_credential`，加可空列与索引，`mch_trusted_device.account_no` 改名 `login_no`（TDD-商家端独立登录与员工帐号 W1） | 是 | **.61 已执行，不要重跑**（12-16 04:29Z，见上线清单 §9）；先于新包 |
| `47-merchant-login-migrate.sql` | `n_base` | 老板、员工从会员表迁到商家登录表，改写老板身份键，补员工编号，吊销全部商家会话（同 TDD W7）；第 0 步有非 0 项即报错中止、整体回滚 | 是（只处理没有登录人的行） | **.61 已执行，不要重跑**（12-16 04:29Z，见上线清单 §9）；46 已执行、已备份、旧包已停；跑完再起新包 |
| `47-merchant-login-rollback.sql` | `n_base` | 撤销 47，供回退旧包用；不还原补的员工编号，切换后在新包改的密码与联络方式会丢 | 是 | 只在新包回退时用，新包已停 |
| `49-trade-item-source-batch.sql` | `n_trade_full` | `ord_item` 加 `source_batch_no`：餐饮后付一桌结帐合成一张门店订单，行记来源批次（订单改造 V2，TDD-订单改造V2V3-餐饮结帐与先付）；I11 已在 44 | 是 | **.61 已执行，不要重跑**（12-16 04:29Z，见上线清单 §9）；先于第一次餐饮后付结帐 |
| `51-trade-after-sale-missing-columns.sql` | `n_trade_full` | `ord_after_sale` 补 `source_request_key`、`source_request_hash` 与唯一键，`ord_item` 补 `coupon_share_minor`：旧库有、新库漏建，缺了售后单读取报错；补完售后仍缺表（[审查单](../../../docs/technical/审查单-交易库-售后与订单行补列-2026-12-16.md)） | 是 | **.61 已执行，不要重跑**（12-16 04:29Z，见上线清单 §9）；先于新包，与 39 先后都行 |
| `52-trade-dine-batch-pay-state.sql` | `n_trade_full` | 堂食后付点菜单没收钱也记成已付款的，改回未付款（只改数据；TDD-订单改造V2V3-餐饮结帐与先付） | 是 | **未执行，要用户批准**；新包起来、旧包停掉之后 |
| `53-trade-food-party-intent.sql` | `n_trade_full` | 放宽 `ck_counter_intent_party`，让没有会员号的餐饮单能建（[审查单](../../../docs/technical/审查单-交易库-餐饮散客建单约束-2026-12-22.md)，结构 12-23 已批准，执行另批；要整表重建，挑下单空档） | 否 |
| `54-trade-payment-exception-notice.sql` | `n_trade_full` | 新建 `ord_payment_exception_notice`：nearpay 多收付款通知，只供订单上显示（[审查单](../../../docs/technical/审查单-交易库-多收付款通知表-2026-12-23.md)） | 是（`IF NOT EXISTS`） | **未执行，要独立审查**；先于含本功能的包，否则订单详情报错 |
| `54-trade-payment-exception-notice-rollback.sql` | `n_trade_full` | 撤销 54；表里已有通知就跳过 | 是 | 先关 nearpay 的多收通知开关，再退回旧包，最后执行 |
| `55-trade-pricing-definition-versions.sql` | `n_trade_full` | `ord_pricing_definition` 换键、加列，存得下多版计价配置（[审查单](../../../docs/technical/审查单-交易库-计价定义换键与加列-2026-12-23.md)） | 否：表里有数据、或已执行过会报错停下 | **没有执行过，执行要另外批准。必须先执行再换包**：含 `V22` 的包一读这张表就要新列，美业送审、餐饮报价都会报错 |
| `55-trade-pricing-definition-versions-rollback.sql` | `n_trade_full` | 撤销 55；表里有一行数据就报错停下 | 否 | 先退回旧包再执行 |
| `56-platform-user-address.sql` | `n_base` | 新建 `usr_address`：顾客收货地址簿，空表（[审查单](../../../docs/technical/审查单-顾客地址与券范围-2026-12-24.md)） | 是（`IF NOT EXISTS`） | **未执行，等用户定放哪个库**；先备份 `n_base` |
| `56-platform-user-address-rollback.sql` | `n_base` | 撤销 56；表里已有地址就跳过 | 是 | 没有先后要求 |
| `61-member-coupon-grant-precheck.sql` | `n_member` | 券迁移上线前核对六张 `ent_*` 表与额度表索引（只读） | 是 | 12-17 已在 .61 跑过，62 之后四段都没有输出 |
| `62-member-coupon-grant-expand.sql` | `n_member` | `ent_use_intent` 补七列、两个索引，`pmt_quota` 加一个索引（TDD-券迁移 P2～P4） | 否（列已存在会报错） | **.61 已执行，不要重跑**（12-17 09:08Z，见执行记录）；先于含 `ad7333993` 的包 |
| `64-member-scope-expand.sql` | `n_member` | `mbr_member` 现有行标成主体范围（`scope_type=ENTITY`、`scope_no=entity_no`），`scope_type` 改成非空默认 `ENTITY`（TDD-会员模型合并-范围会员并入 第一期） | 是 | **.61 已执行（2026-12-22 12:30Z，备份 .61 `~/backup/member-usage-ledger-20261222/before-64-65.sql`）**。要在发第一期代码之前执行，含改表语句，需 root；先发代码会员名单会变空 |
| `65-member-usage-ledger.sql` | `n_member` | `ent_usage` 加唯一键和订单索引，20 张表的 `tenant_no` 默认 `MAIN`（TDD-会员营销通用能力-第三批） | 否（键已存在会报错） | **.61 已执行（2026-12-22 12:30Z，备份同上），不要重跑** |
| `67-ops-pay-restriction-dispute-perms.sql` | `n_base` | nearpay 收款限制、争议案件的 4 个权限码和 2 个菜单功能点，停用已撤下页面的功能点；等同迁移 V784（TDD-支付运营端经网关转发与权限下沉 §11） | 是 | **.61 已执行（2026-12-24 04:15Z，用户批准，由 nearpay 会话执行）**；备份在 166 `~/v2deploy/backup/n_base-perms-before-67-68-20261224-121506.sql.gz`；角色授权没变，要在角色页勾选 |
| `68-ops-pay-funds-settlement-perms.sql` | `n_base` | nearpay 资金结算六页的 3 个权限码和 5 个菜单功能点，恢复「结算记录」菜单，停用旧「资金流水」菜单；等同迁移 V785（TDD-支付运营端经网关转发与权限下沉 §12） | 是 | **.61 已执行（2026-12-24 04:15Z，用户批准，由 nearpay 会话执行）**；备份在 166 `~/v2deploy/backup/n_base-perms-before-67-68-20261224-121506.sql.gz`；角色授权没变，要在角色页勾选 |
| `69-ops-pay-builtin-role-grants.sql` | `n_base` | 给预置角色财务、风控、技术运维、客服授支付运营权限，共 25 条功能点授权，只增不减；等同迁移 V791（TDD-支付运营端经网关转发与权限下沉 §13） | 是 | **.61 已执行（2026-12-25 04:08Z，用户批准，由 nearpay 会话执行，新增 25 条，原有授权没变）**；备份在 166 `~/v2deploy/backup/n_base-perms-before-69-20261225-120847.sql.gz`；67、68 之后执行，先备份 `sys_role_point`；可先于新后端包 |
| `70-collection-notice-scene.sql` | `n_service` | 收款成功的场景×通道两行，门店才能打开收款推送；等同迁移 V789（[审查单](../../../docs/technical/审查单-平台场景表-收款成功通知-2026-12-24.md)） | 是 | **未执行，要审查和用户批准**；与上包没有先后要求 |
| `71-entitlement-notice-scenes.sql` | `n_service` | 核销成功、权益到账的场景×通道四行；等同迁移 V790（[审查单](../../../docs/technical/审查单-平台场景表-核销与权益到账-2026-12-24.md)） | 是 | **未执行，要审查和用户批准**；与上包、与 70 都没有先后要求 |

## 为什么要这些（本机演练，2026-11-29）

照 .61 的形态在本机 MySQL 9.7 搭库（主库 = `n_trade_v2`，行业库 = `n_industry`，发件箱在 `n_common`），用代码里真实的启动校验器验证：

| 主库里有什么 | 餐饮校验 | 美业校验 |
|---|---|---|
| 只有 02 的 44 张 + 补登的历史 | 拒：缺其余 60 张的列 | — |
| 只有补登的美业历史 | — | 拒：私有表结构不符 |
| 美业私有表用 `CREATE TABLE LIKE` 复制 + 历史 | — | 拒：CHECK 约束名被 LIKE 改了 |
| 02 + 03 + 04 + 05，发件箱按同实例在 `n_common` | 只差 `sys_idempotent` | **通过** |
| 再加 06 | **通过**（`ready=true`，无缺项） | 通过 |

其他核对：
- 旧库 `ai_shop_ume.fnb_flyway_history` 为 0 行，没有真实的餐饮历史可搬，所以按冻结脚本补登（用户 2026-11-29 定）。
- 旧库 `bty_flyway_history` 13 行，与冻结脚本逐版校验和一致（只差基线行）。
- 03 涉及的 60 张多为餐饮 TDD 里 P3、P4 的表（库存同步、收银班次、日结、离线收银、配方耗料、顾客会话、动作日志等）。放在主库是为了让现有代码与校验能跑，归属定了以后再迁走，作为债登记。
- 05 的大多数表已退役或迁到 `n_industry`，这里只建空表以满足私有迁移校验；预约操作 `bty_appointment_operation` 代码仍经主库读写。

## 生成方法

- 03：`industry-release/02-food-trade.sql` 之外、`FoodIndustryTables` 名单之外的旧库餐饮表。
- 04、05：本机空库上分别以餐饮私有 Flyway（`db/industry/food`，历史表 `fnb_flyway_history`，基线 0）与 `BeautySchemaValidator` 的 migrate 模式执行冻结脚本，导出历史行与（美业）`mysqldump --no-data --triggers` 的结构，去掉 DEFINER 与会话设置。

## 执行记录

### .61 · 2026-11-28 21:58:54–21:58:57Z（UTC，北京时间 11-29 05:58）· 01～06

- 依据：用户 2026-11-29「在61上执行」。执行人：本会话，经 `~/deploy/v2-166-release-91ce0a3a6/mysqlw`（root，口令不出容器），不加 `--force`，逐份执行、遇错即停。
- 脚本：提交 `91ce0a3a6`，上传后 sha256 与仓库逐份一致。
- 执行前只读复核（21:58:29Z）：库里无其他在跑会话；`n_trade_v2` 113 张（`fnb_*` 44 张、无 `bty_*`、无 `fnb_flyway_history`、无 `sys_idempotent`）；03 的 60 张在旧库都在、合计 0 行、目标库无同名；`n_platform.sys_idempotent` 存在；`bty_service_step` 无默认、0 行；`ind_commission_rule` 不存在。
- 备份：`.61:~/backup/v2-166-release-20261128T215842Z/`——两个库执行前的结构（`--no-data --triggers --routines`）、表与行数清单、`SHA256SUMS`。
- 结果：6 份全部成功。执行后核对：`n_trade_v2` 206 张（`fnb_*` 105、`bty_*` 31）、触发器 5 个；`fnb_flyway_history` 38 行到 V37 全成功；`bty_flyway_history` 12 行（V1–V9、V9.1、V10、V11）全成功；`bty_store_policy` 的 CHECK 约束名为 `ck_bty_store_policy_1/2`；`sys_idempotent` 8 列；`n_industry` 40 张，`bty_service_step.tenant_no` 默认 `MAIN`，`ind_commission_rule` 已建。与本机演练一致。
- 未做：用应用账号在 .61 上跑一次餐饮、美业启动校验（要等 v2 包按验收配置起来时一起看）。
- 回退：删除本批新建的对象——`n_trade_v2` 里 03 的 60 张、`fnb_flyway_history`、05 的 31 张（触发器随表删除）、`sys_idempotent`；`n_industry` 里 `ind_commission_rule`；`ALTER TABLE n_industry.bty_service_step ALTER COLUMN tenant_no DROP DEFAULT`。

### .61 · 2026-11-28 22:27:19–22:27:42Z（UTC，北京时间 11-29 06:27）· 平台角色回填、平台补充、发票补充

- 依据：用户 2026-11-29「执行平台和发票」。执行人：本会话，经 `mysqlw`（root），不加 `--force`，遇错即停。
- 脚本（上传后 sha256 与仓库一致）：`p03` = `industry-release/03-store-role-backfill.sql`；`p07` = 本目录 `07-platform-supplement-pending.sql`；`p08` = `backend/invoice/invoice-domain/src/test/resources/db/n_service/V2__ivc_supplement.sql`。
- 执行前：22:26Z 只读复核——发票三组唯一键无重复（申请 4 行、税制档案 1 行、通道账号 0 行）；`n_platform` 21:59 后无新建表；无在跑的业务语句；平台补充重新判定仍为 103 条待执行。`03` 只读预演：生效 ROLE 授权 9 = 旧库门店角色 9 = 可匹配 9，无坏行。
- 备份：`.61:~/backup/v2-166-platform-invoice-20261128T222708Z/`——`n_platform` 全量（含数据，74 张）、`n_service` 结构与 `ivc_invoice_application`/`ivc_regime_profile`/`ivc_channel_account` 数据、执行前表与行数、`SHA256SUMS`。
- 结果：三份全部成功。

**`n_platform` · `03` 角色回填（数据，一个事务，断言全过）**

| 表 | 变更 |
|---|---|
| `mch_group` | 按有效老板建默认集团（现共 4 个） |
| `mch_entity` | 4 个主体回填 `management_no` |
| `mch_grant` | 9 行生效的门店 ROLE 授权：补 `management_no`、`valid_from`，`actor_no` 加 `MCH:` 前缀，`permission_code=''`；11 行已撤销的 ROLE 授权：`permission_code=''` |

**`n_platform` · 平台补充 103 条（结构，32 张表）**

| 表 | 条数 | 变更 |
|---|---|---|
| `usr_session` | 2 | 删普通索引 uk_usr_session_token；加唯一键(token_hash) |
| `mch_session` | 2 | 删普通索引 uk_mch_session_token；加唯一键(token_hash) |
| `auth_ticket` | 3 | 删普通索引 uk_login_ticket_hash；加唯一键(ticket_hash)；tenant_no 默认 'MAIN' |
| `usr_guest_session` | 3 | 加唯一键(token_hash)；加唯一键(session_no)；tenant_no 默认 'MAIN' |
| `mch_group` | 5 | tenant_no 默认 'MAIN'；改列 owner_actor_no varchar(64) 非空；改列 created_by varchar(64)；改列 updated_by varchar(64)；auth_revision 默认 0 |
| `mch_entity` | 16 | tenant_no 默认 'MAIN'；verified 默认 0；breach_count 默认 0；status 默认 'ACTIVE'；service_scope 默认 'COMMUNITY'；points_enabled 默认 0；points_forced 默认 0；fulfillment_reach 默认 'PICKUP'；funds_mode 默认 'AGGREGATED'；is_agri_producer 默认 0；biz_qualification 默认 'UNREGISTERED'；market 默认 'CN'；self_operated 默认 0；加列 pay_observed_request_no；加列 pay_observed_actor；加列 pay_next_check_at |
| `mch_qualification` | 1 | tenant_no 默认 'MAIN' |
| `mch_category_license` | 1 | tenant_no 默认 'MAIN' |
| `mch_store` | 17 | tenant_no 默认 'MAIN'；is_default 默认 0；status 默认 'ACTIVE'；delivery_radius_m 默认 3000；delivery_min_order_minor 默认 0；delivery_fee_minor 默认 0；delivery_free_threshold_minor 默认 0；business_mode 默认 'SELF_OPERATED'；plan_suspended 默认 0；rating 默认 0；rating_count 默认 0；score_goods 默认 0；score_service 默认 0；score_speed 默认 0；address_verified 默认 0；offline_pay_enabled 默认 0；cod_enabled 默认 0 |
| `mch_store_device` | 1 | tenant_no 默认 'MAIN' |
| `mch_store_fulfillment` | 1 | tenant_no 默认 'MAIN' |
| `mch_store_service_area` | 9 | tenant_no 默认 'MAIN'；改列 channel varchar(24) 非空 默认''；删普通索引 uk_service_area_no；加唯一键(area_no)；删普通索引 uk_service_area_store；加唯一键(tenant_no, store_no, channel, level, ref_code)；source 默认 'SELF'；status 默认 'ACTIVE'；mode 默认 'INCLUDE' |
| `mch_brand` | 4 | tenant_no 默认 'MAIN'；改列 created_by varchar(64)；改列 updated_by varchar(64)；stored_value_status 默认 'NONE' |
| `mch_brand_store_binding` | 4 | tenant_no 默认 'MAIN'；改列 created_by varchar(64)；改列 updated_by varchar(64)；加列 admission_basis |
| `mch_personnel` | 4 | tenant_no 默认 'MAIN'；删普通索引 uk_mch_personnel_1；加唯一键(tenant_no, entity_no, personnel_no)；加唯一键(tenant_no, entity_no, mch_account_no) |
| `mch_personnel_store` | 1 | tenant_no 默认 'MAIN' |
| `mch_personnel_position` | 1 | tenant_no 默认 'MAIN' |
| `mch_account` | 1 | tenant_no 默认 'MAIN' |
| `mch_pos_staff_pin` | 1 | tenant_no 默认 'MAIN' |
| `mch_role` | 2 | tenant_no 默认 'MAIN'；builtin 默认 0 |
| `mch_role_point` | 1 | tenant_no 默认 'MAIN' |
| `mch_grant` | 9 | tenant_no 默认 'MAIN'；改列 actor_no varchar(64) 非空；改列 role_code varchar(32) 非空 默认''；改列 permission_code varchar(32) 非空 默认''；改列 created_by varchar(64)；改列 updated_by varchar(64)；delegatable 默认 0；删普通索引 uk_2；加唯一键(tenant_no, management_no, actor_no, resource_type, resource_no, grant_kind, role_code, permission_code) |
| `mch_store_end_grant` | 1 | tenant_no 默认 'MAIN' |
| `agr_agreement_version` | 1 | tenant_no 默认 'MAIN' |
| `agr_agreement_consent` | 1 | tenant_no 默认 'MAIN' |
| `usr_person` | 1 | tenant_no 默认 'MAIN' |
| `usr_account` | 1 | tenant_no 默认 'MAIN' |
| `usr_identity` | 1 | tenant_no 默认 'MAIN' |
| `ops_staff` | 5 | tenant_no 默认 'MAIN'；tenant_no 默认 'MAIN'；status 默认 'ACTIVE'；must_change_password 默认 0；second_factor_exempt 默认 0 |
| `mch_service_area_cell` | 1 | 新建表 |
| `mch_brand_financial_change` | 1 | 新建表 |
| `mch_operating_entity` | 1 | 新建表 |

有意未执行：`mch_entity.uk_entity_no`、`uk_store_code`，`mch_store.uk_store_no`、`uk_mch_store_code`、`uk_mch_store_slug`，`mch_grant.uk_1` 这 6 个索引在 .61 上本来就是唯一索引（与补充脚本要加的唯一键等效），对应的「删旧索引 + 加唯一键」跳过，否则会删掉现有唯一约束。

**`n_service` · 发票补充**

| 表 | 变更 |
|---|---|
| `ivc_invoice_application` | `uk_ivc_application_no` 改为唯一（`tenant_no, application_no`）；`uk_ivc_application_source` 改为唯一（`tenant_no, entity_no, source_type, source_no`） |
| `ivc_regime_profile` | `uk_ivc_regime_profile` 改为唯一（`tenant_no, entity_no, regime_code`） |
| `ivc_channel_account` | 加列 `qr_sec_key_id`（QR 金钥在密钥库的引用） |
| `ivc_store_setting` | 新建表 |

- 执行后核对：重新拉 `n_platform` 元数据逐条判定，115 条中 109 条已满足，余 6 条即上面有意保留的唯一索引；`n_platform` 75 → 78 张表，`mch_grant` 20 行、`mch_entity` 763 行、`mch_store` 835 行（与执行前一致）。`n_service` 三个索引 `non_unique=0`，新列、新表均在。
- 回退：`n_platform` 用全量备份恢复（`zcat n_platform.full.sql.gz | mysql n_platform`，先确认恢复期间无写入）；`n_service` 删 `ivc_store_setting`、`ivc_channel_account.qr_sec_key_id`，三个唯一索引改回普通索引（定义见 `n_service.schema.sql`）。

### .61 · 2026-11-28 22:40:56–22:40:57Z（UTC，北京时间 11-29 06:40）· 发件箱历史（`industry-release/06-common-outbox-history.sql`）

- 依据：用户 2026-11-29「先完成数据库的同步」。执行人：本会话，`mysqlw`（root），不加 `--force`；脚本上传后 sha256 一致。
- 执行前：`n_common` 发件箱四张表为空；旧库 `ai_shop_ume` 最后一条事件写于 11-25，此后无写入；`performance_schema` 里落到 `n_common` 发件箱表的语句只有 19:48 那次的建表改表与预检，**没有投递器在轮询**，搬入后不会被立即重放。
- 备份：`.61:~/backup/v2-166-outbox-history-20261128T224055Z/`（`n_common` 结构、执行前计数与未发投递清单、`SHA256SUMS`）。旧库只读，未改。
- 结果：一致性快照事务内搬入并逐表核对行数，`n_common` 现为 `sys_outbox` 3,805、`sys_outbox_delivery` 2,946、`sys_outbox_operation` 100、`sys_outbox_stream` 936，与旧库一致；投递状态原样：SENT 2,935、PENDING 5、FAILED 6。
- **未发的 11 条全是门店同步到 near-pay（`nearpay-store-sync`）**，涉及 6 个门店：`STUME12380164319477760000`、`STUME12398320266863706112`、`STUME12425078106106101760`、`STUME12491455698564153344`、`STUME12494685770267754496`（各 1 条 FAILED 10 次 + 1 条 PENDING）、`ST2611247EB2YDAA8E`（1 条 FAILED）。验收环境打开同实例发件箱投递之前，先核对这 6 个门店在 near-pay 的当前状态，再决定重放还是人工标记。
- 回退：清空 `n_common` 四张发件箱表（旧库仍完整）。

### .61 · 2026-11-28 23:56:02–23:56:03Z（UTC，北京时间 11-29 07:56）· 美业旧表退役（`09`）

- 依据：用户 2026-11-29「先针对美业的数据库设计调整代码、清理多余的表」「跑完后在 61 上执行删表」。执行人：本会话，`mysqlw`（root），不加 `--force`；脚本上传后 sha256 一致。
- 前置：美业第 15 项（私有迁移与 `BeautySchemaValidator` 退役，`BeautySchemaCheck` 按句柄核对设计表）已完成，美业全量无新增失败；本机 .61 结构副本删表后干净重建的三业整包启动成功。
- 执行前：`n_trade_v2` 206 张、美业 31 张，只有 `bty_flyway_history` 有 12 行；无在跑的语句。
- 备份：`.61:~/backup/v2-166-beauty-retire-20261128T235600Z/`（31 张美业表结构与数据含触发器、`n_trade_v2` 全库结构、`SHA256SUMS`）。
- 结果：删除 30 张（17 张无代码读写、12 张与 `n_industry` 同名的空壳、`bty_flyway_history`），随表删除 5 个触发器；`n_trade_v2` 现 176 张，美业只剩 `bty_appointment_operation`。`n_industry` 不受影响（40 张、美业 12 张、5 个触发器）。
- 回退：`mysql n_trade_v2 < n_trade_v2.beauty31.sql`（先删现存的 `bty_appointment_operation` 或只恢复其余 30 张）。

### .61 · 2026-11-29 01:50:02Z（UTC，北京时间 09:50）· 按设计新建交易库 `n_trade_full`（`10`）

- 依据：用户 2026-11-29「按照表设计方案，重新创建 n_trade_full，然后基于标准的设计，调整美业和餐饮的代码」。执行人：本会话，`mysqlw`（root），不加 `--force`；脚本上传后 sha256 一致（`585c265e…0040`）。
- 内容：`docs/technical/design/schema/ddl/05-n_trade.sql` 只把库名换成 `n_trade_full`；`CREATE DATABASE` 不带 `IF NOT EXISTS`，库已存在就中止。
- 执行前：`n_trade_full` 不存在；同实例已有 `n_trade`、`n_trade_retail`、`n_trade_ddl_shadow_20261128`、`n_trade_v2`，均未触碰。新建库，无需备份。
- 结果：69 张空表，`utf8mb4` / `utf8mb4_0900_ai_ci`。**未授权**任何应用账号（`n_trade_v2` 现授给 `shop80_retail_45f2@192.168.3.80`），代码对齐后切句柄时再授权。后续见 [交易库n_trade_full-代码对齐方案.md](交易库n_trade_full-代码对齐方案.md)。
- 回退：`DROP DATABASE n_trade_full`（空库）。

### .61 · 2026-11-29 05:11:28–05:11:29Z（UTC，北京时间 13:11）· 美业测试实例的库账号与授权（`12`）、预约按设计填值（`11`）

- 依据：用户 2026-11-29「跑完后提交并推送到 v2，然后打一个包含美业的包（不包含餐饮）部署到 80 上」，问答中改为「部署到 192.168.3.81」「授权所有需要的库」。执行人：本会话，`mysqlw`（root）；脚本上传后 sha256 一致（`11` `f4a668f7…`、`12` `22d953e6…`）。
- `12`：新建 `shop80_retail_45f2@192.168.3.81`，口令摘要在库内照 `@192.168.3.80` 复制（`SHOW CREATE USER` 输出直接执行，口令不出库；核对两条摘要相同）；授权与 `@192.168.3.80` 相同（11 条），另加 `n_industry`、`n_member` 的增删改查，共 13 行授权。`@192.168.3.80` 未改。回退：`DROP USER 'shop80_retail_45f2'@'192.168.3.81'`。
- `11`：备份 `.61:~/backup/v2-166-beauty-values-20261129T051128Z/`（`n_trade_v2` 三张预约表，44 KB，`SHA256SUMS`；含 GTID 语句，恢复时去掉 `SET @@GLOBAL.GTID_PURGED`）。结果：预约 6 条 `CHECKED_IN`→`ARRIVED`，10 条类型 `SERVICE`、人数 1；修订 12 条人数 1；预约内容 12 行类型 `SERVICE`，7 行 `CONFIRMED`（未取消的预约）、5 行 `CANCELLED`。.80 现行包美业关闭，不受影响。回退：用备份恢复三张表。
- `13`（主库连 `n_platform` 的拓扑下，在 `n_platform` 建空的 `bty_appointment_operation`）：**不执行**。用户 11-29「如果表是解决防重的，暂时不用处理」；改为美业启动核对对主库这一项只告警（`5566dde78`）。

### .81 · 2026-11-29 05:38Z（UTC，北京时间 13:38）· 美业测试实例 `ai-shop-v2-beauty`（含美业、不含餐饮）

- 依据：用户 2026-11-29「打一个包含美业的包（不包含餐饮）……提供外部地址，进行测试」，问答中定「部署到 192.168.3.81」。
- 包：v2 `5566dde78`，profile `beauty-embedded,commerce-embedded,retail-commerce-embedded`（无餐饮），`/data0/app/ai-shop-v2-beauty/releases/shop-app-v2-5566dde78-beauty.jar`，sha256 `875cb77fa6b2f9cc…`。前一个包 `74abaf1d4` 因主库指 `n_trade_v2` 时宿主券核对读不到 `mkt_coupon` 而启动失败，已弃用。
- 配置：从 .80 `ai-shop-v2` 原样复制（`ai-shop-all-v2.env`、`goods-editor-qa.env`、`retail-v2-notification.env` 与三份附加配置，服务器间直传，属主 65534）；差异全部在 `run.sh` 的命令行参数里（副本见 `beauty81/run.sh`）：监听 `192.168.3.81:18190`；美业开、餐饮关；主库与 .80 相同（`n_platform`），行业句柄绑 `n_industry`、会员营销句柄绑 `n_member`；**不登记 Nacos、关投递泵**（不重发共用库里待投的事件，含 11 条待核对的 near-pay 门店同步）；只跑 `api,ops`（不开定时任务）；堆 896 MiB、容器上限 1400 MiB（.81 是共用机，可用内存约 1.7 GiB）。
- 结果：65 秒启动、无重启；健康 200；美业启动核对只告警主库缺预约操作表（预期）。启动后两条 ERROR：发货看件密钥未配（与美业无关）；实体登记投影定时器写 `shedlock` 失败（主库无该表，拿不到锁即不运行，.80 同样）。
- 已知不可用：near-pay（.80:18093 只对 166 开放）→ 线上支付；资源预约旧表 `mch_*` 不在新库 → 成约、到店转工单；预约操作表 → 新约、改约、取消。
- 回退：`sudo /data0/app/ai-shop-v2-beauty/run.sh stop`；库账号见 `12` 的回退。

### 166 · 2026-11-29 05:41Z · 美业测试实例的对外入口

- 新增 `/etc/nginx/snippets/ai-shop-beauty81.locations.conf`（副本 `beauty81/ai-shop-beauty81.locations.conf`）：`/shop-api-v2-beauty/{biz,mp}/**`、主数据、版本检查 → `192.168.3.81:18190`，其余 `/shop-api-v2-beauty/` 一律 404（与 `/shop-api-v2/` 同一白名单）。
- `conf.d/nearshop.umeshop.ai.conf` 在 `ai-shop-ops-v2` 那行后加一行 include；备份 `nearshop.umeshop.ai.conf.before-beauty81-20261129`。`nginx -t` 通过后 reload。
- 公网核对（`https://tw.neargo.ai`）：版本检查 200、`/mp/goods` 200、美业 C 端项目接口返回参数校验（打到 .81）、`/biz/**` 未登录 401；`actuator`、`internal`、`ops` 路径 404；原 `/shop-api-v2/` 不受影响（美业接口在 .80 上仍为 404）。
- 回退：删 include 行（或用备份复原）、删 snippet，`nginx -t` 后 reload。

### .81 · 2026-11-30 14:07Z（UTC，北京时间 22:07）· 美业测试实例换包：经营类型改读写统一字典

- 依据：手持收银联调 `GET /biz/merchant/store-setup` 报 `Table 'n_platform.sys_store_industry' doesn't exist`（10500）；用户 11-30「基于设计规范来修复问题」「这次只修门店行业」「暂时不用打包餐饮，只有零售和美业」。设计见 [TDD-基础能力库对齐 §2.2 1b 续二](../../../docs/technical/TDD-基础能力库对齐.md)。
- 包：v2 `116f9611e` + 本次未提交的经营类型改动（临时 worktree 构建），profile `beauty-embedded,commerce-embedded,retail-commerce-embedded`（无餐饮），`/data0/app/ai-shop-v2-beauty/releases/shop-app-v2-116f9611e-dict-beauty.jar`，sha256 `d066f9f0b52d3551…`。
- 库：不改。`n_common.sys_dict_item` 已有 `BUSINESS_TYPE` 37 行（3 经营类型 + 34 子行业）；`shop80_retail_45f2@192.168.3.81` 对 `n_common` 已有增删改查。
- 结果：61 秒启动，健康 200；启动 ERROR 只有原有的看件密钥未配。
- 仍不可用：`/biz/stores/mine`、`/biz/entities`、`/biz/merchant/store-creation-context` 读 `mch_payment_merchant`（主库没有），属商户域评审 R8，用户 11-30 定本次不做。
- 回退：`sudo cp /data0/app/ai-shop-v2-beauty/run.sh.before-dict-20261130 /data0/app/ai-shop-v2-beauty/run.sh && sudo /data0/app/ai-shop-v2-beauty/run.sh restart`。

### .80 · 2026-11-30 14:2xZ · near-pay 端口 18093 放行 .81（防火墙）

- 依据：用户 11-30「放行，继续部署」。用途：.81 美业测试实例改问 near-pay 计算门店收款就绪（[TDD-门店收款就绪改问near-pay](../../../docs/technical/TDD-门店收款就绪改问near-pay.md)）。
- 改动：`/data0/app/nearpay-prod/firewall.sh` 加一行 `-A NEARPAY_PROD -s 192.168.3.81 -j ACCEPT`（备份 `firewall.sh.before-beauty81-20261130`，开机由 `nearpay-firewall.service` 加载）；运行中的链用 `iptables -I NEARPAY_PROD 4` 插入同一条，未清空重建。near-pay 未重启。
- 结果：.81 → .80:18093 TCP 可达；不带凭据 403。**但 near-pay 应用层白名单 `shop.pay.guard.internal.allowed-ips`（`cloud.properties`，现为本机 + .80）仍拒绝 .81（`IP_NOT_ALLOWED`，10403）**，要改它需重启 nearpay-prod，按约定先知会 Oscar 会话，尚未进行。
- 回退：`sudo iptables -D NEARPAY_PROD -s 192.168.3.81/32 -j ACCEPT`，并用备份复原 `firewall.sh`。

### .81 · 2026-11-30 14:31Z · 美业测试实例换包：门店收款就绪改问 near-pay

- 包：v2 `116f9611e` + 未提交的经营类型改动与收款就绪改动（临时 worktree 构建），profile 同上（无餐饮），`releases/shop-app-v2-116f9611e-paydict-beauty.jar`，sha256 `7c71708796a90a13…`。
- 配置：`run.sh` 加 `--shop.services.targets.pay=http://192.168.3.80:18093`（原 env 里的 `166:18093` 只在 166 本机监听，.81 不可达）；备份 `run.sh.before-paydict-20261130`。
- 结果：61 秒启动，健康 200；启动 ERROR 只有原有的看件密钥未配。
- **现状：`/biz/stores/mine`、`/biz/entities`、`/biz/merchant/store-creation-context` 已不再读 `mch_payment_merchant`，但会因 near-pay 白名单拒绝 .81 而失败**（见上一条），白名单放开前仍不可用。
- 回退：`sudo cp /data0/app/ai-shop-v2-beauty/run.sh.before-paydict-20261130 /data0/app/ai-shop-v2-beauty/run.sh && sudo /data0/app/ai-shop-v2-beauty/run.sh restart`（回到只修经营类型的包）。

### .80 · 2026-11-30 15:03Z · near-pay 内部白名单加 .81（由 near-pay v2 会话执行）

- 依据：用户在 near-pay v2 会话确认。`/data0/app/nearpay-prod/cloud.properties:148` 现为 `shop.pay.guard.internal.allowed-ips=127.0.0.1/32,::1/128,192.168.3.80/32,192.168.3.81/32`；改前核对 mtime（11-27 15:01），副本 `cloud.properties.before-beauty81-20261130`。
- nearpay-prod 15:03Z 重启，约 45 秒启动，无 ERROR。ADR-046 的知会 Oscar 会话未发出（不在会话列表），待用户转告。
- 复查：.81 带内部令牌与调用方凭据请求 `channel-accounts`（主体 `MUME02380159443150569472`）返回 200 与账户列表。
- 回退：用副本复原 `cloud.properties` 并重启 nearpay-prod（同样先知会）。

### .81 · 2026-11-30 · ⚠️ 部署冲突（事后发现）

- 本会话 14:07Z 换包前，.81 跑的是别的会话 11:23Z 部署的 `shop-app-v2-964be1ff1-execution-reservation-proof-beauty.jar`（提交不在 `origin`，本机也没有），服务器 `run.sh` 第 11 行有那个会话加的 `rsv-*` 预约参数（`beauty81/run.sh` 副本已按服务器实际内容同步）。
- 两包对比：`/biz/resources`、`/biz/personnel` 的 10500 是换包造成的回退（原包有 `BookingReadTables`、`RsvResourceCreateStore`）；`/biz/goods` 的 10500 原包同样会有（`CampaignPortImpl` 相同，缺 `mkt_campaign`）。
- 待用户定：找 `964be1ff1` 作者合包，或用 `run.sh.before-dict-20261130` 回退。详见 [交接文档](../../../docs/handoff/beauty81-merchant-endpoints-2026-11-30/README.md)。
- 以后换包前先看服务器上的 `run.sh` 与 `releases/`，不要只信本副本。

### .61 · 2026-12-01 06:18:46Z（UTC，北京时间 14:18）· 14

- 依据：用户 2026-12-01「改 DDL 补齐」「在 .61 执行」。执行人：本会话，经 `~/deploy/v2-166-release-91ce0a3a6/mysqlw`（root），不加 `--force`；脚本上传后 sha256 与本地一致（`e5d0cf67…a4e`）。
- 执行前只读复核（06:18:01Z）：`n_trade_full` 无在跑会话；69 张表；目标 6 列均不存在；四张表都是 0 行；`AFTER` 锚点列（`deleted`、`paid_at`、`left_at`、`id`、`finished_at`）均在。
- 备份：`.61:~/backup/v2-166-release-20261201T061812Z/`——四张表执行前结构（`mysqldump --no-data`）、69 张表清单与行数、所执行脚本、`SHA256SUMS`。
- 结果：成功（EXIT=0，用时不足 1 秒）。执行后核对：6 列都在；`n_trade_full` 69 张表与设计 DDL `05-n_trade.sql` 逐列一致（与本机演练结果相同）。

### .61 · 2026-12-03 05:25:39Z（UTC，北京时间 13:25）· 19

- 依据：用户 2026-12-03「写脚本，我来执行」，随后「自动执行，166上有执行信息」。执行人：本会话，经 `~/deploy/v2-166-release-91ce0a3a6/mysqlw`（root），不加 `--force`；脚本上传后 sha256 与本地一致（`4a7c80c7…74d9`，提交 `09219d181`）。
- 执行前只读复核（05:25:08Z）：`n_trade_full` 69 张表，无 `bty_appointment_operation`，无在跑会话。
- 备份：`.61:~/backup/v2-166-release-20261203T052517Z/`——`n_trade_full` 执行前全库结构（`mysqldump --no-data --triggers --routines`）、69 张表清单与行数、所执行脚本、`SHA256SUMS`。
- 结果：成功（EXIT=0，用时不足 1 秒）。执行后核对：`n_trade_full` 70 张；新表 0 行；约束名 `PRIMARY`、`uk_bty_appointment_operation_1/2`、`ck_bty_appointment_operation_1/2`；实体全部 25 列可查。.81 应用账号 `shop80_retail_45f2@192.168.3.81` 对 `n_trade_full` 是库级增删改查，覆盖新表，无需另授权。
- 回退：确认 0 行后 `DROP TABLE n_trade_full.bty_appointment_operation;`

### .61 · 2026-12-03 11:30:49–11:31:24Z（UTC，北京时间 19:30）· n_member 23、24、25（会员营销库补列与补表）

- 依据：用户 2026-12-03「批准執行」。执行人：商品订单域会话，经 166 的 `~/work/n-member-17/m61.sh`（`neargo` 账号，密码只经 MYSQL_PWD），脚本走标准输入；脚本取自 v2 `9878ea43b`（sha256 前缀：23 `0a40921c80d276da`、24 `5504e491f2db2dcc`、25 `120c6ffa3820ddd7`）。
- 执行前只读复核（11:2xZ）：17 已在（`mbr_segment` 有 `version_no`、`is_current`，唯一键 `uk_mbr_segment_ver`、`uk_mbr_segment_name_cur`）；18 新表 `pmt_group`、`pmt_group_member` 都在且 0 行，旧库 `ai_shop_ume.mkt_group_buy/_member` 0 行，无需补拷；21 已在（`pmt_activity_scope` 有 `owner_type`、`owner_no`）；22 已于当日执行。23 前置 0 列（`mbr_reach_task` 0 行，三个计数列 NOT NULL 无默认）；24 前置 0 张；25 前置 0 张表、0 列（`mbr_store_profile` 3 行）。
- 备份：本机 `~/work/env/ume/backups/n-member-20261203T113037Z-before-23-25.sql`（`mbr_reach_task` 结构、`mbr_store_profile` 结构 + 3 行，`Dump completed`），SHA-256 `ee109b523d574daeb5613d50ce9b352e6fd25dd86d7c549caaf5baaaf88616ed`。
- 结果：三份都成功（EXIT=0）。核对：23 → 5 列在，`opened_count`/`ordered_count`/`ordered_amount_minor` 默认 0，`uk_mbr_reach_request` 唯一；24 → `pmt_command_dedup` 14 列，`uk_command(tenant_no,operation_kind,request_key)` 唯一；25 → `mbr_setting` 11 列、`mbr_reach_log` 21 列，`mbr_store_profile` 11 列齐、`uk_3(tenant_no,member_no,store_no)`、`uk_4(tenant_no,legacy_member_store_id)` 唯一，行数仍 3。
- 回退：见各脚本文件头。

### .81 ai-shop-v2-beauty · 2026-12-04 19:50:13Z（UTC）· 开启 near-pay 支付结果 RabbitMQ 消费

- 依据：pay-v2 会话转达用户要求（near-pay 扫码收款结果同时经 RabbitMQ 推送），用户 2026-12-04「放行，继续做」。契约见 [TDD-沙箱收款消息与SSE](../../../docs/technical/TDD-沙箱收款消息与SSE.md)「2026-12-04 增量」。
- 选机：166 nginx `conf.d/ai-shop-v1-to-v2.conf` 把 near-pay 的 HTTP 推送目标 127.0.0.1:18081/18082 转到 `192.168.3.81:18190`。MQ 开在同一台，HTTP 和 MQ 共用一张回执表去重。.80 的 ai-shop-v2 当天 10:39Z 起没在运行，没动。
- 包：`85c8d164f-retail`，已含 `d59855036`、`3a21f8c6a`（`PaymentResultMqConsumer`、`PaymentResultIntake` 在 shop-gateway 里）。没换包。
- 改动：`conf/payment-sse.private.properties` 追加 `shop.inbound.rabbitmq.*`（192.168.3.200:5673，vhost `neargo`，账号是测试期临时用的共用账号）和 `shop.payment-collections.mq.*`（交换机 `nearpay.results`、队列 `shop.payment-results`、只订 `MERCHANT_COLLECTION.PAYMENT_SUCCEEDED`；本实例虽开了收单 v2，但这一期 near-pay 只推扫码收款）。备份 `payment-sse.private.properties.before-mq-20261204T195012Z`。
- 结果：`run.sh restart`，49 秒起好，健康检查 200。日志有 `ai-shop-inbound … amqp://neargo@192.168.3.200:5673/neargo` 和 `[inbound] RabbitMQ 已启动：1 条外部订阅`，没有声明报错。唯一一条 ERROR 是原本就有的 ship-track 密钥未配。broker 管理接口不认 neargo 账号，队列和绑定交由 pay-v2 在 .200 上核对。
- 回退：用备份复原配置，再 `sudo /data0/app/ai-shop-v2-beauty/run.sh restart`。broker 上的队列留着无害；near-pay 侧关 `near-pay.results.mq.enabled`。

### .81 ai-shop-v2-beauty · 2026-12-05 00:43:18Z（UTC）· 换包：收款播报文案随 SSE 帧下发

- 依据：用户 2026-12-05「部署到 .81」。功能见 [TDD-收款播报与站内信拆分](../../../docs/technical/TDD-收款播报与站内信拆分.md)「2026-12-05 增量」：`payment.succeeded` 帧带 `speech`，文案在服务端配置（默认台湾繁体中文）。
- 包：`6f0be3c1a-retail`，等于正在运行的 `85c8d164f` 加 cherry-pick `785d5a2bb`；在临时工作树里干净构建，`-P commerce-embedded,retail-commerce-embedded`（与原包同组 profile，不含美业）；sha256 前缀 `3a3a0b9277370278`，本机与服务器一致。没有带上 v2 在 `85c8d164f` 之后的其他 28 个提交（退役内嵌库存、删平台预约引擎、交易状态机等），那些要单独评估后再上。
- 改动：只改 `release-ref`（备份 `release-ref.before-speech-<时间>`），配置不变；代码里默认就有台湾这一项。
- 结果：`run.sh restart` 后 54 秒起好，健康检查 200，标签 `v2-6f0be3c1a-retail`；RabbitMQ 重新连上（`[inbound] RabbitMQ 已启动：1 条外部订阅`）；唯一一条 ERROR 是原本就有的 ship-track 密钥未配。帧里是否带 `speech` 要等下一笔收款时由 Pocket 实测（本会话没有门店登录令牌，没法自己连 SSE）。
- 回退：`echo 85c8d164f-retail | sudo tee /data0/app/ai-shop-v2-beauty/release-ref` 后 `sudo /data0/app/ai-shop-v2-beauty/run.sh restart`。

### .81 ai-shop-v2-beauty · 2026-12-07 05:23:02Z（UTC）· 换包：密钥库 starter + 发票凭据回到密钥库（版本 A）

- 依据：用户 2026-12-07「同时完成没完成的任务，重新部署到线上进行测试」。设计见 [ADR-069](../../../docs/technical/ADR/ADR-069-密钥存储用独立MySQL密钥库与信封加密不引入Vault.md)、[TDD-密钥库共享装配与主密钥切换](../../../docs/technical/TDD-密钥库共享装配与主密钥切换.md)、[TDD-发票凭据回到密钥库](../../../docs/technical/TDD-发票凭据回到密钥库-2026-12-07.md)。
- 换包前：.81 跑的是别的会话 05:00Z 部署的 `fd8e18217-beauty`；本次的 `b33f19a2b` 就在它之上（只多 `697e309ca`、`b33f19a2b` 两个提交）。没有别人的锁文件。本次锁文件 `.claude-b33f19a2b-release.lock`，发布完已删除。
- 包：`b33f19a2b`，临时工作树里干净构建，`-P beauty-embedded,commerce-embedded,retail-commerce-embedded`，路径 `releases/shop-app-v2-b33f19a2b-beauty.jar`，sha256 前缀 `0212525bfe7b15cf`，本机与服务器一致。依赖清单和 `fd8e18217` 相比只多 `secret-spring-boot-starter`。
- 配置（新包认 `neargo.secret.*`，旧名会直接启动失败）：
  - `conf/ai-shop-all-v2.env`：`SHOP_SECRET_*` 六项改名为 `NEARGO_SECRET_*`，值不变。
  - `conf/retail-v2-notification.env`：`SPRING_APPLICATION_JSON` 里的 `shop.secret` 移到 `neargo.secret`；`datasource` 保留 url、username、password、driver-class-name，删掉新版不认的 `max-pool-size`、`min-idle`；`pool`、`flyway` 原样保留。
  - 属主和权限不变。备份后缀 `.before-neargo-secret-20261207T052302Z`；`run.sh`、`release-ref` 的备份是 `.before-b33f19a2b-20261207T052302Z`。
- 换包前在 .61 只读核对：`n_secret` 的 `sec_key_version` 已有新版表结构的列，可以按校验模式启动（库里没有 `sec_flyway_history`，本实例不做迁移）。PLATFORM/PRODUCTION 主密钥已登记，PLATFORM 命名空间下 0 段密文。
- 结果：`run.sh restart` 后 55 秒起好，健康检查 200，标签 `v2-b33f19a2b-beauty`。.61 上能看到 `shop80_retail_45f2@192.168.3.81` 连着 `n_secret`。唯一一条 ERROR 是原本就有的 ship-track 密钥未配。
- 发票现状：`n_service.ivc_regime_profile` id=2 的两个引用为空、明文列有值，所以继续读明文（过渡期），开票不中断；`ivc_channel_account` id=1 状态 PENDING，没有凭据。在 App 或运营端重填一次凭据后，会封进 `n_secret`（PLATFORM / `INVOICE_PROVIDER`、`INVOICE_QR_KEY` / 2），同时清空明文列。
- 回退：两份配置和 `run.sh`、`release-ref` 都用上面的备份复原，再 `sudo /data0/app/ai-shop-v2-beauty/run.sh restart`，就回到 `fd8e18217-beauty`。旧包认的是 `shop.secret.*`，只换回 `release-ref` 不还原配置会起不来。
- **补授权（2026-12-07 05:56:32Z，用户批准）**：首次在 Pocket 重填凭据时，`PUT /biz/invoice-setup/profile` 返回 10500，原因是 `INSERT command denied ... sec_secret_blob`：.81 应用账号在 `n_secret` 上只有全库 SELECT 和 `sec_master_key` 的写权限。发票事务已回滚，业务数据没变。在 .61 mysql9 上以 root 执行了 `GRANT INSERT, UPDATE ON n_secret.sec_secret_blob TO 'shop80_retail_45f2'@'192.168.3.81';`，不需要重启应用。回退：`REVOKE INSERT, UPDATE ON n_secret.sec_secret_blob FROM 'shop80_retail_45f2'@'192.168.3.81';`。
- **线上验证（2026-12-07 05:58:35Z）**：用户在 Pocket（emulator-5584，连 .81）里重填了 id=2 的鯨躍凭据。
  - `PUT /biz/invoice-setup/profile` 返回 OK。随后 `POST /biz/invoice-setup/provider-verification` 也返回 OK：先按归属从密钥库读出账号，再向鯨躍核验通过，App 显示 `taxId=50766768 name=創科系統有限公司`。
  - `n_secret` 新增 blob 1317（PLATFORM / PRODUCTION / `INVOICE_PROVIDER` / 2）和 1318（`INVOICE_QR_KEY` / 2，是核验时鯨躍回传的金钥）。
  - `n_service.ivc_regime_profile` id=2：`provider_secret_ref=1317`、`qr_key_ref=1318`，`provider_user`、`provider_password`、`qr_aes_key` 都是 NULL。
  - QR 金钥的读取路径要等下一次真实开票才会走到。
- **开票并作废（2026-12-07 06:07–06:08Z，用户「开票并作废」）**：QR 金钥的读取路径已验证。
  - 入口：订单详情 `/biz/order/{no}/full` 仍然报 10500，原因是 `n_base.lgs_waybill` 缺表（pocket 文档 B13，与本次部署无关），所以没有「開立發票」按钮。两件 QA 商品库存都是 0，于是在收银台用「Enter amount」收了 NT$10 现金（#5XDP，`OS20261207000102`），在收款成功页选「證明聯」，再点「開立並列印」。
  - 开立：`POST /biz/invoice-applications` 和 `…/issuances` 都是 bizCode=0，得到 **HR-22644561**（申请 `IVA261207HST8Q4D2XH`，内部单号 `IVC26120704V6KC7FJM`）。全程没有出现 `INVOICE_KEY_UNAVAILABLE` 或 `SecretException`。
  - 作废：发票纪录 → 作废，原因选「接口聯調測試」，`POST /biz/invoices/{no}/void` 返回 bizCode=0。
  - 核对（.61 只读）：`n_service.ivc_invoice` id=18 为 VOIDED；`ivc_transmission` 35（ISSUE）和 36（VOID）都是 SENT，`attempts=1`，有回执编号，`last_error` 为空。
  - 字轨 HR 现已用到 22644561。NT$10 现金单没有退款。

### .81 ai-shop-v2-beauty · 2026-12-07 14:13Z（UTC）· 换包：发票凭据版本 B（代码部分）
- 依据：用户「把密码和发票的需求全部在这里收尾」，并逐项批准「推送并换 .81 包」。删列（V8）与轮换 `ai_shop_ume` 口令**未批准，没做**。
- 包：v2 `b1f2b6f28`（已推送），临时工作树干净构建，`-P beauty-embedded,commerce-embedded,retail-commerce-embedded`，`releases/shop-app-v2-b1f2b6f28-beauty.jar`，sha256 前缀 `b39134463deaa83e`，本机与服务器一致；依赖清单与 `b33f19a2b` 相同。换包前 .81 跑 `b33f19a2b-beauty`，无他人锁；本次锁 `.claude-b1f2b6f28-release.lock` 已删。配置未动。
- 内容：代码不再读写 `provider_user` / `provider_password` / `qr_aes_key`（列还在，全为 NULL）；密钥库读写失败报 `INVOICE_KEY_UNAVAILABLE`；寄送收件信箱按本条投递的归属封存与打开。
- 结果：51 秒起好，health 200；ERROR 只有原有的 ship-track 密钥未配。Pocket（emulator-5584）里 `GET /biz/invoice-setup/profile` bizCode=0；HR-22644561「向開立通道查票」`POST /biz/invoices/{no}/provider-checks` bizCode=0，App 显示「與開立通道的紀錄一致」（按归属打开账号凭据 1317 并调鲸跃查询）。另见原有缺表：发票明细 `/documents` 10500（`n_base.prn_request` / `prn_export_task`，Pocket B12 批 1），与本次无关。
- 回退：`sudo cp /data0/app/ai-shop-v2-beauty/release-ref.before-b1f2b6f28-20261207T140949Z /data0/app/ai-shop-v2-beauty/release-ref && sudo /data0/app/ai-shop-v2-beauty/run.sh restart`（回到 `b33f19a2b`；列未删，旧包照常）。
- **待批准**：① .61 `n_service` 备份 `ivc_regime_profile`、`ivc_channel_account` 后由 root 执行 `backend/invoice/invoice-domain/src/test/resources/db/n_service/V8__ivc_drop_plain_credentials.sql`（不可逆；必须在本包之后）；② 轮换 `ai_shop_ume@192.168.3.166/80` 口令（12-07 会话中误打印过 .81 `ai-shop-all-v2.env` 里的值；.81 实际用 `retail-v2-notification.env` 覆盖成 `shop80_retail_45f2`，查询时该账号无活动连接）。

### .61 n_service · 2026-12-07 14:41Z（UTC）· 删发票明文凭据列（V8，版本 B 收尾）
- 依据：用户「Approve V8」。前提已满足：.81 已跑不认这三列的 `b1f2b6f28`（上一条）。
- 备份：.61 `~/backup/ivc-v8-drop-plain-20261207T144127Z/n_service-ivc_profile_channel.sql`（`mysqldump --single-transaction --skip-extended-insert`，2 个 CREATE TABLE、2 行 INSERT，sha256 前缀 `ebc499e9f2ee2976`）。
- 执行前核对：`ivc_regime_profile`（1 行）、`ivc_channel_account`（1 行）三列非空的行数都是 0。
- 执行：root 在 mysql9 容器里执行 `backend/invoice/invoice-domain/src/test/resources/db/n_service/V8__ivc_drop_plain_credentials.sql`（与 HEAD 一致，sha256 前缀 `96d4c6155dba9b6e`），EXIT=0。
- 核对：两表已无 `provider_user` / `provider_password` / `qr_aes_key`（列数 26、18）；profile id=2 引用仍为 1317 / 1318。.81 不用重启：Pocket 打开发票设定、发票纪录 bizCode=0；HR-22644561「向開立通道查票」14:42:10Z `provider-checks` bizCode=0，App 显示「與開立通道的紀錄一致」；日志无 `Unknown column`、无 `INVOICE_KEY_UNAVAILABLE`。
- 回退：删列不可逆。需要时按备份里的列定义 `ALTER TABLE … ADD COLUMN` 加回（值原本都是 NULL，无数据可恢复）。
- 不轮换 `ai_shop_ume@192.168.3.166/80` 口令：用户 12-08 定，该库要下线，不再写入。

### .81 beauty · 2026-12-08 06:29Z（UTC）· 发票 B 端接口补齐（`95d60f1e8`）
- 依据：用户「部署到 .81」。设计见 `docs/technical/TDD-发票B端接口补齐-2026-12-08.md`。只加字段与参数，不动库表与配置，无需先执行 SQL。
- 包：v2 `95d60f1e8`（已推送），临时工作树干净构建，`-P beauty-embedded,commerce-embedded,retail-commerce-embedded`，`releases/shop-app-v2-95d60f1e8-beauty.jar`，sha256 前缀 `98176a6c5ecc03ef`，本机与服务器一致（经 `/tmp` 上传，`sudo install` 为 root 644）。换包前跑 `b1f2b6f28-beauty`，无他人锁；本次锁 `.claude-95d60f1e8-release.lock` 已删。
- 内容：`GET /biz/invoices` 可按 `sourceType` / `sourceNo` 查；`InvoiceVO.actions`（作废、折让、注销、重开能否做与原因）；厂商选项 `name`；`POST /biz/invoice-setup/ranges` 可选 `Idempotency-Key`。
- 结果：06:29:48 重启，06:30:42 起好（52 秒），health 200；容器挂载新包；ERROR 只有原有的 ship-track 密钥未配。`/biz/invoice-setup/providers`、`/biz/invoices?sourceNo=` 未登录回 401（路由在）。
- App 核对（10:43 本地，Pocket emulator-5584，设备语言 en-US）：發票紀錄列表 `GET /biz/invoices` 200（每行都算 `actions`）；發票設定 `GET /biz/invoice-setup/providers` 200，厂商显示「Cetustek」—— App 源码里没有这个写法（兜底是代号 CETUSTEK），即服务端新 `name` 的英文词条；HR-22644561 详情「開立通道」同样显示 Cetustek。`actions`、`sourceNo` 现有 App 界面还没用到，只确认了接口不报错。
- 回退：`sudo cp /data0/app/ai-shop-v2-beauty/release-ref.before-95d60f1e8-20261208T062943Z /data0/app/ai-shop-v2-beauty/release-ref && sudo /data0/app/ai-shop-v2-beauty/run.sh restart`（回到 `b1f2b6f28`）。

### .81 beauty · 2026-12-08 08:05Z（UTC）· 发票中等项 + 发票定时任务本进程调度（`157de7872`）
- 依据：用户「批准，按顺序做」「等它合入 v2 再部署」。设计见 `docs/technical/TDD-发票中等项-告警留痕回执-2026-12-08.md`（§7 方案 B）。
- 先决（.61，用户批准）：`n_service.ivc_transmission` id 5–10 共 6 条 STUB 测试票待传任务，先 `mysqldump` 备份（6 条 INSERT，均 STUB；还原前先删备份里的 `SQL_LOG_BIN` / `GTID_PURGED` 行），再改 `status='REVIEW'`、`deadline_level=2`、写 `last_error` 说明，不删。改后无 PENDING / FAILED / SENDING 任务。
- 包：v2 `157de7872`（已推送；含打印物流分支合入、`79e6d177a`、`80ce4ba26`），临时工作树干净构建，`-P beauty-embedded,commerce-embedded,retail-commerce-embedded`，`releases/shop-app-v2-157de7872-beauty.jar`，sha256 前缀 `0a65d929fd2ae1ce`，本机与服务器一致（经 `/tmp` 上传，`sudo install` 为 root 644）。换包前跑 `8874563d0-beauty`（打印会话 07:39 所发，该会话确认已验完、不再使用 .81），无他人锁；本次锁 `.claude-157de7872-release.lock` 已删。
- `run.sh`：第 23 行加 `-e SHOP_INVOICE_LOCAL_WORKER=true -e SHOP_INVOICE_TRANSMISSION_ENABLED=true -e SHOP_INVOICE_RANGE_WATCH_ENABLED=true`；打印会话加的 `--shop.modules.print.datasource=service61` 保留。主数据源实际是 `n_base`（`shedlock`、`sys_job_run` 都在），不需要 n_job 授权。
- 结果：08:05:46 启动，08:06:38 起好（50 秒），容器内 health `UP`；ERROR 只有原有的 ship-track 密钥未配。`INVOICE_LOCAL_WORKER_STARTED jobs=[invoice-transmission, invoice-report-deadline, invoice-range-watermark]`。
  - `invoice-transmission` 每分钟一轮，经 ShedLock（`n_base.shedlock`，`locked_by=ume-els2`）执行，`sys_job_run` 状态 OK、连续失败 0；`sent=0`，回执各项 0。
  - `invoice-report-deadline` 08:10:40 首轮：`warned=0 overdue=0`（停放的 STUB 任务没有触发告警）。
  - `invoice-range-watermark` 每半小时（`20 5/30 * * * *`），首轮 08:35:20，本记录未等到。
  - `ivc_transmission`：SENT 30、REVIEW 6（即上面停放的 STUB）。
- 回退：`sudo cp /data0/app/ai-shop-v2-beauty/run.sh.before-157de7872-20261208T080445Z /data0/app/ai-shop-v2-beauty/run.sh && sudo cp /data0/app/ai-shop-v2-beauty/release-ref.before-157de7872-20261208T080445Z /data0/app/ai-shop-v2-beauty/release-ref && sudo /data0/app/ai-shop-v2-beauty/run.sh restart`（回到 `8874563d0`，任务开关一并去掉）；旧容器留作 `ai-shop-v2-beauty-before-157de7872`（已停，restart=no）。STUB 任务按备份还原。

### .81 beauty · 2026-12-10 11:03Z（UTC）· 美业开工完工与行业库收尾（`e7fe64797`）
- 依据：用户「发 81 新包」。内容见 [TDD-美业服务执行开工完工](../../../docs/technical/TDD-美业服务执行开工完工.md)、[TDD-美业预约收口行业库](../../../docs/technical/TDD-美业预约收口行业库.md) §2.11。
- 先决（.61 `n_industry`，用户 12-10 批准，已执行）：`deploy/ume/beauty-execution-industry/01`、`02`，记录在该目录 README。
- 包：**不是 v2 HEAD**。v2 上另一个会话的 `21745028e`（交易 T0-a）把报价状态改写成 `ACTIVE` 并给 `ord_price_quote` 加列，依赖未执行的主库 V746 与待批的 `deploy/ume/t0-price-quote-hash`，不能随本包上线。所以在本地分支 `release/beauty81-p1-20261210`（未推送）上以正在运行的 `157de7872` 为底，cherry-pick 美业 5 个提交 `ab0566a36`、`96aca4394`、`7cb18bade`、`efec83491`、`0b0a67654`（插件外只动网关删除的美业路由），两处文档冲突取 v2 版本 → `e7fe64797`。美业闸门 285 跑 0 红。干净构建 `-P beauty-embedded,commerce-embedded,retail-commerce-embedded`，`releases/shop-app-v2-e7fe64797-beauty.jar`，sha256 前缀 `861b319dcdd56fa8`，本机与服务器一致；依赖清单与 `157de7872` 完全相同（212 个）。
- 换包前跑 `157de7872-beauty`，无他人锁、无发布进程；本次锁 `.claude-e7fe64797-release.lock` 已删。只改 `release-ref`，`run.sh` 与配置不变（其中 `--shop.booking.rsv-*` 四个旧参数新包不读）。
- 结果：11:03:39 重启，61 秒起好，health 200，标签 `v2-e7fe64797-beauty`；行业库结构校验通过；ERROR 只有原有的 ship-track 密钥未配。五个新端点在包里（`BizWorkOrderController`）；未登录访问回 401（本实例先认证后路由，401 不能单独证明路由，登录后的调用待 Pocket 实测）。
- 回退：`sudo cp /data0/app/ai-shop-v2-beauty/release-ref.before-e7fe64797-20261210T110336Z /data0/app/ai-shop-v2-beauty/release-ref && sudo /data0/app/ai-shop-v2-beauty/run.sh restart`（回到 `157de7872`；.61 新加的列可空、旧包不读，无需回退库）。

### 166 near-pay · 2026-12-10 23:55:32Z（UTC）· P3 指定终端收款 G-1～G-4（main `0db8deed`）
- 依据：用户「合入 main」「推送 main」「部署到服务器上」。166:18083（Nacos `near-pay`）原跑 main `5b29683f`，到 `0db8deed` 之间只有本提交与一份文档，无 DDL、无目录改动，所以直接部署 main，没有挑进 NearPay v2。
- 包：`nearpay-p3` 工作树 `mvn -pl pay/pay-svc -am package -DskipTests`（pay 全量 1651 项由 NearPay 会话在同一提交跑过），sha256 `d8db31fd7c5e5b91…`，本机与服务器一致。新目录 `/data0/app/nearpay-v2-test-0db8deed`（`applepay/`、`cloud.properties`、`nearpay.env` 从 `5b29683f` 目录 `cp -a`）。
- 先用新 jar 跑 `CatalogPrecheck`（不给 SQL）：通过，已回滚。
- 换容器：旧容器改名 `nearpay-test.bak-5b29683f-20261210T235532Z`（已停，restart=no）；新容器按手册参数重建，23.5 秒起好，0 个 ERROR，已登记 Nacos `near-pay@DEFAULT_GROUP 192.168.3.166:18083`。中断约 30 秒。Oscar 会话不在线，未能事先通知。
- 冒烟：`/internal/pay/v2/catalog/channels` 200；新 `POST /internal/pay/v2/payments/close` 空请求 400（不存在的路径 404，证明路由在）。
- 回退：`sudo docker rm -f nearpay-test && sudo docker rename nearpay-test.bak-5b29683f-20261210T235532Z nearpay-test && sudo docker update --restart=unless-stopped nearpay-test && sudo docker start nearpay-test`。

### .61 n_trade_full · 2026-12-11 00:01:47Z（UTC）· 29（`ord_terminal_payment`）
- 依据：用户 2026-12-10 批准审查单，12-11「先建表再部署」。执行人：本会话，经 `.61:~/deploy/v2-166-release-91ce0a3a6/mysqlw`（root），不加 `--force`；脚本 sha256 `6d6e17c5b40e77d3…`，上传后一致。
- 执行前只读复核：`n_trade_full` 73 张表，无 `ord_terminal_payment`，无在跑会话。
- 备份：`.61:~/backup/p3-terminal-20261211T000117Z/`——执行前全库结构（`mysqldump --no-data --triggers --routines`）、表清单与行数、所执行脚本、`SHA256SUMS`。
- 结果：EXIT=0（不足 1 秒）。74 张表；新表 33 列、0 行；唯一键 `PRIMARY`、`uk_otp_active(tenant_no,active_key)`、`uk_otp_attempt`、`uk_otp_idem(tenant_no,store_no,idem_key)`、`uk_otp_pay_order`。`shop80_retail_45f2@192.168.3.81` 对 `n_trade_full` 是库级增删改查，覆盖新表。
- 回退：确认 0 行后 `DROP TABLE n_trade_full.ord_terminal_payment;`

### .81 beauty · 2026-12-11 00:07:16Z（UTC）· P3 指定终端收款 P0-2 / P0-6（`12dbfea42`）
- 依据：用户「部署到服务器上」，并选「先建表再部署」。设计见 [TDD-门店销售单指定终端收款](../../../docs/technical/TDD-门店销售单指定终端收款.md)。
- 包：**不是 v2 HEAD**（v2 上 T0-a `21745028e` 仍不能上线，见上条 `e7fe64797`）。`e7fe64797` 所在的本地分支已不在本机，按上条记录重建同一底：`157de7872` + cherry-pick `ab0566a36`、`96aca4394`、`7cb18bade`、`efec83491`、`0b0a67654`（两处文档冲突取 v2 版本），再 cherry-pick P3 两个提交 `e87fc7229`、`f6f26395d` → 本地分支 `release/p3-terminal-81-20261211`（未推送，工作树 `../ai-shop-p3rel`）`12dbfea42`。在该底上 MySQL 跑 `StoreOrderMysqlTest` 35、`StoreScopedDailyRoutesFlowTest` 30、`OrderPaymentResultServiceTest` 7、终端端口 8、`AcquiringPaymentInitiationPortTest` 5、`BackendI18nParityTest` 6，全部通过。干净构建 `-P beauty-embedded,commerce-embedded,retail-commerce-embedded`，sha256 前缀 `641f30c86eafd047`，本机与服务器一致；依赖 212 个，与 `e7fe64797` 包同一集合。
- 换包前跑 `e7fe64797-beauty`，无他人锁；本次锁 `.claude-12dbfea42-release.lock` 已删。只改 `release-ref`，`run.sh` 与配置不变。
- 结果：00:08:12 起好（54 秒），health 200，标签 `v2-12dbfea42-beauty`；ERROR 只有原有的 ship-track 密钥未配。`/biz/store-orders/{no}/terminal-payments` 未登录 401（先认证后路由，登录后的调用待 Pocket 实测）。
- 已知：.81 没开 `shop.job.enabled`，`StoreTerminalPaymentReconcileJob` 不会跑；终端收款靠 near-pay 推送与 `refresh=true` 收尾，推送丢失或撤回停在 CLOSING 的尝试暂无自动补偿。是否开启另定。
- 回退：`sudo cp /data0/app/ai-shop-v2-beauty/release-ref.before-12dbfea42-20261211T000715Z /data0/app/ai-shop-v2-beauty/release-ref && sudo /data0/app/ai-shop-v2-beauty/run.sh restart`（回到 `e7fe64797`；新表旧包不读，无需回退库）。

### .61 n_trade_full · 2026-12-11 06:52:27Z（UTC）· 30（`ord_terminal_payment` 加 4 列）
- 依据：用户 12-11 在本会话批准「在 .61 执行脚本 30」。执行人：本会话，经 `.61:~/deploy/v2-166-release-91ce0a3a6/mysqlw`（root），不加 `--force`；脚本 sha256 `1b3233dbdf69716a…`，上传后一致。
- 执行前只读复核：表 0 行，4 列都不在；只有 `event_scheduler` 在跑。
- 备份：`.61:~/backup/p3-terminal-30-20261211T065227Z/`——`n_trade_full` 全库结构（74 张表）、`ord_terminal_payment` 数据、所执行脚本、`SHA256SUMS`。
- 结果：EXIT=0（1 秒）。`auth_code varchar(16)`、`card_source varchar(8)`、`paid_at datetime(3)` 可空，`refunded_minor bigint NOT NULL DEFAULT 0`；`card_masked`、`entry_mode` 注释更新。表仍 0 行。
- 回退：见 [上线手册](../../../docs/technical/P3-terminal-上线手册.md) §2（先回包，新列无数据才删）。

### .81 beauty · 2026-12-11 06:56:47Z（UTC）· P3 刷卡 S-3～S-9、契约修正、R-S1（`77ae3940d`）
- 依据：用户 12-11 在本会话批准「给 .81 换包并加两条 MQ 路由键」。按 [上线手册](../../../docs/technical/P3-terminal-上线手册.md) §3。
- 包：**不是 v2 HEAD**（v2 仍带 T0-a `21745028e`）。本地分支 `release/p3-terminal-81-20261211b` = `12dbfea42` + cherry-pick `a9adf3e9b`、`f96479f2f`、`2ac9cd978`、`a4e21cdf9`、`320b06979`、`67973cc78`、`fe835eedb`、`87bec2abc`（只有设计文档冲突，取本提交版本）→ `77ae3940d`。同一工作树跑终端收款相关测试：StoreOrderMysqlTest 47、InvoiceServiceMysqlTest 88、OrderPaymentResultServiceTest 10、AcquiringStoreTerminalPaymentPortTest 11、PaymentResultMqConsumerTest 6、BizStoreOrderTerminalPaymentControllerTest 5、InvoiceRefundAdjustConsumerTest 3、StoreTerminalPaymentReconcileJobTest 2 全过；BizEndpointPermTest 有 2 条 `/biz/print/*` 失败，是 `12dbfea42` 底本来就有的（本次只加了 3 条终端收款登记）。`-P beauty-embedded,commerce-embedded,retail-commerce-embedded`，`releases/shop-app-v2-77ae3940d-beauty.jar`，sha256 前缀 `142ec9a27e172283`，本机与服务器一致。
- 换包前：跑 `12dbfea42-beauty`，无他人锁；本次锁 `.claude-77ae3940d-release.lock` 已删。注意服务器 `run.sh` 的包名是 `shop-app-v2-<release-ref>.jar`，`release-ref` 写 `77ae3940d-beauty`（与本目录 `beauty81/run.sh` 副本不同）。
- 改动：`release-ref`；`conf/payment-sse.private.properties` 路由键改为 `MALL.PAYMENT_SUCCEEDED,MALL.PAYMENT_CLOSED,MALL.REFUND_SUCCEEDED,MERCHANT_COLLECTION.PAYMENT_SUCCEEDED`（只改这一行）。备份后缀 `.before-77ae3940d-20261211T065646Z`。`run.sh` 不变：补偿开关默认开，`shop.invoice.refund-adjust.enabled` 默认关。
- 结果：56 秒起好，health 200，标签 `v2-77ae3940d-beauty`，重启 0 次；`[inbound] RabbitMQ 已启动：1 条外部订阅`，无声明报错；补偿任务 06:58:46 已跑（`n_base.shedlock` `store-terminal-payment-recon`，`locked_by=ume-els2`）；ERROR 只有原有的 ship-track 未配置。166 → nginx → .81 的空推送回 400（应用拒收，链路通）。broker 侧绑定列表未直接看（本会话无管理端权限）。
- 回退：`B=/data0/app/ai-shop-v2-beauty; sudo cp -p $B/release-ref.before-77ae3940d-20261211T065646Z $B/release-ref && sudo cp -p $B/conf/payment-sse.private.properties.before-77ae3940d-20261211T065646Z $B/conf/payment-sse.private.properties && sudo $B/run.sh restart`；broker 上新绑定需管理员解绑，并请 NearPay 关新事件（旧包对它们回 400 进死信，不误入账）。

### .81 beauty · 2026-12-11 08:38:32Z（UTC）· 收单调用方 MALL 凭据（P3 刷卡 C1 联调）
- 依据：用户在本会话批准「批准，生成新凭据」；联调会话转达「自动处理配置的问题」。
- 现象：C1 第一笔（`TPA2612111KHP7V7488`，08:33:39Z）建单与回查都在本机报 `PAY_INTERNAL_CALLER_NOT_CONFIGURED: MALL`，没有请求发到 NearPay，尝试单停在 UNKNOWN。
- 原因：容器环境变量 `SHOP_PAY_INTERNAL_CALLER_CREDENTIALS_MALL`（来自 `conf/retail-v2-notification.env`，非空）在 Spring Boot 4.0.7 下**绑不进** `NearPayClients.credentials()` 的 `Binder.bind("shop.pay.internal-caller-credentials", Map)`，得到空 Map；`env.getProperty` 能读到，配置文件里的同名键能绑到（本机最小实验）。代码缺陷，联调后修。
- 改动：在服务器上用 `openssl rand -hex 24` 生成 48 位新凭据，追加到 `conf/payment-sse.private.properties` 的 `shop.pay.internal-caller-credentials.MALL`，不打印、权限 600、属主不变；备份 `conf/payment-sse.private.properties.before-mall-cred-20261211T083821Z`。166 是内网开放模式（`near-pay.internal.open=true`），不比对凭据，这次不登记；166 关开放模式时须登记同一把的哈希（另行批准）。
- 结果：`run.sh restart`，55 秒起好，health 200，重启 0 次，无新 ERROR。08:40:00 补偿任务回查旧尝试单得「不存在」，标 FAILED / `NOT_CREATED`，子单 `OS20261211000101` 已无占用中的尝试。
- 回退：`sudo cp -p conf/payment-sse.private.properties.before-mall-cred-20261211T083821Z conf/payment-sse.private.properties && sudo run.sh restart`。

### .81 beauty · 2026-12-11 09:49:50Z（UTC）· 换包 9f14db05a（门店单付清回滚修复，P3 刷卡 C1）
- 依据：用户在本会话批准「批准修復並換包」。
- 现象：C1 刷卡在 NearPay 已付，ai-shop 入账回滚：`IllegalTransactionStateException`（MANDATORY 找不到事务）；尝试单停在 PENDING，`PAYMENT_SUCCEEDED` MQ 消息约每秒 16 次立即重投，每次回查 166。
- 原因：`OrderPrintFactServiceImpl` 的 MANDATORY 没点名事务管理器（默认主库）；调用方都开交易库事务，.81 上交易库单独成源。659724f70（12-08）引入；.81 自 12-07 后门店销售单无一付清。
- 包：`release/p3-terminal-81-20261211b` = 77ae3940d + cherry-pick a1d493957 → `9f14db05a`；jar sha256 前缀 `bd07cd8916ab0759`。只换 jar，不改配置。
- 结果：09:50:48 起好，health 200，重启 0 次；积压 4 笔（OD20261211000202/204/205/206）SUCCEEDED、子单 COMPLETED、收款流水各 1 笔，card_source=QUERY；回查失败归零。
- 遗留：本次入账产生的 `print-fact-ready` 投递 `HANDLER_FAILED IllegalArgumentException`（重试中，不影响收款）；`BusinessPrintFactServiceImpl` 同类隐患未改。
- 回退：`echo 77ae3940d-beauty | sudo tee release-ref`（备份 `release-ref.before-9f14db05a-20261211T094950Z`）后 `sudo run.sh restart`。

### .61 n_base · 2026-12-11 20:04:17 CST · 脚本 31 · near-pay 刷卡终端 register / verify 权限码

- 背景：near-pay 166 `nearpay-test` 已上 `a721319f`（刷卡终端一期 T1–T6，2026-12-11 19:45 台北）。运营端登记终端要 `pay:terminal:register`，核验启用要 `pay:terminal:verify`；后者 n_base 已有功能点（V686），前者没有。
- 脚本：`31-ops-terminal-register-verify-perms.sql`，内容等同迁移 V747，按 n_base 现行结构改写（多 `tenant_no`、`ui_kind`；`backend_status=DONE`）。V747 原样在 n_base 上执行会报 `Field 'tenant_no' doesn't have a default value`（已在预演中确认）。
- 预演（2026-12-11，neargo 账号经 166 上 `mysql:8.0.36` 客户端，事务内执行后 ROLLBACK）：功能点 `终端：登记 / 支付中心 / MENU / DONE` 正常写入（utf8mb4，无乱码）；授权结果 SUPER_ADMIN 的 register、verify；回滚后无残留。live 里持有 `pay:terminal:manage` 的只有 SUPER_ADMIN，所以其他岗位要用得在运营端手动勾选。
- 执行（批准后）：先备份 `mysqldump --single-transaction n_base sys_function_point sys_role_point`；再 `mysql --default-character-set=utf8mb4 < 31-ops-terminal-register-verify-perms.sql`，看脚本尾的核对结果；不需要重启 .81（权限按请求读库，若有缓存则重新登录）。
- 回滚：脚本尾注释的三句 DELETE。
- 顺带发现：12-05 执行 V737 对应脚本时 `group_name` 写成了乱码（`æ”¯ä»˜ä¸­å¿ƒ`，客户端未用 utf8mb4），影响 `ACT__PAY_OUTBOX_VIEW`、`ACT__PAY_TERMINAL_STAFF_MANAGE` 等行的分组显示。本脚本不修，另行处理。
- 依据：用户 12-11 在本会话批准「执行脚本 31」。执行人：本会话，neargo 账号（`166:~/work/env/db61-admin.env`）经 166 上 `mysql:8.0.36` 客户端容器；脚本 sha256 `02ad0c0006ddfe5f…`，上传后一致。
- 备份：`166:~/v2deploy/backup/n_base-perms-before-31-20261211-200407.sql`（`sys_function_point`、`sys_role_point` 一致性快照，212 KB）。
- 结果：功能点 `ACT__PAY_TERMINAL_REGISTER`（终端：登记 / 支付中心 / MENU / DONE / 690）已建；授权 SUPER_ADMIN 的 register、verify（共 2 行）。重跑一次无新增。.81 未重启。

### .61 n_member · 2026-12-17 09:08:39Z（UTC，北京时间 17:08）· 62（券迁移补列与索引）

- 依据：用户 2026-12-17 在「优惠券缺表」会话里「可以，执行 62」。执行人：该会话，经 `~/deploy/v2-166-release-91ce0a3a6/mysqlw`（root），不加 `--force`；脚本取自提交 `2d8beb8aa`，上传后 sha256 与本地一致（`0bed2fea…c79a`）。
- 执行前只读复核（09:07:55Z～09:08:08Z）：可写、无复制来源；`ent_use_intent`、`pmt_quota` 都是 0 行；七列、三个索引均不存在；没有连着 `n_member` 的会话，也没有其他未结束的事务。
- 备份：`.61:~/backup/v2-166-release-20261217T090833Z/`——两张表执行前结构（`before-62.sql`，`Dump completed`）、所执行脚本、`SHA256SUMS`。
- 结果：成功（EXIT=0，用时不足 1 秒）。重跑 61，四段都没有输出；两张表仍是 0 行。
- 影响：现行包不读写这七列，不用重启。含券迁移的包还没发。
- 回退：先确认没有新的用券记录，再删三个索引和七列（见脚本头）。

## 上线前置：试运行终端当日退款额度（P3 刷卡 review B6，2026-12-13 补记，未执行）

**额度不在 ai-shop 配**：ai-shop 没有这个配置项。06 号契约 §6.11：NearPay 按终端核算当日退款额度（预建用原单终端、执行用执行终端，核算时锁终端行），
**额度为 0 或未配置表示不能退款**；VOID（当日、未退过、全额撤销）不占额度。所以没配额度时，部分退款 / 隔日退款在预建就回 **70092 `PAY_APP_REFUND_LIMIT`**，
Pocket 显示「超过终端当日退款额度」，行置 FAILED。

上线步骤（放在 .81 换含退款的包之后、让门店试退款之前）：

1. 在 **NearPay** 给试运行门店的终端配置当日退款额度（最小货币单位；TWD 按分，如 NT$5,000 = `500000`）。
   字段位置与操作以 **NearPay 166 手册**为准（NearPay 侧负责；open-api 应用表有 `pay_app_application.daily_refund_limit_minor`，终端级字段以 NearPay 手册为准）。
2. 记下配置的终端号与额度，写回本节。
3. 验收：试运行终端做一笔部分退款应预建成功；额度为 0 的终端应回 70092。

不配额度的后果：只有当日全额撤销（VOID）能退，其余退款都被拒。

## 执行记录：2026-12-11 运营端登录提示热修复（01ed0141b）

现象：`tw.neargo.ai/ops-shop-v2/login/` 登录提示「服务器错误」。原因：`/ops-shop-v2/ops/` 反代到 `192.168.3.80:18180`（ai-shop-v2），该端口不通，网关回 502；登录页把所有 5xx 都显示成「服务器错误」，密码错误（10401）又显示成「登录已失效」。

- 热修复只在线上包 `757af7dac` 上叠一个提交（分支 `hotfix/ops-login-messages-757af7dac`，`01ed0141b`，即 v2 上的 `9b02f14f3`），不带 v2 之后的 41 个运营端提交。构建参数与线上包逐项一致，52 个页面一致。
- 21:37 上线：`/data/www/ai-shop-ops-v2/releases/v2-757af7dac-login-01ed0141b`，原子切换 `current`；原目标记在 `/data/www/ai-shop-ops-v2/previous-20261211-login-01ed0141b.txt`。公网 `/ops-shop-v2/login/` 200，新文案已下发。
- 回滚：`sudo ln -sfn /data/www/ai-shop-ops-v2/releases/v2-757af7dac /data/www/ai-shop-ops-v2/.current.new && sudo mv -T /data/www/ai-shop-ops-v2/.current.new /data/www/ai-shop-ops-v2/current`。
- **未处理**：`192.168.3.80:18180` 服务本身仍不通（`/shop-api-v2/` 商户端接口同样受影响），需要有 .80 权限的人拉起。
- 21:52 登录页 HTML 原先不带缓存头，浏览器按启发式缓存，换版后仍显示旧提示。经批准改 166 `/etc/nginx/snippets/ai-shop-ops-v2.locations.conf`：`/ops-shop-v2/` 加 `Cache-Control: no-cache`，新增 `/ops-shop-v2/_next/static/` 长缓存（immutable）。备份 `ai-shop-ops-v2.locations.conf.before-html-nocache-20261211`；`nginx -t` 通过后 reload。公网核对：登录页、首页 no-cache，静态脚本 immutable，`/oms/` 与 `/oms-api/auth/me` 不变。回滚：拷回备份，`nginx -t` 后 reload。

### 166 · 2026-12-12 · 运营端接口改指 .81:18190（修复登录 502）

- 依据：用户「登录出错，修复登录的问题」，并单独批准本次 nginx 改动。
- 原因：`/ops-shop-v2/ops/` 反代的 `192.168.3.80:18180`（ai-shop-v2）停机，网关回 502。`192.168.3.81:18190` 是连同一主库的 ai-shop-v2 实例（美业测试实例，见上文 beauty81），`/oms-api/auth`（127.0.0.1:18081）本来就转到它。改前核对：健康 200，`/ops/auth/login` 能走到鉴权（未知账号回 10401）。
- 改动：`/etc/nginx/snippets/ai-shop-ops-v2.locations.conf` 中 `/ops-shop-v2/ops/stream`、`/ops-shop-v2/ops/`、`/ops-shop-v2/common/master-data` 三处 `proxy_pass` 由 `.80:18180` 改为 `.81:18190`，文件头加注释。备份 `ai-shop-ops-v2.locations.conf.before-ops81-20261212`。`nginx -t` 通过后 reload。
- **未改**：`/shop-api-v2/*` 商户端接口仍指 `.80:18180`，在 .80 恢复前仍不可用。
- 公网核对（tw.neargo.ai）：`POST /ops-shop-v2/ops/auth/login`（未知账号）回 `10401`，不再 502；`/ops/auth/me` 未登录 401；`/common/master-data` 200；登录页 200。
- 注意：.81 是共用机（堆 896 MiB），不登记 Nacos、不跑定时任务、关投递泵。.80 恢复后可改回。
- 回退：`sudo cp -p ai-shop-ops-v2.locations.conf.before-ops81-20261212 ai-shop-ops-v2.locations.conf && sudo nginx -t && sudo systemctl reload nginx`。

## 执行记录：2026-12-14 AS-A3 收款尝试回 operatorNo、无员工号拒绝建单（包 `b920d31e2`）

- 依据：用户 12-14 在本会话「推到 main」后「換包上 .81」。只换包，不改库、不改配置。
- 代码：`origin/main` 快进 `d9239a65d..b920d31e2`（含 `37ed70ab6` 部署记录、`b920d31e2` AS-A3）。`origin/v2` 未推，仍在 `d9239a65d`。
- 包：`shop-app-v2-b920d31e2-beauty.jar`，149,138,173 字节，sha256 `de6c8684c6e677b4…`，profile 同上。与 `d9239a65d` 包比对只差 AS-A3 改动的文件：三份 i18n、`ErrorCode`、终端收款控制器与服务（含内部类，行号变化）。
- 换包（16:18 台北，T=`20261214T081839Z`）：前一版 `d9239a65d-beauty`，留底 `release-ref.before-b920d31e2-20261214T081839Z`；`run.sh restart`。
- 核对：约 55 秒起好，health 200；标签 `v2-b920d31e2-beauty`、重启 0 次；启动日志无报错；`[inbound] RabbitMQ 已启动：1 条外部订阅`；`store-terminal-payment-recon` 由 `ume-els2` 在 08:20:06Z 刷新。发布锁已删（剩 0 个）。
- 生效：收款尝试应答多 `operatorNo`；建单找不到在职员工号回 `70136`（Pocket `da5d09c9` 已按码提示）。
- 回滚：`release-ref` 恢复为 `d9239a65d-beauty`，`run.sh restart`。

## 执行记录：2026-12-14 门店准入补登记 + 退款失败不改成功（包 `d9239a65d`）

- 依据：用户 12-14 在本会话「推送並換包」。只换包，不改库、不改配置。
- 推送：`origin/main`、`origin/v2` 快进 `4a1bdfdaf..d9239a65d`（含 `450ce8c70` 门店准入补登记、`d9239a65d` 已判 FAILED 的退款收到成功推送不再改成功）。
- 包：`shop-app-v2-d9239a65d-beauty.jar`，149,137,936 字节，sha256 `42456bee9bdb5225…`，profile 同上一包。与 `a352a62cd` 包逐类比对只差 `ShopStoreMemberRoutes`、`StoreTerminalRefundServiceImpl` 两个类。
- 换包（15:22 台北，T=`20261214T072209Z`）：前一版 `a352a62cd-beauty`，留底 `release-ref.before-d9239a65d-20261214T072209Z`；`run.sh restart`。
- 核对：约 60 秒起好，health 200；标签 `v2-d9239a65d-beauty`、重启 0 次；启动日志无报错；`[inbound] RabbitMQ 已启动：1 条外部订阅`，无拓扑声明失败；`store-terminal-payment-recon` 由 `ume-els2` 在 07:27:43Z 刷新。发布锁已删（核对剩 0 个）。
- MQ（只读核对）：`conf/payment-sse.private.properties` 订 `MALL.PAYMENT_SUCCEEDED`、`MALL.PAYMENT_CLOSED`、`MALL.REFUND_SUCCEEDED`、`MERCHANT_COLLECTION.PAYMENT_SUCCEEDED`，由 ai-shop 启动时声明绑定。
- 回滚：`release-ref` 恢复为 `a352a62cd-beauty`，`run.sh restart`。

## 执行记录：2026-12-14 22 号合并上线（第 0–5 步已执行）

- 依据：用户 12-14 在本会话「批准執行 0 到 4」。执行人：本会话。
- **0 推送**：快进 `origin/main`、`origin/v2` `133dc3980..34058ace0`，pre-push 通过。
- 连库：166 `~/v2deploy/q61.sh`。写前核对：MySQL 9.7.4、`read_only=0`、`super_read_only=0`、`server_id=1`、端口 3307。脚本上传到 `166:~/v2deploy/card-auth-20261214/`，sha256 与本地一致（34 `729e3bea…`、35 `f0db2220…`、17 `4f1f7d37…`）。
- **1 脚本 34**（`n_trade_full`，13:24 台北）：跑前 `TOTAL_ROW_VERSIONS=0`、`deleted` 列在、无长事务，表约 57 行。结构留底 `166:~/v2deploy/backup/ord_order-before-34-20261214T052400Z.sql`。执行后 `replaces_order_no varchar(32)` 可空、默认 NULL、`utf8mb4_bin`；`idx_order_replaces` 三列。
- **2 脚本 35**（`n_base`）：结构留底 `n_base-before-35-20261214T052414Z.sql`。跑前核对 6 项为 0，跑后 6 项为 1。
- **3 脚本 17**（`n_base`）：角色留底 `n_base-roles-before-17-20261214T052414Z.txt`。店长 50 → 51，店员 18 不变；功能点 `biz:staff:pwd-reset` 已在。
- **4 换包：暂停，未换**。5a 发现 `.81` 的 `release-ref` 是 `80571c264-full90b-beauty`，不是预期的 `84bd7c278-beauty`。12-13 14:05–14:55（服务器时间）有人先后换上 `84bd7c278-refund89`、`-refund89b`、`80571c264-full90`、`-full90b`，本文档无记录。`80571c264`（`codex/p3-payment-event-trade-tx` 合 v2）是本包 `a352a62cd` 的祖先，但 `-full90b` 包是否带提交以外的改动未核对。按规程停下，等找到当前包的主人。
- 库改动对现跑的包无害：新列可空、有默认值，旧代码不读。
- **现跑包比对（12-14，只读）**：从 .81 下载 `-full90` 与 `-full90b` 两个包，本机按同一组 profile 重建 `80571c264`，逐个类比 CRC（外层与 `BOOT-INF/lib` 内层都比）：
  - `full90` 与 `full90b` 只差 `MerchantOrderServiceImpl`（含 `$Acc`、`$GoodsAcc`）三个类。
  - 两者相对 `80571c264` 多出的类与改动，正好是 `2c88ad0ad`（「从交易流水和发票服务读取门店完整订单」）改的 3 个源文件：`OfflinePaymentMapper`（含 `SaleEvent`）、`MerchantOrderServiceImpl`、`StoreSaleDetail`；`full90b` 就是 `2c88ad0ad` 的最终版。
  - 另有 commerce 两个 jar 的 `module-info.class` 只差编译器版本标记（`21.0.13.1` 对 `21.0.13`），构建机 JDK 不同，不是代码改动。
  - `2c88ad0ad` 是本包 `a352a62cd` 的祖先；`full90b` 的 `MerchantOrderServiceImpl` 三个类与本包逐字节相同。`StoreSaleDetail`、`SaleEvent` 本包是合并后的新版（B5 异常收款显示）。
  - 结论：换成 `a352a62cd` 不会丢掉现跑包里的任何改动。
- **4 换包（已执行）**：用户看过比对结果后说「換包」。14:30（台北，T=`20261214T063034Z`）：包上传后 sha256 `1833f470…6a81` 一致，放入 `releases/`；留底 `release-ref.before-a352a62cd-20261214T063034Z`（内容 `80571c264-full90b-beauty`）；`release-ref` 改为 `a352a62cd-beauty`；配置未改；`run.sh restart`。
  - 核对：55 秒起好，health 200；容器 Up、标签 `v2-a352a62cd-beauty`、重启 0 次；启动日志无 `Unknown column`、`doesn't exist`、新代码报错；`store-terminal-payment-recon` 由 `ume-els2` 在 06:32:03Z 刷新。发布锁**当时没删**（记录写错），12-14 换 `d9239a65d` 前发现 `.claude-a352a62cd-release.lock` 仍在，确认是本次留下的后删除。
  - 补偿任务：第一轮（06:32Z）补发 500 家门店代码、调整 505 个员工编号；第二轮（06:37Z）补发 335 家、调整 261 个。
- **5 巡检（只读）**：5 条全部 0 行。創科门店 `ST2611247EB2YDAA8E` 的门店代码已发（交 Pocket 联调）。
- 既有问题（不是本包引入）：`GET /biz/coupons` 报 `n_base.pmt_coupon doesn't exist`（10500）。优惠券代码在 `80571c264..a352a62cd` 之间没有改动，`n_base` 没有这张表。另行处理。
- **未核对**（需要登录态）：Pocket 新 POST 路径、门店代码登录、D2 重开单、D8 储值授权退款。
- 回滚：`release-ref` 恢复为 `80571c264-full90b-beauty`（留底文件），`run.sh restart`；库改动可留着。

## 待批准：22 号合并上线（刷卡与权限 + 门店代码登录，包 `a352a62cd`，2026-12-14 起草，**未执行**）

取代下面「员工门店代码登录」一节的包 `96015d92e`（作废，不要上传）；那一节的脚本 35、17、巡检 SQL、联调主体照用。

### 包

- 提交 `a352a62cd`（origin/main、origin/v2 现为 `133dc3980`，其后本地 2 个提交：`657f13ba7` 前缀注册表状态列、`a352a62cd` 文档；另有本部署记录提交）。干净工作树 `/Users/neargo2026/work/ai/ai-shop-rel-a352a62cd`。
- 构建：`cd backend && mvn -o -pl shop-app -am package -DskipTests -P beauty-embedded,commerce-embedded,retail-commerce-embedded`。
- 文件：`/Users/neargo2026/work/ai/ai-shop-rel-a352a62cd/backend/shop-app/target/shop-app-v2-a352a62cd-beauty.jar`（149,137,505 字节），sha256 `1833f4708cc11e4491ee1191d8ecbf91da7aaf6c5f26f3b0534419e19ab26a81`。
- 核对：`BOOT-INF/lib` 与 .81 现跑的 `84bd7c278` 包逐个同名；包内 `shop-base` 的 `numbering/prefix-registry.tsv` sha256 前 16 位 `e7f6abb5bc4e44bf`；迁移目录含 V753、V755（生产不跑主库 Flyway，以脚本为准）。
- 测试：未跑全量回归（用户 12-14 定跳过）；各步相关测试见各提交说明。

### 顺序（库脚本都先于换包）

| 序 | 动作 | 库 / 机器 | 内容 |
|---|---|---|---|
| 0 | 推送 | origin/main、origin/v2 | 快进到含本记录的提交 |
| 1 | 脚本 `34-trade-order-replaces.sql` | .61 **n_trade_full** | `ord_order.replaces_order_no` 与索引。审查单已独立审查（有条件通过，条件已补）。先跑脚本头的只读核对 |
| 2 | 脚本 `35-store-login-code.sql` | .61 n_base | 门店代码登录的列与唯一键（见下节） |
| 3 | 脚本 `n-base-four-domains/17-staff-pwd-reset-perm.sql` | .61 n_base | 店长 `biz:staff:pwd-reset` |
| 4 | 换包 | .81 beauty | `REF=a352a62cd`；5a 的 `release-ref` 应为 `84bd7c278-beauty`；配置不加行 |
| 5 | 巡检（只读） | .61 n_base | 下节「首轮补偿后巡检」5 条应为 0 行 |

连库与换包做法同 12-13 执行记录（166 `~/v2deploy/q61.sh`；5a–5d）。新包缺第 1 步的列会在下单、刷卡入账时报 `Unknown column`，所以 1 必须在 4 之前。

### 回滚

先回包到 `84bd7c278-beauty`；库改动可留着（旧包不读新列）。真要回库按各脚本头注释，34 须先确认 `replaces_order_no IS NOT NULL` 为 0 行。

### 批准（用户在本会话里逐项说；转述不算）

- 第 0 步推送；第 1 步脚本 34；第 2、3 步脚本 35、17；第 4 步 .81 换包 `a352a62cd`。第 5 步只读。

## 待批准：员工门店代码登录与门店型帐号（分支 `claude/store-login-code`，2026-12-13 起草，**未执行**）

依据：Pocket 19 号方案 v3（`docs/台湾进件收款发票/04-执行计划/19-员工门店代码登录-详细实现方案-2026-12-13.md`）；[TDD-门店代码登录](../../../docs/technical/TDD-门店代码登录.md)。
下列每一步都**须用户在本会话里逐项批准**才执行；本节只是计划。生产库不建 1002/1003 帐号、不设任何密码：由老板 oscar 登录 Pocket 后自己加（方案 §15.8）。

### 顺序

| 序 | 动作 | 库 / 机器 | 相对新包 | 内容 |
|---|---|---|---|---|
| 1 | 脚本 `35-store-login-code.sql` | .61 **n_base**（单文件，不拆 35a/35b：.81 主库、平台句柄、`sys_sequence` 都在 n_base） | **先于**新包 | `mch_store` 门店代码两列与唯一键；`mch_login_log` 4 列与索引；`mch_device_binding` 设备密钥 3 列；`sys_sequence` 一行；`mch_account` 4 列（门店型、临时密码）；`usr_account.account_origin` |
| 2 | 脚本 `n-base-four-domains/17-staff-pwd-reset-perm.sql` | .61 n_base | 先于新包 | 功能点 `biz:staff:pwd-reset` 与店长预置角色的这个码，可重复执行。（原计划追加到 14 重跑；2026-12-14 按 22 号合并改为新脚本，14 保持 12-13 已执行的原样） |
| 3 | 换包 | .81 beauty | — | `96015d92e-beauty`（现跑 `84bd7c278-beauty`） |
| 4 | 首轮补偿后巡检 | .61 n_base（只读） | 换包后约 1–6 分钟 | 门店代码、员工编号补偿任务：启动后 60 秒首轮，之后每 5 分钟；跑完后下面 5 条巡检 SQL 都应为 0 行 |

**必须先跑脚本再换包**：新包读写 `mch_account.account_kind` 等列，缺列会报错；旧包不读这些列，新列 NOT NULL 都带默认值，旧包插入照常成功。

### 文件与校验

- 脚本 35：`deploy/ume/v2-166-release/35-store-login-code.sql`，sha256 `f0db2220792e29304b20b347cca441d63dbe7f2ef888342ad2b52f179185e6ec`。每段先查 `information_schema`，可重复执行；脚本头有回滚语句。
- 脚本 17：`deploy/ume/n-base-four-domains/17-staff-pwd-reset-perm.sql`，sha256 `4f1f7d37b356bba730a94caa17f2ebbfc2c7ca20e06783529ef49ccbf1261ab0`。脚本 14 不再改动。
- 包：提交 ``96015d92e1391ec07b707d0a1a34c17011f3260c``；干净工作树 `/Users/neargo2026/work/ai/ai-shop-rel-96015d92e`；构建 `mvn -o -pl shop-app -am package -DskipTests -P beauty-embedded,commerce-embedded,retail-commerce-embedded`（与 `84bd7c278` 同一组 profile）；文件 `/Users/neargo2026/work/ai/ai-shop-rel-96015d92e/backend/shop-app/target/shop-app-v2-96015d92e-beauty.jar`（149,093,843 字节），sha256 `7431a59f75471ef3125e0347497474d28e81f7ddaa8292b85a7682fdefd57cd0`。`BOOT-INF/lib` 212 项。
- 先在 `c1d067e98` 打过一个包（sha256 `19f4b848…f6f7`，`ai-shop-rel-c1d067e98`），**作废**，不要上传。
- 测试：只跑了本次相关的测试（U1–U9、I1–I13、BizManagerGrantFlowTest、DeviceStoreSwitchTest、BizEndpointPermTest、BizRoleSingleSourceFlowTest），**未跑全量回归**；pre-push 停在 `check-sql-portability`（基线上同样红，22 个文件，都不是本分支的）。
- 相对 .81 现跑的 `84bd7c278`：中间只有部署记录文档提交（`fff9df3d6..b34eee806`）与本分支提交，不带其它业务改动。

### 1. 脚本 35（.61 n_base）

跑前：`mysqldump --single-transaction --no-data n_base mch_store mch_login_log mch_device_binding mch_account usr_account > n_base-before-35-<时间>.sql`。客户端 `--default-character-set=utf8mb4`，不加 `--force`。
脚本第 0 段「跑前核对」后六项应为 0；第 5 段「跑后核对」六项都应为 1。重跑一次结果不变。

### 2. 脚本 17（.61 n_base）

跑前留底：`SELECT role_code, perm_code FROM mch_role_point WHERE entity_no='*' AND role_code IN ('MANAGER','CLERK') ORDER BY 1,2;`
预期：店长 50 → 51（`+biz:staff:pwd-reset`），店员 18 不变；`sys_function_point` 多一行 `biz:staff:pwd-reset`。

### 3. 换包（.81 beauty）

照上节「第 5 步换包」5a–5d 的做法，把 `REF` 换成 `96015d92e`、sha256 换成上面的值；5a 的 `release-ref` 应为 `84bd7c278-beauty`；**配置不加任何行**（`shop.pos.staff-roster.new-min-version` 已在 12-13 加过）。
补偿任务开关 `shop.store-login.backfill.enabled` 缺省为开，不用配；它用 shedlock 锁 `store-login-backfill`，多实例只有一台在跑。

### 4. 首轮补偿后巡检（.61 n_base，只读，应全部 0 行）

```sql
-- 老板不是 1001
SELECT entity_no, mch_account_no FROM mch_account WHERE is_owner = 1 AND deleted = 0 AND (employee_code IS NULL OR employee_code <> '1001');
-- 非老板占用 1001
SELECT entity_no, mch_account_no FROM mch_account WHERE is_owner = 0 AND employee_code = '1001' AND deleted = 0;
-- 在职员工没有编号
SELECT entity_no, mch_account_no FROM mch_account WHERE is_owner = 0 AND status = 'ACTIVE' AND employee_code IS NULL AND deleted = 0;
-- 门店没有代码 / 代码格式不对
SELECT store_no FROM mch_store WHERE deleted = 0 AND status <> 'CLOSED' AND (login_code IS NULL OR login_code NOT REGEXP '^[0-9]{4}[1-9][0-9]{3}$');
-- 门店型员工是老板，或没有登录身份（v3）
SELECT entity_no, mch_account_no FROM mch_account WHERE account_kind = 'STORE_ONLY' AND deleted = 0 AND (is_owner = 1 OR login_user_no IS NULL);
```

不为 0 时：看 .81 日志 `[employee-code]`、`STORE_LOGIN_CODE_EXHAUSTED`；主体有多个老板行的会记 ERROR 并跳过（数据异常，人工处理）。补偿每轮最多 500 家门店，存量多时等下一轮再查。

oscar 的主体（12-13 只读查询）：

| 主体 | 门店 | 补偿后编号 |
|---|---|---|
| `MUME88600253990002308` 李昱達 | `STUME12517541085359112192` ume早餐店（默认）、`STUME12811472160039108608` ume咖啡廳、`ST2611210W463ZZ12A` Oscar Retail QA 1121 | 已停用员工占着 1001 → 挪到 1002；在职员工补 1003；**新加的门店型员工从 1004 起** |
| `MUME02380159443150569472` 創科系統有限公司 | `ST2611247EB2YDAA8E` Oscar Beauty QA 1124 | 7 个员工都已停用、都没编号；**新加的从 1002 起** |
| `M261208VTG43HB60D` PocketQA1208 | 无门店 | 不能用于联调 |

**联调主体定为「創科」**（用户 12-13 原话「用創科」，经 刷卡联调 会话转达）：主体 `MUME02380159443150569472` 創科系統有限公司，
唯一门店 **Oscar Beauty QA 1124**，门店号 `ST2611247EB2YDAA8E`（默认店、ACTIVE、未删除；行业 SERVICE / SERVICE_SKIN）。12-13 .61 只读查询。
门店代码（8 位）由换包后首轮补偿发放，巡检后用 `SELECT login_code FROM mch_store WHERE store_no='ST2611247EB2YDAA8E';` 查出交给 Pocket；
老板编号 1001，新加的门店型员工从 1002 起（由老板在 Pocket 里自己加，生产库不预建帐号、不设密码）。

### 回滚

先回包（5d，回到 `84bd7c278-beauty`），库改动可以留着（旧包不读新列，新列有默认值）。
真要回库：脚本 35 头注释的回滚语句（`usr_account.account_origin` 先确认 `SELECT COUNT(*) FROM usr_account WHERE account_origin='STAFF'` 为 0，否则那些门店型员工帐号会变成普通 C 端帐号）；脚本 17：头注释的回退语句（`DELETE FROM mch_role_point WHERE entity_no='*' AND role_code='MANAGER' AND perm_code='biz:staff:pwd-reset' AND created_by='SYS:staff_pwd_reset';`）。
已发的门店代码回滚后再上线会重新发；回滚前先确认是否要保留。

### 推送

本分支 `claude/store-login-code` 在 `origin/v2`（`b34eee806`）之上 5 个提交（`c1d067e98` 功能、`0e3368e4b` 与 `91821fc68` 两份出口基线、`96015d92e` 契约字段、本部署记录），未推送。推送是单独一项批准。

### 批准原话（用户在本会话里说，逐项；转述不算）

- 推送：「批准把 claude/store-login-code 推到 origin/v2」
- 第 1、2 步：「批准在 .61 n_base 执行脚本 35 和重跑脚本 14」
- 第 3 步：「批准 .81 换包 96015d92e」
- 第 4 步只读，不需要批准。

## 执行记录：2026-12-13 POS 统一登录与刷卡退款上线（.61 脚本 + .81 换包 `84bd7c278`）

- 依据：用户 12-13 在本会话「批准推送和部署，按顺序执行 1 到 4」。执行人：本会话。脚本 33、34 与建测试帐号（第 5 项）本次未做。
- **1 推送**：`claude/pos-unified-auth` 快进推到 `origin/v2`，`97eb7f09b..af8a7e4d4`，pre-push 通过。
- **2 T0-a 两列**：.61 只读核对 `n_trade_full.ord_price_quote` 缺 `facts_hash`、`request_hash`（0 行），表 0 行。17:01（台北）执行上面「T0-a 两列」的 ALTER；复核 2 行，`char(64)`、可空、`utf8mb4_bin`。表结构留底 `166:~/v2deploy/backup/ord_price_quote-before-t0a-20261213T090108Z.sql`。
- 连库方式：166 上 `~/v2deploy/q61.sh`（`mysql:8.0.36` 客户端容器，读 `~/work/env/db61-admin.env` 的 neargo 帐号，口令只在容器里；`--default-character-set=utf8mb4`，不加 `--force`）。写前核对目标：`@@read_only=0`、`super_read_only=0`、无复制来源、`server_id=1`、端口 3307（容器主机名虽叫 `app-mysql-slave`，就是脚本 31 用过的同一主库）。
- **3 脚本**：上传到 `166:~/v2deploy/pos-auth-20261213/`，sha256 与本地一致（15 `da38a9bf…`、16 `1040c942…`、32 `d2972964…`、14 `bf6895cf…`）。14 号「跑前看一眼」留底 `166:~/v2deploy/backup/n_base-roles-before-14-20261213.txt`（店长 33、店员 16 个码）。按 15（n_base）→ 16（n_base）→ 32（n_trade_full）→ 14（n_base）逐份执行，无报错。
  - 15：`n_base.mch_manager_grant` 已建，0 行。16：`mch_pos_staff_pin` 有 `offline_hash varchar(64)`、`offline_salt varchar(32)`、`offline_iterations int`。
  - 32：`n_trade_full.ord_terminal_refund` 31 列，唯一索引 PRIMARY、`uk_otr_attempt`、`uk_otr_idem`、`uk_otr_refund`。
  - 14：店长 33 → 50（+15 个收退款与 `pos:*`、`pos:offline:large`、`biz:report:export`），店员 16 → 18（+3、去 `biz:stock`）；`pos:*` 功能点 13 个。重跑一次数字不变。
- **4 换包**：
  - 5a 发现 `release-ref` 是 `56b6da7e0-beauty`，不是本记录预期的 `9f14db05a-beauty`：12-11 09:49Z 换上 `9f14db05a`，10:08Z 又被换成 `56b6da7e0`（换的人不明，此前无记录；该提交本机与 origin 都没有）。处理：在本机重新构建 `9f14db05a`（`release/p3-terminal-81-20261211b`，同一组 profile），与 .81 上的 `56b6da7e0` 包逐个比对：8568 个类与应用资源内容全部相同，`BOOT-INF/lib` 212 项同名。结论：`56b6da7e0` 就是 `9f14db05a` 的代码，换成 `84bd7c278` 不会丢掉未知热修，照计划继续。
  - 17:11（台北，T=`20261213T091116Z`）：新包 sha256 `ad536b30…a419c`（上传后一致）放入 `releases/`；留底 `release-ref.before-84bd7c278-20261213T091116Z`（内容 `56b6da7e0-beauty`）与 `conf/payment-sse.private.properties.before-84bd7c278-20261213T091116Z`；配置加 `shop.pos.staff-roster.new-min-version=2.1.0`（计数 1）；`release-ref` 改为 `84bd7c278-beauty`；`run.sh restart`。
  - 核对：约 60 秒 health 200；容器 Up，标签 `v2-84bd7c278-beauty`，重启 0 次；启动日志唯一 ERROR 是既有的 `ship-track` 未配密钥（核对命令本来就排除它），无 `Unknown column`、`doesn't exist`，无终端收款 / 退款相关报错；`n_base.shedlock` 的 `store-terminal-payment-recon` 由 `ume-els2`（即 .81）在 09:12:48Z 刷新。发布锁已删。
  - **未核对**（需要登录态，等测试帐号）：名册新旧形状、零售结账报价、`/biz/context` 新字段、`verify-password`、near-pay 测试商户退款到 PREPARED、运营端成员详情。
- 回滚：5d 的 `T` 用 `20261213T091116Z`，回到 `56b6da7e0-beauty`（等同 `9f14db05a`）；库改动可留着（旧包不读）。T0-a 两列回滚见上。

## 待批准：POS 统一登录与刷卡退款上线（分支 `claude/pos-unified-auth`，2026-12-13 起草，**已于 12-13 执行 1–4，见上方执行记录**）

TDD-POS统一登录与角色权限 S-1～S-9（接口见该 TDD §3）。下列每一步都**须用户在本会话里逐项批准**才执行；本节只是计划，执行后在下方补执行记录。
每个 SQL：执行前 `mysqldump --single-transaction` 备份涉及的表；客户端一律 `mysql --default-character-set=utf8mb4`（12-05 V737 乱码的教训）；看脚本尾的核对结果。

### 顺序

| 序 | 脚本 | 库（.61） | 相对新包 | 内容 | 为什么在这个位置 |
|---|---|---|---|---|---|
| 1 | `n-base-four-domains/15-mch-manager-grant.sql` | n_base | **先于**新包 | 新表 `mch_manager_grant` | 新包的 `/biz/auth/manager-grants` 写它；没有表这两个端点报错 |
| 2 | `n-base-four-domains/16-pos-staff-pin-offline.sql` | n_base | **先于**新包 | `mch_pos_staff_pin` 加 `offline_hash/salt/iterations` | 新包设 PIN 时写这三列，读名册时查它们 |
| 3 | `32-trade-terminal-refund.sql` | n_trade_full | **先于**新包 | 新表 `ord_terminal_refund`（表结构另须批准，审查单-交易库-ord_terminal_refund-2026-12-13.md） | 新包的退款申请与补偿任务读写它；收款补偿任务（`StoreTerminalPaymentReconcileJob`，默认开）每 30 秒一轮，也回查退款；没有表这一轮就报错 |
| 4 | `n-base-four-domains/14-pos-unified-auth-perms.sql` | n_base | 先后均可，**建议紧接新包之前** | 13 个 `pos:*` 功能点（含 `pos:offline:large`）；店长加收退款、流水、现金实收、全部 `pos:*`、导出经营报表 `biz:report:export`；店员加现金实收、刷卡收款、交自己的班，**去 `biz:stock`** | 判权实时读库，旧包不认识 `pos:*` 也无害；但店员一跑完就不能改库存，所以与换包同一窗口做，并先告知商户 |
| 5 | 换包（.81 beauty，166 运营端随 ops-web） | — | — | ai-shop 新包 | 1–3 之后 |
| 6 | `33-ops-drop-terminal-staff-manage.sql` | n_base | **晚于**新包 | 删运营端 `pay:terminal-staff:manage` 功能点与所有授权（先留底） | 旧运营端还有「终端登录密码」区块在用这个码；新 ops-web 上线后才删 |

前置：near-pay 须已上 `refunds/prepare` 与 `refunds/query`（near-pay 分支 `claude/terminal-staff-no`，N-3 `5f73d944`、N-4 `8879ab95`）。
没有它们，退款申请停在 UNKNOWN，30 分钟后按查无记为 `PREPARE_ABANDONED`，不会扣款。

### 回滚

先回包（`release-ref` 指回上一版，`sudo run.sh restart`），再按倒序回库：

| 脚本 | 回滚 | 前提 |
|---|---|---|
| 33 | 把第 0 步留底的 `sys_function_point`、`sys_role_point` 行原样 INSERT 回去（留底结果贴进执行记录） | 只在回到旧运营端时需要 |
| 14 | 脚本头注释：`DELETE FROM mch_role_point WHERE entity_no='*' AND created_by='SYS:pos_unified_auth'`，再补回店员 `biz:stock`；功能点留着无害 | 随时可回 |
| 32 | `DROP TABLE ord_terminal_refund` | 新包已撤下且表里没有业务数据；有数据则留表不删 |
| 16 | `ALTER TABLE mch_pos_staff_pin DROP COLUMN offline_iterations, DROP COLUMN offline_salt, DROP COLUMN offline_hash` | 新包已撤下；不回也无害（旧包不读这三列） |
| 15 | `DROP TABLE IF EXISTS mch_manager_grant` | 新包已撤下；不回也无害 |

### 第 5 步「换包」的具体操作（.81 beauty，只写文档，未执行）

**包**（2026-12-13 已在本机打好，未上传）：

- 提交：`84bd7c278`（完整 `84bd7c2789c28330dcaeeeb340cca405239495bc`）= origin/v2 `97eb7f09b` + 打包前 pre-push 抓到的 4 项修复（`118ef3047`：终端退款 70085 / 70086 提示补参数，其余三项是契约声明与守卫口径）+ 本部署记录两份文档提交 + 店长预置补 `biz:report:export`（`84bd7c278`，V752；生产侧在 14 号脚本里）。本地分支 `claude/pos-unified-auth`，**未推送**；干净工作树 `/Users/neargo2026/work/ai/ai-shop-rel-84bd7c278`（detached，`git status` 为空）。
- 构建：`cd backend && mvn -o -pl shop-app -am package -DskipTests -P beauty-embedded,commerce-embedded,retail-commerce-embedded`（与 `77ae3940d`、`9f14db05a` 同一组 profile，无餐饮）。
- 文件：`/Users/neargo2026/work/ai/ai-shop-rel-84bd7c278/backend/shop-app/target/shop-app-v2-84bd7c278-beauty.jar`（149,025,309 字节，是同目录 `shop-app-0.1.0-SNAPSHOT.jar` 的副本），sha256 `ad536b30ef1a59da1fde6c38c01931b5e9b56beb78fb8da47a1612eb38ea419c`。
- 核对：包内 `build-info` 的 `gitSha` 是 `unknown`（构建不写提交号），提交以干净工作树为准；包内的 `StoreTerminalRefundServiceImpl` 已带修复，`BizStoreSyncController` 有本分支名册兼容，`BizPerms` 店长预置含 `biz:report:export`，迁移目录含 `V752`（生产不跑主库 Flyway，以 14 号脚本为准）；`BOOT-INF/lib` 与 `118ef3047` 包逐个同名，`BOOT-INF/lib` 212 项与 .81 `12dbfea42` 包（sha256 前缀 `641f30c86eafd047`，本机 `ai-shop-p3rel` 留存）逐个同名同版本。
- 先前在 `97eb7f09b`（sha256 `9692f586…8d95bc`，`ai-shop-rel-97eb7f09b`）与 `118ef3047`（sha256 `415fed07…c525111b`，`ai-shop-rel-118ef3047`）打的包都作废，不要上传。
- pre-push（全量，HEAD = `8783dcc51`，即本包提交加一份文档）：后端编译通过，全量 4220 跑 19 红；生成物闸门 24 项、`packages/shared` 守卫 27 项、b-app 类型检查 3 个错（print-templates）；以上全部在分支起点 `0861e05af` 上同样红，逐项比过，是既有欠账。两端单测全过。`84bd7c278` 在此之后只多了文档与店长 `biz:report:export`（V752、14 号脚本），未重跑全量 pre-push，跑了角色权限相关测试：BizPermsTest、BizRoleSeedTest、BizRoleSingleSourceFlowTest、BizRoleForbiddenFlowTest、OpsPermConfigFlowTest 全过；MerchantRoleFlowTest 可勾选清单一项、FunctionPointPermAlignmentTest 一项是既有红。
- `shop.pos.staff-roster.new-min-version` 不在包内任何配置文件里，代码里缺省为空（`@Value("${shop.pos.staff-roster.new-min-version:}")`），只由 .81 的配置决定。

**⚠️ 这个包基于 v2 HEAD，比 .81 现跑的 `9f14db05a` 多带了交易 T0-a `21745028e`**（`77ae3940d`、`9f14db05a` 当初特意不带它）。处理见下面「T0-a 两列」，**定下来之前不要换这个包**。

其余多出来的提交：`29de74ae8`（权限码，对应脚本 31，12-11 已执行）、`9b02f14f3`（只改 ops-web）、美业 `efec83491`、`0b0a67654`（.81 已经以 cherry-pick 形式在跑）、一串只改文档或测试闸门的提交，不需要额外的库改动。

**T0-a 两列（`n_trade_full.ord_price_quote`；是否执行由用户在本会话定）**

- 为什么要：T0-a 写报价时写 `facts_hash`、`request_hash`。.81 的交易句柄指 .61 `n_trade_full`，没有这两列时，经报价引擎的报价（零售结账、柜台、美业 BM04）一律报「列不存在」。
- 脚本位置：`deploy/ume/t0-price-quote-hash/README.md`（T0-a 会话写的，SQL 在正文里，没有单独的 `.sql` 文件）；依据 [TDD-T0报价接主干开单](../../../docs/technical/TDD-T0报价接主干开单.md) §2.2。本文档至今没有它的执行记录。
- 主库迁移 `V746__price_quote_design_status.sql` **不用管**：生产不跑主库 Flyway（`application.yml` 已删主库迁移配置），`n_trade_full` 的 `status` 是设计结构的 `varchar(10)`，没有旧的 CHECK。

只读核对（.61，任何人可先跑，不改库）：

```sql
-- 1) 两列在不在：2 行 = 已补，可以直接换包；0 行 = 要先补列
SELECT column_name, column_type, is_nullable FROM information_schema.columns
 WHERE table_schema='n_trade_full' AND table_name='ord_price_quote' AND column_name IN ('facts_hash','request_hash');
-- 2) 表大小（估算 ALTER 时长）与旧包留下、还没过期的报价（见下面「换包瞬间」）
SELECT COUNT(*) total, SUM(status='READY' AND expires_at > UTC_TIMESTAMP()) live_ready FROM n_trade_full.ord_price_quote;
```

补列（只在第 1 条为 0 行时；须用户批准；root 经 `mysqlw`，`--default-character-set=utf8mb4`，不加 `--force`）：

```sql
-- 备份：mysqldump --single-transaction --no-data n_trade_full ord_price_quote > ord_price_quote-before-t0a-<时间>.sql
ALTER TABLE n_trade_full.ord_price_quote
  ADD COLUMN facts_hash char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '计价输入事实摘要：复核报价时与重算结果比对' AFTER confirmed_by,
  ADD COLUMN request_hash char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '报价请求（来源 + 意图）摘要：复核报价时与重算结果比对' AFTER facts_hash;
-- 执行后再跑一遍上面第 1 条，应为 2 行
```

- 只加可空列，不改数据；旧包不读这两列，所以**可以在换包前任何时候执行**，先补列再换包。
- 回滚：`ALTER TABLE n_trade_full.ord_price_quote DROP COLUMN request_hash, DROP COLUMN facts_hash;`，前提是新包已撤下。
- 换包瞬间：新包只消费状态为 `ACTIVE` 的报价，旧包写的是 `READY`。换包时还没过期的旧报价（上面第 2 条的 `live_ready`）在新包里用不了，顾客或店员重新报价即可；报价本来就短时有效，不需要改数据。

**5a. 换包前核对（只读）**

```bash
ssh -F ~/work/env/ume/ssh.config -o HostName=192.168.3.81 ume-db61
B=/data0/app/ai-shop-v2-beauty
cat $B/release-ref                            # 应为 9f14db05a-beauty；不是就停，先找当前包的主人
ls -la $B/.claude-*-release.lock 2>/dev/null  # 有别人的锁就停
grep -c "^shop.pos.staff-roster.new-min-version=" $B/conf/payment-sse.private.properties   # 预期 0
```

```sql
-- .61，只读：T0-a 两列（应为 2 行，见上「T0-a 两列」）；第 1–3 步脚本已执行（三条都应有结果）
SELECT column_name FROM information_schema.columns WHERE table_schema='n_trade_full' AND table_name='ord_price_quote' AND column_name IN ('facts_hash','request_hash');
SELECT table_name FROM information_schema.tables WHERE (table_schema,table_name) IN (('n_base','mch_manager_grant'),('n_trade_full','ord_terminal_refund'));
SELECT column_name FROM information_schema.columns WHERE table_schema='n_base' AND table_name='mch_pos_staff_pin' AND column_name='offline_hash';
```

**5b. 换包**

```bash
# 本机 → .81（经 /tmp 再 sudo 放入）
scp -F ~/work/env/ume/ssh.config -o HostName=192.168.3.81 /Users/neargo2026/work/ai/ai-shop-rel-84bd7c278/backend/shop-app/target/shop-app-v2-84bd7c278-beauty.jar ume-db61:/tmp/shop-app-v2-84bd7c278-beauty.jar
```

```bash
# .81
REF=84bd7c278; T=$(date -u +%Y%m%dT%H%M%SZ); B=/data0/app/ai-shop-v2-beauty
sudo touch $B/.claude-$REF-release.lock
sha256sum /tmp/shop-app-v2-$REF-beauty.jar            # 应为 ad536b30ef1a59da1fde6c38c01931b5e9b56beb78fb8da47a1612eb38ea419c
sudo install -o 65534 -g 65534 -m 0644 /tmp/shop-app-v2-$REF-beauty.jar $B/releases/
sudo cp -p $B/release-ref $B/release-ref.before-$REF-$T
sudo cp -p $B/conf/payment-sse.private.properties $B/conf/payment-sse.private.properties.before-$REF-$T
# 配置只加这一行：名册新形状只发给 Pocket 2.1.0 及以上（低于它或不带版本头的拿 v2 旧形状）
echo 'shop.pos.staff-roster.new-min-version=2.1.0' | sudo tee -a $B/conf/payment-sse.private.properties >/dev/null
sudo grep -c "^shop.pos.staff-roster.new-min-version=2.1.0$" $B/conf/payment-sse.private.properties   # 应为 1
# release-ref：服务器 run.sh 的包名是 shop-app-v2-<release-ref>.jar，所以写带 -beauty 的全名
echo $REF-beauty | sudo tee $B/release-ref
sudo $B/run.sh restart
```

`run.sh` 不改。这份配置文件经 `SPRING_CONFIG_ADDITIONAL_LOCATION` 挂进容器（`run.sh` 里已有），加的这一行不是密钥，属主与权限沿用原文件。

**5c. 换包后核对**

```bash
docker ps --filter name=ai-shop-v2-beauty --format '{{.Names}} {{.Status}}'   # Up，重启 0 次
docker inspect -f '{{index .Config.Labels "ai-shop.release"}}' ai-shop-v2-beauty   # v2-84bd7c278-beauty
curl -s -o /dev/null -w '%{http_code}\n' http://192.168.3.81:18190/actuator/health   # 200（约 1 分钟起好）
sudo $B/run.sh logs 300 | grep -E "ERROR|Unknown column|doesn't exist" | grep -v ship-track   # 预期空
sudo rm $B/.claude-$REF-release.lock
```

再按下面「换包后核对」逐条过，外加：

- 名册：带 `X-App-Version: 2.1.0` 拿新形状（PIN 关着 `staff` 为空）；不带版本头或带 `2.0.x` 拿旧形状（全店成员，`staffNo` 是工号）。
- 报价：任一门店走一次零售结账报价，不报列不存在（T0-a）。
- 补偿任务：`n_base.shedlock` 里 `store-terminal-payment-recon` 的 `locked_at` 在 30 秒内刷新，日志无 `ord_terminal_refund` 报错。

**5d. 回滚（只回包与这一行配置；库按上面「回滚」表另行处理）**

```bash
B=/data0/app/ai-shop-v2-beauty; T=<换包时的时间戳>
sudo cp -p $B/release-ref.before-84bd7c278-$T $B/release-ref
sudo cp -p $B/conf/payment-sse.private.properties.before-84bd7c278-$T $B/conf/payment-sse.private.properties
sudo $B/run.sh restart
```

回到 `9f14db05a-beauty`。旧包不读新表、新列和名册阈值，第 1–3 步的库改动可以留着不回。新包已发出的店长授权单、终端退款单留在表里，旧包不处理；如有 PREPARED 的退款单，先请 NearPay 确认没有在终端上执行，再回包。

### 换包后核对

- `/biz/context` 带 `staffNo`、`pinEnabled`；店员改库存回 70006。
- `POST /biz/auth/verify-password` 对一次、错一次（10456）。
- near-pay 测试商户上发一笔退款申请，走到 PREPARED。
- 运营端成员详情里已没有「终端登录密码」区块。

### 并存期：新包 + 旧版 Pocket（只读确认，2026-12-13，对照 origin/v2 与 Pocket 正式包 `f756058e`）

| 旧版用到的 | 新包下 | 位置 |
|---|---|---|
| 员工号或工号登录（`POST /biz/auth/identities` `EMPLOYEE_PASSWORD` / `PASSWORD` / OTP，`/identities/enter`） | 可用，未改 | `BizIdentityController#list`；`LoginIdentityServiceImpl` 只新增 `verifyPassword`；`AuthServiceImpl` 未改 |
| 旧的 PIN 锁屏（`POST /biz/auth/pos-pin/verify`） | 可用，未改：开关关着时 v2 本来就回 DISABLED | `PosStaffPinServiceImpl#verify` |
| 刷卡收款建单（不带 `operatorNo`） | 可用：请求体本来就不收操作人，新包按会话取员工号带给 near-pay；权限码仍是 v2 的 `mch:pay:collect` | `BizStoreOrderTerminalPaymentController#scope` |
| 旧的退款路径（`POST /biz/payment/refund`、`/biz/payment/offline-records/{no}/refund`、`/offline-record/refund`） | 可用，控制器未改；`mch:pay:refund` 只是多给了店长 | `BizPaymentController`、`BizOfflineRecordController` |
| 员工名册 `GET /biz/store/staff-roster` | **已按版本兼容** | `BizStoreSyncController#staffRoster`、`StoreStaffRoster#legacyRoster` |

名册按 `X-App-Version` 区分（版本识别同 `ClientVersionGateFilter`，`AppVersions`）：

- 版本 ≥ 配置 `shop.pos.staff-roster.new-min-version`：新形状（06 号契约 §6.12）：PIN 关着 `staff` 为空；`staffNo` = `mch_account_no`、工号在 `employeeCode`；绑本店设备才带离线 PIN 资料；ETag。
- 低于它、没带版本头、或这项没配（默认空）：v2 的旧形状 `{rosterVersion, issuedAt, staff}`：不论 PIN 开关都列全店成员，`staffNo` 是工号，不带 `employeeCode` 与任何离线 PIN 资料，不带 ETag。
- 阈值由 Pocket 出正式包时定，写进 .81 的配置后才会给新版发新形状；不配等于所有 Pocket 都拿旧形状（新版 Pocket 拿不到离线 PIN 资料）。
- **新版 Pocket 普及后去掉这段兼容**：删 `StoreStaffRoster#legacyRoster`、`BizStoreSyncController#newRosterClient` 与这项配置，测试 `StoreSyncFlowTest#old_or_unversioned_pocket_gets_the_v2_roster_whatever_the_pin_switch` 一并删。

另有两处行为变化，不算接口不兼容：`PUT /biz/auth/pos-pin` 在开关关着时由「回 DISABLED」改为照常保存（S-3b）；脚本 14 执行后店员改库存回 70006，这与 Pocket 版本无关。

### 交接必写的风险

名册给绑在本店的设备下发 4 位 PIN 的 PBKDF2 哈希，拿到名册的设备可离线穷举（约数小时级）。缓解与依据见 TDD S-5 细则；PIN 默认关，由商户在主体上打开。

## 执行记录：2026-12-14 .81 换包 `bd668a69d-beauty`（钱包代码在包内、未开放）

- 依据：刷卡联调转告 NearPay main `bfe1db70` 已上 166；用户 12-14 在本会话「批准推送並換包」。执行人：本会话。
- 推送：`origin/main`、`origin/v2` 快进 `bd668a69d..f25fa3629`（只多执行记录）。
- 包：本机按 `bd668a69d` 打（profile beauty-embedded、commerce-embedded、retail-commerce-embedded），sha256 `52890fd0…`，上传后一致。
  与现跑 `b920d31e2-beauty` 逐类比对：条目数相同，只差 33 个类，全属钱包扫码付、MQ 路由键补齐、27 号注释对齐三批。
- 换包（21:34 台北）：先上锁 `.claude-bd668a69d-release.lock`，核对 `release-ref` 为 `b920d31e2-beauty`；留 `release-ref.before-bd668a69d-20261214T133422Z`；`run.sh restart`。
- 结果：约 58 秒起好，health 200，重启 0 次；`[inbound] RabbitMQ 已启动：1 条外部订阅`，无声明报错；ERROR 只有原有的 ship-track 密钥未配。锁已解。
- MQ：`conf/payment-sse.private.properties` 本就订 4 个键（`MALL.PAYMENT_SUCCEEDED`、`MALL.PAYMENT_CLOSED`、`MALL.REFUND_SUCCEEDED`、`MERCHANT_COLLECTION.PAYMENT_SUCCEEDED`），所以没有「补上」日志；
  `neargo` 账号进不了 broker 管理接口，broker 上的绑定照旧请 NearPay 在 .200 核对。
- 建单冒烟（Oscar Retail QA 1121 建单再撤）：用户已批准，**仍未做成**。pocket-card 的模拟器装的是 Pocket 2.1.4 正式包，刷卡只在 N5 硬件上开，到不了「待刷卡」；
  .61 核对这家店最后一笔仍是 id 11（共 11 笔），没有新建尝试。要做须改用 N5 真机，或换 debug 测试台包（要卸载重装、重新登录），待用户定。
- 换包后 1 小时日志：重启 0 次；新 ERROR 只有 21 条 `/biz/coupons` 的 `n_base.pmt_coupon` 缺表（原有问题，Pocket L1 回归触发），与本包无关。
- 回退：`B=/data0/app/ai-shop-v2-beauty; sudo cp -p $B/release-ref.before-bd668a69d-20261214T133422Z $B/release-ref && sudo $B/run.sh restart`（库改动 36 / 37 对旧包无害，不用回退）。

## 执行记录：2026-12-14 .61 脚本 36（钱包付款方式列）与 37（状态注释）

- 依据：用户 12-14 在本会话「批准執行 36、37」。执行人：本会话。只动 .61 `n_trade_full`，未换包。
- 连库：166 `~/v2deploy/q61.sh`。写前核对：MySQL 9.7.4、`read_only=0`、`super_read_only=0`、`server_id=1`、端口 3307；无 5 秒以上的事务；
  `TOTAL_ROW_VERSIONS` ord_order 1、ord_terminal_payment 1、其余 0；`payment_method` 不在，`product_code` 与 36 号预期一致；`ord_terminal_payment` 27 行。
  脚本上传到 `166:~/v2deploy/wallet-doc27-20261214/`，sha256 与本地一致（36 `603a34f1…`、37 `dafd6921…`）。
- 结构留底：`166:~/v2deploy/backup/n_trade_full-before-36-37-20261214T131523Z.txt`（5 张表的 SHOW CREATE TABLE）。
- **脚本 36**（21:15 台北）：`payment_method varchar(16)` 可空、默认 NULL，紧跟 `pay_channel`；`product_code` 注释已更新；27 行里 product_code 与 payment_method 都是空。
- **脚本 37**（21:15 台北）：第 0 步 6 列 `matches` 全为 1、`all_six_match=1`；6 条全部执行，复核定义不变、注释已更新。
- 旁注：`ord_terminal_payment.pay_channel` 等旧注释在 .61 上本来就是乱码（建表时客户端字符集不对，执行前即如此），这次没动。
- 执行后 .81（仍跑 `b920d31e2-beauty`）health 200，近期日志无 Unknown column / SQL 语法错。
- 回退：36 见脚本头（先撤含钱包的包，再 `DROP COLUMN payment_method`）；37 不需要。

## 执行记录：2026-12-15 .61 `n_service` V9 与 .81 换包 `88477b92f-beauty`（发票设置 S1–S14 + 号段巡检修复）

- 依据：用户 12-15 在本会话「部署 v2 到 .81」，并选「只上发票」。执行人：本会话。Pocket 侧的同一份记录在 Pocket 仓库 `docs/台湾进件收款发票/05-上线与运维/03-部署与执行记录.md`（D1）。
- **为什么不是 `origin/v2`**：`origin/v2` 已合入门店商城移植（`e801f2456`），它的审查单未批、.61 也缺它要的表。所以包按 `82509bb84`（发票设置 S1–S14 合入 v2 的提交）再 cherry-pick 号段巡检修复 `8524a7189` 打，得 `88477b92f`，在本地分支 `claude/rel-81-invoice`，**未推送**。.81 现在跑的不是 `origin/v2` 上的任何一个提交，下次部署前要定版本线（Pocket 任务 IA14）。
- 包：profile beauty-embedded、commerce-embedded、retail-commerce-embedded，sha256 `09b65153…7e32`，上传后一致。与现跑 `bd668a69d-beauty`（`52890fd0…`）比对：lib 211 个同名；shop-app 自身的类相同；invoice 包里两个告警键 upsert 已是 `@Insert`，带 V22。
- **.61 `n_service` V9**（09:51 台北）：`backend/invoice/invoice-domain/src/test/resources/db/n_service/V9__ivc_settings_s6_s9.sql`，sha256 `6c87f24b…`。连库 `.61:~/deploy/v2-166-release-91ce0a3a6/mysqlw`。写前：`read_only=0`、无长事务；脚本头的跨门店重复查询 0 行（`ivc_channel_request` 是空表）。结构留底 `.61:~/deploy/backup/n_service-before-v9-20261215T015152Z.txt`。执行退出 0，复核两列、检查约束、唯一键 `(tenant_no, entity_no, channel_code, open_slot)` 都在。
  - 与脚本头「先换包再执行」相反，这次先执行 V9：新包的实体带 `no_buyer_action`、`donate_code`，先换包会有一段读门店设定报列不存在；旧包不读这两列。
- **换包**（09:52 台北）：先上锁，核对 `release-ref` 为 `bd668a69d-beauty`，改为 `88477b92f-beauty`；留 `release-ref.before-88477b92f-20261215T015242Z`；`run.sh restart`。
- 结果：约 55 秒起好，health 200，重启 0 次，无新 ERROR；`INVOICE_LOCAL_WORKER_STARTED`（3 个任务）。锁已解。
- 号段巡检：10:05:20 台北第一轮成功（`alerts=1 fetched=0 blank=0`），测试门店告警键写入 `11512:EMPTY`。修复前约 12-08 起每轮在 `DataPermissionInterceptor` 抛 `UnsupportedOperationException`。
- 没做：旧版 Pocket（测试包 `429fd27e`）连新包的回归（Pocket 任务 IT10，会开真实发票，待批准）；运营端 O1 在 ops-web，这次没部署（Pocket 任务 D1b）。
- 回退：`B=/data0/app/ai-shop-v2-beauty; sudo cp -p $B/release-ref.before-88477b92f-20261215T015242Z $B/release-ref && sudo $B/run.sh restart`。V9 不用回退：旧包不读新列；唯一键改成按主体后，旧包只在同主体两家店同时提同一厂商的代办时会撞键（现在表是空的）。

## 订单改造与商家登录一起上线（2026-12-15 起草，**.61 已于 12-16 执行，不要重跑**）

合并后的顺序、只读核对、回滚和待定事项见 [上线清单](../../../docs/technical/上线清单-订单改造与商家登录-2026-12-15.md)；核对 SQL 是 `precheck-order-login.sql`。下面各节是各脚本自己的说明，先后以上线清单为准，38 不跑。

## 订单改造第 3 波后半 K3 零售单店不建合并支付单（分支 `claude/order-wave3b`，2026-12-15 起草，**.61 已于 12-16 执行，不要重跑**）

Pocket 仓 `docs/订单开发任务-2026-12-15.md` 的 K3；设计 `docs/technical/TDD-订单改造第3波后半-零售单店不建合并支付单.md`。在本机 MySQL 9.7 上用 origin/v2 的测试库结构验过：回填只动「合并支付单下只有这一张门店订单」的行、不改 `updated_at`；本地单号重复时不建唯一键并打印组数；连跑两遍第二遍全部 skipped。须用户在本会话里批准才执行。**要 42 已执行**。

| 序 | 脚本 | 库（.61） | 相对新包 | 内容 |
|---|---|---|---|---|
| 1 | `45-trade-store-order-operation.sql` | n_trade_full | **含 K3 的新包之前**（旧包不读这些列，先跑无妨） | 门店订单加 `operation_no` 并从唯一对应的合并支付单回填；加唯一键 `uk_store_client_no (tenant_no, store_no, client_order_no)`、索引 I4 `idx_store_operation`；终端收款 / 退款尝试与门店订单的 `pay_group_no` 改可空（已可空的跳过）；`ALGORITHM=INSTANT` / `INPLACE, LOCK=NONE` |

新包上线后：零售新单 `pay_group_no` 为空，对外单号就是门店订单号（`OS…`）；旧单仍按合并支付单号（`OD…`）查得到。走旧链 Flyway 的环境（.81）由 `V758__store_order_operation_no.sql` 做同样的事。

## 订单改造第 2 波 D2、D3、D4（分支 `claude/order-wave2`，2026-12-15 起草，**.61 已于 12-16 执行，不要重跑**；`40`、`42` 未单独核对）

Pocket 仓 `docs/订单开发任务-2026-12-15.md` 的 D2–D4；设计 `docs/technical/TDD-订单改造D2-门店订单加列与双写.md`。三份都在本机 MySQL 9.7 上各跑两遍验过（结构与新设计 DDL 逐表相同；2 万行下 `EXPLAIN` 都走新索引、没有 filesort）。须用户在本会话里逐份批准才执行。**都要 39 已执行**。

| 序 | 脚本 | 库（.61） | 相对新包 | 内容 |
|---|---|---|---|---|
| 1 | `42-trade-store-order-projection.sql` | n_trade_full | **新包之前** | 门店订单加 19 列（渠道、付款状态、履约状态、从合并支付单抄的付款字段）；回填 `caller` POS→RETAIL、渠道、结帐时间、被替代单号、收款纪录的门店订单号，再整表刷新一次；不改 `updated_at`；加列逐列判断、可重复执行；`ALGORITHM=INSTANT` |
| 2 | `43-trade-order-status-widen.sql` | n_trade_full | **新包之前**（新包写长名，10 放不下） | 两张表 `status` 放宽到 `varchar(24)`（两列当前定义都对得上才改；`ALGORITHM=INPLACE, LOCK=NONE` 只改元数据），再把旧行的短写 `TO_*` 改成长名（不动 `updated_at`；旧包正在条件写的那一笔会冲突一次，放停写窗口或低峰） |
| 3 | `44-trade-order-page-indexes.sql` | n_trade_full；再对存放 `payment_collection_receipt`、`fnb_settlement_item` 的库各跑一遍 | 42 之后；与换包无关 | I1–I3、I5、I6、I7、I11；本库没有的表、已有的索引都跳过；`ALGORITHM=INPLACE, LOCK=NONE` |

待确认：旧索引 `ord_store_order.idx_sub_order_store (store_no, status)`、`idx_entity_status (entity_no, status)` 订单页不再用，删之前要确认报表不用。新包上线后，旧包期间写进来的 `caller='POS'` 再跑一次 42 即改掉（其余步骤会跳过）。

## 订单改造第 1 波 Q5、D6（分支 `claude/order-wave1`，2026-12-15 起草，**.61 已于 12-16 执行，不要重跑**；`40`、`42` 未单独核对）

Pocket 仓 `docs/订单开发任务-2026-12-15.md` 的 Q5、D6。两份都在本机 MySQL 9.7 上各跑两遍验过。须用户在本会话里逐份批准才执行。

| 序 | 脚本 | 库（.61） | 相对新包 | 内容 |
|---|---|---|---|---|
| 1 | `40-trade-order-kind-comments.sql` | n_trade_full | **39 之后**；与换包无关 | 门店订单、合并支付单的 `admission_kind`、`customer_kind`、`status` 只改 `COMMENT`，按代码实际写入的值；6 列逐列比对，不符就全部跳过；`ALGORITHM=INSTANT` |
| 2 | `41-trade-missing-order-tables.sql` | n_trade_full | 无要求 | 补建美业、餐饮建单在用的 9 张表（`ord_create_intent`、`ord_industry_order_source`、`ord_checkout_*` 5 张、`ord_manual_service_admission` 及 `_action`）；`IF NOT EXISTS`，已有的表跳过 |
| 回退 | `41-trade-missing-order-tables-rollback.sql` | n_trade_full | — | 只删空表，非空的打印 skipped |

## 订单改名 D1a（分支 `claude/order-d1a-rename`，2026-12-15 起草，**.61 已于 12-16 执行，不要重跑**）

`ord_sub_order` → `ord_store_order`、`ord_order` → `ord_pay_group`，单号列与带旧称呼的索引一起改名；设计 `docs/technical/TDD-订单改名D1a-表与列.md`。须用户在本会话里批准才执行。**改名后旧包读不到表，必须在停写窗口里：先执行脚本，再换含 D1a 的新包**；回退先回旧包，再跑回退脚本。

| 序 | 脚本 | 库（.61） | 相对新包 | 内容 |
|---|---|---|---|---|
| 1 | `39-trade-order-store-rename.sql` | n_trade_full | **紧接着**换新包（停写窗口内） | 改表名、列名、索引名；`ord_terminal_payment.active_key` 依赖旧列，先删 `uk_otp_active` 与该生成列，改名后加回。可重复执行；本机 MySQL 9.7 上验证过 |
| 回退 | `39-trade-order-store-rename-rollback.sql` | n_trade_full | 先回旧包 | 全部改回 |

## 待批准：餐饮单补行业码（分支 `claude/order-page-b1`，2026-12-14 起草，**未执行**）

Pocket 订单页完整方案（Pocket 仓 `docs/订单页完整方案-2026-12-14.md`）B1 的 S03；ai-shop `TDD-订单页B1-状态与行业修正.md`。只改数据。须用户在本会话里批准才执行。

| 序 | 脚本 | 库（.61） | 相对新包 | 内容 |
|---|---|---|---|---|
| 1 | `38-trade-order-caller-food.sql` | n_trade_full | 无要求 | `caller` 为空的堂食子单记 `FOOD`，全部子单都是 `FOOD` 的主单跟着记；第 0 步留单号清单供回退 |

## 待批准：交易库状态注释对齐（分支 `claude/doc27-schema-align-1214`，2026-12-14 起草，**已执行，见上方执行记录**）

27 号文档 §11.1 第 3 项。只改注释，与换包无先后要求。须用户在本会话里批准才执行。

| 序 | 脚本 | 库（.61） | 相对新包 | 内容 |
|---|---|---|---|---|
| 1 | `37-trade-status-comments.sql` | n_trade_full | 无要求 | 6 列只改 `COMMENT`（[审查单](../../../docs/technical/审查单-交易库-状态注释对齐-2026-12-14.md)）；`ALGORITHM=INSTANT`，定义不符即报错 |

## 待批准：钱包扫码付（分支 `claude/wallet-qr`，2026-12-13 起草；**第 1 步脚本 36、换包 `bd668a69d` 均已于 12-14 执行**，钱包入口待 Pocket 2.1.4）

06 号契约 §7（定稿 v1）；TDD-门店销售单指定终端收款 §2.2。须用户在本会话里逐项批准才执行。

| 序 | 脚本 | 库（.61） | 相对新包 | 内容 |
|---|---|---|---|---|
| 1 | `36-trade-terminal-payment-method.sql` | n_trade_full | **先于**含钱包扫码付的新包 | `ord_terminal_payment` 加 `payment_method`，`product_code` 改注释（[审查单](../../../docs/technical/审查单-交易库-ord_terminal_payment-付款方式-2026-12-13.md)）。旧包不读这两列，提前执行无害 |
| 2 | 换包 | — | — | 含 W-2～W-4。钱包单建单带 `terminalMethod=WALLET_QR`（06 号契约 §7.9），**须 near-pay 已上该字段**；near-pay 未上时多出的字段被忽略、会建成刷卡单，所以 Pocket 放出钱包入口要晚于 near-pay。刷卡请求与之前逐字相同 |

回退：先撤包，再按脚本末尾「回退前核对」看已有钱包尝试，`DROP COLUMN payment_method`。

## 执行记录：交易库 n_trade V2–V5（2026-12-17 05:05Z，.61 `n_trade_full`，用户批准）

- **原因**：.81 在 04:45Z 换成 `144df091db87-shared`，程序已读写 `ord_terminal_payment.entry`、`ord_payment.pay_entry`，库里没有，终端收款补查任务每轮报 `Unknown column 'entry'`。
- **执行前**：V2–V5 的列与索引都不在；`ord_store_order` 70 行、`ord_terminal_payment` 29 行、`ord_payment` 45 行、`ord_after_sale` 0 行；没有长事务。
- **演练**：线上表结构导到本机 MySQL 9.7，四份依次通过。
- **备份**：`.61:~/backup/n-trade-v2-v5-20261217T050438Z/`，全库 86 张表，有 `Dump completed`，`SHA256SUMS` 已核对；同目录有脚本与 `run.log`。
- **执行**：root 经 `mysqlw`，`lock_wait_timeout=10`，不加 `--force`，四份 `EXIT=0`。脚本取自分支 `claude/release-81-order-domain`；其中 V4 比当时的 `origin/main` 多 `idx_payment_corrects` 和排除 CHANNEL 的条件，V5 只在这条分支。
- **执行后**：行数不变；70 张订单都是 `NORMAL`，29 笔收款都是 `TERMINAL_READER`。.81 没有重启，05:05:31Z 之后不再报 `entry`。
- **留意**：是手工执行的，没有建 `ord_flyway_history`。以后打开 `shop.trade.flyway.enabled` 之前，要先把基线记到 5，否则会重跑 V2 并报列已存在。**V2–V5 从此算已执行，不能再改。**
- **没验证**：没有做真实收款。

## 执行记录：餐饮旁路批次四份库脚本（2026-12-21 23:55Z，.61）

- **依据**：用户「全程自动进行，不要再进行确认」；执行命令由用户在部署会话放行一次。只动 .61，没有换包，没有重启 .81。
- **执行前（只读）**：`read_only=0`、无 5 秒以上事务；四张新表都不存在；`ord_split_plan`、`ord_split_share` 0 行，没有 `store_order_no`；`notify_*` 在 `n_service`，所以 `rt_inbox` 也建在 `n_service`。
- **备份**：`.61:~/backup/food-side-batch-20261221T235526Z/`：`n_industry`、`n_service` 结构，`n_trade_full` 全库含数据，两张分帐表单独一份，另有执行前表清单、脚本、`SHA256SUMS`、`run.log`、`post.txt`。各份都有 `Dump completed`；没有做过恢复演练。备份含 GTID 语句，恢复时去掉 `SET @@GLOBAL.GTID_PURGED`。
- **执行**：root 经 `mysqlw`，`lock_wait_timeout=10`，不加 `--force`，遇错即停，四份都是 `EXIT=0`。

| 序 | 脚本 | 库 | sha256 前缀 | 结果 |
|---|---|---|---|---|
| 1 | `food-print-fact/01-create.sql` | `n_industry` | `49ef8a6a` | `fnb_print_fact` 20 列 |
| 2 | `food-notice/01-create.sql` | `n_industry` | `2cdac598` | `fnb_notice_rule` 17 列、`fnb_notice_delivery` 22 列 |
| 3 | `63-service-realtime-inbox.sql` | `n_service` | `48331b38`（执行时的内容；之后只改了首行状态注释） | `rt_inbox` 27 列 |
| 4 | `db/n_trade/V6__split_plan_store_order.sql` | `n_trade_full` | `07eed59a` | `ord_split_plan` 加 2 列、`check_no` 改可空、唯一键与索引各一、`ck_split_plan_owner`；`ord_split_share` 加 `ix_split_share_plan` |

- **V6 从此算已执行，不能再改。** 仍是手工执行、没有 `ord_flyway_history`；以后打开 `shop.trade.flyway.enabled` 之前，基线要记到 6（取代上一条的 5）。
- **回退**：四张新表都是空表，确认没有包在用后可删；V6 要先确认两张分帐表仍为 0 行，再按备份里的 `ord_split.sql` 恢复结构。

### 换包暂停：缺美业 V2（12-22 已补上并换包，见下一条）

- 包 `76886f7ab`（profile beauty-embedded、commerce-embedded、retail-commerce-embedded、food-embedded，sha256 `78e51d96…c144b`）已构建，**没有上传，没有换**。.81 仍是 `…-standee-b92319d3-status160`。
- **原因**：该包的 `BeautyIndustrySchemaCheck` 启动时会查美业实体的全部列。.61 `n_industry.bty_service_submission` 没有 `store_order_no`、`trade_state`、`trade_paid_minor`、`trade_observed_at`、`appointment_no`，`bty_trade_binding`、`bty_source_allocation_guard` 的约束也没有 `STORE_SALE` 一支。直接换包会启动失败。
- **要先做**：在 `n_industry` 执行 `beauty-core/src/main/resources/db/industry/beauty/V2__store_sale.sql`。[TDD-美业结账改走零售门店订单](../../../docs/technical/TDD-美业结账改走零售门店订单.md) S8 写明须用户批准，本次没有执行。现有数据：送审 4 行、绑定 2 行、仲裁 0 行。
- **换包后的已知问题**：补开票资料会报缺表 `ord_invoice_data_fill`（`n_trade_full` 没有这张表）；立牌状态端点、立牌网址设定、补开票资料改记审计这三处热补丁不在 v2，用户已定不保留（由原会话转达）。

## 执行记录：美业 V2 与 .81 换包 `76886f7ab-beauty`（2026-12-22 00:02–00:04Z）

- **依据**：美业 V2 由用户在部署会话「批准執行」；换包依据用户「全程自动部署」与「丢掉热补丁直接换」（后一句由原会话转达）。
- **.61 `n_industry` 美业 V2**（00:02:36Z）：`V2__store_sale.sql`，sha256 `81b0a9a5…4c84`，root 经 `mysqlw`，`EXIT=0`。
  - 执行前：5 列都不在，两条旧约束没有 `STORE_SALE`，无 5 秒以上事务；送审 4 行、绑定 2 行、仲裁 0 行，执行后行数不变。
  - 执行后：5 列、2 个索引、`ck_bty_service_submission_trade` 都在，两条约束已含 `STORE_SALE`。
  - 备份：`.61:~/backup/beauty-store-sale-20261222T000234Z/`（`n_industry` 全库含数据，不带 GTID 语句；没有做过恢复演练）。
  - 手工执行，没有 `bty_flyway_history`；启动日志会有一条 WARN 提示，不影响启动。**V2 从此算已执行，不能再改。**
- **换包**（00:03:46Z 重启）：`release-ref` 由 `…-standee-b92319d3-status160` 改为 `76886f7ab-beauty`，包 sha256 `78e51d96…c144b`，上传后一致。`run.sh` 与环境文件没有改；餐饮关、实时通知不开。
  - 备份：`.81:~/backup/ai-shop-v2-beauty-before-76886f7ab-20261222T000344Z/`（旧包、`run.sh`、`release-ref`、`conf`，已逐字节比对；`conf` 含凭据）。
- **启动**：60 秒起好，health 200，重启 0 次，内存 735 MiB / 1400 MiB；`beauty=开`、`food=关`；RabbitMQ 1 条外部订阅，发票本地任务 3 个。没有 `Unknown column`、`doesn't exist`；ERROR 只有原有的 ship-track 密钥未配。

| 冒烟项 | 结果 |
|---|---|
| 零售公开读：`/mp/goods`、`/mp/goods/{goodsNo}` | 200，有数据；外网 `tw.neargo.ai` 的 `/mp/goods` 也是 200 |
| 美业公开读：`/mp/x/beauty/stores/ST2611247EB2YDAA8E` | 200，返回门店与预约规则 |
| 两端登录接口 `/biz/auth/login`、`/ops/auth/login` | 空请求体按参数校验拒绝（10400）；**没有真的登录** |
| 需登录的 `/biz/**` | 未登录 401 |
| 餐饮新端点 `/biz/x/food/check/print`、`/biz/x/food/notice-rule/get` | 404，餐饮关闭时如此 |
| 实体与库结构静态比对（脚本解析，不含餐饮） | v2 相对 `53aa668007` 没有新增缺表缺列 |

- **没有验证**：登录后的全部流程（零售建单收款、美业送审结帐、运营端菜单）。.81 的测试身份登录是关的，部署会话不能用真实帐密登录。换包后到 00:06Z 也没有真实业务请求进来。餐饮流程没有验证。没有做真实扣款。
- **已知问题**：补开票资料会报缺表 `ord_invoice_data_fill`；立牌状态端点、立牌网址设定、补开票资料改记审计已随热补丁去掉。`conf/ops-entity.properties` 里的 `shop.standee.base-url` 还在，新包不读。
- **去留**：换包后原会话转来「先不换包」，与现场不一致；用户 2026-12-22 在部署会话定「保留 v2 包」，不回退。
- **回退**：`B=/data0/app/ai-shop-v2-beauty; sudo cp -p $B/release-ref.before-76886f7ab-20261222T000344Z $B/release-ref && sudo $B/run.sh restart`。库改动只加可空列、放宽约束，不用回退。

## 执行记录：班次钱箱日结两份库脚本（2026-12-22 12:35Z，.61，用户批准）

- **依据**：用户在美业会话「备份后执行」。只动 .61，没有换包，没有重启 .81。原批准含会员范围脚本 64；它在 12:30Z 已由会员营销会话先备份再执行，这里没有重跑，只核对过：5 个会员的范围都已补齐。
- **执行前（只读）**：四张表都不在；11 个接口的资源与规则一条都没有；没有 5 秒以上事务。
- **演练**：现场表结构导到本机 MySQL，两份都通过，V778 重跑不产生重复行。
- **备份**：`.61:~/backup/cash-shift-20261222T123456Z/`，`n_trade_full` 86 张表、`n_base` 147 张表，全库含数据；有数据的表与现场一致，压缩包校验通过，带 `SHA256SUMS`。同目录有脚本、执行前行数、执行前后每张表的校验值。不带 GTID 语句，没有做过恢复演练。
- **执行**：root，`lock_wait_timeout=10`，不加 `--force`，都没有报错。

| 序 | 脚本 | 库 | sha256 前缀 | 结果 |
|---|---|---|---|---|
| 1 | `db/n_trade/V8__cash_shift.sql` | `n_trade_full` | `8c4d5d2f` | `ord_cash_shift`、`ord_cash_entry`、`ord_cash_count`、`ord_day_close` 四张空表，结构与演练一致 |
| 2 | 主库 `V778__cash_shift_actions.sql`（包在一个事务里） | `n_base` | `0b5222ff` | 11 个接口资源、11 条权限规则，功能点都有效；两个功能点原来就在，自动跳过 |

- **执行后**：按每张表的校验值比，交易库只多四张空表，基础库只有 `sys_api_resource`、`sys_api_action_rule` 变化。.81 健康检查 200，日志没有错误。
- **V8、V778 从此算已执行，不能再改。** 仍是手工执行，没有 `ord_flyway_history`；`ord_pos_hold`（V7）早已在库里。以后打开 `shop.trade.flyway.enabled` 之前，基线要记到 8（取代前面的 6）。
- **没验证**：现包没有班次接口，要换包后才能实测。
- **回退**：四张表确认为空后可删；规则按 `created_by='SYS:V778'` 删，再删对应的 11 行接口资源。

## 换包准备：.81 换 `bfa3dd746-beauty`（2026-12-22，**还没换**，待用户批准）

- **包**：v2 `bfa3dd746`（本地 v2，比远端多的提交未推送），干净工作树，`mvn -o -pl shop-app -am clean package -DskipTests -P beauty-embedded,commerce-embedded,retail-commerce-embedded,food-embedded`，与现包同一组 profile。sha256 `4d5e155be7e2ae2c197a7c1afb260d51f7b9d8a313213760902d19e42710e773`。之后 v2 只多了文档和一份测试数据。
- **与现包 `76886f7ab` 比**：依赖清单相同；库存、密钥、公共框架等外部依赖内容逐个文件一致，差异都在本仓库的模块。库脚本多 V777–V779、`n_base` V8，.81 不自动跑主库迁移。
- **库**：缺的脚本已补齐（见上一条执行记录和会员范围 64）。
- **本机试启动**：独立的临时 MySQL 装上 .61 六个库的结构（不含数据），用现场的开关、假密钥启动，10.7 秒起好，健康检查 UP，美业库表校验通过。零售与美业公开读正常；班次 11 个接口、会员、美业预约未登录都是 401；餐饮 404。启动告警比现包只多三张物流表缺失的提示（`lgs_update_log`、`lgs_precheck_cache`、`lgs_push_event`），代码遇到缺表会跳过写入。**没有带数据、没有登录测过。**
- **现场**（12:52Z 只读）：没有发布锁，现标签 `76886f7ab-beauty`，磁盘剩 91G，内存可用 4.3G。
- **删掉的接口 27 个**：旧美业收款链、旧活动 `/biz/campaign`、`/ops/campaigns`、H5 旧结账 `/mp/checkout/*`。Pocket 现代码都不再调，.81 近三天日志里没有人调。
- **要用户定**：166 上两套运营端网页（`ai-shop-ops-v2` 12-17 版、`ai-shop-ops-81` 12-06 版）都还在调 `/ops/campaigns`。先换后端，「活动」页会 404，直到运营端网页也发新版；其他页面不受这件事影响。旧接口建的活动本来就不生效。

**步骤**（脚本 [beauty81/swap.sh](beauty81/swap.sh)）：

1. 上传包到 .81 的 `~/shop-app-v2-bfa3dd746-beauty.jar`。
2. 执行 `bash swap.sh bfa3dd746-beauty <sha256> 76886f7ab-beauty`：查标签与锁、核校验值、备份旧包与 `run.sh`、`release-ref`、`conf`；在现场 `run.sh` 上加 `--shop.modules.logistics.datasource=service61`；换标签、重启。服务中断约一分钟；120 秒没起来会自动退回旧包。
3. 在 .61 把 `64-member-scope-expand.sql` 第 2 步的两条 `UPDATE` 再跑一次。
4. 冒烟：健康、零售与美业公开读、班次接口 401、日志里没有 `Unknown column`、`doesn't exist`；库里 11 个班次接口 `stale=0`。
5. 登录后的流程走任务清单 1.9 真机回归。

**手工退回**：把备份目录里的 `run.sh`、`release-ref` 拷回去，再 `run.sh restart`。库改动只加表、加默认值、加规则，不用退。

## .81 换 `7e271b7e8-beauty`（2026-12-23，**已换**，执行记录在本节末尾）

取代上面 `bfa3dd746` 那次准备，那个包不再用。

- **包**：`7e271b7e8d`（当时的 `origin/v2`，美业统一测试跑过；不含之后合入的零售第十拨），干净工作树，profile 与现包相同。sha256 `c81f0cc94be2c099fd3868b8489c87b4d86a78be8dd3fb5a93a5fd8a6095cea5`。
- **库**：缺 27 份，跨 5 个库：`n_industry` 美业 V5–V7，`n_trade_full` V10–V14、V16–V19，`n_member` V2–V12，`n_base` V781、V782，`n_service` 通知场景与打印 V2。都由 [beauty81/db-7e271b7e8.sh](beauty81/db-7e271b7e8.sh) 按序执行：`check` → `backup` → `apply` → `verify`，遇错即停。
  - `V780` 不用执行：它的索引 65 号脚本已建。
  - `V783` 原文在现场会失败（`tenant_no` 没有默认值），用 [66-service-notice-scenes.sql](66-service-notice-scenes.sql) 代替。
  - 收藏、集单求团、专题、到店访问的四份搬数脚本不用跑：旧表不存在或是空的。
- **演练**：.61 五个库的结构导到本机 MySQL 9.7，27 份依次通过。.61 上只跑过 `check`，全部通过。
- **本机试启动**：补齐脚本后的结构、现场的开关、假密钥，9 秒起好，health UP，没有缺表缺列。**没有带数据，没有登录测过。**
- **静态核对**：新包相对现包，除报表、品牌分摊这些现场本来就没有的表，没有新增缺表缺列。
- **门店经营类型**：唯一配了美业的门店 `ST2611247EB2YDAA8E` 是 `SERVICE`，换包后能用。
- **执行脚本到换包之间**：旧包新增不了会员（`mbr_member.scope_no` 改成必填），所以脚本执行完要立刻换包。
- **退回旧包**：`swap.sh` 120 秒没起来会自动退。退回后要在 `n_member` 执行 `ALTER TABLE mbr_member MODIFY COLUMN scope_no varchar(32) NULL;`，否则旧包新增不了会员；本机验证过。集单、求团的列名也改了，旧包读不了，现场这两样没有数据。
- **影响**：两套旧运营端网页的「活动」页会 404，直到网页发新版。

**步骤**：.61 `~/backup/release-7e271b7e8-20261223/` 里跑 `backup`（要看到各库都有含数据的表）、`apply`、`verify`；随即在 .81 跑 `bash swap.sh 7e271b7e8-beauty c81f0cc9… 76886f7ab-beauty`；再冒烟。

**执行记录**（12-23，用户批准「执行并换包」）：

| 时间（UTC） | 做了什么 | 结果 |
|---|---|---|
| 11:04 | .61 `check`、`backup` | 五个库都有含数据的表；备份在 `~/backup/release-7e271b7e8-20261223/` |
| 11:05:07–11:05:14 | `apply` 27 份 | 全部成功；`verify` 通过，会员 5、门店订单 100、收款 71、工单 6，行数没少 |
| 11:05:19–11:06:22 | `swap.sh` | 中断约一分钟，没有触发自动退回；旧包备份在 .81 `~/backup/ai-shop-v2-beauty-before-7e271b7e8-beauty-20261223T110519Z` |
| 11:06 起 | 冒烟 | health UP；外网 `/shop-api-v2-beauty/mp/goods`、`/mp/x/beauty/store/get` 200；`/biz/**`、`/ops/**` 未登录 401；登录接口拒绝空请求；餐饮 404；日志没有缺表缺列 |

启动日志里两处要知道的：`shop.ship.track-key` 没配，看件令牌停用；`CounterCampaignFence` 核对不过，这项能力关闭，但主代码里没有调用方，不影响结账，旧包有没有这条没查到。

**没有验证**：登录后的流程一条都没走过，要在真机上走（任务清单 1.9）。

## .81 换 `7e271b7e8-submitfix`（2026-12-23，**已换**）

只为修「每次美业送审都读 `ord_store_pricing_config`，主库 `n_base` 没有这张表」。

- **包**：`7e271b7e8` 加一处修复（分支 `claude/beauty81-submit-hotfix` 的 `af15cd2f0b`，内容同 v2 线上的 `09388ba4ac`）。sha256 `9305b23d58f7ef47a38bd843d3ce30a42013a6bd4a84e79f3a19837f5cd703d5`。与现包逐类比对，只有 `AbsentTables.class` 不同。不含试算、改价等其他改动。
- **库**：没有脚本。
- **执行**（用户批准「先换这一处」）：`swap.sh 7e271b7e8-submitfix 9305b23d… 7e271b7e8-beauty`，11:55:52–11:56:51 UTC 重启，中断约一分钟，没有触发自动退回。
- **冒烟**：health UP；零售与美业公开读 200；`/biz/**`、`/ops/**` 未登录 401；日志没有缺表缺列。
- **没有验证**：登录后真的送审一笔。第一次送审时日志应出现 `[absent-table] 库 n_base 没有表 ord_store_pricing_config`，这是正常提示，说明修复起了作用。
- **退回**：把 .81 `~/backup/ai-shop-v2-beauty-before-7e271b7e8-submitfix-20261223T115551Z` 里的 `run.sh`、`release-ref` 拷回 `/data0/app/ai-shop-v2-beauty`，再 `run.sh restart`。库不用动。
