# 商家与 Pocket 权限设计评审 · 从岗位任务到接口

2026-12-16 · 目标方案，尚未生效。仅覆盖商家主体及门店员工。会员账户和平台运营人员分别使用自己的认证入口，不继承商家权限。文中“会员运营”指商家员工。

建议保留老板身份，预置七种员工岗位。先确定每个岗位要独立完成的工作，再把跨岗位、涉及资金或批量数据的操作做成可选授权。只把数据库功能点当作权限词典，未用现有角色、员工授权或使用频率决定岗位权限。

## 1. 岗位与 Pocket 展示目标

所有员工均可进入本人资料、切换已授权门店和退出登录。下表是业务验收目标，页面名称描述功能范围，部分页面仍需开发。门店未开通相应业务时隐藏对应入口。表中列出的选配项都不随岗位自动授予。

| 身份或岗位 | 默认任务及可见页面 | 按需增配 | 默认不可见或不可执行 |
|---|---|---|---|
| 老板（主体身份） | 本主体各店、员工与授权、收款配置、结算、方案采购 | 高风险操作二次确认 | 其他主体、平台后台，禁止把属主身份作为角色分配 |
| 店长 | 本店订单、班次、经营汇总、异常待办 | 日结、值班审批、服务调度、门店装修 | 收款、退款执行、改登录资料、授权、资金配置、明细导出 |
| 开单员 | 选品、建单、挂单、本人未结单、交给收银台 | 预约前台、取货核销、并台 | 支付方式、钱箱、退款、维护标价、全店订单 |
| 收银员 | 开班、选品建单、接收待结单、现金收款、本人小票与交班 | 电子收款、开票、补打 | 外部记账、退款、任意改价、其他人班次、日结 |
| 仓管 | 到货、分拣、库存查询、正常出入库 | 盘点、差异复核由另一人执行 | 定价、商品发布、销售金额、会员、收款 |
| 配送员 | 本人配送任务、必要联系信息、发货与送达 | 无 | 全店订单、金额、取货核销码、顾客库 |
| 客服 | 关联订单摘要、评价、售后受理与提交退款申请 | 会员资料纠正 | 退款执行、储值变动、批量导出 |
| 技师（服务业） | 本人服务任务、开始与完工 | 权益核销 | 全店预约、派工、自审、收款、结算 |

店长兼收银时显式追加收银职责。开单员交单后，指定收银台才能读取该待结单，结清后撤销临时范围。财务对账、商品维护、营销、设备运维等按职责单独选配。兼岗保留每项授权自己的数据范围，不能把某项的全店范围套用到其他操作。发起人与复核人即使兼岗也不得为同一人。

## 2. 数据库与服务端的分工

1. 从 `sys_function` 与 `sys_function_point` 的 BIZ 目录取权限点。核对的 81 个码均已启用且标记 IMPLEMENTED，其中 52 个 ui_ready 为 1，29 个为 0。该标记不能证明 Pocket 已有入口或接口已完整鉴权。
2. [BizPerms.java](../../../backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizPerms.java) 有 82 个码。额外的 `mch:pay:store-method` 由属主身份覆盖，见 BizPaymentController 与 MerchantRoleFlowTest。保留为不可分配项。矩阵中另外建议限属主的码属于业务决策，不能据此推断今天的接口已限制。
3. 登录后用 mch_login、mch_account 确认主体成员与属主身份。mch_role 定义岗位，mch_role_point 连接权限点，mch_grant 记录角色或个人授权。按主体、门店和有效状态计算授权并集。建议将个人例外设为限时授权，停用或撤权时同步检查其他角色和直授来源。仅移除一个角色不能保证回收同码权限。
4. 管理员通过 `GET /biz/role-perms` 获取可分配目录。目标是数据库启用点、服务端已实现且允许委派的点、门店开通模块和操作者可授范围的交集。保存时重新校验，拒绝未知码、保留码、越店和越权授权。当前还受 BizPerms.selectableCodes() 过滤，新增数据库记录不会自动开放。
5. Pocket 带 X-Store-No 调 `GET /biz/context`，使用 owner、perms 控制展示。建议补充作用范围与权限版本。切店清空上家缓存，撤权或收到 403 后刷新并退出失权页面。离线没有有效授权时禁止高风险操作，回放时逐笔复验。
6. 服务端验证身份、门店、动作码、资源归属、字段范围、单据状态和审批凭证。属主也受主体隔离及交易约束。Pocket 在 Permissions.kt 组合权限，菜单只要有可用子项即可展示，页面直达重新校验，按钮按具体动作校验。权限码由服务端维护，通过 scripts/check-pocket-permissions.py 生成 PermCodes.kt，禁止按角色名放行。

