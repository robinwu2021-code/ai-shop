# TDD-会员模型合并：范围会员并入带范围的 mbr_member

状态：第一、二期已实现（第二期的测试写好未跑，V5 未在任何库执行）；第三期已定不做全量重发，只处理旧格式的号，见 §2.10
关联需求：零售任务清单 T8.10（会员部分）、T1.9，§14 第 16、17 项，§16；`db-split-manifest.csv` 390–391 行（2026-11-26）
创建：2026-12-22 · 最后更新：2026-12-22

档位：2（改会员主表的唯一键与会员号，不可逆）。本文是设计；设计库表文件（`docs/technical/design/schema/`）另一个会话在改，本文需要它跟进的改动列在 §2.2，不在这里直接动。

## §0.1 已定：品牌行、门店行的 `entity_no` 留空

**用户 2026-12-22 定：选 A，留空。** 下面是当时摆出来的三种做法，留作依据。

**品牌范围的会员行，`entity_no` 填什么。** 现有设计文档里没有答案：字段说明只写「所属商家主体号」，连锁设计只写「连锁范围会员：`scope_type` = `BRAND`，成员门店共享」。连锁属于集团、不属于某个主体，一个品牌下的门店可以分属多个主体（加盟），而数据权限按 `entity_no` 过滤。

| 做法 | 数据权限 | 标签、人群、触达口径 | 其它 |
|---|---|---|---|
| **A 留空**（已定） | 按主体过滤时品牌行一律看不到；要用品牌行只有一条路：先由范围解析确认「当前门店在这个品牌里」，再按范围读。漏加范围条件的旧查询读不到品牌行，不会重复 | 标签、人群、触达按主体登记，品牌行没有主体，贴不上主体的标签；品牌营销走品牌受众（按范围取人）。与 P2 实施设计「备注与标签不扩张到其他主体」一致 | 品牌换总部主体、门店退出品牌都不用改会员行。先例：`pmt_activity.entity_no` 在品牌归属时允许为空 |
| B 填总部主体（`mch_brand.legal_entity_no`） | 总部主体的操作员按主体过滤就能看到品牌行，加盟主体看不到，仍要走范围那条路。于是同一批数据两种进法 | 总部能给品牌行贴总部自己的标签，加盟主体不能，口径不对称 | 总部主体的名单里，同一人的主体行与品牌行会同时出现，全靠每处查询都带范围条件；品牌换总部要改全部品牌行 |
| C 填入会门店的主体 | 品牌会员只对「他第一次进来的那家主体」可见，对同品牌其它主体不可见，与「成员门店共享」相反 | 同 B，且落在哪个主体取决于偶然 | 门店退出品牌后，行还挂在那个主体上 |

按 A 写成一条库内约束：`entity_no` 有值当且仅当 `scope_type = 'ENTITY'`，且此时等于 `scope_no`。独立门店范围（`STORE`）的行同样留空：现在每个独立门店会员都同时有主体行和门店行，门店行带主体号的话，重复的风险比品牌行还大。

第二期已按 A 实现，约束名 `ck_mbr_member_scope`（V5）。

## §0.2 另外两件要知道的

1. **第一步的结论：疑点成立，已修。** 分库下范围会员读写走主库，主库与按设计建的会员营销库都没有那两张表，下单入会、带门店号建会员、线索认领都失败并回滚会员主档。证据与修复见 §1.2。
2. **按设计 DDL 原样建的会员营销库，入会在更早处就失败**：`mbr_member_source.tenant_no` 非空无默认值，代码插入不带这一列。字段标准已写「`tenant_no` 非空、默认 `MAIN`」，设计 DDL 还没对齐（另一个会话在做）。现场库能入会，说明现场有默认值；本机没法核对现场。

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 分库环境下入会不因范围表缺失而失败 | §1.2，`MemberScopeRepository`、`MemberServiceImpl#syncScope` |
| AC2 | 会员以带范围的 `mbr_member` 为准，范围取 ENTITY、BRAND、STORE，同一人在同一范围只有一行 | §2.1 唯一键；§2.2 |
| AC3 | 同一人既有主体行又有品牌行时，主体的名单、人数、分层、发券受众都只算一次 | §2.4 `MemberRows`；§2.5 约束测试 |
| AC4 | 存量会员号重新发号，旧号留对照，拿着旧号的地方都还能用 | §2.3 |
| AC5 | 拉黑、退订在主体与范围之间的语义写清 | §2.6 |
| AC6 | 存量迁移可回退 | §2.7 |
| AC7 | 两张旧表退役，按店储值选顾客等接口对端上不变 | §2.8 |

孤立项：没有。品牌行 `entity_no` 已定留空（§0.1）。

## §1 现状与影响面

### 1.1 两套模型

