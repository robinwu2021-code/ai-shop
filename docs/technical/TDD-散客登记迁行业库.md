# TDD-散客登记迁行业库

状态：已确认，实现中（2026-12-23 用户按建议批准 D1–D7；第 1 步零售停读已写完，已合入 v2，未上线）
关联需求：[美业-任务清单](美业-任务清单.md) 3.17、[美业-功能接口库表对齐](美业-功能接口库表对齐.md) Q08（节点 N201、N307）
档位：动库表和域间端口
创建：2026-12-23 · 最后更新：2026-12-23

**要做的事**：散客登记从会员库 `n_member.mbr_guest_registration` 迁到行业库 `n_industry.ind_guest_registration`，由美业插件读写；零售查顾客订单不再读它。

**依据范围**：代码以本分支 `60f6029c1e`（与当时的 `origin/v2` 一致）为准。没有连任何数据库；库里的情况都引自已有文档，标了「待核对」的要在执行前查。

## §0 对账一 · 需求 → 设计

没有对应的 PRD，验收标准写在这里。

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 店员登记散客，得到散客号和一次性认领令牌；同一请求重发，返回同一散客号和同一令牌，只有一行登记 | 美业 `GuestRegistrationServiceImpl#registerGuest`；`bty_reception_operation` 防重 |
| AC2 | 散客出示令牌并核验账号后认领成功；登记、认领回执、接待操作三者同时成功或同时不变 | 同上 `#claimGuest`，一个行业事务 |
| AC3 | 迁移前登记、迁移后才认领的散客，手里的旧令牌照样能用 | 令牌摘要原样搬；加密固定串与密钥不变 |
| AC4 | 其他主体、其他门店或没有顾客权限的店员，读不到也认领不了 | `ReceptionAccess#customer`；查询条件带主体、门店 |
| AC5 | 没开美业插件的部署，顾客的订单列表、详情、付款方式、确认收货都正常 | `OrderCustomerAccess` 去掉对散客登记的读取 |
| AC6 | 联系方式和令牌不出现明文：表、接待操作、日志、审计都没有 | §2.4 |
| AC7 | 搬迁后新旧两表逐列一致；任意一步中断，重跑能接着做，不产生重复行 | §2.6 |
| AC8 | 美业对外接口的地址、入参、返回不变，Pocket 不用改 | `BizGuestRegistrationController` 不动 |

**孤立项**：没有缺落点的 AC。§2.5「文档改一致」不对应 AC，它是任务本身要求的。

**不做**：查看散客联系方式的功能；合并 `bty_guest_claim_receipt`；散客单改挂认领后的账号；餐饮使用散客登记。

## §1 现状与影响面

![散客登记现在和迁移后由谁读写](diagrams/guest-registration-ownership.svg)

### 1.1 写入

路径省略：会员包 = `backend/shop-core/src/main/java/ai/neargo/shop/member/`，美业核心 = `backend-plugins/shop-industry-beauty/beauty-core/src/main/java/ai/neargo/shop/beauty/`。

| 位置 | 做什么 |
|---|---|
| 会员包 `service/impl/MemberGuestRegistrationServiceImpl.java` | 登记、核验、认领、查当前认领；主库事务 |
| 会员包 `mapper/MemberGuestRegistrationMapper.java` | 走**默认主库**，没有标成会员营销库的 Mapper |
| 会员包 `service/impl/ExistingMemberGuestRegistration.java` | 配了 `shop.member.guest.existing-schema` 才启用：用主库连接跨库写 `n_member.mbr_guest_registration`，防重放在主库的请求防重表。.81 走的是这条（`deploy/ume/v2-166-release/beauty81/run.sh:17`） |
| 会员包 `config/MemberGuestCrypto.java` | 联系方式、令牌的加密和摘要。`MemberGradeServiceImpl.java:110` 也用它的 `hash` 生成等级规则号 |
| 会员包 `port/MemberGuestRegistrationPortImpl.java` | 端口实现，转给上面的服务 |
| `backend/shop-app/.../portal/internal/InternalGuestRegistrationController.java` | 七个内部接口 `/internal/guest-registration/*`，给独立部署的美业用 |

写入只由美业发起。没有别的业务调登记或认领。

### 1.2 读取

| 读的一方 | 位置 | 读什么 |
|---|---|---|
| 零售 | `shop-core/.../trade/order/service/query/OrderCustomerAccess.java`，被 `OrderServiceImpl.java:2246`（付款方式）、`:2805`（详情）、`:3028`（列表）、`:3358`（确认收货）调用 | 当前账号认领过的全部散客。**每次都读，读失败就报「结账依赖不可用」**，与顾客有没有认领过无关 |
| 零售 | 同目录 `MybatisStoreOrderReadStore.java:89–176`、`CustomerReadScope.java` | 用上面的结果匹配历史散客单 |
| 美业接待 | 美业核心 `policy/ReceptionIdentity.java:36、:92`、`service/impl/ReceptionCoordinator.java:86、:279` | 散客是否存在、令牌是否有效 |
| 美业预约 | `service/impl/AppointmentPreparation.java:78、:112` | 散客身份 |
| 美业认领 | `service/impl/GuestRegistrationServiceImpl.java`、`ServiceOperationRecoveryServiceImpl.java:51` | 登记当前状态 |
| 美业顾客看工单 | `service/impl/WorkOrderServiceImpl.java:83–94` | 这个散客是否归当前账号 |
| 美业顾客看服务记录 | `service/impl/ServiceHistoryServiceImpl.java:94` | 当前账号认领过的散客 |
| 美业独立部署 | `beauty-channel/.../port/RemoteGuestRegistrationPort.java`、`config/BeautyMerchantClientConfiguration.java:71` | 经内部接口读写 |
| 会员营销 | 无（只是代码放在会员包里） | — |
| 餐饮 | 无。餐饮代码里的 `GUEST`、`guest_session` 是入桌顾客，另一回事 | — |

