# TDD-美业接口路径不放编号（pocket 路径对齐第二期 · 美业）

状态：已实现
关联：[09-API设计 §0.6](design/数据库设计/n_base/09-API设计.md)（URL 不放编号，2026-12-02 用户定，四域通用）·
[TDD-pocket接口路径对齐](TDD-pocket接口路径对齐.md)（第一期：网关别名表；§1.1 写明第二期由控制器改正式映射、删别名）·
[API清单/pocket页面.tsv](API清单/pocket页面.tsv)（pocket 美业新路径）
创建：2026-12-03 · 最后更新：2026-12-03

## §0 对账一 · 需求 → 设计

用户 2026-12-03：「对齐美业的 api，从 app 上对齐服务端 api，url 按基础能域的规范，用统一格式，不要在 url 中嵌套变量。」

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | 美业 B 端端点（`/biz/x/beauty/*`）与美业人员维护（`/biz/personnel/*`）的正式路径不带编号：GET 编号走查询串，写操作编号走 JSON body，编号前的集合名改单数 | 10 个控制器的无编号映射，§2 路径表 |
| AC2 | 新路径与 pocket 已写好的新路径逐字一致（`ApiModule.Beauty`、`ApiModule.Booking` 的 v2 分支） | §2 路径表「pocket」列；`BeautyNoIdPathTest` |
| AC3 | 写操作 body 平铺：`{appointmentNo, expectedRevision, …}`，原请求字段的校验、严格解析（未知字段拒绝）不变 | `NoIdBodies`（`@JsonUnwrapped` 原请求记录） |
| AC4 | 门店准入、权限码、服务调用与旧路径相同；缺编号或编号不合形状回 400 | 新旧映射调同一服务方法；`BeautyNoIdPathTest` |
| AC5 | 旧路径留作 `@Deprecated` 别名：pocket 正式包美业模块默认仍走旧路径，ai-shop-bapp `service_store` 全部走旧路径；两端切换后删 | 控制器 `legacy*` 方法 |
| AC6 | 网关别名表不再改写美业路径（新路径已有真处理器，过滤器排在前面会把请求改回旧路径） | `biz-noid-aliases.tsv` 删 11 行 |

**孤立项**：无。

## §1 现状与影响面

- 现状：pocket 美业 / 预约排班模块的 v2 分支已按 §0.6 写好新路径；服务端靠 `NoIdPathAliasFilter` 在安全链前把新路径改写回 `{编号}` 旧路径（第一期），控制器注解里看不到新路径。
- 会被改到的：`beauty-web` 的 `BizAppointmentController`、`BizWorkOrderController`、`BizGuestRegistrationController`、`BizServiceOperationController`、`BizBusinessTraceController`、`BizServiceSubmissionController`、`BizServiceController`；`shop-merchant` 的 `BizPersonnelController`；网关别名表。
- 不受影响：服务层、DTO、库表、权限码；门店准入（`ShopStoreMemberRoutes` 按 `/biz/x/beauty/.+`、`/biz/personnel(?:/.*)?` 正则放行，新旧路径都命中；`CommerceRoutePolicy` 无美业专条）。
- 不在本期：C 端 `/mp/x/beauty/*`（无客户端在调，另排）；`/biz/resources`、`/biz/x/beauty/appointments` 列表等本来就没编号的端点不动。

## §2 方案

### 契约变更

端点（新增正式映射；旧路径保留为弃用别名）：