| | `mbr_member` | `mbr_scope_member` |
|---|---|---|
| 表达 | 人与主体 | 人与品牌、或人与独立门店（`scope_type` 只有 BRAND、STORE） |
| 号 | `member_no`，`MB` 开头 | `scope_member_no`，`MSM` 开头 |
| 写入 | 主路径：下单入会、加入、手工录入 | `MemberServiceImpl#syncScope` 跟着主路径写；`POST /biz/stores/{storeNo}/members` 直接写 |
| 读 | 会员档案、标签、分层、等级、触达、人群、活动与券资格、收银机离线快照、运营端 | 按店储值选顾客、品牌券受众 |
| 连接 | 会员营销句柄 | 修复前是主库，修复后是会员营销句柄 |

对照表 `mbr_scope_legacy_link` 记「主体会员号 ↔ 范围会员号」，只有 `MemberScopeServiceImpl` 维护。

### 1.2 第一步：分库下的疑点（T1.9 本机版）

**形态**：主库用测试档内存库并删掉全部 `mbr_*` 表（设计 `01-n_base.sql` 里没有任何 `mbr_*` 表）；会员营销句柄绑到本机 MySQL 9.7.4 上的独立库，按 `07-n_member.sql` 原样建表，再按字段标准补 `tenant_no` 默认值。现场对账记录（`deploy/ume/v2-166-release/代码与81库对账/detail.tsv` 201–204 行）也写着这两张表「仅旧库」、读写挂在主库句柄上。

**修复前的结果**（`MemberScopeSplitDatabaseMysqlTest`，提交 573809c9b 之前的代码）：

| 路径 | 结果 | 会员主档 |
|---|---|---|
| 下单入会 `MemberService#onOrderPaid` | `BadSqlGrammarException: Table "mbr_scope_member" not found`，出自 `SELECT * FROM mbr_scope_member … FOR UPDATE` | 0 行，已回滚 |
| `POST /biz/members` 带 `storeNo` | 返回 `{"code":10500}` | 0 行，已回滚 |
| 线索认领 `MemberService#claimByPerson` | 读代码同因（`UPDATE mbr_scope_member`），修复后有测试 | — |

不补 `tenant_no` 默认值时，两条路径更早失败：下单入会抛 `CONFLICT`（会员行的租户读出来是空），建会员抛 `Field 'tenant_no' doesn't have a default value`（写 `mbr_member_source`）。

**结论：成立，且取决于环境的只有一点** —— 门店能被解析成范围时才走到同步（主体启用、门店营业中）。测试里不存在的门店号会在更早处返回「找不到」而被跳过，这正是原有分库测试没发现它的原因。订单不受影响：入会在订单提交之后另起事务。

**修复**（提交 573809c9b）：

- `MemberScopeRepository` 改用会员营销句柄的数据源与事务；写事务里再套平台句柄的事务，保住「品牌 → 门店」组织行锁。
- 范围表不在当前会员营销库时，主路径跳过范围同步，入会与认领照常，只记一次 WARN `member.scope.tables_missing`。
- 直接用范围会员的入口（按店储值选顾客、品牌券受众）不加这层容忍：缺表照常报错。**在没有这两张表的环境里这两个功能仍然不可用**，要么本文落地，要么先把两张表补进会员营销库。

### 1.3 会被改到的

会员域 11 个类、`CustomerReportingServiceImpl`、收银机会员快照、储值选顾客两个服务、品牌券受众快照，清单见 §2.4。

### 1.4 不受影响的

储值账户与余额（按人档与发行方记，不记会员号）；订单表（不存会员号，收银带来的会员号当场换成用户号）；`mbr_customer_profile`（去行业库，另案）。

## §2 方案

### 2.1 目标模型

`mbr_member` 一行 = 一个人在一个范围里的会员身份。

| 列 | 规则 |
|---|---|
| `scope_type` | 非空。`ENTITY`、`BRAND`、`STORE`，取值只从 `ScopeCodes` / `ScopeType` 来（连锁在领域里叫 GROUP，落盘 `BRAND`） |
| `scope_no` | 非空。主体号、品牌号或门店号 |
| `entity_no` | ENTITY 行等于 `scope_no`，品牌行、门店行为空（§0.1 已定）。按主体登记的数据权限因此看不到范围行，范围行只能按范围读 |
| `member_no` | 非空、唯一。号里不带范围，范围看列 |
| `shared_profile` | 品牌行各店共享的资料；现阶段只写空对象 |
| 指标列（单数、消费、分层、等级） | 只有 ENTITY 行维护。品牌、门店行不记指标：门店往来在 `mbr_store_profile` |

唯一键：`uk_mbr_member_scope_person (tenant_no, scope_type, scope_no, person_no)`，取代 `uk_mbr_member_person (tenant_no, entity_no, person_no)`；原来按主体加人档的查询走普通索引 `idx_mbr_member_entity_person`。`uk_mbr_member_no (member_no)` 由普通索引改成唯一。

### 2.2 契约变更

**库表（会员营销库）**

| 对象 | 变更 |
|---|---|
| `mbr_member` | `scope_type` 非空默认 `ENTITY`；`scope_no` 回填后非空；新唯一键；`member_no` 唯一；旧的人档唯一键下线 |
| `mbr_member_legacy_no`（新） | 旧号对照，见 §2.3 |
| `mbr_scope_member`、`mbr_scope_legacy_link` | 退役，见 §2.8 |
| `mbr_brand_audience_snapshot`、`auth_ticket.scope_member_no` | 列不动，里面的号换成新会员号 |

