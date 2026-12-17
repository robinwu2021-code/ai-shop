# 商家接口数据库鉴权 · 现金与外部收款试点

本地实施版。沿用现有 B 端 Token、Pocket 请求、两枚权限码与业务服务。仅 POST /biz/payment/offline-records 进入数据库动作双校验。共享测试环境未发布。

## §0 验收目标

对应[岗位职责](三组账号与权限/11-按业务职责重构商家与Pocket权限.md)及[当前调用链](三组账号与权限/14-Pocket与服务端权限代码调用链.md)。AC1 同店现金与外部登记独立授权。AC2 角色或规则变化后无需重新签发 Token。AC3 缺规则、店号不匹配、停用、超期或配置不可用均不可记账。AC4 Controller 不引用权限常量和条件表达式，业务服务继续验交易。

## §1 当前机制与契约

- [BizIdentityResolverImpl](../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/BizIdentityResolverImpl.java) 已按当前成员读取 mch_grant、mch_role、mch_role_point 并合并直接授权。Token 只用于认证，角色变化不依赖 Token 过期。
- [资源扫描](../../backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/core/resource/LocalScanResourceProvider.java) 对含请求参数的表达式返回 DEFER，无注解的商家入口默认 LOGIN。[网关预检](../../backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/core/security/GatewayPrecheckFilter.java) 存在关闭、观察和强制模式。不能仅删除注解。
- sys_api_resource 由 (end_code, method, pattern) 唯一定位。现有 sys_api_resource_point 仅存 (resource_id, perm_code)，无法表达付款方式与权限的一一对应。[JdbcResourceStore](../../backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/iam/resource/JdbcResourceStore.java) 会重建关联索引，禁止手工在索引上维护策略。

### 试点配置

增加一张独立规则表 sys_api_action_rule，关联 sys_api_resource.id。字段包括 resource_id、selector、match_value、perm_code、status、version 和变更审计字段。唯一键 (resource_id, selector, match_value)。首版仅允许一个资源使用一个选择器，每个值映射一个权限码。普通单动作端点沿用原方式。禁止保存 SpEL、SQL、任意属性路径或默认放行分支。

试点资源为 biz / POST /biz/payment/offline-records。下列 selector 是框架登记的类型化字段提取器，取值来自校验后的 RecordBody.method()。

| selector | match_value | perm_code |
|---|---|---|
| PAYMENT_METHOD | CASH | pay:cash:receive |
| PAYMENT_METHOD | BANK_TRANSFER | mch:pay:offline:record |
| PAYMENT_METHOD | EXTERNAL_POS | mch:pay:offline:record |
| PAYMENT_METHOD | OTHER | mch:pay:offline:record |

发布时校验资源存在、未停用且未过期，权限码属于启用且已实现的商家功能点，枚举覆盖完整。索引可从规则派生用于检索，不以扁平码集合的 OR 代替条件。规则编辑只允许受控平台变更，商家只能给员工分配可委派权限。变更需记录前后值、操作者和版本。

## §2 实施计划与调用链

### 平台物理库收敛
先验证资源、基准生成器及对账脚本不再依赖旧库，再将平台资源迁至 db/n_base 并同步 DDL 和检查。既有版本文件保留原始字节。配送列表与锁单 SQL 使用相同的显式租户、主体、店、本人、履约和订单状态条件，防止通用买家范围错误裁剪。验证 QA 指派和无权限对照。

### 本人服务步骤与七岗闭环
1. 测试 DOING、待处理、全部完成、重复执行及他人任务拒绝。GET /biz/x/beauty/work-order/my-tasks 增加可空 activeStepNo 和可完工标志 canComplete，未就绪时禁止完工。
2. Pocket 只向现有 POST /biz/x/beauty/work-order/step-completions 发送服务端返回的步骤和任务版本，动作后重新读取本人任务。
3. 备份 QA 数据，按主体、门店与测试编号隔离配送、评价和工单，核验七岗页面与 API、数据库终态及未授权请求无写入。