| 方法 | 新路径 | 编号 | 旧路径（别名） | pocket |
|---|---|---|---|---|
| GET | `/biz/x/beauty/appointment` | `appointmentNo` 查询串 | `/biz/x/beauty/appointments/{appointmentNo}` | 已接 |
| POST | `/biz/x/beauty/appointment/changes/previews` | body `appointmentNo` | `…/appointments/{appointmentNo}/changes/previews` | 已接 |
| POST | `/biz/x/beauty/appointment/changes` | 同上 | `…/appointments/{appointmentNo}/changes` | 已接 |
| POST | `/biz/x/beauty/appointment/cancellations` | 同上 | `…/appointments/{appointmentNo}/cancellations` | 已接 |
| POST | `/biz/x/beauty/appointment/no-shows` | 同上 | `…/appointments/{appointmentNo}/no-shows` | 已接 |
| POST | `/biz/x/beauty/appointment/work-orders` | 同上 | `…/appointments/{appointmentNo}/work-orders` | 已接 |
| GET | `/biz/x/beauty/work-order` | `workOrderNo` 查询串 | `/biz/x/beauty/work-orders/{workOrderNo}` | 已接 |
| GET | `/biz/x/beauty/work-order/bill` | 同上 | `…/work-orders/{workOrderNo}/bill` | 已接 |
| POST | `/biz/x/beauty/work-order/service-submissions` | body `workOrderNo` | `…/work-orders/{workOrderNo}/service-submissions` | 已接 |
| POST | `/biz/x/beauty/work-order/task-preparations` | body `workOrderNo`、`taskNo` | `…/work-orders/{workOrderNo}/tasks/{taskNo}/preparations` | 未用 |
| POST | `/biz/x/beauty/guest-registration/claims` | body `guestNo` | `…/guest-registrations/{guestNo}/claims` | 未用 |
| GET | `/biz/x/beauty/operation` | `operationNo` 查询串 | `…/operations/{operationNo}` | 未用 |
| POST | `/biz/x/beauty/operation/recoveries` | body `operationNo` | `…/operations/{operationNo}/recoveries` | 未用 |
| GET | `/biz/x/beauty/trace` | `businessNo` 查询串 | `…/traces/{businessNo}` | 未用 |
| GET | `/biz/x/beauty/service-submission` | `submissionNo` 查询串 | `…/service-submissions/{submissionNo}` | 未用 |
| POST | `/biz/x/beauty/service-submission/recovery-requests` | body `submissionNo` | `…/service-submissions/{submissionNo}/recovery-requests` | 未用 |
| GET | `/biz/x/beauty/service` | `skuNo` 查询串 | `/biz/x/beauty/services/{skuNo}` | 已接 |
| POST | `/biz/personnel/assignments` | body `personnelNo` | `/biz/personnel/{personnelNo}/assignments` | 未用 |
| POST | `/biz/personnel/account-links` | 同上 | `/biz/personnel/{personnelNo}/account-links` | 未用 |
| POST | `/biz/personnel/status-changes` | 同上 | `/biz/personnel/{personnelNo}/status-changes` | 已接 |

库表、权限码、i18n、配置：无。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `beauty-web/…/api/biz/NoIdBodies.java` | 写请求体：编号字段 + `@JsonUnwrapped @Valid` 原请求记录，JSON 平铺；未知字段仍落到原记录（严格解析的照样拒） |
| 修改 | 上述 7 个美业控制器 | 类级 `@RequestMapping` 去掉，每个方法写全路径；新映射为正式方法，旧映射改名 `legacy*` 并标 `@Deprecated`，两者调同一服务方法 |
| 修改 | `shop-merchant/…/BizPersonnelController.java` | 同上；body 记录 `PersonnelTarget<B>` 放在控制器内 |
| 修改 | `shop-gateway/…/gateway/biz-noid-aliases.tsv` | 删美业 10 行与 `/biz/personnel/status-changes` 1 行 |
| 新增 | `beauty-web/src/test/…/BeautyNoIdPathTest.java` | 新路径：编号从查询串 / body 取到、与旧路径调同一服务；缺编号 400；body 未知字段仍拒 |
| 修改 | `docs/technical/API清单/*`、`docs/api` 生成物 | 重新生成 |

计划：① 写 `BeautyNoIdPathTest`（先红）→ ② `NoIdBodies` 与控制器 → ③ 人员控制器 → ④ 删别名行、重生成清单 → ⑤ 跑美业 web 测试、网关别名测试、生成器 `--check`。

## §5 对账三 · 实现 → 需求