**要设计文件跟进的**（交给在改设计的会话）：`07-n_member.sql` 的 `mbr_member` 两个范围列非空、两个唯一键；新增 `mbr_member_legacy_no`；`db-split-manifest.csv` 登记新表；`07` 字段说明里 `entity_no` 按 §0.1 的结论改；`mbr_member.is_first_store` 的注释「STORE 范围行：这家店是否首次进来的门店」与「门店往来并入 `mbr_store_profile`」冲突，建议删这一列。

**端点**：不新增、不改路径。入参里的会员号新旧都认，出参只给新号（§2.3）。`customer-candidates`、`customer-selections` 出参的 `memberNo` 从范围会员号变成新会员号，字段名与形状不变。

**权限码、i18n、配置项**：不动。

### 2.3 发号与旧号对照

**新号规则**：所有范围共用 `BizKey.next(BizKey.MEMBER)`（`MB` + 六位日期 + 10 位随机段），不再发 `MSM` 号。存量行全部重发：ENTITY 行的 `MB` 旧号和并进来的范围行的 `MSM` 旧号都换。

**旧号存哪**：新表 `mbr_member_legacy_no`，只在迁移时写，之后只读。

| 列 | 说明 |
|---|---|
| `tenant_no`、`legacy_no` | 旧号；唯一键（租户 + 旧号）。`MB` 与 `MSM` 前缀不同，不会撞 |
| `legacy_kind` | `MEMBER`（原 `mbr_member.member_no`）或 `SCOPE_MEMBER`（原 `scope_member_no`） |
| `member_no` | 现在的会员号；普通索引 |
| `reason` | `RENUMBER` 重发，`DEDUP` 去重时并到另一行 |

不用「在 `mbr_member` 上加一列旧号」：去重会把多个旧号并到一行，一列装不下。

**第一期没有建这张表，也没有写 `MemberNumbers`**。原因不是 §0.1：代码里出现的表名必须在设计表清单 `db-module-tables.csv` 里（守卫 `DesignTableNameTest`，例外名单 `known-legacy-table-names.txt` 只减不增），而设计文件这一轮由另一个会话在改，本任务不动。等设计文件登记了 `mbr_member_legacy_no`，这一小段可以单独做：建表、实体与 Mapper、`MemberNumbers`、接到收银入口，都不依赖 §0.1。

**一处解析**：`MemberNumbers#current(tenantNo, anyNo)` —— 先按现号查，查不到再查对照。所有接收会员号的入口都过它，约束测试守住（§2.5）。

**手里拿着旧号的地方**

| 持有方 | 处理 |
|---|---|
| `mbr_member_tag`、`mbr_member_source`、`mbr_store_profile.member_no`、`mbr_reach_log`、`mbr_reach_recipient` | 与重发同一个事务里改成新号（都在会员营销库） |
| 触达任务、人群的条件 JSON | 存的是条件不是名单，不用改；名单型受众（指定会员号）发送时过 `MemberNumbers` |
| 品牌券受众快照 | 快照 10 分钟过期。已认领的是历史，不改；未认领的在切换后认领会因事实不符返回冲突，重新预览即可。切换选在没有未过期快照的时刻 |
| 储值选顾客的短时引用（`auth_ticket`，120 秒） | 自然过期，旧引用被拒后端上重新选 |
| 收银机离线快照 | 增量快照里把对照表中的旧号作为「已删除」项下发（变更时间取对照行的创建时间），新号作为新项下发；设备不用全量重拉 |
| 收银机离线单里的旧会员号 | `MemberQueryPortImpl#requireUser`、`#active` 过 `MemberNumbers`，旧号照常换出用户号 |
| Pocket、b-app 缓存的会员号（列表、详情路由参数） | 服务端按号查的入口都认旧号，返回体里是新号；端上不用发版，缓存自然换新 |
| 报表、导出里的历史号 | 不回写；运营端会员页支持按旧号搜（过 `MemberNumbers`） |

### 2.4 范围条件：一处封装

`ai.neargo.shop.member.mapper.MemberRows` 是构造 `mbr_member` 查询条件的唯一入口：

| 方法 | 条件 | 用在 |
|---|---|---|
| `ofEntity(entityNo)` | `scope_type='ENTITY' AND entity_no=?` | 主体的名单、人数、分层、受众 |
| `entityRows()` | `scope_type='ENTITY'` | 不限主体的主体口径：运营端、定级任务、按人列出各家会员卡 |
| `ofScope(ScopeRef)` | `scope_type=? AND scope_no=?` | 品牌、门店范围 |
| `everyScope()` | 不加条件 | 确实要跨范围的：线索认领、按会员号定位一行 |
| `updateOfEntity`、`updateEveryScope` | 同上，更新用 | |
| `ENTITY_SQL` | 手写 SQL 用的片段 `scope_type = 'ENTITY'` | 注解 SQL 与 `JdbcTemplate` |