## 3. 逐条核对业务链路

| 优先级与任务 | 当前代码、API 与权限 | 目标及验收条件 |
|---|---|---|
| P0 零售现金 | PayScreens.kt 检查 `pay:cash:receive`。RemoteCheckout.kt 先 POST /biz/store-orders（BizStoreOrderController.create，`biz:order:create`），再 POST /biz/payment/offline-records（BizOfflineRecordController.record，`mch:pay:offline:record`）。部分建单异常可能继续记账 | 服务端按方式判权，CASH 使用现金权，转账、外部 POS、其他收款另授权。禁止仅为现金补发外部登记权，Pocket 会同时出现其他收款。建单拒绝必须终止，重试不得重复记账。服务业 offline-receipts 不能证明零售已打通 |
| P0 电子收款 | RemotePayments.kt 创建收款用 `mch:pay:collect`，GET /biz/payment/collect-status 与 POST /biz/payment/order/get 转 GET /biz/payment/orders/{payOrderNo} 用 `mch:pay:order:view` | 新增仅本单状态查询，前台不能浏览全店流水。组合支付同时要求对应各渠道权限。现金岗看不到刷卡、扫码、混合支付 |
| P0 退款 | OrdersScreen.kt、OrderDetailScreen.kt 的退款入口要求订单可读和 `mch:pay:refund`。RemoteOrders.kt 的 POST /biz/payment/refund 使用原路退款权，POST /biz/payment/offline-record/refund 转到 /biz/payment/offline-records/{recordNo}/refund 使用 `mch:pay:offline:manage`，还共用更正和作废 | 分开申请、复核、执行。按原渠道区分现金、外部、原路、储值退款。无单退货额外审批。终端临时授权核对订单、金额、操作者和有效期，只能消费一次，不能当永久退款权 |
| P0 员工与身份 | MyselfScreens.kt 的临时密码入口对应 `biz:staff:pwd-reset`。BizStaffController 还将密码、登录邮箱和电话修改放在同一码下。`biz:store:admin` 还关联建店和采购 | 拆人员查看、档案维护、临时密码、登录身份变更、角色授权。拆分前不委派粗粒度权限。店长协助登录也不能改变身份或给自己加权 |
| P0 数据隔离 | BizOrderController.courierOnlyOrderView 依赖岗位组合。BizStoreSyncController 的 GET /biz/store/snapshots/members 与建单权相关。BizMemberController 的 GET 和 POST /biz/members 共用 `biz:customer` | 配送按任务裁剪字段，兼岗不扩大任务数据。收银仅返回匹配顾客摘要，不同步完整会员库。会员检索、修改、导出分权 |
| P1 商品库存 | Goods.kt 商品入口使用 `biz:goods`，BizGoodsQueryController 的 GET /biz/goods 与 /biz/goods/detail 用 `biz:stock`，BizGoodsShelfController 上下架用 `biz:goods` | 独立选品只读、商品编辑、标价、发布、出入库、调整。收银能选品，仓管不能改价。交易改价单独使用 `biz:order:reprice` |
| P1 经营报表 | Pocket report 用 `mch:pay:statement`，BizReportController 的 GET /biz/report/daily 等用 `biz:customer`。ReportExportServiceImpl 要求 FINANCE 和 REPORT_EXPORT，库存类另需 STOCK | 店长只看经营汇总，财务看流水。导出要求来源读权与导出权，禁止为看报表附带会员管理、进件、库存写权 |
| P1 发票与打印 | Permissions.kt 中 inv.issue 接受 INVOICE_ISSUE 或 PRINT_REPRINT。更新开票资料要求 ISSUE，发票投递还涉及 READ 和 PRINT_EXPORT | 分开开票、补印、投递、作废。仅补打不能编辑税务信息，投递逐项检查所需权限 |
| P1 门店与行业 | 预约读写、服务任务、储值、权益、餐饮、设备和班次有独立服务端码，部分没有 Pocket 枚举 | 按行业启用，先补齐任务入口和接口，再开放岗位。没有可用任务时显示本人页，不自动跳到收银 |