另外三个事实影响方案：

- 联系方式只写不读：代码里没有一处解密 `contact_cipher`。
- 零售能匹配的只有「美业、线下人工登记、`customer_kind='GUEST'`」的历史单。现在没有代码再写这种单，新的店内单写 `WALK_IN`（`StoreOrderServiceImpl.java:565`），顾客端本来就查不到。
- 端口上的 `resolveClaimedCustomer` 已经没有业务调用方，原调用方 `CounterCustomerOwnerBridge` 已删除。

### 1.3 库表

| 问题 | 结论 |
|---|---|
| `ind_guest_registration` 有没有建表语句 | **没有**。美业 V1–V7、`deploy/ume` 脚本、设计 DDL `06-n_industry.sql` 都没有 |
| 设计 DDL 怎么写 | 只在 `design/schema/ddl/07-n_member-待迁出.sql:177–211`，用旧名 `mbr_guest_registration`，注明目标是行业库、原样保留防重列 |
| 旧表由谁建 | 只有旧全量迁移 `V597`（表）、`V602:220`（索引）。`db/n_base`、`db/n_member`、`db/n_trade` 都没有，**按模块新建的库里没有这张表，顾客查订单会报依赖不可用** |
| .61 现场（引自文档，待核对） | 比 `V597` 少 `key_hash`、`request_hash`、`claim_token_cipher`、`claim_key_hash`、`claim_request_hash`，没有唯一键，多一列没人读的 `claim_revision`；`tenant_no` 可空；`updated_at` 是 `timestamp` |
| 行数 | 任务给的是 12-23 有 16 行；文档里另有 12、13、18，是不同时间的快照或估计。以执行时 `COUNT(*)` 为准 |

### 1.4 Q08 的结论哪里站得住、哪里要改

**归行业库，站得住**，而且比当初更充分：现在只有美业在登记和认领。要改的是配套说法：

| 原来的说法（对齐动作 ②） | 问题 | 改成 |
|---|---|---|
| 宿主柜台开单也用它，所以是共用表 | 那段代码已删，现在只有美业用 | 归行业库是因为它服务于行业的到店接待；`ind_` 留给以后餐饮等行业共用 |
| 结构照抄 `V597`，保留防重列和唯一键 | 现场的 16 行没有这些非空列，补不出真实值；美业接待操作表已有防重 | 不带防重列 |
| 宿主 Mapper 标成行业表、服务换行业事务 | 行业库没配时，句柄会回落到主库。没有行业插件的部署就会去主库找一张不存在的表，**顾客查订单全部失败** | 读写搬进美业插件；零售不再读 |
| 没有前置，可以先做 | 零售每次查订单都读它 | 先改零售，再换表 |

### 1.5 不受影响的

美业对外接口、Pocket、餐饮插件、会员档案与等级、`auth_ticket` 核验方式、交易库结构和数据。等级规则号的算法不能变，变了会给已有主体生成新号。

## §2 方案

### 2.1 契约变更

- **对外端点**：不变。`POST /biz/x/beauty/guest-registration/create`、`/claim` 的入参与返回不动。
- **内部端点**：删除 `/internal/guest-registration/*` 七个。
- **域间端口**：删除 `spi.member.GuestRegistrationPort`、`GuestRegistrationInternalApi`。账号核验仍走已有的 `CustomerIdentityPort`。
- **库表**：新增 `n_industry.ind_guest_registration`；退役 `mbr_guest_registration`。`bty_reception_operation` 结构不变，动作多一个取值 `REGISTER_GUEST`。
- **迁移号**：美业 Flyway，**取下一个可用号**。
- **权限码**：不变，仍用 `BizPerms.CUSTOMER`。
- **i18n 词条**：不变。
- **配置项**：删除 `shop.member.guest.existing-schema`。`shop.member.guest.credential-key` 名称和值都不变，改由美业插件读取。

### 2.2 谁写、谁读

| 域 | 迁移后 |
|---|---|
| 美业插件 | 唯一写入方，也直接读。登记、核验、认领、查归属都在插件内完成，走行业库句柄和行业事务 |
| 会员 | 不再持有散客登记。只负责核验账号：插件调 `CustomerIdentityPort` 拿到账号号 |
| 零售 | 不读、不写。顾客查订单只按账号匹配 |
| 会员营销 | 不涉及。会员包删掉登记代码后，「没绑库的 Mapper」少一个 |
| 餐饮 | 现在不用。以后要用，先定共用表由谁写，再在餐饮插件里接，不经宿主 |

**各种部署的处理**

| 部署 | 有没有这张表 | 散客怎么办 |
|---|---|---|
| 纯零售 | 不建 | 店内单记 `WALK_IN`，不需要登记 |
| 只开餐饮 | 不建 | 入桌顾客用餐饮自己的入桌会话 |
| 开了美业 | 美业迁移建；缺表时拒绝启动，与其他美业表一致 | 用散客登记 |
| 美业独立部署 | 同上，建在美业连的行业库 | 插件直接读写，不再经宿主内部接口；账号核验仍经内部接口 |

**历史散客单的取舍**：零售停读后，顾客认领过的散客历史单不再出现在顾客端订单里；商家端不受影响，单据也不动。先查受影响的单数：

```sql
SELECT g.state, COUNT(*) AS cnt
  FROM n_trade_full.ord_store_order o
  JOIN n_member.mbr_guest_registration g
    ON g.guest_no COLLATE utf8mb4_bin = o.guest_no COLLATE utf8mb4_bin
   AND g.entity_no COLLATE utf8mb4_bin = o.entity_no COLLATE utf8mb4_bin
   AND g.store_no COLLATE utf8mb4_bin = o.store_no COLLATE utf8mb4_bin
 WHERE o.customer_kind = 'GUEST' AND o.admission_kind = 'MANUAL_OFFLINE' AND o.caller = 'BEAUTY'
 GROUP BY g.state;
```