**逐处清单**（`mbr_member` 的全部读写点）

| 类 | 方法 | 改成 |
|---|---|---|
| `MemberServiceImpl` | `find`、`list`（经 `baseQuery`）、`match`、`matchReachable`、`baseQuery` 内的线索排除、`stats`、`suggest`、`detail`、`patch`（读）、`setReachOptOut`（读）、`setReachOptOutByUser`（读） | `ofEntity` |
| `MemberServiceImpl` | `myMemberships` | `entityRows` + 人档（会员卡只列主体行） |
| `MemberServiceImpl` | `doClaimByPerson` | `everyScope` + 人档（各范围的线索一起转正，取代 `MemberScopeService#claim`） |
| `MemberServiceImpl` | `patch`、`setReachOptOut*` 的按号更新，`storeStats` 按号读 | 第二期收紧成 `updateOfEntity`、`ofEntity` + 会员号：范围行的号拿来改一律当查无此人 |
| `MemberServiceImpl` | `create` | 写 `scope_type=ENTITY`、`scope_no=entityNo` |
| `MemberQueryPortImpl` | `judge`、`matchesRule` | `ofEntity` |
| `MemberQueryPortImpl` | `requireUser`、`active`（经 `MemberMapper#posMemberPerson`） | 注解 SQL 加 `ENTITY_SQL`；入参过 `MemberNumbers` |
| `MemberMappers.MemberMapper` | `posMemberPerson`、`snapshot` | 注解 SQL 加 `ENTITY_SQL` |
| `AudienceResolver` | `resolve`、`recipient` | `ofEntity` |
| `MemberTagServiceImpl` | `ownedMembers` | `ofEntity` |
| `MemberReachServiceImpl` | `task` | `ofEntity` |
| `ReachAttribution` | `isBuyer` | `everyScope` + 会员号 |
| `MemberLevelServiceImpl` | `entities`、`recomputeEntity` | `entityRows`、`ofEntity` |
| `MemberCodeResolveServiceImpl` | `requireReference`（按主体与会员号读） | `ofEntity` |
| `OpsMemberServiceImpl` | `members`、`person`、`reachStats` | `entityRows`（运营端会员页是主体口径；看范围行另加筛选项，等 §0.1） |
| `MemberScopeServiceImpl` | `require` 里按主体查拉黑、`importLegacy` | 都带 `ENTITY_SQL`。主体拉黑仍在这里判（§2.6）；`importLegacy` 保留，原因见 §2.8 |
| `CustomerReportingServiceImpl` | `firstMembership`、`firstMemberships`、`members`、`member`、`relatedStores`（8 处，都经 `memberWhere`） | `memberWhere` 里加 `ENTITY_SQL`，一处 |
| `BrandAudienceSnapshotServiceImpl` | `freeze`、`claim` | 手写 SQL 带 `scope_type=?`（`ScopeCodes.BRAND`）加品牌号读 `mbr_member` |
| `MemberScopeQueryServiceImpl` | `search`、`detail` | 手写 SQL 带当前门店的范围读 `mbr_member` |

没有别的模块直接读这张表（已扫 `backend/` 全部模块与 `backend-plugins/` 的主代码）。

### 2.5 约束测试

`MemberScopeConditionTest`（读源码，不起上下文，扫 `backend/*/src/main/java` 与 `backend-plugins/*/*/src/main/java`）：

1. `Wrappers.<MbrMember>lambdaQuery()`、`lambdaUpdate()`、`QueryWrapper<MbrMember>`、`UpdateWrapper<MbrMember>` 只许出现在 `MemberRows`。
2. 手写 SQL 里以 `FROM`、`JOIN`、`UPDATE` 引到 `mbr_member` 的语句，同一条语句里必须有 `scope_type` 或登记过的范围助手（`MemberRows.`、`memberWhere(`）。
3. `MemberRows.everyScope()`、`updateEveryScope()` 的调用点登记在 `backend/shop-app/src/test/resources/member-every-scope-registry.txt`（文件、处数、为什么可以不加范围）：新增一处「不加范围条件」要写明原因，收掉的要删行。它是登记表不是待办清单 —— 按会员号定位一行这类用法是长期合理的，所以没放进只减不增的 `known-*.txt`。

行为测试（AC3）：`MemberScopeRowsTest` —— 同一人在同一主体既有 ENTITY 行又有 BRAND 行、STORE 行时，名单、四层人数、分层重算、受众解析、标签归属、收银机快照、运营端会员页各只出现一次。

### 2.6 拉黑与退订