### 三岗入口与回归
1. 先跑缺口测试。检查配送范围、工单指派、三项菜单权限及撤权，保留原岗位映射。核对 81 的 RFQ 表与待办查询。
2. GET /biz/order/delivery-tasks 和 POST /biz/order/delivery-completions 按 biz:delivery:self 校验。锁定本店 SELF 自送履约指派后调用订单送达服务。返回订单号、状态，不返回支付、核销、手机号。GET /biz/review 与 POST /biz/review/replies 使用 biz:review。
3. GET /biz/x/beauty/work-order/my-tasks 与工单执行动作使用 biz:service:task:self，读取当前人员快照。Pocket 请求携带门店和登录身份，切换身份、权限上下文时销毁任务页。
4. 对账资源、动作规则、功能点、客户端清单。备份后在 81 仅增量更新规则和处理器。回归七个角色，分别记录授权、空数据、真实写入与行业前置条件。失败时恢复旧包及本批规则。

### 2026-12-17 七岗 P0 回归

1. 用权限信号和双权限矩阵复现，验证同版本拒绝不会清空其他入口，跨店、撤权和失效会话仍关闭。
2. V764 将会员快照改为 ALL，建单和会员两项缺一拒绝。联查 80 个资源、87 条动作规则，不变更共享角色。评价三张表经会员营销句柄读取。
3. Pocket 按权限订阅支付、查询订单与同步会员。无权页面不请求受限数据。部署前备份，部署后以独立 QA 七岗核对上下文、菜单、按钮和 API，明确标记未验证的交易。

缓存回归验收先复现跨门店会员查询在直接换权后仍被拒绝，再让独立替换入口在平台事务内递增角色版本。角色服务已插入或乐观锁更新角色行时复用本次版本。用同一个员工 Token 验证授权、撤权和重新授权。

1. 先写权限矩阵、规则失效和缓存测试，验证旧代码缺少实现。应用 [V762](../../backend/shop-app/src/main/resources/db/migration/V762__api_action_rule.sql)，资源重扫更新同一行，规则独立于 sys_api_resource_point 的重建。
2. 由现有 MerchantTokenAuthFilter 和 BizContextFilter 解析当前身份。MVC 绑定并验证 DTO 后，Spring 方法安全执行 `@PreAuthorize("@apiActionGuard.check(#body)")`。沿用 DEFER 扫描机制，无需新增代理，网关预检开关不能替代此处鉴权。
3. [ApiActionGuard](../../backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/biz/ApiActionGuard.java) 要求显式 X-Store-No 与当前授权店一致，按 MVC 匹配的模板、HTTP 方法和 handler 选择资源。类型选择器 [OfflineRecordSelector](../../backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/biz/OfflineRecordSelector.java) 提取 method。请求体只解析一次。
4. [JdbcResourceStore](../../backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/iam/resource/JdbcResourceStore.java) 单次关联资源、动作、权限点与功能。试点要求 SCAN、LOCAL、DEFER、无人工覆盖、未过期、启用、权限点为 BIZ 已实现。对 MySQL 忽略大小写的匹配结果，再精确核对动作值、选择器、路由、方法和处理器。断库或无有效规则时拒绝，属主也不例外。
5. 新旧分别用当前 BizContext.can 判定。旧映射仅保留为试点保护，两个结果取交集，差异计入进程内 mismatches 并输出 API policy mismatch 日志。配置不可用走通用拒绝，员工缺码返回 70006。角色授权相同且持有两个码时，单靠允许结果无法识别映射互换，因此须保留单码矩阵。
6. [OfflineRecordServiceImpl](../../backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/OfflineRecordServiceImpl.java) 负责金额、订单归属、幂等与事务。试点不处理退款、审批与其他 API。

## §3 登录权限缓存