| AC | 测试 |
|---|---|
| AC1、AC2 | `BeautyNoIdPathTest#get_paths_take_number_from_query`、`#write_paths_take_number_from_body` |
| AC3 | `BeautyNoIdPathTest#flat_body_keeps_strict_unknown_field_rejection` |
| AC4 | `BeautyNoIdPathTest#missing_number_is_400`、`#foreign_store_header_is_rejected_on_new_path` |
| AC5 | `BeautyNoIdPathTest#legacy_paths_still_work`；美业既有 web 测试（旧路径）全过 |
| AC6 | `NoIdPathAliasFilterTest`、`gen-api-catalog.py --check` |

结果：见 §6。

## §6 对账二 · 实现记录

改动文件（未提交，32 个）与 §2 对照：

| §2 计划 | 实际 |
|---|---|
| `NoIdBodies` + 7 个美业控制器 | 一致。类级前缀统一为 `/biz/x/beauty`，新旧映射共用私有方法 |
| `BizPersonnelController` | 一致，`PersonnelTarget<B>` 放在控制器内 |
| 别名表删 11 行 | 一致（92 → 81 行，含 3 行注释） |
| `BeautyNoIdPathTest` | 一致，6 个用例 |
| 重新生成 `API清单/*` | 另外重生成了 `交易开发清单/60-API到数据库/*`（`gen-api-catalog.py` 的输入）、`docs/api/网关接口清单*.md`、两份 B 端权限矩阵、`docs/technical/README.md` 文档索引 |

偏差：

| 设计 | 实际 | 为什么 |
|---|---|---|
| 不改既有测试 | `BeautyBookingRoutesTest` 改 2 行（类级前缀断言）；`NoIdPathAliasFilterTest` 行数下限 80 → 70；`BizEndpointPermTest` 登记 3 个人员新路径为 `STORE_ADMIN`；`PersonnelControllerTest` 加新路径用例 | 前缀、行数、权限登记都是本次有意改动的直接后果 |
| — | `known-app-backend-orphan.txt` 加 3 条人员新路径 | b-app 网页不调人员端点（pocket 调），与旧路径同列入基线 |
| — | `60-API到数据库/tables.tsv` 有几行与美业无关的计数变化（如 `mbr_reach_task`） | 该生成物在 HEAD 就已过期，这次从干净的 HEAD 重生成顺带对齐，不含其他会话未提交的改动 |
| — | 手写文档 `美业-功能清单.md`、`B端服务业-App接口与插件接口对照.md` 换成新路径 | 避免读者照旧路径对齐；交接记录与历史 TDD 不改 |
| 缺编号回 400 | 空串编号（`?workOrderNo=`）在 standalone MockMvc 里不触发 `@NotBlank` | 运行时由类级 `@Validated` 代理校验，属框架行为；测试改测「缺参」与「body 缺编号」 |

测试（2026-12-03，本机，干净 worktree = HEAD + 本次改动；shop-app 用 MySQL 测试库）：

| 用例 | 结果 |
|---|---|
| `beauty-web` 全部（含 `BeautyNoIdPathTest` 6、`BeautyBm04IngressTest` 52、`BeautyBookingIngressTest` 6） | 80/80 |
| `PersonnelControllerTest`、`NoIdPathAliasFilterTest`、`BizEndpointPermTest` | 3/3、8/8、12/12 |
| `NoIdPathAliasFlowTest`、`StoreScopedDailyRoutesFlowTest`、`EndpointSnapshotTest`、`ArchitectureTest` | 3/3、29/29、1/1、27/27（1 跳过，原有） |
| `gen-api-catalog.py --check`、`check-app-contract.py --check`、`check-app-backend-orphan.py --check`、`check-v2-docs.mjs` | 通过 |
| `check-generated-docs.mjs --check` | 仍红，但红项与 HEAD 相同（10 项，HEAD 原有）；本次没有新增，`docs/technical/README.md` 一项已修好 |

后续：17 个美业 `legacy*` 方法已于 12-03 删除（用户定「这次一起删」，见 [TDD-美业清理旧库链接与旧代码](TDD-美业清理旧库链接与旧代码.md)）；人员的 3 个旧路径仍保留。pocket 正式包与 ai-shop-bapp `service_store` 须同步切到新路径。