| 动作 | 记在哪 | 作用到哪 |
|---|---|---|
| 主体拉黑（B 端会员页） | ENTITY 行 `status=BLOCKED` | 这家主体：不进受众、不可触达。这家主体的门店里用品牌行或门店行办事（选顾客储值）时也拒绝 —— 沿用现规则「当前主体拉黑则拒绝」，判法是看同一人在当前门店所属主体的 ENTITY 行 |
| 品牌拉黑 | BRAND 行 `status=BLOCKED` | 品牌券受众排除；品牌下所有门店选顾客时拒绝。不反过来改各主体的 ENTITY 行。现在没有入口写它。第二期没做，要先定入口放哪（总部会员页归 Pocket），记在 §2.10 |
| 独立门店拉黑 | 不单设：独立门店的拉黑就是它所属主体的拉黑 | — |
| 买家退订某家店的消息 | ENTITY 行 `reach_opt_out=1` | 这家主体的触达。品牌发的消息另看 BRAND 行的 `reach_opt_out`；买家端在品牌下任一门店页关掉时，两行都写。第二期没做「两行都写」：退订接口只带主体号，不知道是哪个品牌，记在 §2.10 |
| 线索转正 | 各范围的 `LEAD` 行一起转 `ACTIVE`，`BLOCKED` 不动 | — |

品牌券受众现在只看范围行的状态，不看主体拉黑、不看退订。合并后规则：BRAND 行 `BLOCKED` 排除；发券不是消息，不看退订；随券发的通知看 BRAND 行的退订。

### 2.7 数据迁移

结构变更走会员营销库的迁移序列，会员号重发由应用里的一次性任务做（号要由发号工具出）。

| 步 | 做什么 | 回退 |
|---|---|---|
| 1 扩 | `scope_type` 默认 `ENTITY`；建 `mbr_member_legacy_no`；回填 `scope_type='ENTITY'`、`scope_no=entity_no` | 列与新表留着无害；旧代码不读 |
| 2 发新代码（第一期） | 主体侧查询都带范围条件；新入会写范围两列 | 回到旧包即可，旧包写入的行靠默认值仍是 ENTITY |
| 3 再回填 | 把第 1 步到第 2 步之间旧包写入的行补上 `scope_no` | — |
| 4 去重 | 同（租户、范围、人档）多行的，留最早一行，指标取并集，其余软删并登记 `DEDUP` | 软删行还在 |
| 5 并入 | `mbr_scope_member` 每行写成一条 BRAND 或 STORE 行（号先沿用 `MSM`）；`entity_no` 按 §0.1 | 删掉 `scope_type<>'ENTITY'` 的行 |
| 6 加键 | `uk_mbr_member_scope`、`member_no` 唯一；下掉旧人档唯一键 | 删新键、加回旧键（先删非 ENTITY 行） |
| 7 发第二期代码 | 范围读写改读 `mbr_member`，不再碰两张旧表 | 回到第一期包 |
| 8 重发号 | 任务逐人：发新号、写对照、改持号表，一人一个事务，可断点续跑 | 按对照表把号改回去（脚本随任务一起交付） |
| 9 收 | 两张旧表改名留存，观察一个发版周期后删 | 改回原名 |

第 1、3、4、5、6、9 步的脚本放 `backend/shop-core/src/main/resources/db/n_member/`（会员营销库的模块迁移序列）。**这个序列现在不存在**：`flyway-map.json` 里 `n_member` 的 `sequences` 是空的，库靠设计 DDL 和 `deploy/ume/v2-166-release/` 的手工脚本维护。前置任务：给 `n_member` 建迁移基线并登记进 `flyway-map.json`。基线没建之前，第一期用现行做法：旧主链 `V779__mbr_member_scope.sql`（给本机库与测试库用）加一份等价的现场脚本 `deploy/ume/v2-166-release/64-member-scope-expand.sql`，现场脚本由部署的人在发第一期代码**之前**执行（含改表语句，应用库账号没权限的环境要 root） —— 先发代码的话，存量行的 `scope_type` 是空，主体的会员名单会变空。

**第二期落成 `V5__member_scope_merge.sql`，与上表的出入**：

- 第 4 步不自动去重。V5 遇到重复、空值、超长一律报错停下，由人决定留哪一行；执行前的核对语句写在脚本头部。
- 第 5、6 步换了次序：旧表先装进带目标列宽和唯一键的临时表，这时出错会员表还没动；再用一条 `ALTER` 换键（原子）；最后搬数据。旧表不在时（现场就是）第 5 步是空操作。
- 搬过去的行：`member_no` 沿用 `MSM` 旧号，`joined_at` 由 UTC 时间换成毫秒，软删的行也搬，来源与指标留空。对照表不搬，两边按人档号就能对上。
- 第 9 步不改名，旧表原样留着，删表是人工脚本 `backend/scripts/retire-member-scope-tables.sql`。
- 先执行 V5 再换包。第一期的包在 V5 之后照常能跑；反过来先换包，唯一键没加上之前并发入会会出重复行。

没有单独绑定会员营销库的环境（会员表在旧主链里）不跑这个序列：旧主链的 `mbr_member.entity_no`、`source` 还是非空，第二期代码在那里带门店号入会会失败。库-01 起会员库只认模块迁移，本机要用独立的会员库。

现场数据量：12-03 对账时 `n_member.mbr_member` 5 行，两张范围表只在旧库、0 行。所以第 4、5 步在现场大概率是空操作，重发号只涉及个位数会员；设计仍按有数据写。

