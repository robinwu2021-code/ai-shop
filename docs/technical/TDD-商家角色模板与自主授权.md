# 平台商家角色模板与商家自主授权

> 当前行为以 AC12 为准。下文旧版初始化与采用记录仅用于说明升级前行为。

2026-12-17 · 第一阶段开发中 · 2 档 · [PRD](../requirements/PRD-商家角色模板与自主授权.md) · [ADR](ADR/ADR-商家角色模板采用后独立.md)

**平台控制未来谁能采用哪一版模板。商家掌握已经采用的角色。** 采用时在主体下保存完整副本，员工只关联主体角色。关停推荐、改名、归档、调权均不写入商家数据。

![角色从平台到门店的采用与鉴权流程](diagrams/merchant-role-adoption.svg)

## §0 需求与设计对账

| AC | 设计落点 | 数据边界 |
|---|---|---|
| AC01 | §2.1 种子与店主身份 | 11 个员工模板，店主单列 |
| AC02 | §2.2 运营控制与范围 | 模板、版本、试点主体 |
| AC03 | §2.3、§3 采用事务 | 主体角色及本地权限行 |
| AC04 | §2.2、§4 目录与鉴权隔离 | 已采用角色不受平台状态过滤 |
| AC05 | §2.4 名称、审计 | 编码固定，名称快照 |
| AC06 | §2.4 版本比较 | 仅确认后变更 |
| AC07 | §2.3、§4 自建与删除 | 主体、授权与委派边界 |
| AC08 | §4 员工上下文 | 门店、本人、任务范围 |
| AC09 | §4.3 存量迁移 | 每主体逐授权对账 |
| AC10 | §3、§4 版本及隔离 | 审计、并发、功能停用 |
| AC11 | §2.8 新主体核心角色 | 仅新增主体，门店授权仍须显式授予 |
| AC12 | 全局共享系统内置角色（取代 AC11 与旧采用流程） | 系统角色只读，复制后独立。关闭停止新增分配，保留在用角色和权限。商家自定义独立维护 |

全部 AC 均有落点。§3 的 SQL 和 Java 为原设计示意，实际路径、边界和验证结果见 §6。

## §1 现状与影响面