`CLAIMED` 是现在能看到、停读后看不到的单；`REGISTERED` 是以后认领了也看不到的单。

**已定：停读，不保留可见（D1）。**没采用的备选做法是：在 `spi.industry` 加一个只读端口 `GuestClaimQueryPort#currentClaims`，由美业插件实现。零售按「有没有实现」区分：没有实现返回空集，照常查订单；有实现但调用失败才报依赖不可用。其余设计不变，多两处代码（端口、插件实现），独立部署还要多一个内部接口。

### 2.3 表结构

按 12-22 的字段标准写。

```sql
CREATE TABLE IF NOT EXISTS `ind_guest_registration` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '登记所属主体',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '登记所属门店',
  `guest_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '散客号，对外标识',
  `display_name` varchar(80) DEFAULT NULL COMMENT '散客自报的称呼',
  `contact_cipher` text CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '联系方式密文（AES-GCM），不存明文',
  `claim_token_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '认领令牌的摘要，认领时比对',
  `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '状态：REGISTERED 已登记、CLAIMED 已认领',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '登记人编号',
  `actor_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '登记人账号类型：MCH 商户账号、USR 平台账号',
  `claimed_user_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '认领到的账号；未认领为空',
  `claimed_at` datetime(3) DEFAULT NULL COMMENT '认领时间；未认领为空',
  `claim_actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '经办认领的店员编号；未认领为空',
  `claim_actor_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '经办认领的店员账号类型；未认领为空',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '登记时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `version` bigint NOT NULL DEFAULT 1 COMMENT '登记版本：已登记为 1，已认领为 2',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常、1 已删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ind_guest_registration_no` (`tenant_no`, `guest_no`),
  KEY `idx_ind_guest_registration_claim` (`tenant_no`, `claimed_user_no`, `status`, `entity_no`, `store_no`, `guest_no`),
  CONSTRAINT `ck_ind_guest_registration_status` CHECK (
    (`status` = 'REGISTERED' AND `version` = 1 AND `claimed_user_no` IS NULL AND `claimed_at` IS NULL
      AND `claim_actor_no` IS NULL AND `claim_actor_kind` IS NULL)
    OR (`status` = 'CLAIMED' AND `version` = 2 AND `claimed_user_no` IS NOT NULL AND `claimed_at` IS NOT NULL
      AND `claim_actor_no` IS NOT NULL AND `claim_actor_kind` IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='散客登记与一次性认领';
```

与旧表相比：

| 旧列 | 处理 | 原因 |
|---|---|---|
| `key_hash`、`request_hash`、`claim_key_hash`、`claim_request_hash` | 不带 | 防重由 `bty_reception_operation` 承担，业务表不放防重数据 |
| `claim_token_cipher` | 不带 | 只为重发时返回同一令牌，改放接待操作的结果里 |
| `claim_revision` | 不带 | 没有代码读，`version` 已表达 |
| `actor_realm`、`claim_actor_realm` | 不带 | 只可能是商家端 |
| `state` | 改名 `status` | 统一状态列写法 |

- 版本号只有 1 和 2，是因为 `WorkOrderServiceImpl`、`ServiceHistoryServiceImpl`、认领回执都按「认领后为 2」判断。
- 状态值在实体里用常量，代码和注解 SQL 都引用常量。
- 用 `IF NOT EXISTS`，是因为场景测试的 `BeautyIndustrySharedTables` 会先按设计稿建 `ind_*` 表。表已存在时迁移不会补列，所以还要靠启动时的列核对兜底。
- 本机、测试库有 `bty_flyway_history` 时，加了新迁移的库不能再起旧包（旧包要求版本正好等于它的 `LATEST`）。.61 没有这张历史表，不受此限。

### 2.4 个人信息

| 数据 | 存法 |
|---|---|
| 联系方式 | 只存密文。沿用 AES-GCM，附加校验内容是固定串 `member-guest-v1` 加租户、主体、门店、散客号、用途，**不含表名和库名，所以密文可以原样搬**。固定串和密钥一字不能改 |
| 称呼 | 明文，允许为空。它是散客自报的称呼，接待时要显示 |
| 认领令牌 | 登记表只存摘要。明文只在登记返回时给一次，密文放接待操作的结果里，供同一请求重发时返回 |
| 接待操作 `REGISTER_GUEST` | `frozen_payload` 不放联系方式和称呼；请求摘要用带密钥的 HMAC，沿用固定串 `member-guest-registration-request-v1`，避免从摘要反推手机号 |
| 日志、审计 | 只记散客号和账号号 |
| 同意 | 登记必须 `consent=true` 才受理，与现在一致，不另存 |

等级规则号用的 `hash` 留在会员包，改成独立小工具，算法和结果不变。

### 2.5 关键流程

**登记**：校验权限 → 一个行业事务内写接待操作（`REGISTER_GUEST`）、写登记行、把结果（散客号、令牌密文）落到操作上 → 解密令牌返回。三步同库同事务，不存在「登记成功但结果不知道」。并发的同一请求由接待操作的唯一键拦住，失败的一方读已有结果；同键但内容不同，报冲突。

**认领**：

1. 校验权限；同一请求已完成的，直接返回原结果。
2. 在事务外经 `CustomerIdentityPort` 核验账号，得到账号号。
3. 一个行业事务受理接待操作（`CLAIM_GUEST`，与现在一样）。
4. 另一个行业事务：锁登记行 → 比对令牌、状态、版本 → 改为 `CLAIMED`、版本 2 → 写认领回执 → 操作置为成功 → 记审计。

第 3 步后中断：登记仍是 `REGISTERED`，恢复时提示重新核验身份，与现在一致。第 4 步要么全成要么全不成。登记已被别的账号认领，报冲突。

**顾客看自己的工单和服务记录**：插件直接查本表，条件是租户、账号、`status=CLAIMED`；工单再加主体、门店、散客号。

实现时要守住：接待操作只经 `ReceptionSteps` 写（`ReceptionStepsBoundaryTest` 有约束）；新 Mapper 继承 `IndustryTableMapper`。

### 2.6 迁移步骤

![散客登记换表的步骤](diagrams/guest-registration-cutover.svg)

**顺序**：零售停读可以更早单独上线；建新表**必须早于**新包，否则美业启动核对缺表会拒绝启动；删旧表必须晚于新包稳定。

**事务**：.61 上两个库在同一实例（待核对），一条跨库 `INSERT … SELECT` 自己是一个事务，但「建表、搬数据、换包」不是。所以不依赖跨库事务：脚本都能重复执行，中断后从当前步骤重跑，以第 4 步的差异为 0 作为唯一放行条件。如果两库不在同一实例，改为导出旧表、导入行业库的临时表，再执行同样的语句。

**第 0 步 · 预检与备份**

```sql
SELECT VERSION(), @@hostname, @@port, @@session.time_zone, @@global.time_zone;
SHOW CREATE TABLE n_member.mbr_guest_registration;

SELECT state, version, deleted, COUNT(*) AS cnt, MIN(created_at), MAX(updated_at)
  FROM n_member.mbr_guest_registration GROUP BY state, version, deleted;

-- 必须没有结果：散客号重复
SELECT COALESCE(NULLIF(tenant_no, ''), 'MAIN') AS t, guest_no, COUNT(*)
  FROM n_member.mbr_guest_registration GROUP BY t, guest_no HAVING COUNT(*) > 1;

-- 必须为 0：搬过去会违反新表约束的行
SELECT COUNT(*) FROM n_member.mbr_guest_registration
 WHERE deleted <> 0 OR guest_no IS NULL OR entity_no IS NULL OR store_no IS NULL
    OR actor_no IS NULL OR actor_kind IS NULL OR created_at IS NULL OR updated_at IS NULL
    OR claim_token_hash IS NULL OR CHAR_LENGTH(claim_token_hash) <> 64
    OR COALESCE(actor_realm, '') <> 'MERCHANT'
    OR NOT COALESCE(
         (state = 'REGISTERED' AND version = 1 AND claimed_user_no IS NULL AND claimed_at IS NULL
           AND claim_actor_no IS NULL AND claim_actor_kind IS NULL)
      OR (state = 'CLAIMED' AND version = 2 AND claimed_user_no IS NOT NULL AND claimed_at IS NOT NULL
           AND claim_actor_no IS NOT NULL AND claim_actor_kind IS NOT NULL AND claim_actor_realm = 'MERCHANT'), FALSE);

-- 时区：没认领过的行，两个时间写入时相同，差值应为 0
SELECT TIMESTAMPDIFF(SECOND, created_at, updated_at) AS diff_seconds, COUNT(*)
  FROM n_member.mbr_guest_registration WHERE state = 'REGISTERED' GROUP BY diff_seconds;
```

- `updated_at` 是 `timestamp`，读出来会随会话时区变。差值不为 0 时，把执行会话的 `time_zone` 设成让差值为 0 的值，后面每一步都用它。
- 备份旧表，**打开备份文件确认有 `INSERT` 行**再往下走。
- 确认 .81 新包拿到的 `credential-key` 与旧包是同一个值，只比对，不打印。
- 有不合约束的行就停下，逐行查明原因，不在脚本里猜着补。

可退回：没有改动。

**第 1 步 · 建新表**

.61 应用账号没有建表权限，由 root 手工执行迁移文件；执行前补 `SET NAMES utf8mb4;`，否则中文注释会乱码。确认应用账号能读写新表。

```sql
SHOW CREATE TABLE n_industry.ind_guest_registration;
SELECT COUNT(*) FROM n_industry.ind_guest_registration;   -- 0
```

可退回：旧包不认识这张表，留着无影响；空表可直接删。

**第 2 步 · 先搬一遍（旧包仍在运行）**

```sql
START TRANSACTION;
INSERT INTO n_industry.ind_guest_registration
  (tenant_no, entity_no, store_no, guest_no, display_name, contact_cipher, claim_token_hash, status,
   actor_no, actor_kind, claimed_user_no, claimed_at, claim_actor_no, claim_actor_kind,
   created_at, created_by, updated_at, updated_by, version, deleted)
SELECT COALESCE(NULLIF(g.tenant_no, ''), 'MAIN'), g.entity_no, g.store_no, g.guest_no, g.display_name,
       g.contact_cipher, g.claim_token_hash, g.state, g.actor_no, g.actor_kind, g.claimed_user_no, g.claimed_at,
       g.claim_actor_no, g.claim_actor_kind, g.created_at, g.created_by, g.updated_at, g.updated_by, g.version, 0
  FROM n_member.mbr_guest_registration g
 WHERE NOT EXISTS (SELECT 1 FROM n_industry.ind_guest_registration t
                    WHERE t.tenant_no = COALESCE(NULLIF(g.tenant_no, ''), 'MAIN') COLLATE utf8mb4_bin
                      AND t.guest_no = g.guest_no COLLATE utf8mb4_bin);

UPDATE n_industry.ind_guest_registration t
  JOIN n_member.mbr_guest_registration g
    ON t.tenant_no = COALESCE(NULLIF(g.tenant_no, ''), 'MAIN') COLLATE utf8mb4_bin
   AND t.guest_no = g.guest_no COLLATE utf8mb4_bin
   SET t.status = g.state, t.claimed_user_no = g.claimed_user_no, t.claimed_at = g.claimed_at,
       t.claim_actor_no = g.claim_actor_no, t.claim_actor_kind = g.claim_actor_kind,
       t.updated_at = g.updated_at, t.updated_by = g.updated_by, t.version = g.version
 WHERE t.status = 'REGISTERED' AND g.state = 'CLAIMED';
COMMIT;
```

旧表的行只会新增，或从已登记变成已认领，这两条语句覆盖全部变化。中断后整段重跑。

可退回：清空新表即可（此时没有程序在用它）。

**第 3 步 · 停 .81 旧包**

停之前先看有没有停在半路的认领：

```sql
SELECT action, phase, COUNT(*) FROM n_industry.bty_reception_operation
 WHERE action = 'CLAIM_GUEST' AND phase NOT IN ('SUCCEEDED', 'REJECTED') GROUP BY action, phase;
```

有也不阻塞：登记已是 `CLAIMED` 的，新包能接着收尾；仍是 `REGISTERED` 的，重新核验身份即可。停包后确认没有别的实例还在写旧表（.80 的 v2 实例也要查）。

可退回：起旧包。

**第 4 步 · 补搬并核对**

重跑第 2 步，再核对。**两条都必须为 0 才能起新包**：

```sql
-- 旧表有而新表没有，或任一列不同
SELECT COUNT(*) FROM n_member.mbr_guest_registration g
  LEFT JOIN n_industry.ind_guest_registration t
    ON t.tenant_no = COALESCE(NULLIF(g.tenant_no, ''), 'MAIN') COLLATE utf8mb4_bin
   AND t.guest_no = g.guest_no COLLATE utf8mb4_bin
 WHERE t.id IS NULL
    OR NOT (t.entity_no <=> g.entity_no COLLATE utf8mb4_bin)
    OR NOT (t.store_no <=> g.store_no COLLATE utf8mb4_bin)
    OR NOT (t.display_name COLLATE utf8mb4_bin <=> g.display_name COLLATE utf8mb4_bin)
    OR NOT (t.contact_cipher <=> g.contact_cipher COLLATE utf8mb4_bin)
    OR NOT (t.claim_token_hash <=> g.claim_token_hash COLLATE utf8mb4_bin)
    OR NOT (t.status <=> g.state COLLATE utf8mb4_bin)
    OR NOT (t.actor_no <=> g.actor_no COLLATE utf8mb4_bin)
    OR NOT (t.actor_kind <=> g.actor_kind COLLATE utf8mb4_bin)
    OR NOT (t.claimed_user_no <=> g.claimed_user_no COLLATE utf8mb4_bin)
    OR NOT (t.claimed_at <=> g.claimed_at)
    OR NOT (t.claim_actor_no <=> g.claim_actor_no COLLATE utf8mb4_bin)
    OR NOT (t.claim_actor_kind <=> g.claim_actor_kind COLLATE utf8mb4_bin)
    OR NOT (t.created_at <=> g.created_at) OR NOT (t.updated_at <=> g.updated_at)
    OR NOT (t.version <=> g.version);

-- 新表多出来的行
SELECT COUNT(*) FROM n_industry.ind_guest_registration t
 WHERE NOT EXISTS (SELECT 1 FROM n_member.mbr_guest_registration g
                    WHERE g.guest_no COLLATE utf8mb4_bin = t.guest_no
                      AND COALESCE(NULLIF(g.tenant_no, ''), 'MAIN') COLLATE utf8mb4_bin = t.tenant_no);
```

记下旧表的 `COUNT(*)` 和 `MAX(updated_at)`，第 6 步要用。可退回：起旧包，旧表没变。

**第 5 步 · 起新包，切读写**

启动参数去掉 `--shop.member.guest.existing-schema=n_member`，确认 `credential-key` 仍在。冒烟：登记一位散客，重发一次得到相同结果，认领，用认领账号看服务记录；再打开顾客端订单列表。新登记应只出现在新表。

可退回：能，但要先补数据。顺序是停新包 → 把新增的登记和认领补回旧表 → 核对（同第 4 步）→ 带原参数起旧包：

```sql
START TRANSACTION;
INSERT INTO n_member.mbr_guest_registration
  (tenant_no, entity_no, store_no, guest_no, actor_no, actor_realm, actor_kind, contact_cipher, display_name,
   claim_token_hash, state, claimed_user_no, claimed_at, claim_actor_no, claim_actor_realm, claim_actor_kind,
   claim_revision, created_at, created_by, updated_at, updated_by, version, deleted)
SELECT t.tenant_no, t.entity_no, t.store_no, t.guest_no, t.actor_no, 'MERCHANT', t.actor_kind, t.contact_cipher,
       t.display_name, t.claim_token_hash, t.status, t.claimed_user_no, t.claimed_at, t.claim_actor_no,
       IF(t.status = 'CLAIMED', 'MERCHANT', NULL), t.claim_actor_kind, t.version - 1,
       t.created_at, t.created_by, t.updated_at, t.updated_by, t.version, 0
  FROM n_industry.ind_guest_registration t
 WHERE NOT EXISTS (SELECT 1 FROM n_member.mbr_guest_registration g
                    WHERE g.guest_no COLLATE utf8mb4_bin = t.guest_no
                      AND COALESCE(NULLIF(g.tenant_no, ''), 'MAIN') COLLATE utf8mb4_bin = t.tenant_no);

UPDATE n_member.mbr_guest_registration g
  JOIN n_industry.ind_guest_registration t
    ON g.guest_no COLLATE utf8mb4_bin = t.guest_no
   AND COALESCE(NULLIF(g.tenant_no, ''), 'MAIN') COLLATE utf8mb4_bin = t.tenant_no
   SET g.state = t.status, g.claimed_user_no = t.claimed_user_no, g.claimed_at = t.claimed_at,
       g.claim_actor_no = t.claim_actor_no, g.claim_actor_realm = 'MERCHANT',
       g.claim_actor_kind = t.claim_actor_kind, g.claim_revision = COALESCE(g.claim_revision, 0) + 1,
       g.updated_at = t.updated_at, g.updated_by = t.updated_by, g.version = t.version
 WHERE g.state = 'REGISTERED' AND t.status = 'CLAIMED';
COMMIT;
```

退回时的核对用第 4 步两条语句，只把三个时间列的比较改成按秒：`CAST(t.claimed_at AS DATETIME) <=> g.claimed_at`，`created_at`、`updated_at` 同样写。旧表时间列只到秒，新表到毫秒，按原样比会一直有差异。退回后再次切换，也用按秒的写法核对。

切换（或退回）前后，同一次登记请求若恰好跨过换包重发，防重记录不在同一处，会多出一条没人认领的登记。不影响已有数据，不做处理。

**第 6 步 · 停写旧表并观察**

新包没有写旧表的代码。观察期内旧表的行数和 `MAX(updated_at)` 必须与第 4 步记录的一致，变了说明还有旧实例在写。然后收回应用账号对旧表的写权限（如果是按表授权）。

**第 7 步 · 旧表改名**

```sql
RENAME TABLE n_member.mbr_guest_registration TO n_member.zz_mbr_guest_registration_20261223;  -- 日期用执行当天
```

改名后仍正常运行，说明没有遗漏的读取。可退回：改回原名；要起旧包，还要按第 5 步补数据。

**第 8 步 · 删旧表**

再备份一次并确认有 `INSERT` 行，核对旧表的散客号都在新表里，由用户批准后执行 `DROP TABLE`。之后只能从备份恢复。旧防重表里的登记回执含令牌密文，按那张表自己的保留期清理，不单独处理。

**中断后怎么接着做**

| 断在哪 | 当时的状态 | 接着做 |
|---|---|---|
| 1 | 表可能已建 | `SHOW CREATE TABLE` 看结构：对就继续；不对且为空，删掉重建 |
| 2、4 | 事务没提交，自动撤销 | 整段重跑，再核对 |
| 3 与 5 之间 | 服务停着，旧表完整 | 赶时间就起旧包，下次从第 2 步重来；否则继续第 4 步 |
| 5 起不来 | 新表没有新写入 | 起旧包 |
| 5 之后发现问题 | 新表有新写入 | 先补回旧表再起旧包 |

### 2.7 模块设计

**零售**（建议零售会话改，单独合并、可先上线）

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `shop-core/.../trade/order/service/query/OrderCustomerAccess.java` | 去掉 `GuestRegistrationPort` 和散客分支，只核对当前账号 |
| 修改 | 同目录 `CustomerReadScope.java` | 只剩账号。保留这个类型不改成字符串：它表示「已核对登录会话的顾客」，查询接口的签名也就不用动 |
| 修改 | 同目录 `MybatisStoreOrderReadStore.java` | 去掉散客匹配条件 |
| 修改 | `OrderServiceImpl.java` 的 `resolveReadableOrder` | 去掉走不到的散客分支 |
| 新增 | `shop-core/src/test/.../trade/order/service/query/OrderCustomerAccessTest.java`、`MybatisStoreOrderReadStoreTest.java` | AC5 |
| 修改 | `shop-app/src/test/.../scenario/RetailReceiptAuthorizationTest.java` | 跟随构造参数变化 |

**美业**（建议美业会话改）

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `beauty-core/src/main/resources/db/industry/beauty/V<下一个可用号>__guest_registration.sql` | §2.3 建表 |
| 新增 | `beauty-core/.../entity/IndGuestRegistration.java`，Mapper 加在 `mapper/BeautyMappers.java` | 含状态常量 |
| 新增 | `beauty-core/.../service/impl/GuestRegistrationStore.java` | 登记行的唯一读写处：建、锁、核验、认领、查归属 |
| 新增 | `beauty-core/.../policy/GuestCredentialCrypto.java` | 由 `MemberGuestCrypto` 搬来，固定串与配置名不变 |
| 修改 | `service/impl/GuestRegistrationServiceImpl.java`、`ReceptionPreparation.java` | 按 §2.5 改登记和认领 |
| 修改 | `policy/ReceptionIdentity.java`、`policy/ReceptionAccess.java` | 改读本库；身份范围类型改为插件自己的 |
| 修改 | `ReceptionCoordinator.java`、`AppointmentPreparation.java`、`ServiceOperationRecoveryServiceImpl.java`、`policy/ServiceSubmissionAccess.java` | 跟随类型变化 |
| 修改 | `WorkOrderServiceImpl.java`、`ServiceHistoryServiceImpl.java` | 改读本库 |
| 修改 | `config/BeautyReceptionConfiguration.java`、`BeautySourceConfiguration.java`、`BeautyAppointmentConfiguration.java` | 换依赖 |
| 修改 | `config/BeautySchemaCheck.java`、`BeautyIndustryTables`、`BeautyDataScopeRegistration`、`BeautyIndustrySchemaCheck` | 最新版本号、表名、数据范围、约束核对 |
| 删除 | `beauty-channel/.../port/RemoteGuestRegistrationPort.java`；修改 `BeautyMerchantClientConfiguration.java` | 独立部署不再经宿主登记 |
| 修改 | 测试 `GuestClaimReceiptIT`、`AppointmentBusinessIT`、`ServiceHistoryIT`、`WorkOrderScopeIT`、`PricedCheckoutIT`、`GuestIdentityTransportTest`；删除 `RemoteCurrentGuestClaimTest` | 换成真实的本库读写 |

**会员与宿主**（建议由美业同一分支一起改，会员营销会话复核）

| 动作 | 路径 | 说明 |
|---|---|---|
| 删除 | 会员包 `MbrGuestRegistration`、`MemberGuestRegistrationMapper`、`MemberGuestRegistrationService(Impl)`、`ExistingMemberGuestRegistration`、`MemberGuestRegistrationPortImpl`、`MemberGuestCrypto` | 登记代码 |
| 修改 | 会员包 `service/impl/MemberGradeServiceImpl.java:110` | 改用独立的摘要小工具，加一条固定输入、固定输出的测试 |
| 删除 | `shop-base/.../spi/member/GuestRegistrationPort.java`、`GuestRegistrationInternalApi.java`；`shop-app/.../portal/internal/InternalGuestRegistrationController.java` | 端口和内部接口 |
| 删除或改写 | `ExistingMemberGuestRegistrationTest`、`MemberGuestCryptoTest`、`MemberGuestRegistrationIT`、`GuestOwnerMachineTransportTest`；改 `BeautyReceptionIdentityIT`、`CheckoutFlowFixture` | 有效的用例搬到插件 |
| 修改 | `scripts/verify-member-guest-registration.mjs`、`scripts/check-enum-fields.mjs`、`scripts/lib/schema-lineage.mjs` | 换表名或删除 |
| 修改 | `deploy/ume/v2-166-release/beauty81/run.sh:17` | 去掉 `existing-schema` |

旧迁移 `V597`、`V602` 不改。

**设计稿**：`06-n_industry.sql` 由 `scripts/gen-retail-ddl.py` 生成，要改生成器再重出，不能手改；同时从 `07-n_member-待迁出.sql` 移除，并更新美业、餐饮两份测试副本 `src/test/resources/db/n_industry/V1__industry_design.sql`。

**合并顺序**

1. 零售停读，可单独上线。上线后，没有散客登记表的部署也能查订单。
2. 美业建表、接管读写，与会员、宿主删旧代码**放在同一次合并、同一个包**。分开会出现两套实现同时存在，或插件缺端口起不来。
3. 现场按 §2.6 第 0–6 步执行。
4. 文档改一致（§2.8），随第 2 步合并。
5. 旧表改名、删除，另行批准。

会员营销的「数据源收口」（代码-08）不用等：它跳过这个 Mapper 即可。第 1 步没上线就不能合第 2 步，否则零售编译不过。

### 2.8 文档写法不一致，逐处改

都在 `docs/technical/` 下，除非另写路径。三份任务清单由主会话改，这里只列建议。

**还写着留在会员库或会员营销库**

| 位置 | 现在写的 | 改成 |
|---|---|---|
| `design/完整清单-数据库与表.md:82、:627、:647` | 会员营销库会员模块 13 张，含访客登记 | 移到行业库 `ind_guest_registration`，会员模块减 1 张 |
| `design/清理后的表清单-按业务模块.md:75` | 同上 | 同上 |
| `design/方案-新数据库划分与迁移.md:130` | 同上 | 同上 |
| `design/库表-按业务域整理与冗余分析.md:82` | 会员 | 行业 |
| `design/schema/db-table-naming.csv:193`、`db-module-tables.csv:303` | 会员营销库 | 行业库、新表名。先看是否由脚本生成，是就改来源 |
| `美业-依赖库表清单.md:209`、`deploy/ume/v2-166-release/美业依赖库表清单.tsv:89` | `n_member`，保留 | 迁到 `n_industry.ind_guest_registration` |
| `TDD-美业域迁移新库.md:940` | 认领回执归会员营销库 | 登记与认领回执都在行业库 |
| `deploy/ume/v2-166-release/数据库清单-逐表对账.tsv:9` | 认领回执并入会员营销库 | 保留在行业库 |
| `deploy/ume/v2-166-release/交易库n_trade_full-代码对齐方案.md:41` | 改挂会员营销句柄 | 标作废，指向本文 |

**归属写对了，但细节过时或写错库**

| 位置 | 现在写的 | 改成 |
|---|---|---|
| `美业-功能清单与交易库行业库对齐.md:14` | 理由是宿主柜台开单也用 | 理由改为行业到店接待；现在只有美业用 |
| 同上 `:27、:56、:78` | 从现主库迁；结构照抄 `V597`；宿主 Mapper 改行业事务；无前置 | 从 `n_member` 迁；结构见 §2.3；插件读写；先让零售停读 |
| `方案-美业流程重新整理.md:274、:298、:321` | 实际在 `n_base` | 代码默认写主库，.81 实际写 `n_member`；去掉「柜台共用」 |
| `美业-业务流程与接口服务表对齐.md:36、:68、:82、:83、:207` | 写主库 | 同上，迁移后为行业库 |
| `美业-数据库切换方案.md:114、:168` | 行业库加表还是回会员库补列，未定 | 已定行业库加表 |
| `美业-领域对象清单.md:140` | 归美业与柜台共用，经 `GuestRegistrationPort` | 归行业，美业插件直接读写 |
| `美业-交易边界与剩余任务清单.md:30`、`TDD-美业与零售隔离.md:33` | 经会员域 `GuestRegistrationPort` | 只保留 `CustomerIdentityPort` |
| `TDD-美业域迁移新库.md:892` | `existing-schema` 兼容配置，库表无需调整 | 注明本方案上线后删除 |
| `会员营销-领域对象接口库表对齐.md:106、:221、:237` | 美业、储值用 `GuestRegistrationPort`；代码写的是主库那张 | 端口已删；.81 写的是 `n_member` 那张；目标为行业库 |
| `会员营销-节点清单与流程.md:29、:134` | 餐饮、美业用 `guest-registration` 接口 | 餐饮不用；N08 移交美业 |
| `零售-功能清单.md:293`、`零售-功能接口库表对齐.md:289`、`零售-节点清单与流程.md:161` | 零售对行业提供散客登记端口 | 去掉「散客登记」和该端口 |
| `design/数据库设计/美业-库表清单.md:21、:35、:101` | 临客登记在 `n_member` | 移到行业库 |
| `design/数据库设计/03-表名对照.md:262`、`库/07-会员营销库.md:68、:87`、`字段/07-会员营销库.md:1547` | 待迁出；柜台开单共用 | 已迁出；只有美业用；行业库字段文档补新表 |
| `design/数据库设计/访客登记并入人档评审-2026-12-03.md` | 依据含已删的 `CounterCustomerOwnerBridge`、`resolveClaimedCustomer` | 开头加一句「依据已过时，结论不变，见本文」 |
| `design/schema/db-split-manifest.csv:18` | 认领回执并入 `ind_guest_registration` | 与「保留独立表」矛盾，先改为保留；要并另做 |
| 同上 `:380` | 美业与柜台开单共用 | 只有美业用 |
| `design/schema/ddl/07-n_member-待迁出.sql:177` | 原样保留防重列 | 移除，结构以 `06` 为准 |

`TDD-零售域对齐门店交易库.md:314` 方向一致，只需在完成后改状态。带日期的对账和评审快照不改，它们记录的是当时的情况。

**任务清单建议**

| 清单 | 改什么 |
|---|---|
| 美业 3.17 | 改为「方案已批准，待实现」，链接本文；拆成 §2.7 的合并步骤；「两边一起改」改为「零售先停读」 |
| 会员营销 代码-08 | 16 个没绑库的 Mapper 减去临客这 1 个，由美业 3.17 删除 |
| 会员营销 库-09 | 临客登记链接本文 |
| 零售 | 加一条「顾客查订单停读散客登记」，排在美业 3.17 之前 |

### 2.9 用户已定的事

2026-12-23 用户按建议批准，下面「结论」一列就是定稿。D1 的历史单数量仍要在零售停读上线前查一次并告诉用户；正式库的建表、换包、旧表改名和删除，执行时另行批准。

| # | 事项 | 结论 | 没采用的做法 |
|---|---|---|---|
| D1 | 顾客认领过的散客历史单，顾客端还要不要看到 | **不要**，零售停读。先跑 §2.2 的 SQL 看单数 | 加只读端口，零售仍依赖行业插件 |
| D2 | 登记的读写放美业插件，还是留在宿主换个库 | **放美业插件**，现在只有它用 | 留宿主要另做「没开行业库怎么办」，多一层转发 |
| D3 | 表叫 `ind_guest_registration`，由美业迁移来建 | **是**，沿用 11-29 的表名；餐饮要用时再定共用规则 | 改名 `bty_`，以后餐饮用要再搬一次 |
| D4 | 不带旧的防重列，改用接待操作防重 | **是**，现场的旧行也填不出这些列 | 要给旧行编造非空值 |
| D5 | 联系方式现在收了没人看，还收不收 | **照旧收并加密**，查看功能另立需求 | 停收，新登记的联系方式为空，旧密文可清 |
| D6 | `bty_guest_claim_receipt` 与新表内容重复，是否一起并掉 | **这次不并**，稳定后单独做 | 改动和退回都更复杂 |
| D7 | 停机换包，还是双写不停机 | **停机**，停包、补搬、核对、起包；旧表观察 7 天后改名，再过 7 天删除 | 双写要处理跨库不一致，数据量不值得 |

## §5 对账三 · 实现 → 需求（测试）

AC5 已实现，其余是计划。开发期只跑基本单元测试，标「统一测试」的等功能都完成后一起跑。

| AC | 测试方法 | 时机 | 跑过 |
|---|---|---|---|
| AC1 | `GuestRegistrationServiceTest#register_replay_returns_same_guest_and_token`、`#register_same_key_different_request_conflicts` | 开发期 | 未实现 |
| AC1 | `GuestRegistrationIT#concurrent_register_writes_one_row` | 统一测试 | 未实现 |
| AC2 | `GuestClaimReceiptIT#claim_rolls_back_registration_receipt_and_operation_together` | 统一测试 | 未实现 |
| AC3 | `GuestCredentialCryptoTest#decrypts_ciphertext_from_member_package`：用旧代码产生的固定密文和摘要 | 开发期 | 未实现 |
| AC4 | `GuestRegistrationServiceTest#other_store_cannot_read_or_claim`、`#claim_requires_customer_permission` | 开发期 | 未实现 |
| AC5 | `OrderCustomerAccessTest`（4 条）、`MybatisStoreOrderReadStoreTest`（2 条）、`RetailReceiptAuthorizationTest`（2 条）；真查订单列表的 `BuyerPaymentListResolutionFlowTest` 等 3 个场景类（5 条，H2） | 开发期 | 2026-12-23 全过；真 MySQL 没跑 |
| AC6 | `GuestRegistrationServiceTest#operation_payload_and_result_hold_no_plain_contact_or_token` | 开发期 | 未实现 |
| AC7 | 在本机 MySQL 按 .61 现场结构造数，跑 §2.6 第 2、4、5 步的脚本：正常、中断重跑、搬后再认领、退回四种 | 上线前 | 未实现 |
| AC8 | `BizGuestRegistrationController` 接口测试，返回字段与迁移前一致 | 开发期 | 未实现 |
| 等级规则号不变 | `MemberGradeServiceTest#rule_no_is_stable`：固定输入、固定输出 | 开发期 | 未实现 |

**写方案时已试跑**：在本机临时起的 MySQL 9.7.4 上，按文档里 .61 的列建旧表、造 5 行数据，把 §2.2、§2.3、§2.6 第 0–5、7 步的 SQL 跑了一遍。首次搬、重跑、事务没提交就断开、搬后又认领、新包写入后退回，核对差异都归零；约束能拦住状态与认领字段不一致的行，预检能查出坏数据。用完已关掉。

这只证明 SQL 能跑、逻辑对。.61 的真实列定义、排序规则和数据没有核对，执行前仍以第 0 步为准，AC7 仍要在实现后用新包重做。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-23 | 用户按建议批准方案（D1–D7） |
| 2026-12-23 | 第 1 步（零售停读）写完，已合入 v2；12-23 查过历史单 0 张；上线前要先查 §2.2 的历史单数量 |