### 2.8 两张旧表退役与接口兼容

| 现在 | 第二期之后 |
|---|---|
| `MemberServiceImpl#syncScope` 入会后同步写范围表与对照表 | 入会时在同一事务里按当前门店的范围补一条 BRAND 或 STORE 行（已有则跳过）；不再有对照表 |
| `MemberScopeService#enroll`、`#require`、`#byCustomer`、`#claim` | 改读写 `mbr_member`；`claim` 并进主路径 |
| `#linkLegacy` | 删。合并后同一张表靠人档号就能对上 |
| `#importLegacy` | **保留**，去掉对照表。存量主体会员没有范围行，而「门店属于哪个品牌」在平台基础库，会员库的迁移脚本查不到，只能在选顾客时按来源门店补。判重改成「范围行与这家店的档案都有了」 |
| `MemberScopeRepository#scopeTablesPresent` 与跳过同步的分支 | 删（第一步的临时容忍） |

接口不变：`GET /biz/stores/{storeNo}/stored-value/customer-candidates`、`POST …/customer-selections`、`POST /biz/stores/{storeNo}/members`、`POST /biz/members` 的路径、入参、出参形状都不动；`memberNo` 的值从 `MSM…` 变成新会员号，旧值经 `MemberNumbers` 仍可用。b-app 与 Pocket 不用改。

### 2.9 分期

| 期 | 内容 | 依赖 §0.1 |
|---|---|---|
| 一（已实现，见 §6） | 范围两列进实体与测试库；新入会写 ENTITY；`MemberRows` 与约束测试；主体侧全部查询带范围条件 | 否 |
| 一补（未做，等设计文件登记新表） | `mbr_member_legacy_no` 与 `MemberNumbers`，收银入口认旧号（§2.3） | 否 |
| 二（已实现，见 §6） | 范围行并入、范围读写改读 `mbr_member`、两张旧表代码不再使用（删表另行人工执行） | 是，已定留空 |
| 三（12-24 定不做，只处理 `MSM` 旧号，见 §2.10） | 重发号任务、收银机快照下发旧号墓碑、运营端按旧号搜 | 否，但排在二之后，一次把两种旧号都换掉 |

### 2.10 还差什么

第三期（重发号、旧号留对照）：

1. `mbr_member_legacy_no` 登记进设计表清单、设计 DDL，并在 `db/n_member/` 写建表迁移。
2. `MemberNumbers#current` 与它的约束测试；收会员号的入口都接上（收银报价与离线单、`GET/POST` 各会员端点、名单型受众）。
3. 重发任务：逐人发新号、写对照、同一事务里改 `mbr_member_tag`、`mbr_member_source`、`mbr_store_profile`、`mbr_reach_log`、`mbr_reach_recipient`；可断点续跑；由任务系统调用，不加 `@Scheduled`；附按对照改回去的脚本。
4. 收银机增量快照把旧号作为「已删除」下发。
5. 运营端会员页按旧号搜。
6. 做完后 `BizKey.SCOPE_MEMBER`（`MSM`）、`MEMBER_SCOPE_LINK`（`MSL`）两个前缀可以删，现在已经不发。

**2026-12-24 复查（只读代码，没查现场）**：

- 上面 6 条都还没做。
- 设计漏了两处存着会员号的地方，要做的话得补上：
  - 美业 `bty_service_submission.frozen_command` 的 `memberNo`：服务记录按它找回代客预约的工单，换号后这部分记录会查不到。查询要按新旧两个号一起找，或者改按人档找。
  - 交易库 `ord_price_quote.facts_snapshot` 的 `memberNo`：付清时用它判断是不是有效会员。`#active` 过 `MemberNumbers` 就够，不用改数据。
- 现有主体会员号已经是 `MB` + 六位日期 + 10 位随机，与要重发的新号同一种写法，重发换不来新的含义。真正不一样的只有 `MSM` 旧号，而旧范围表在现场 0 行（12-03 对账）。

**已定（用户 2026-12-24：「只处理旧格式」）**：不做全量重发，`MB` 开头的号不动，上面 1～5 条都不做。`MSM` 旧号只可能来自 V5 从旧范围表搬行，V5 执行后只读数一遍：

```sql
SELECT COUNT(*) AS old_numbers FROM mbr_member WHERE member_no LIKE 'MSM%';
```

- 是 0（现场没有旧范围表，预期如此）：第三期到此结束。
- 不是 0：先停下，只给这几行换号，脚本到时按实际几行写，另行批准。

两个不用的前缀（`MSM`、`MSL`）已从 `BizKey` 删掉。

要用户定的：品牌拉黑的入口放哪；买家在门店页退订时要不要同时退订品牌（退订接口要多带门店号）。

## §3 选型