### 建议新增的最小权限点

以下为候选契约，未写入数据库。优先复用已有单一动作码，如现金、建单和本人交班。新点需同步数据库目录、Java 常量、可委派规则、接口测试、Pocket 枚举与页面。

| 业务 | 候选码 | 数据范围 |
|---|---|---|
| 前台交易 | `biz:goods:read`、`biz:order:worklist`、`mch:pay:status:read`、`biz:customer:lookup` | 在售摘要、本人或交接订单、关联支付、脱敏顾客 |
| 店长 | `biz:report:summary`、`biz:staff:read`、`biz:staff:temp-password` | 本店汇总，员工查看与临时密码按需委派 |
| 履约 | `biz:delivery:self`、`biz:stock:read`、`biz:stock:move`、`biz:stock:adjust` | 已派任务、本店库存，异常调整另审 |
| 退款 | `biz:refund:request`、`biz:refund:approve`、`mch:pay:cash:refund`、`mch:pay:external:refund`、`biz:sv:refund` | 指定原单、渠道、剩余可退额，线上执行沿用 PAY_REFUND |

## 4. 对账文件与统计边界

- [岗位与功能矩阵](业务权限-岗位与功能矩阵.tsv) 按 82 个码逐一列出数据库状态、Java 定义、控制器引用、Pocket 功能及请求。6 个建议默认、38 个选配、17 个审批、13 个先收窄、8 个限属主。分类按现有码计数。岗位表还包含待新增的能力，不能直接导入矩阵。审批需额外业务机制，不能只授一个码。
- [Pocket 功能规则](业务权限-Pocket功能规则.tsv) 逐项核对 Permissions.kt 的 42 个功能键与 38 个不同码，列出 Kotlin 直接引用及目标条件。调用点不覆盖间接路由。未映射功能键的码可能用于后台或接口依赖。
- [接口与代码对账](业务权限-接口与代码对账.tsv) 按 HTTP 方法、网关别名与路径参数归一后匹配。扫描得到 935 条服务端控制器声明，Pocket 调试目录 324 个商家请求中 258 个匹配，关联 262 条声明。余下 66 个包含 59 个行业扩展、6 个动态商城路径和 1 个离线导入。须追踪插件注册、动态前缀及离线导入处理器。未命中不能判为接口不存在。
- 同路径多实现保留多行。接口表以 PreAuthorize 原式为准，方法体引用只供定位，空白需另查网关和服务层。测试登记按路径辅助检索，不能证明实际授权。上述结果仅为源码与目录静态核对。

## 5. 迁移与验收顺序

1. 先为现金、外部收款、本人订单、退款和身份管理编写允许与拒绝用例。增加细分点与服务端资源检查后，再开放对应配置。保留现有岗位，禁止自动把一个旧码扩成全部新码。
2. Pocket 更新功能键、页面、菜单和按钮，补齐无入口的任务页。用独立 QA 门店按目标模板建测试员工。旧授权只在迁移阶段用于比较变化，逐人确认增权，按店切换，保留回退版本。
3. 在免费现金门店验证开单员交单、收银员收现交班、店长只读复核。分别核对入口、直达页面、实际请求、返回字段、账务结果及审计。拒绝操作要求无业务写入，不能仅凭按钮隐藏验收。
4. 补测仓管调整、配送兼岗、客服申请、技师本人任务，覆盖跨店、撤权、离线重放、审批过期和重复提交。未开通行业及电子渠道用隔离测试环境验证。上述为待执行用例，本轮未改权限或运行模拟器。