对照当前 v2（abafef7473）及[账号及权限会话](codex://threads/01a25d32-6fa1-7602-9b62-1c7a70f8bf8d)工作树（4d2b8fc4d5，另有开发中改动）。两处分支进度不同，实施前按目标分支复核。下列路径以仓库根为起点。

| 位置 | 已观察到的行为 | 变更目标 |
|---|---|---|
| 原会话 ops-web/app/iam/biz-roles.tsx、OpsBizRoleController | GET /ops/biz-roles、PUT /ops/biz-role/points 编辑共享权限，保存会影响在用员工 | 复用界面，独立模板菜单，退出共享写接口 |
| backend/shop-gateway 下 BizStaffController | /biz/roles、/biz/role-perms、员工授权入口 | 本地列表与可采用目录分开，统一授权校验 |
| backend/shop-merchant 下 MerchantRoleServiceImpl、MerchantStaffServiceImpl | 共享与自建混用，按角色码授权 | 主体内独立 CRUD，所有新增授权仅认本主体角色 |
| MerchantMappers、BizIdentityResolverImpl | v2 正式库与兼容路径存在主体优先、共享回退 | 核对所有读取者，包括管理权限判断、登录、角色列表、员工文本 |
| 原会话 RolePointStore、StoreRoleGrants | 按角色版本缓存权限、读取员工授权 | 保持缓存粒度，切换至本地角色，清除旧缓存 |
| n_platform 下 mch_role、mch_role_point、mch_grant | 共享定义 entity_no='*'，员工按范围持有角色或直授 | 复用主体数据，不让模板参与运行时查询 |

原会话 deploy/ume/n-base-four-domains/18-role-p0.sql 有 7 岗 11 条关联。docs/technical/三组账号与权限/执行计划-功能点.tsv 有 85 个条目。历史 301 项为七岗 × 43 个 Pocket 功能检查，不代表所有业务流程均已通过。不能用旧分支六岗矩阵重建商家已有授权。

## §2 产品与实施设计

### 2.1 平台初始化

店主 OWNER 属于身份，平台页固定展示为“系统身份”，禁用新增副本、授权、改名、关闭和删除。其余为可管理模板。平台角色和运营人员的 IAM 角色分域。表中序号也是排序值，权限码为建议初始数据。标为草稿的组合需按目标库和实际接口验证，禁止直接开放。

| 序号 | 模板码 | 名称 | 首发状态 | 权限明细或候选 |
|---|---|---|---|---|
| 20 | MANAGER | 店长 | 开放 | biz:order:view、pos:shift:others |
| 30 | CLERK | 收银员 | 开放 | biz:order:create、pay:cash:receive、pos:shift:own |
| 40 | ORDER_TAKER | 开单员 | 关闭 | biz:order:create |
| 50 | PICKER | 理货员 | 关闭 | biz:receive、biz:stock |
| 60 | COURIER | 配送员 | 关闭 | biz:delivery:self |
| 70 | CS | 客服 | 关闭 | biz:review |
| 80 | TECHNICIAN | 技师 | 关闭 | biz:service:task:self |
| 90 | FINANCE | 财务 | 草稿 | mch:pay:statement、pos:shift:others、pos:shift:dayend、biz:invoice:read |
| 100 | PRODUCT_MANAGER | 商品管理员 | 草稿 | biz:goods，先评审改价和发布范围 |
| 110 | MARKETING | 营销专员 | 草稿 | biz:campaign，先评审报价范围 |
| 120 | RECEPTIONIST | 前台接待 | 草稿 | biz:booking:view、biz:booking:manage、biz:customer、biz:order:view、trade:checkout:prepare、mch:pay:collect、pay:cash:receive、pos:shift:own（后六项 V9，12-23 用户定），先评审取消预约 |

店长兼收银需明确叠加角色。配送、技师、仓管等开放前验证任务归属、套餐、自提点等前置条件。行业适用性跟随版本，商家采用时选目标门店校验，授权到其他门店时再次校验实际动作适用性。商家改名不会改变能力。模板只限定推荐对象，关闭不等于封禁某个业务。

种子采用固定模板码幂等插入。已存在的模板即使关闭、改名或归档也跳过，不覆盖运营配置。权限目录复用 sys_function、sys_function_point 的 BIZ 数据，缺码生成校验报告，相关模板保持关闭。新增模板由服务端分配新码，编码永久保留。

### 2.2 运营端

独立入口“平台设置 → 权限管理 → 商家角色模板”。表格显示名称、编码、分类、版本、开放范围、状态、权限数、采用主体数、最后操作人及时间。详情含权限分组、历史版本、变更差异、试点名单和采用统计。采用数按有效来源角色的主体去重，员工数单列，不把零人使用误算成未采用。

| 操作 | 规则 | 对商家的影响 |
|---|---|---|
| 新增、保存草稿 | 校验名称、稳定码、权限、行业。允许空权限草稿 | 不展示 |
| 发布 | 将草稿冻结为下一版本，首次发布默认关闭。已开放模板发布前显示前后差异与范围，确认后原子切换 | 新采用读新版本，旧商家可选择更新 |
| 开放 | ALL 全量或 ALLOWLIST 指定主体，与行业、门店能力取交集 | 只出现于适用商家模板库 |
| 关闭或移出试点 | 禁止新采用、应用新版本及通过模板直接复制 | 我的角色不变，仍可复制自己的角色 |
| 归档（运营界面的删除） | 先关闭，保留模板码和全部历史。恢复后回到关闭，需再次开放 | 来源历史可查，本地角色继续使用 |
| 回滚 | 复制历史内容发布为更高版本，重新做权限与范围校验 | 不反向刷新商家 |

开放状态独立于草稿。开放时可同时存在 v1 在线和 v2 草稿。普通改名走版本发布。建议运营确认文案“将关闭此模板的新增采用。已采用的商家仍可编辑并分配自己的角色。”关闭和发布均需原因、影响预览、版本检查及审计。运营账号无权借此修改单个商家的已采用权限。

### 2.3 商家端

“我的角色”查询当前主体有效角色，包括零人使用、已改名、来源已关闭的角色。显示本地名称、权限摘要、人数、使用门店、来源及采用版本。来源信息缺失只影响详情提示。入口有“从平台添加”“自建角色”“复制现有角色”。日常分配只展示我的角色。首次添加员工支持一键采用并分配，事务失败整体回滚。

“从平台添加”只展示当前店适用的开放版本。已采用显示“已添加 / 查看我的角色”。要不同组合可复制本地角色，副本有新编码，独立维护。采用属于商家主体，同主体跨店共用定义，授予员工时指定门店。若两店岗位权限不同，复制两个本地角色分别分配。

店主可以自建、改名、修改权限、复制和删除。调权预览列出受影响门店、在用人数、增加和移除动作、其他岗位或直授仍保留的权限。跨多个门店修改必须确认全部影响。删除先锁角色，再查所有未撤销且未过期的有效、暂停可恢复及未来授权，包括门店组等。存在引用时要求转岗或撤销。软删后释放名称与采用名额，保留历史，重新采用生成新编码。停用员工重新启用时再次校验。

### 2.4 改名、权限和版本

编码只做关联。平台默认名称、采用时名称、本地当前名称分别取自在线版本、来源版本、本地角色。商家改名只写本地角色及审计，员工关系无需重写。当前员工列表、账号页、角色选择器用本地名，历史日志用事件当时的名称。禁止按名称、翻译或数组下标匹配角色。名称去首尾空格，统一 Unicode 规范化后按库排序规则在主体内去重，长度 1–32，保留店主名称及其本地化别名。冲突时由店主另取名称，不覆盖、不自动合并。

采用后默认关闭自动同步。详情可显示“平台有新版本”。对照上次确认版本 B、当前商家值 L、新版 N。界面分别列出平台新增 N−B、平台移除 B−N、商家自增 L−B、商家自减 B−L。默认保留 L，逐项勾选应用差异，名称单独勾选。确认时校验本地版本和平台在线版本，记录本次完整选择、旧值、新值，并前移已审阅版本。首次来源永不覆盖。忽略不改角色，按主体和版本隐藏提醒。无可证明的历史基线时只做两栏对比，禁止推断上次权限。

例：平台 v1“收银员”提供建单、现金和交班。甲改为“早班收银”并加开票，乙原样使用。平台 v2“前台收银”加入电子收款。甲勾选电子收款后保留早班名称和开票，乙无变化。新商家丙采用 v2 获得新版默认组合。平台关闭后甲仍可给新员工分配早班收银。

### 2.5 实施顺序

| 次序 | 先写失败场景 | 修改范围与完成条件 |
|---|---|---|
| 1 | AC01、02、10 | 新增平台库迁移、RoleTemplateMapper、RoleTemplateService，锁定发布及范围，种子重放无覆盖 |
| 2 | AC03、05、07 | MerchantRoleServiceImpl、MerchantStaffServiceImpl、BizStaffController 增加采用、预览及本地管理，验证事务和越权 |
| 3 | AC04、08、09 | MerchantMappers、BizIdentityResolverImpl、RolePointStore 或目标分支等价实现，迁移影子比对通过后停用共享回退 |
| 4 | AC02、06 | OpsBizRoleController、ops-web/app/iam、lib/nav.ts 和 API contracts，商家角色页及 Pocket 上下文联调，旧共享写入口封存 |
| 5 | 全部 | 按 §5 验收，再小范围开放。更新需求矩阵、权限资源、三语词条、接口文档与 UI 清单 |

每步按失败用例、实现、复测顺序执行。变更前确认目标分支和最新迁移号。新增接口同时登记网关资源、动作策略和端点覆盖测试。不得通过发布自动重写商家数据。

### §2.6 2026-12-17 开发执行清单（优先于上文示例）

起始基线为账号及权限服务端 980bf1f188、Pocket 6096224d，已快进至 60e124798e 与 9f280253。该提交已将平台库资源目录改为 n_base；权限 API 路由仍使用既有 migration 目录。开发分支 codex/role-catalog-1217，两个仓库独立交付。各项完成状态以末尾执行记录为准。

| 批次 | 先验失败与改动 | 验收与依赖 |
|---|---|---|
| DB1 | MySQL 9 空白夹具执行 V7，增加模板、版本、明细、范围、命令审计和主体切换表，扩展 mch_role。验证现有索引及重复值 | 11 模板，2 开放，重跑种子保留运营改动，权限码按原会话脚本比对 |
| DB2 | deploy/ume/n-base-four-domains 逐主体存量复制，锁主体，保留授权，核对缺失、同码、待生效和自定义权限 | DB1 后，失败回滚。隔离库对比授权、名称及权限行，重复执行不得恢复已删除角色 |
| BE1 | shop-merchant 模板服务、审批边界、发布快照、采用事务、差异更新及身份校验；shop-gateway 注册资源与策略 | DB1 后，服务层及 HTTP 覆盖越权、重试、关闭和改名；旧共享写冻结 |
| BE2 | 改造 StoreRoleGrants、MerchantMappers、MerchantRoleServiceImpl、MerchantStaffServiceImpl 的读取与分配，禁止 LOCAL 回退 | DB2、BE1 后，旧模式兼容；验证登录、员工新增、撤岗、删除、跨店及缓存 |
| OPS | ops-web 新入口、模板状态与权限编辑、名单、历史、确认及统计；接入 API，生成 UI 目录 | BE1 契约确定后开发，typecheck、Vitest、清单校验；运营只读及发布权限分别回归 |
| POS | Pocket feature/auth 远程模型及缓存、feature/staff 角色页、员工分配及名称展示，按门店隔离加载和刷新 | BE1、BE2 后联调，Gradle JVM 测试与 debug 构建，双门店真机验收 |
| QA | 新旧接口并行比对，旧客户端、已登录缓存、网络超时、并发关闭、模板升级和重复分配 | 前述完成后，复跑七岗 43 项、现金交班与行业任务，不将静态矩阵视为端到端结果 |
| 发布 | 备份与校验→加表→发兼容服务→发运营端与 Pocket→冻结旧写→名单主体迁移→按主体核对→扩大范围→新主体默认 LOCAL→退役旧读 | 任何新增权限或丢权立即暂停。留存快照、命令号和版本记录，按 §4.3 回退。共享环境发布单独执行 |

实际路由保留 POST /biz/role 和 /biz/role/delete。首版沿用现有运营 iam:role:grant 授权，独立读、编辑、发布权限拆分前不扩大运营账号范围。阶段性限制和未验项须记入 §6。

### 2.7 P1 执行与验收（替代首版限制）

1. 在 81 实际连接的 n_base 备份全库并验证恢复。用恢复库预演 DDL、角色复制、逐授权对账与重跑。按有效主体切换，包括尚无员工的主体。禁止改写原授权。
2. 运营权限拆为 iam:template:read、edit、publish。既有角色管理受权者初始化同范围权限。草稿的 category、sortNo、description、industry、tier 随版本发布。写入必填 reason，模板历史可查操作人、原因和时间。
3. 推荐、采用和差异确认均按当前门店的经营类型、套餐和已实现功能点校验。缺少必要条件时阻断采用，保留已有副本。POST /biz/staff 允许店主用 adoption 代替 role，同一事务采用和授权，失败不留副本。
4. Pocket 新建员工提供采用并分配入口。升级给出主体内有效员工数，可独立忽略本版。验证离线、跨店、过期版本和重复请求。
5. 推送两仓独立分支。部署前复核版本与备份，先加表和资源，再切服务、核健康和权限，最后开启新主体默认本地模式。运营网页与 Android 使用 81 试点账号联测，保留审计，收回测试授权。异常按 §4.3 中止并回退。

### 2.8 新主体自动初始化（AC11）

1. 在 scripts/test-role-catalog.sh 先复现新主体只有本地标记，没有角色。验证旧主体不回填、新店不重复、撤销或改名不被覆盖、无自动员工授权、事务回滚、范围限制及重跑。
2. 在 22 生效后执行 24-new-subject-core.sql。MySQL 9 的 mch_entity 插入触发器在本地标记写入后同事务创建 ADOPTED 副本、权限快照和审计。仅 MAIN 新主体，OWNER 保留为身份。两个核心模板只取 OPEN、ALL 的通用发布版。创建主体时门店尚不存在，超出 §2.1 对应岗位基础权限、限定行业或套餐、名单内发布的版本留给店主按实际门店手动采用。名称冲突时店长优先。
3. 提交后使用 Pocket Android 连接 81 新建隔离主体，核对两店共用角色、单店分配及旧授权快照。回退仅移除 mch_core_roles_on_create 触发器，保留已创建的副本和历史。

4. Pocket 角色列表和新增员工页用当前门店模板的 adoptedRoleCode 匹配本地角色。两种核心来源标记为「內建 · 可編輯」，不改变系统锁定标志。模板不可见时保留本地角色。新增员工过滤店主身份。

### 2.9 共享内置角色执行计划（AC12，替代 §2.8）

1. 先复现 LOCAL 主体无法解析共享定义、旧触发器自动创建副本、Pocket 用可见模板推断标签。用 MySQL、登录回归和 Pocket 单测覆盖。
2. 25 脚本删除自动复制触发器，保留本地隔离标记。新发布版全局一份，保留旧星号域以免同码穿透，使用保留主体 @SYSTEM 和 SYS_ 角色码。发布同步名称、权限与缓存版本。关闭、归档和范围收缩不删除定义。
3. 26 脚本在停写窗口归并来源明确且名称、版本、权限完全一致的未改动副本，保留历史记录，逐笔比较授权和权限。其他本地角色继续独立。部署前备份，失败时恢复原库和匹配服务。
4. 角色列表新增 assignable。登录和操作员校验按主体本地与全局定义取授权。新授予按模板开放范围与当前店能力校验，关闭后只留已用角色供查看和撤销。店主不可复制。运营端复用版本发布与范围管理。
5. Pocket 依据 builtin 显示系统内置或商家自定义，过滤不可分配项，支持从内置角色复制或新建。提交后在双门店验证创建、复制、只读及存量保护。

## §3 平台库与接口契约

### 3.1 MySQL 9 表设计

建议在 n_platform 新增模板主表、版本表、版本权限明细、试点范围和变更记录。复用 mch_role、mch_role_point、mch_grant。以下 DDL 体现关键字段与约束，执行前按目标库补齐标准审计列、存量清洗、排序规则和迁移编号。仅示意正式库，禁止直接套用旧库的 JSON 权限字段。

```sql
CREATE TABLE mch_role_template (
  tenant_no VARCHAR(32) NOT NULL,
  template_code VARCHAR(32) NOT NULL,
  category VARCHAR(24) NOT NULL,
  sort_no INT NOT NULL,
  availability ENUM('CLOSED','OPEN','ARCHIVED') NOT NULL DEFAULT 'CLOSED',
  audience ENUM('ALL','ALLOWLIST') NOT NULL DEFAULT 'ALLOWLIST',
  published_rev INT UNSIGNED NULL,
  draft_rev INT UNSIGNED NULL,
  lock_version BIGINT UNSIGNED NOT NULL DEFAULT 0,
  updated_by VARCHAR(64) NOT NULL,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (tenant_no,template_code),
  KEY ix_catalog (tenant_no,availability,sort_no),
  CHECK (availability <> 'OPEN' OR published_rev IS NOT NULL),
  CHECK (template_code <> 'OWNER')
);

CREATE TABLE mch_role_template_rev (
  tenant_no VARCHAR(32) NOT NULL,
  template_code VARCHAR(32) NOT NULL,
  rev INT UNSIGNED NOT NULL,
  display_name VARCHAR(32) NOT NULL,
  description VARCHAR(255) NOT NULL,
  applicability JSON NOT NULL,
  published_at DATETIME(3) NULL,
  created_by VARCHAR(64) NOT NULL,
  PRIMARY KEY (tenant_no,template_code,rev)
);

CREATE TABLE mch_role_template_point (
  tenant_no VARCHAR(32) NOT NULL,
  template_code VARCHAR(32) NOT NULL,
  rev INT UNSIGNED NOT NULL,
  perm_code VARCHAR(128) NOT NULL,
  PRIMARY KEY (tenant_no,template_code,rev,perm_code)
);

CREATE TABLE mch_role_template_scope (
  tenant_no VARCHAR(32) NOT NULL,
  template_code VARCHAR(32) NOT NULL,
  entity_no VARCHAR(32) NOT NULL,
  PRIMARY KEY (tenant_no,template_code,entity_no),
  KEY ix_entity (tenant_no,entity_no,template_code)
);

CREATE TABLE mch_role_change_log (
  id BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY,
  tenant_no VARCHAR(32) NOT NULL,
  entity_no VARCHAR(32) NOT NULL,
  request_no VARCHAR(64) NOT NULL,
  actor_no VARCHAR(64) NOT NULL,
  action_code VARCHAR(32) NOT NULL,
  target_code VARCHAR(32) NOT NULL,
  request_hash CHAR(64) NOT NULL,
  before_data JSON NULL,
  after_data JSON NOT NULL,
  reason VARCHAR(255) NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_cmd (tenant_no,entity_no,actor_no,request_no),
  KEY ix_history (tenant_no,entity_no,target_code,created_at)
);

ALTER TABLE mch_role
  ADD COLUMN origin_kind VARCHAR(16) NOT NULL DEFAULT 'CUSTOM',
  ADD COLUMN template_code VARCHAR(32) NULL,
  ADD COLUMN adopted_rev INT UNSIGNED NULL,
  ADD COLUMN reviewed_rev INT UNSIGNED NULL,
  ADD COLUMN adopted_name VARCHAR(32) NULL,
  ADD COLUMN adopted_at DATETIME(3) NULL,
  ADD COLUMN active_source VARCHAR(32) GENERATED ALWAYS AS
    (CASE WHEN deleted=0 AND origin_kind IN ('ADOPTED','LEGACY') THEN template_code END) STORED,
  ADD COLUMN active_name VARCHAR(32) GENERATED ALWAYS AS
    (CASE WHEN deleted=0 AND entity_no<>'*' THEN TRIM(name) END) STORED,
  ADD UNIQUE KEY uk_active_source (tenant_no,entity_no,active_source),
  ADD UNIQUE KEY uk_active_name (tenant_no,entity_no,active_name);
```

- availability 与 published_rev 分离。尚未发布且有草稿时展示“草稿”。applicability 示例为 `{"industryCodes":[],"requiredFeatures":[]}`，空列表无额外限制。只接受已有行业和模块标识。范围名单空集表示无人可采用。所有写入同一模板的操作先锁主表，已发布版本及明细只读，禁止级联删除。
- origin_kind 取 ADOPTED、CUSTOM、COPY、LEGACY、SHARED。共享旧行标 SHARED，仅供迁移审计。采用、复制和自建均写 builtin=0，entity_no 由当前主体确定。COPY 只在日志保留父角色，不占模板名额。旧编码保留，新角色沿用项目 R 前缀标识。保留现有角色码唯一键，不能复用已删除编码。
- 在扩列与创建唯一索引之间先排查重名、空号、同码遮蔽、重复权限和跨租户冲突。先完成数据核对再加唯一键。mch_role_point 以 tenant_no、entity_no、role_code、perm_code 去重并建立唯一索引，存量空键需先修复。禁止对共享来源建立级联更新或删除。主体角色查询禁止关联模板做内连接。
- 日志只追加。平台操作 entity_no='*'，商家操作填真实主体。记录版本与名称快照、权限差异、范围、影响计数，避免保存顾客及凭据。采用并分配合并成一条命令，after_data 保存角色码及授权号。相同请求号同参数重放返回原操作结果，不重新授权。不同参数拒绝。重放前重验调用者身份和当前管理权限。既有持久化审计若已满足这些约束，可直接复用。

### 3.2 HTTP 接口建议

运营端新权限建议分为 iam:biz-role:read、iam:biz-role:edit、iam:biz-role:publish。草稿编辑与对外发布分别授权。商家写操作首期限当前主体店主，复用现有身份与范围校验。网关统一判动作，服务层校验主体、版本、适用性与数据范围。

| 方法与路径 | 入参重点 | 返回与约束 |
|---|---|---|
| GET /ops/biz-role-templates | keyword、availability、page | 草稿与发布版本、采用主体数 |
| POST /ops/biz-role-template/draft | templateCode 可空、name、description、category、sortNo、points、applicability | 新建或保存草稿，返回 lockVersion |
| POST /ops/biz-role-template/publish | templateCode、draftRev、expectedVersion、reason | 冻结版本，旧版本保留 |
| PUT /ops/biz-role-template/availability | templateCode、availability、audience、entityNos、expectedVersion、reason | 更改目录及试点名单，不写商家角色 |
| GET /ops/biz-role-template/history | templateCode、rev | 版本、权限差异、操作记录 |
| GET /biz/role-templates | 当前门店上下文 | 只返回适用且可采用的模板，含 adoptedRoleCode |
| POST /biz/role-template/adopt | templateCode、rev、name 可空、可选员工与门店 | 返回本地 roleCode、version、可选授权号 |
| GET /biz/roles | 当前主体 | 本地有效角色，店主身份单列，含来源及使用人数 |
| GET /biz/role-template/diff | roleCode、rev | 本地版本、基线与新版本、可选变更及影响 |
| POST /biz/role-template/apply | roleCode、expectedVersion、rev、acceptName、add、remove | 重算差异，校验选择后原子写入 |
| POST /biz/roles | name、points、可选 copyFrom | 自建或复制本地角色，不接收共享角色作为来源 |
| POST /biz/role/update、/biz/role/delete | roleCode、expectedVersion、变更内容 | 兼容现有编辑删除路由，共用服务 |
| POST /biz/staff/store | 员工、门店、roleCode、granted | 仅有效本地主体角色，撤销可处理历史遗留授权 |

写请求携带 requestNo，更新已有资源必须传 expectedVersion。不得从客户端接受 tenant、主体归属、builtin、owner 或直接指定采用权限。采用请求只允许改名，调权另走受控接口。错误语义遵循项目统一错误码与三语翻译。版本过期提示刷新差异，重名提示另取名，已采用返回已有角色，已关闭提示重新选模板，被占用提示先转岗。旧模板共享写接口在切换前冻结，切换后拒绝旧写并提示升级，避免双写。

### 3.3 服务代码示例

以下是 Java 事务边界示意，方法名为拟议接口，仓储操作均带可信租户与主体。采用与授权共用平台库事务管理器。跨库副作用仅在提交后处理。

```java
@Transactional
public AdoptionResult adopt(AdoptCommand cmd) {
    var scope = access.requireOwnerAndStore(cmd.storeNo());
    return commands.once(scope, cmd, () -> {
        var template = templates.lock(scope.tenant(), cmd.templateCode());
        policy.requireOpenFor(template, scope, cmd.rev());
        var snapshot = templates.published(template, cmd.rev());
        var existing = roles.findActiveSource(scope, template.code());
        if (existing.isPresent()) {
            throw errors.alreadyAdopted(existing.get().code());
        }
        var points = snapshot.points();
        policy.requireDelegableAndAvailable(scope, points);
        var name = names.normalizeAndCheck(scope, cmd.nameOr(snapshot.name()));
        var role = roles.insertLocal(scope, ids.nextRoleCode(), name, snapshot);
        rolePoints.replace(scope.entity(), role.code(), points);
        var grant = grants.assignIfRequested(scope, cmd.employee(), role);
        return AdoptionResult.of(role, grant);
    });
}
```

commands.once 以唯一命令键串行化重试，在同一事务追加成功日志。不同请求竞争同一模板由主行锁和唯一键兜底。关闭先提交则采用失败，采用先提交则副本保留。新请求遇到已有角色不能借去重分支静默给员工授权。首次采用时完整复制权限，遇到不可委派或模块不满足时拒绝并解释，不静默裁剪。

```java
@Transactional
public RoleView apply(ApplyCommand cmd) {
    var scope = access.requireOwnerAndStore(cmd.storeNo());
    return commands.once(scope, cmd, () -> {
        var template = templates.lock(scope.tenant(), cmd.templateCode());
        policy.requireOpenFor(template, scope, cmd.rev());
        var role = roles.lockLocal(scope, cmd.roleCode(), cmd.expectedVersion());
        policy.requireMatchingSource(role, template);
        var diff = comparisons.recompute(role, template, cmd.rev());
        var next = diff.applySelectedOnly(cmd.acceptName(), cmd.add(), cmd.remove());
        policy.validateRoleEdit(scope, role, next);
        roles.updateAndIncrementVersion(role, next, cmd.rev());
        rolePoints.replace(scope.entity(), role.code(), next.points());
        events.invalidateAfterCommit(scope, role.code());
        return RoleView.from(role, next);
    });
}
```

apply 的 templateCode 从本地角色来源预读，锁定后再比较，禁止用任意模板套用。若请求省略该字段，由命令构造器填入。validateRoleEdit 校验新增权限、角色保留项、涉及门店、名称冲突和风险审批，允许单独移除已不可授的旧权限。改名只更新 name、version、审计，不重写权限行。角色行版本条件更新影响行数必须为 1。分配、删除同锁本地角色，批量写按固定编码顺序加锁。

## §4 调用链、切换与回退

### 4.1 端到端调用链

| 场景 | 调用顺序 | 关键不变量 |
|---|---|---|
| 运营维护 | ops-web → 网关运营认证与动作授权 → OpsBizRoleController → RoleTemplateService → 锁模板 → 写版本、权限明细、范围、审计 → 提交后刷新目录 | 禁止写商家实例或员工授权 |
| 商家浏览 | 角色页 → GET /biz/role-templates → 校验身份与门店 → 筛选开放范围和能力 → 标注已采用 | 目录缓存按租户、主体、门店、能力版本及目录版本隔离，写操作回库复核 |
| 采用 | 店主确认 → BizStaffController → RoleAdoptionService.adopt → 复制到 mch_role 和 mch_role_point → 可选写 mch_grant → 重新获取我的角色 | 授权失败不留下半成品 |
| 商家改名或改权 | 商家角色页 → MerchantRoleServiceImpl → 主体角色加锁 → 校验可委派权限 → 版本递增并审计 → 刷新使用者 | 查询、更新均带主体号，改名不动授权 |
| 分配 | 员工详情 → MerchantStaffServiceImpl.grantStore → 校验员工归属、角色归属、门店、有效期 → mch_grant → 权限版本失效 | 禁止传 OWNER、共享模板码或外主体角色。已迁移旧码必须存在本地定义 |
| 登录与切店 | Token → BizIdentityResolverImpl → 有效成员和门店范围 → 本地角色权限及合法直授 → GET /biz/context → Pocket PermissionSource → 页面和按钮 | staffRoles 展示本地名，owner 取主体身份，perms 控制功能 |
| 业务请求 | Token → 网关动作规则 → 当前有效权限 → 业务服务校验对象、本人任务、交易状态及审批 → 执行或拒绝 | 不查模板版本、状态或来源名称，客户端隐藏不能替代服务端校验 |

### 4.2 有效权限与缓存

先按租户、主体、员工、资源、有效期和状态选取授权。每条角色授权关联相同租户、当前主体、相同编码、未删除的本地角色，读取本地权限。与合法直授权限按动作合并，保留每一项的资源范围。本人配送不能因兼任店长变成代他人送达。禁止任何路径按 MANAGER 等字符串直接获得额外能力，需排查密码重置、员工管理、打印及离线 PIN 等特例。OWNER 只接受真实属主身份。

模板发布和关闭仅失效目录。商家调权、改名、删除、转岗和撤权影响角色或授权版本。沿用 X-Permission-Version 方案，将当前成员、门店、授权集合、角色版本和能力策略版本纳入快照。服务端请求校验最新版本，提交后清缓存并通知刷新，多实例以版本比对兜底。旧授权不得靠 TTL 继续写入。Pocket 切店和换人清空旧上下文。离线回放逐笔重新鉴权。

独立区分三种操作。关闭推荐只影响采用。店主撤销本地授权影响指定员工，要核对其他来源。平台紧急禁用动作需独立授权、审计及服务端强制校验，覆盖模板副本、自建、直授和属主，不能靠删除模板或仅设置 UI 隐藏实现。不可委派与运行禁用也要分开。

### 4.3 从共享角色迁移

1. 基线备份。按目标库核对角色、权限行、授权、历史和版本，记录租户、主体、门店、员工、操作及有效范围。正式库检查 mch_grant，旧环境另核对 mch_store_role 和旧权限存储。同一授权只选实际生效的数据源。冻结共享模板编辑，保持营业。
2. 界定已采用。以有效、未来生效、可恢复的角色授权及可证明的选择记录为依据。旧库全量可见不能推断每家均已采用。零人但有采用记录的保留。无证据的历史角色形成待核对清单，不给所有商家批量添加。新系统采用即落本地角色，零人也可追踪。
3. 对每个租户、主体、角色码读取旧解析器实际生效值。主体自定义同码优先保留，冲突列报告。若源自共享定义，按原编码、原名称、原权限完整复制，标 LEGACY，避免改写员工授权。旧码与推荐模板版本完全一致才记录对应版本，否则保留历史快照且 reviewed_rev 为空。绝不把新版 11 条关联覆盖到全体。OWNER、异常通配、越界码、重名、未知主体或跨主体授权单独复核，未解决的主体不切换。
4. 按主体分批幂等回填。回填写入隔离暂存区，旧解析器不读半成品。切换窗口短暂串行该主体的角色写和授权写，补齐增量并复核基线。逐员工、门店、动作、对象范围对比旧结果与候选结果，额外检查未来授权和零人角色。差异必须解释并获独立确认，禁止隐式增权、降权。
5. 单主体事务完成本地角色、明细、迁移审计和读取模式切换。建议以主体迁移记录或既有开关记录 LOCAL 状态，所有读取点统一判断。旧模式在切换前禁止采用新模板。新模式无本地角色一律拒绝并告警，不能再读共享同码。清理缓存后抽测现金收款、交班、查单、跨店拒绝和改名。全部完成后删去共享回退逻辑，旧行只读留存，停止旧种子重复改权。
6. 回退。切换前丢弃失败暂存批次。切换后尚无本地变更且基线一致时可按主体回退旧读模式。已有改名、调权、删除或授权时冻结管理写入，保留本地模式，回滚至兼容本地读取的应用版本或按日志前向修复。禁止全库恢复覆盖营业期间的新授权。

## §5 实现与需求验收

以下是验收目标和建议命名，实际已执行用例见 §6。数据库锁、唯一键和回填用 MySQL 9 隔离库验证。界面使用店主、两家独立商家、跨店员工及运营只读账号联调。

| AC | 测试方法建议 | 必须观察到的结果 |
|---|---|---|
| AC01 | seedDoesNotReopenTemplates | 两次初始化只开放店长和收银员，手动关闭后重放不恢复 |
| AC02 | catalogChecksAudienceAndStore | 非试点、模块不符、草稿和已关闭均不可直接采用 |
| AC03 | adoptOnceAndRollbackFailedGrant | 双击仅一份，授权失败无残余角色、权限和授权 |
| AC04 | archiveKeepsUnusedAndAssignedRoles | 关闭、归档后零人及在用角色都可查、改、再次分配；重新开放不重复 |
| AC05 | renamePreservesGrantAndHistory | 平台、甲乙商家分别改名，员工展示、历史与有效权限逐项核对 |
| AC06 | applySelectedDiffPreservesLocalEdits | 保留本地名称和开票，仅添加选中的电子收款，旧版本冲突拒绝 |
| AC07 | deletedRoleNeverFallsBack | 有引用拒删，删除后无共享回退，复制不能添加属主权限 |
| AC08 | multiStoreRoleScopesStaySeparate | A 店可收款、B 店拒绝，直授与兼职范围不串用 |
| AC09 | migrateWithoutPermissionDrift | 同码、待生效、零人及多店样本逐项一致，重复回填无新增 |
| AC10 | closeAndAdoptSerialize | 关闭和采用并发只出现合法顺序，审计完整，独立禁用能阻断旧缓存动作 |

## §6 第一阶段执行记录

### 6.1 代码与设计对账

| 任务 | 本轮交付 | 后续验收 |
|---|---|---|
| DB1 | [V7](../../backend/shop-app/src/main/resources/db/n_base/V7__role_catalog.sql) 在 n_base 创建五张模板及审计表、一张主体切换表并扩展 mch_role。11 模板，店主仍取 owner。首批开放 MANAGER、CLERK。 | V7 是一次性结构迁移，不能反复执行。生产前需校验名称唯一键、旧数据合法性、数据库权限、部署版本号及备份 |
| DB2 | [20 号过程](../../deploy/ume/n-base-four-domains/20-role-local.sql)、[前后快照](../../deploy/ume/n-base-four-domains/role-grant-snapshot.sql)、[22 号新主体触发器](../../deploy/ume/n-base-four-domains/22-new-subject-local.sql) | 仅隔离库，历史零人采用缺少凭据、非 STORE 授权、未知码及异常记录需按主体清理 |
| BE1 | [RoleCatalog 接口](../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/RoleCatalog.java) 和 [实现](../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/RoleCatalogImpl.java)，OpsRoleTemplateController、BizRoleTemplateController、[V770](../../backend/shop-app/src/main/resources/db/migration/V770__role_catalog_api.sql) | 权限码按 BizPerms.assignableCodes 校验。行业、套餐、数据库功能点实时交集、审批和独立运营读写权限仍待实现，暂不开行业模板 |
| BE2 | 主体标记决定列表、分配、登录及管理权限是否允许共享回退。旧 PUT 入口已拒绝。GET /biz/context 增加 staffRoleNames，名称按本地角色码返回。店长来源保护覆盖采用后的新编码 | 待验证真实商户的旧客户端、跨店、转岗并发与版本撤销。保留未切换主体的共享读取 |
| OPS | [角色模板页签](../../ops-web/app/iam/biz-roles.tsx) 支持草稿、勾选权限、发布、全量或名单开放、关闭、归档、恢复、历史和采用统计。[21 号脚本](../../deploy/ume/n-base-four-domains/21-role-template-menu.sql) 沿用角色管理受权范围 | 菜单用四字简称“角色模板”。首版复用 iam:role:grant。分类、说明、排序编辑、人工变更原因与审计查询界面待补 |
| POS | Pocket android/core/common/RoleTemplate.kt → feature/auth/RemoteRolePermsSource → RolePermissions → app/AppRoleTable → feature/staff/RolesController 与 RolesScreen。支持采用、改名、选择性应用差异和员工本地岗位名展示 | 采用与分配分两步。待补一键采用并授权、升级影响人数、独立忽略提醒、离线与多门店真机回归 |

实际采用返回 roleCode，接着刷新我的角色。模板编号由运营填入，服务端拒绝 OWNER。名称沿用现有 16 字限制。采用与应用按主体、操作人及请求号去重，运营写操作按 lockVersion 防止覆盖。平台操作审计记录动作类型，未提供自由填写原因。差异升级仅允许用户选取服务端计算的增删项。迁移时无确切历史版本的角色采用两栏比较。确认不勾选也会前移已审阅版本。旧共享角色改动的后台接口已冻结，新界面只维护模板。

### 6.2 迁移操作与停止条件

1. 目标表以实际数据源为准。n_base 检查 mch_role、mch_role_point、mch_grant、mch_store、mch_entity；n_common 检查 sys_api_resource、sys_api_action_rule、sys_function_point、sys_role_point。确认 02-migrate.sql 已将 backend_status 扩至 16 字符。按租户、主体和 TRIM(name) 查重。先将共享与本地角色、权限、授权、门店关系、旧版本及菜单完整备份并验证可恢复。
2. 执行 n_base V7 一次，安装 20 号过程。对网关配置库应用 V770，核对 4 条业务接口均要求 biz:store:admin。通过已有运营端资源扫描登记五个运营接口，并核对 iam:role:grant。部署兼容服务和客户端之后再执行 21 号菜单授权。切换前禁止旧写。旧模式主体仍显示共享列表且无法采用。
3. 选试点主体，冻结该主体角色与员工授权写入。以同一 UTC 时间设置 @as_of 和 @subject_no，分别在执行 CALL migrate_local_roles('主体编号') 前后运行 role-grant-snapshot.sql，使用相同 MySQL 客户端参数 -BN 将输出保存到受限目录并逐行 diff。普通业务继续按已提交权限运行。过程按主体单事务提交。缺失定义、授权范围未解决、权限异常或键冲突会中止。禁止直接写 mch_role_local 跳过复制。
4. 快照覆盖 STORE 角色和直授的定义、时间、状态及权限，不是所有业务守卫的替代验证。另查无所属门店的历史记录、非 STORE 直授、零人已采用凭证、跨店切换、其他来源仍有权的员工。数字或明细不符停止下一主体，保留证据按 §4.3 恢复；过程提交后的快照差异不会自动回滚。
5. 店主在两家试点商户分别采用并改名，验证平台更新、删除和重新开放。登录实际员工执行建单、现金、交班、店长查单及相应业务入口。未通过不得全量。新开户切换独立于存量过程，仅在全节点和客户端已兼容后执行 22 号脚本。若需暂停新开户自动切换，仅停用该触发器，不清空历史标记。

### 6.3 验证记录

- AC01、02、03、04、05、06、10 的服务层覆盖见 RoleCatalogTest.adoptionIsIndependentOfPublicationAndClosure，直接调用服务并使用 H2。覆盖试点范围、重复采用、旧版本冲突、选择性接受和关闭后副本不变。尚未验证真实 MySQL 并发事务。
- AC07、08 的局部覆盖见 LoginRoleRevisionTest、RolePointCacheTest、PasswordTargetTest、MerchantRoleFlowTest、BizRoleSingleSourceFlowTest。接口和权限登记见 BizEndpointPermTest、BizResourceIndexTest、BizP0PolicyTest。完整门店联网流程待验收。
- AC09 及菜单、授权脚本由 [scripts/test-role-catalog.sh](../../scripts/test-role-catalog.sh) 在本机 MySQL 9.7.4 的随机临时库执行，结束自动清理。输出如下。

```text
PASS: catalog, future grants, local precedence, retry, rollback, no resurrection
PASS: API rules, operations menu, new subject opt-in
```

- 运营端 Node 22.22.0 下 npm run typecheck 返回 0，Vitest 全套 168 个测试文件、1503 项通过。界面清单 347 项通过。未连接真实运营后端进行浏览器操作。
- Pocket 9f280253 上执行 ./gradlew --offline :feature:auth:testDebugUnitTest :feature:staff:testDebugUnitTest :app:assembleDebug。认证模块 236 项，员工模块 72 项，均无失败和跳过。未发布或安装到共用模拟器。
- 测试数据库脚本以本次接口和平台表变更为限。仓库全量 gen-test-schema.py 额外生成大量无关旧交易表变化，本次未纳入；平台库生成脚本与 MySQL 方言投影已同步。
- 服务端 Java 21 使用原会话同版 inventory-api 依赖，执行 shop-app -am 的上述定向用例，shop-merchant 2 项、shop-app 47 项。Maven 输出如下。

```text
Tests run: 2, Failures: 0, Errors: 0, Skipped: 0
Tests run: 47, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

以上为首轮本地验证记录。后续试点结果见下节。

## 7. P1 试点记录（2026-12-17）

81 环境升级前完成全库备份、校验和独立恢复演练。迁移前后逐行比较 247 条原有授权及 18 条隔离测试授权，摘要一致。原有 762 个主体和 1 个测试主体已完成本地角色初始化。合并主分支后模板接口脚本编号顺延到 V770，试点已手工执行同内容脚本，升级时需先核对执行记录。

运营端以本地生产构建连接 81 服务，使用隔离账号发布名单内模板。Pocket Android 模拟器采用后，平台修改名称并发布新增权限，商家仅接受权限变更，保留本地名称。关闭和归档后已采用角色仍可见，新采用被拒绝。存量店员保留 18 项权限，旧会话权限一致。另验证跨店拒绝、重复采用、版本冲突及新员工采用店长模板后的单店授权与撤销。