| 议题 | 方案 | 结论 |
|---|---|---|
| 范围条件怎么保证不漏 | A 每处手写；B 拦截器自动加；C 唯一的条件构造入口 + 读源码的约束测试 | C。B 管不到 `JdbcTemplate` 与注解 SQL，且「这一处为什么不加」看不见 |
| 旧号存哪 | A `mbr_member` 加一列；B 对照表 | B，去重会多对一 |
| 号怎么重发 | A 迁移 SQL 里拼；B 应用任务 | B，号由发号工具出，且要改多张持号表、可续跑 |
| 范围行记不记指标 | A 每个范围各记一份；B 只有 ENTITY 行记 | B，门店维度已有 `mbr_store_profile`；品牌维度的指标现在没有读方 |

## §4 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| 先发第一期代码、后回填 | 主体会员名单变空 | §2.7 第 1 步在前；`scope_type` 默认 `ENTITY` |
| 漏加范围条件 | 名单、人数、发券重复 | `MemberRows` + 约束测试；§0.1 选 A 时品牌行还会被数据权限挡住 |
| 设计 DDL 里会员号、人档两个键不是唯一键 | 并发入会会出重复行（代码靠唯一冲突做幂等） | 第 4 步去重后第 6 步加键；现场是否已有唯一键要现场核 |
| 平台库与会员营销库不共事务 | 组织行锁不能罩住会员库提交 | 范围唯一键兜底 |
| 旧主链迁移号与并行分支撞号 | 合并时冲突 | 已按 v2 上的分配改用 V779（V777 被风控对齐占用，V778 留给班次钱箱日结） |

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `MemberScopeSplitDatabaseMysqlTest`（4 条，本机 MySQL） | 修复前 2 条红（见 §1.2），修复后 4 条绿 |
| AC2 | `MemberScopeMergeMysqlTest`（存量搬迁、旧表不在、重复、空值、超长）；`MemberScopeRowsTest` 新增 4 条（同范围一人一行、认领、范围号不能改主体口径、并发入会）；`MemberBrandScopeTest` 新增 2 条 | 未跑 |
| AC3 | `MemberScopeRowsTest`（7 条：名单、匹配、按人查、四层人数、详情、分层重算、打标归属、收银机快照与按号查人、运营端会员页、按范围读） | 7 条绿 |
| AC3 | `MemberScopeConditionTest`（3 条：条件只在 `MemberRows` 里起；手写 SQL 带范围条件；不加范围的调用点都登记过） | 3 条绿 |
| AC3 | `CustomerReportingMysqlTest`（运营端顾客浏览，本机 MySQL） | 7 条绿（夹具补了范围两列） |
| AC4 | 没做：`mbr_member_legacy_no` 与 `MemberNumbers` 等设计文件登记新表（§2.3）；重发任务在第三期 | — |
| AC5 | `MemberIdentityConflictTest`（主体拉黑只作用到本主体）、`MemberScopeRowsTest`（认领不解除拉黑） | 未跑 |
| AC6 | `MemberScopeMergeMysqlTest`：旧表留着、报错时会员表不变 | 未跑 |
| AC7 | `MemberBrandHttpFlowTest`、`MemberScopeSplitDatabaseMysqlTest` | 未跑 |

受众解析（`AudienceResolver`）没有单独的行为用例，靠同一个封装和约束测试守住；`MemberAudienceFlowTest` 12 条照旧绿。

**2026-12-22 在合入本地 v2（836d73e3e）后的提交上跑的一轮**：会员、受众、发券、触达、收银会员、顾客浏览相关 54 个类 308 条：285 条过，18 条跳过，5 条红。

| 仍红的 | 是不是这次带出的 |
|---|---|
| `ArchitectureTest.implsMustLiveInDedicatedPackage`、`.serviceMustBeInterface` | 不是。存量两条，点到的类是 `StoreOrderCollection*`、`OnlinePaymentService` |
| `DesignTableNameTest` | 不是。报的是 `fnb_*`、`mch_login*`、`mch_role_*`、`ord_pay_group` 等，没有会员表；v2 基线上同样红 |
| `MemberBrandHttpFlowTest`（1 条） | 不是。调支付服务失败；v2 基线上同样红 |
| `MemberCodeHttpFlowTest.staffNeedsLiveCustomerPermissionAndCannotScanForAnotherStore` | 不是。收回权限后仍放行（期望 70006 得到 0）；v2 基线上同样红 |

跳过的 18 条：`BrandAudienceSnapshotMysqlTest` 7、`BrandCouponApplicationMysqlTest` 5（要 3308 端口的库），`MemberMarketingMysqlDualDatabaseTest` 5（要整套测试切到 MySQL），`ArchitectureTest` 1。前两个类这次只改了构造调用，没有真跑过。

另外：`SchemaDriftTest` 7、`SchemaGeneratorTest` 4、`BrandCodeLiteralTest` 1 都绿；`check-generated-docs.mjs --check` 29 个生成器全部最新；`check-sql-portability.mjs` 没点到 V779；现场脚本 64 在本机按设计 DDL 建的临时库上演练过两遍（第二遍无变化）。

## §6 对账二 · 设计 → 实现

第一期（提交 e81b06f62、1844d0697、804e858ec，以及之前的 c726afa6e）：