[身份解析](../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/BizIdentityResolverImpl.java#L172) 先读取当前员工门店授权和岗位定义。随后 [RolePointStore](../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/service/impl/RolePointStore.java#L41) 按租户、主体、岗位码、角色行 ID 和版本缓存不可变权限集合。每进程最多 2048 个版本，按访问顺序淘汰，写入后 30 秒过期。全命中省去一条 mch_role_point 批量查询，部分命中只批量查缺失项。事务内及版本不全时绕过缓存。

员工状态、岗位分配、门店范围、个人直授和规则仍实时查询。未缓存 Token 或整份 BizContext。不同员工可共享同一版本的岗位定义，个人直授不写入共享缓存。角色服务更新自定义或预置岗位时同事务乐观锁更新版本及权限点。直接 SQL 也必须同步提升 mch_role.version，否则旧权限可能保留至 TTL 到期。[18 号岗位脚本](../../deploy/ume/n-base-four-domains/18-role-p0.sql) 已按实际映射差异更新版本。

## §4 部署与回退

在网关实际访问的基础库核对表结构、备份现有资源和权限定义，再执行 V762。资源、权限点与四条动作均应可查。先发数据库再发应用，复验应放行及应拒绝交易。试点不允许热切换到单边校验。真实环境差异完成排查且四种方式、撤权、失败重试均通过后，再评审移除旧比较器。回退先还原带旧表达式的应用，保留数据库规则直到旧版接管，不能先删除规则。预置岗位变更独立于试点，不能自动在共享库执行。

## §5 验证

| 场景 | 预期 |
|---|---|
| 现金权、外部权、两权、无权分别请求四种方式 | 16 种组合逐项断言，拒绝时业务服务零调用 |
| 无效 Token、跨主体、越店、切店、撤权、其他角色或直授权仍在 | 认证和门店先于规则，按当前有效授权判定 |
| 非法或缺失 method、未知值、规则缺失或禁用、资源失效、数据库不可用 | 输入错误或鉴权失败，不落账，属主也不能跳过资源有效性检查 |
| 关闭网关预检、重扫资源、并发发布、回滚 | 强制鉴权始终有效，不能暂时变成只需登录 |
| Pocket 付款按钮与 API、付款重试、重复幂等键 | 验证展示与服务端一致，重复请求不重复记账 |

### 本地结果（2026-12-16）

- JDK 21、独立 Maven 缓存，沿用前次验证的兼容 inventory-api 和 inventory-client。15 个定向测试类共 133 项通过，失败、错误、跳过均为 0。未跑全仓套件。
- [ApiActionGuardTest](../../backend/shop-app/src/test/java/ai/neargo/shop/gateway/ApiActionGuardTest.java) 冻结原 SpEL 与数据库结果比对。按现金、转账、外部 POS、其他的顺序，无权为拒拒拒拒，仅现金为允拒拒拒，仅外部为拒允允允，两权为允允允允。16 项无差异。故意把现金改配到外部码，两种单码账号各产生一次差异并均被拒。另测店号不符、错误方法、失效或缺失资源、未知选择器、停用功能点和规则表不可用。
- [BizOfflineRecordFlowTest](../../backend/shop-app/src/test/java/ai/neargo/shop/scenario/BizOfflineRecordFlowTest.java) 通过 Spring MockMvc、H2、真实方法安全代理创建自定义角色。同 Token 从仅现金切至仅外部，立即切换允许渠道。停用外部规则返回 10403，未增加流水，恢复后可记账。共 30 个记账相关测试。预置角色与自定义角色分开验证，H2 历史岗位种子不等同于已运行 18 的门店。
- [RolePointCacheTest](../../backend/shop-app/src/test/java/ai/neargo/shop/gateway/RolePointCacheTest.java) 检查同版本连续读取两次仅访问一次权限点查询方法，版本变化后累计两次。验证主体隔离。未做高并发吞吐测试。
- 隔离 MySQL 8.4 使用测试表结构，两次运行 V762 保留四条规则。实际查询四种方式均命中预期码，未知值、停用资源、失效资源、禁用动作和功能均无结果。SQL 排序规则会将小写 cash 匹配至大写 CASH，应用通过 DTO 校验和 Java 精确字符串比较排除。18 脚本修复缺失映射后角色版本增加 1，重复执行不再递增。
- 在 backend 目录可使用下方命令。MySQL 验证单独执行。共享库发布前还需对照实际 sys_function_point.backend_status 列长度，确保能容纳 IMPLEMENTED。旧设计 DDL 标注 10 位，测试结构为 16 位。

```sh
mvn -pl shop-app -am test -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=BizRoleSeedTest,StoreFeatureMatrixTest,PayMemberActionsTest,BizPermsTest,PaymentReadRouterTest,CourierOrderViewTest,ResourceSyncDesignTableTest,BuiltinRolePointsTest,BizOfflineRecordFlowTest,BizResourceIndexTest,BizRoleSingleSourceFlowTest,BizEndpointPermTest,ApiActionGuardTest,RolePointCacheTest,MerchantP0Test
```

## §6 对账

[需求](../requirements/三端角色权限功能对齐清单.md) · [调用链](三组账号与权限/14-Pocket与服务端权限代码调用链.md) · [迁移](../../backend/shop-app/src/main/resources/db/migration/V762__api_action_rule.sql)。H2 生成器在当前分支会同时产生无关历史表差异，只纳入 V762 对应的建表和种子增量，MySQL 测试投影重新生成并校验。Pocket 的 40 个码与 43 项功能检查通过，无客户端契约变化。

### §2 补充 · 收银商品读取

试跑中建单岗位请求库存管理列表返回 70006。新增 GET /biz/register/products，仅限当前门店成员且要求 biz:order:create。分页 page、size 每页上限 50，响应 records、total、page、size。复用本店 ON_SALE 查询，只映射收银所需 SKU 条码、选项、售价与在售库存，不返回成本、草稿、审核数据。Pocket 无库存权限时走此端点，禁止请求后台商品列表、下架商品及库存管理明细。V765 后累计 81 条路由、88 条动作规则。验收应覆盖角色拒绝、门店边界、字段投影和页面可达性。

81 隔离部署顺序为备份、V767、V768、对账、切换服务、复查。V768 补齐配送功能点并启用入口，不执行共享预置重写。核对 86 条路由、93 条规则和独立 QA 的 11 条映射。美业插件继续使用 BookingStoreScope 和 ServiceExecutionAccess 校验行业及员工绑定，未计入静态路由。

收银端请求活动管理列表也受 API 权限限制。仅当前店有 biz:campaign 时加载管理数据，未授权时不发请求。收银提示不假设某个岗位必定有收款权限。门店准入只登记 GET，拒绝同路径其他方法。

### §2 补充 · 现金收款结算

81 实际确认现金后，鉴权通过但订单状态日志写入主库，返回 10500。交易订单保持 WAIT_PAY / UNPAID。将订单状态日志的两个 Mapper 纳入已有 TradeTableMapper，复用交易事务，禁止在主库补同名表。验证交易句柄、现金幂等和库表结构。模拟器只允许复用原订单和原幂等键重试，核对订单状态与笔数。

### §2 补充 · 本人现金交班

实测收款成功后收银员缺少全店查单权限，交班少计收入。新增 GET /biz/payment/shift-cash，openedAtMs 是本机开班毫秒时间，要求 pos:shift:own。交易库限定当前身份、主体、门店、币种、有效现金记录和时间，仅返回 count、amountMinor、currencyScale。V766 只补资源和规则，不改员工授权。测试同店两人隔离、时间范围、收银岗交班和七岗拒绝边界。纯现金岗有待同步单或读取失败时阻止不完整结算。其他渠道不使用该现金汇总。

### §2 资源准入修正

推送检查发现收银只读资源与后台商品查询同属控制器。独立 BizRegisterController，保持 GET /biz/register/products、响应、当前门店和权限不变。V767 仅替换 V765 登记的原处理器。先更新冻结清单与架构测试，再运行生成器、接口对账和编译闸门。

### §2 自提与零售交接执行计划
1. 保持原有库表、预置角色及权限码，备份后只在 QA 主体创建线下测试 SKU、门店自提点、待拣单及七岗回归样例。先验证空数据、范围拒绝与回滚，再核对可见性。
2. 通过权限生成器接入 biz:receive。GET /biz/pickup/picking 将 buyers 按 orderNo 合并显示，POST /biz/pickup/arrived 仅提交当前订单，校验回传 subOrderNo。空编号、不完整数量和失权须阻断。
3. 验证点单员挂单、取单和同店现金交接，不跨店共享购物车。七岗实际登录，核对入口、收款与拣货拒绝、状态日志、班次和服务任务。

换人会清除 HeldStore 中的个人挂单。新增显式同机交接，限同一主体、门店，单笔、15 分钟，内存仅留 SKU 和数量。普通登出仍清个人购物车和挂单。点单员选择交接后，由有收款权的同店员工重新登录，按当前商品目录复核价格、库存后取回，需另行确认收款。缺目录、会员、折扣、称重、自订金额、服务及已有订单不交接。

### §2 跨设备挂单、取单和自提核销
1. 先复现同机 HeldStore 无法跨进程的限制。用交易库 ord_pos_hold 保存主体、门店、创建员工、幂等键、SKU 快照、金额、状态、取单租约和结算回执。业务索引按主体门店隔离，服务端核实有效 SKU 与价格。不写入会员、令牌。结构脚本在交易库独立执行。
2. Pocket → /biz/register/holds（POST 挂单需 biz:order:create，GET 待取需 pay:cash:receive）→ apiActionGuard → 数据库动作规则 → BizHoldController → PosHoldService → 交易库。hold-claims、hold-releases、hold-payments 三个 POST 同属 /biz/register，均需 pay:cash:receive。领取和交回按行加锁，仅持有对应员工和客户端随机凭证的活动租约能结算，租期不超过挂单期限。
3. 交易收款使用固定来源键、服务端 SKU 与价格，StoreOrderService.create → 库存预占 → OfflineRecordService.record → 付清 → 库存确认 → 挂单完成。失败回滚，同一凭证重试取原回执。端上不再执行额外扣库。挂单不等于保留库存，缺货须交回。
4. 自提由 biz:receive 到货后交给 biz:verify 核销，沿用 POST /biz/pickup/verify。独立 QA 主体仅店长新增核销。备份、回滚验证、双设备并发领取与拒绝、现金及库存台账、核销重放均须回查。未改共享预置。

81 分库部署须先检查交易库是否具备基线 ful_verify_log，缺表按 15-pickup-verify-log.sql 补建空表。核销状态和日志写入使用同一交易库事务。

### 81 双设备验收记录（2026-12-17）

门店准入按方法登记五个接口。现金确认的顺序为单号预分配 → 门店归属锁 → 交易事务 → 锁定挂单与复核租约 → 门店销售单与库存预占 → 现金入账、库存确认与保存回执。重复付款核对同一员工、取单凭证、币种和金额后返回原回执。分库部署须先在交易库运行 14-pos-hold.sql，核对核销日志表，再在基础库执行 V769。

Pocket dfeb1dbd 在两个独立模拟器完成同店交接，挂单后重启服务仍可取单。双机订单和独立 API 重放测试各收现金 NT$1，库存 19 → 18 → 17，锁定 0。取单并发仅一次成功，交回后旧凭证与错误金额被拒。理货员核销被拒，店长一次成功，重复输入返回已核销。班次报表按时间统计正确，但付款表未关联班次号，交班后的独立 API 仍可收款，强制开班需要另行决策。

合入主分支时原 V761 至 V768 顺延为 V762 至 V769，主分支 V761 继续用于支付菜单清理。81 试点按脚本内容手工执行过，升级前按脚本名和实际表结构、规则核对，避免按旧编号重复执行。