| 设计 | 实现 | 偏差 |
|---|---|---|
| §2.2 `mbr_member` 范围两列 | `V779__mbr_member_scope.sql`（加列、回填）；两份测试库重出；`MbrMember#scopeType/scopeNo` | 旧主链里 `scope_no` 还是可空（回填后非空、加唯一键是 §2.7 第 6 步） |
| §2.7 第 1 步现场脚本 | `deploy/ume/v2-166-release/64-member-scope-expand.sql`，`.61` 已于 2026-12-22 执行 | 面向按设计 DDL 建的库（两列已在），所以是回填加改列，不是加列；列不在时的备用语句在文末 |
| §2.4 `MemberRows` | `member/mapper/MemberRows.java`：`ofEntity`、`entityRows`、`ofScope`、`everyScope`、`updateOfEntity`、`updateEveryScope`、`entityNos`、`ENTITY`、`ENTITY_SQL` | 多一个 `entityNos()`（定级任务取有会员的主体号） |
| §2.4 逐处清单 | `MemberServiceImpl`、`MemberQueryPortImpl`、`AudienceResolver`、`MemberTagServiceImpl`、`MemberReachServiceImpl`、`ReachAttribution`、`MemberLevelServiceImpl`、`MemberCodeResolveServiceImpl`、`OpsMemberServiceImpl` 全部改用 `MemberRows`；`MemberMappers` 两条注解 SQL、`CustomerReportingServiceImpl#memberWhere`、`MemberScopeServiceImpl` 三处手写 SQL 加 `ENTITY_SQL` | `MemberScopeServiceImpl#linkLegacy` 按号读旧会员那一处也加了主体条件（清单里原来只列了两处）；`CustomerReportingServiceImpl#relatedStores` 的三条语句改成各自直接带 `memberWhere`，好让守卫逐条认得出 |
| §2.4 `create` 写范围 | `MemberServiceImpl#create` 写 `ENTITY` 与 `scope_no=entityNo` | — |
| §2.5 约束测试 | `MemberScopeConditionTest`；登记表 `member-every-scope-registry.txt`（两个文件 6 处） | 登记表不叫 `known-*`、也不是只减不增（§2.5 已改） |
| §2.5 行为测试 | `MemberScopeRowsTest` | 没有单独测受众解析 |
| §2.3 旧号对照与 `MemberNumbers` | 没做 | 见 §2.3：新表要先进设计表清单 |
| 测试夹具 | `ScopeFixture`、`MemberBrandScopeTest`、`MemberIdentityConflictTest`、`CustomerReportingFixture` 的会员表补范围列 | — |

没有改端点、权限码、i18n、配置项。

第二期：

| 设计 | 实现 | 偏差 |
|---|---|---|
| §2.7 第 4–6 步 | `db/n_member/V5__member_scope_merge.sql` | 见 §2.7 |
| §2.8 退役 | `backend/scripts/retire-member-scope-tables.sql` | 人工执行 |
| §2.8 范围读写 | `MemberScopeServiceImpl`、`MemberScopeQueryServiceImpl`、`BrandAudienceSnapshotServiceImpl` 改读写 `mbr_member`；`MemberScopeRepository#scopeTablesPresent`、`MemberScopeService#available`、`#linkLegacy`、`#claim` 删除 | `importLegacy` 保留（§2.8） |
| §2.3 新号 | 新的范围行发 `MB` 号；搬过去的旧行仍是 `MSM` 号，第三期重发 | — |
| §2.6 线索转正 | `claimByPerson` 一次转正各范围，返回值仍只数主体行；不再校验人档与账号是否一致（原来只在范围表存在时校验，现场没有那两张表） | — |
| 并发入会 | 撞唯一键后带锁回读，否则可重复读的快照里看不到别人刚插的行 | 设计没写 |
| 测试库 | `schema-test-extra.sql`、`schema-mysql-test.sql` 按 V5 换键；`gen-mysql-test-schema.py` 支持 `DROP CONSTRAINT IF EXISTS` | — |
| 设计 DDL | `ddl/07`、`ddl-target/07`、字段文档；`rules.json` 删掉已完成的换键规则 | `changes.tsv` 与《库表目标形态》清单等汇总时统一重出 |

同日把 `MemberServiceImpl` 按职责拆开（代码-11），§2.4 清单里它名下的方法现在在这几处：档案 `MemberProfiles`（`find`、`create`、`join`、`enroll`、认领、`patch`、退订、范围行同步）、来源 `MemberSources`、汇总 `MemberTotals`（下单退款累计、门店档案、四个数字）、查询 `MemberQueries`（名单、匹配、详情、会员卡）。`MemberServiceImpl` 只留事务边界与付款退款的次序，对外接口与行为不变。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-22 | 第一步修复提交；本文起草 |
| 2026-12-22 | 用户定 §0.1：范围行的 `entity_no` 留空 |
| 2026-12-22 | 第一期实现并提交（不含旧号对照） |
| 2026-12-22 | 第二期实现并提交；测试未跑，V5 未在任何库执行 |
