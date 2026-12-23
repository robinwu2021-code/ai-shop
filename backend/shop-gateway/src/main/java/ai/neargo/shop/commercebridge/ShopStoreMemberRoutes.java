package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.starter.security.CommerceRoutePolicy.HostRoute;
import java.util.List;

/**
 * 主机的日常经营接口：登录的是账户，选了门店之后按「令牌 + 该门店成员 + 接口自己的权限码」放行
 * （TDD-账户登录与选店校验）。权限码仍由各控制器的 {@code @PreAuthorize} 判，这里只决定「能不能进门店上下文」。
 *
 * <p><b>为什么逐个登记而不是放开兜底</b>：商城路由策略对未登记的受保护路由默认拒绝（commerce-portable-design §164）。
 * 新模型门店上线之后，没登记的老经营接口全部 70006 —— 新店主建完第一家店，商品、订单、主体、收款一个都打不开。
 * 在这里登记，默认拒绝的规矩不变；新增经营接口时同步登记，测试 {@code StoreScopedDailyRoutesFlowTest} 盯着。
 */
final class ShopStoreMemberRoutes {

    private static final String ID = "[A-Za-z0-9_-]{1,64}";
    private static final String STORE = "/biz/store/[A-Za-z0-9_-]{1,64}/";
    private static final String STORE_PLURAL = "/biz/stores/[A-Za-z0-9_-]{1,64}/";

    static final List<HostRoute> ALL = List.of(
            // 商品：列表、编辑、草稿与发布、版本、库存与本店价、识别与规格
            HostRoute.of("GET,POST,PUT", "/biz/goods(?:/.*)?"),
            HostRoute.of("GET", "/biz/register/products"),
            HostRoute.of("GET,POST", "/biz/register/holds"),
            HostRoute.of("POST", "/biz/register/hold-(?:claims|releases|payments)"),
            // 班次、钱箱、日结（TDD-班次钱箱日结上服务端 §2.6）
            HostRoute.of("POST", "/biz/cash-shift/(?:open|close)"),
            HostRoute.of("GET", "/biz/cash-shift/(?:current|get|list)"),
            HostRoute.of("POST", "/biz/(?:cash-entry|cash-count|day-close)/create"),
            HostRoute.of("GET", "/biz/(?:cash-entry/list|day-close/get|day-close/list)"),
            // 门店端实时通知建连与回执（TDD-实时通知模块SSE §2.10）：门店取 X-Store-No，权限码 biz:receive 由控制器判
            HostRoute.of("POST", "/biz/realtime/(?:stream|ack)"),
            // 连锁门店侧（n_base 四域 WP5，09 §5.2）：所在连锁与同连锁他店、他店库存、总部下发的查看与套用
            HostRoute.of("GET", "/biz/chain/(?:overview|peer|store-dispatches|store-dispatch)"),
            HostRoute.of("POST", "/biz/chain/(?:peer-stock|store-dispatches/apply)"),
            HostRoute.of("GET,POST", "/biz/sku-identity(?:/.*)?"),
            HostRoute.of("GET,POST", "/biz/(?:spec-dims|spec-props|spec-values|spec-templates|spec-override|my-spec-dims)(?:/.*)?"),
            HostRoute.of("GET", "/biz/(?:spu-std|pickable-props|category/tree|freight-template/list)"),
            // 订单与售后
            HostRoute.of("GET,POST", "/biz/order(?:/.*)?"),
            HostRoute.of("GET,POST", "/biz/after-sale(?:/.*)?"),
            // 本店可选快递公司（发货页 / 改运单 / 发货设置的承运商清单，TDD-商户App快递公司 E7）
            HostRoute.of("GET", "/biz/express/companies"),
            // 收款（「收款」Tab、收款码、退款、代客收款）
            HostRoute.of("GET,POST,PUT,DELETE", "/biz/payment(?:/.*)?"),
            // 商户主体（「我的门店 › 商户」）
            HostRoute.of("GET,POST,PUT", "/biz/entities(?:/.*)?"),
            HostRoute.of("GET", "/biz/entity"),
            // 台湾 P0 S5 进件状态（K4）：Pocket 门店详情与进件状态页按所选门店查渠道状态与刷新；12-07 .81 上漏登记 70006
            HostRoute.of("GET,POST", "/biz/entity/onboarding-status(?:/refresh)?"),
            // 本店的分类、发货设置、运费模板、线上售卖规则、库存同步
            // （09-API设计 §0.6 起门店号不进路径的几条：门店号走查询串 / 请求体，不传 = 所选门店）
            HostRoute.of("GET,POST,PUT", STORE + "(?:ship-setting|freight-template|sell-rules|stock-sync)"),
            HostRoute.of("GET,POST", "/biz/store/categories"),
            HostRoute.of("GET,POST", STORE + "categories"),   // 旧路径别名，pocket 切换后删
            HostRoute.of("PUT", "/biz/store/ship-setting"),
            // 本店门店代码（立牌链接 /h5/s/{代码}；2026-11-07 台北早餐 166 上 70006）
            HostRoute.of("POST", "/biz/store/slug"),
            // 本店开通收款：把收款商户挂到这家店
            HostRoute.of("POST", "/biz/store/payment"),
            HostRoute.of("GET", "/biz/store/entity/relink-check"),
            HostRoute.of("POST", "/biz/store/entity"),
            // 旧路径：pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）
            HostRoute.of("GET", STORE + "entity/relink-check"),
            HostRoute.of("POST", STORE + "entity"),
            HostRoute.of("GET,PUT", "/biz/auth/pos-pin"),
            HostRoute.of("PUT", "/biz/auth/pos-pin/policy"),
            HostRoute.of("POST", "/biz/auth/pos-pin/verify"),
            HostRoute.of("GET", "/biz/auth/pos-pin/recovery/methods"),
            HostRoute.of("POST", "/biz/auth/pos-pin/recovery/challenges(?:/" + ID + "/verify)?"),
            HostRoute.of("PUT", "/biz/auth/pos-pin/recovery"),
            // 店员与角色（「我的 › 店员管理」）：权限码由控制器判，这里只放进门店上下文
            // 员工号、角色码在请求体（09-API设计 §0.6）；带编号的旧路径留给 pocket，切换后删除（10-pocket接口对照表）
            HostRoute.of("GET,POST", "/biz/staff(?:/logs|/status|/store|/[A-Za-z0-9_-]{1,64}/(?:status|store))?"),
            HostRoute.of("POST", "/biz/staff/(?:password-target|temp-password)"),
            // 加员工的建议编号、补手机号 / Email、改登录方式（19 号方案 A9 / A13、09 §6）。staff/login 是「改员工的登录方式」，
            // 不是登录前接口；仅主体属主等限制由控制器与接口动作表判
            HostRoute.of("POST", "/biz/staff/(?:next-employee-code|contact|login)"),
            HostRoute.of("GET,POST", "/biz/(?:roles|role-perms)"),
            HostRoute.of("GET", "/biz/(?:role-templates|role-template/diff)"),
            HostRoute.of("POST", "/biz/role-template/(?:adopt|apply)"),
            HostRoute.of("POST", "/biz/role(?:/[A-Za-z0-9_.:-]{1,64}(?:/delete)?)?"),
            // P1 管理空间/品牌/组织上下文按 actor + 目标资源授权，精确 ACCOUNT 路由见 CommerceRoutePolicy。
            // 证照、协议与收款渠道（标准开店：选了门店之后补证照）
            HostRoute.of("GET,POST", "/biz/qualifications(?:/recognize|/save)?"),
            HostRoute.of("POST", "/biz/merchant/agreement/accept"),
            HostRoute.of("GET", "/biz/merchant/pay-channel"),
            // 出款账户（App F06 收款账户；按选中门店所属主体取数，权限码 biz:finance 由控制器判）
            HostRoute.of("GET,POST", "/biz/payout-account"),
            // 申请支付服务不在这里：它要主体级收款目标，登记在 CommerceRoutePolicy 的 foundation 通道（同 pay-channel）
            // 地图选点（门店地址）
            HostRoute.of("GET", "/biz/geo/(?:tips|reverse)"),
            // 首页看板
            HostRoute.of("GET", "/biz/dashboard/(?:todo|stats)"),

            // —— App 第二批（2026-11-08 台北早餐 166 上 70006；TDD-账户登录与选店校验 §2 第三步）——
            // 门店资料、公告、分享物料。/biz/store 不按族登记：/{门店}/pay-setting 要业务端权益，整族会绕过它
            HostRoute.of("GET,POST", "/biz/store"),
            HostRoute.of("POST", "/biz/store/(?:announcement|announcement/recent/remove|scope-preview)"),
            HostRoute.of("GET", "/biz/store/(?:share-kit|poster|qrcode)"),
            // 手持收银机离线同步（TDD-手持收银机离线同步-第一批）：方案状态、员工名册、四类门店快照
            HostRoute.of("GET", "/biz/store/(?:plan-status|staff-roster)"),
            HostRoute.storeless("GET", "/biz/store/snapshots/(?:members|beauty-services|beauty-products|dine-menu)"),
            HostRoute.of("POST", "/biz/store/(?:rename|status)"),
            // 方案（含试用）
            HostRoute.of("GET", "/biz/plan"),
            HostRoute.of("GET,POST", "/biz/plan/purchases(?:/.*)?"),
            HostRoute.of("POST", "/biz/plan/trial"),
            // 评价
            HostRoute.of("GET,POST", "/biz/review(?:/.*)?"),
            // 列印：打印机、任务、模板、场景、监控
            HostRoute.of("GET,POST,PUT", "/biz/print/.+"),
            // 电子发票（TDD-发票模块 §23.4）：开立、查询、作废 / 折让 / 重送、打印事实，及本店开票设置与号段。
            // 权限码 biz:invoice:* 由控制器判；2026-11-23 v2 上新模型门店全部 70006 STORE_ACCESS，即漏登记
            HostRoute.of("GET,POST", "/biz/invoices(?:/.*)?"),
            HostRoute.of("GET,POST", "/biz/invoice-applications"),
            HostRoute.of("GET", "/biz/invoice-applications/" + ID + "(?:/(?:revisions|events))?"),
            HostRoute.of("POST", "/biz/invoice-applications/" + ID + "/(?:revisions|rejections|cancellations|issuances)"),
            // 开票通道直接开通，不设申请（TDD-B端接口新分库10500修复 D3）：建账户、提交凭据
            HostRoute.of("GET,POST", "/biz/invoice-channel-accounts"),
            HostRoute.of("POST", "/biz/invoice-channel-accounts/" + ID + "/(?:credentials|verification)"),
            HostRoute.of("GET", "/biz/invoice-channel-routes"),
            // 发票设置优化 S1：换使用中账户与换前检查
            HostRoute.of("POST", "/biz/invoice-channel-routes/activations"),
            HostRoute.of("GET", "/biz/invoice-channel-routes/activations/check"),
            // 台湾发票 IV3 开通代办（I-S14）：店长提交、查看、撤回；权限码 biz:invoice:setup 由控制器判。12-07 .81 上漏登记 70006
            HostRoute.of("GET,POST", "/biz/invoice-channel-requests"),
            HostRoute.of("POST", "/biz/invoice-channel-requests/" + ID + "/cancellation"),
            HostRoute.of("GET,POST,PUT", "/biz/invoice-setup/(?:profile|providers|ranges|provider-verification|provider-tracks|provider-ranges)"),
            // 门店开票设定与常用品项（TDD-统一订单与开票资料 P2）：读 biz:invoice:read、写 biz:invoice:setup，由控制器判
            HostRoute.of("GET,PUT", "/biz/invoice-setup/store-settings"),
            HostRoute.of("GET,POST", "/biz/invoice-setup/store-items"),
            HostRoute.of("PUT,DELETE", "/biz/invoice-setup/store-items/" + ID),
            // 门店零售单（TDD-统一订单与开票资料 P1）：POS 建单、详情与开票准备度、补开票资料、取消未付款的单。
            // 权限码 biz:order:create / biz:order:view / biz:invoice:issue 由控制器判，这里只放进门店上下文
            HostRoute.of("POST", "/biz/store-orders"),
            HostRoute.of("GET", "/biz/store-orders/" + ID),
            HostRoute.of("PUT", "/biz/store-orders/" + ID + "/invoice-data"),
            HostRoute.of("POST", "/biz/store-orders/" + ID + "/cancel"),
            // 收银机断网单补录（TDD-手持收银机离线同步）：与建单同一权限码 biz:order:create，由控制器判
            HostRoute.of("POST", "/biz/store-orders/offline-import"),
            // 柜台服务端算价（TDD-零售柜台服务端算价）：试算、看报价、带报价号建单；权限码 biz:order:create 由控制器判
            HostRoute.of("POST", "/biz/store-order/quote/create"),
            HostRoute.of("GET", "/biz/store-order/quote/get"),
            HostRoute.of("POST", "/biz/store-order/quote/confirm"),
            // 门店订单出码 / 付款链接（订单改造 C4）：权限码 mch:pay:collect 由控制器判，本店的单由服务层核
            HostRoute.of("POST", "/biz/payment/terminal-profile"),
            HostRoute.of("POST", "/biz/store-orders/collections"),
            // 门店销售单发起指定终端收款（TDD-门店销售单指定终端收款）：发起、列表、单笔（可刷新）、撤回；权限码 mch:pay:collect 由控制器判
            HostRoute.of("GET,POST", "/biz/store-orders/" + ID + "/terminal-payments"),
            HostRoute.of("GET", "/biz/store-orders/" + ID + "/terminal-payments/" + ID),
            HostRoute.of("POST", "/biz/store-orders/" + ID + "/terminal-payments/" + ID + "/cancel"),
            // 以下几组 12-14 才补登记（.81 a352a62cd 上新模型门店 70006；PocketRoutesAdmissionTest 盯着）。
            // 刷卡退款与退回异常收款（06 §6.12–6.13）：控制器 merchantAccount + 服务层按所选门店与权限码判
            HostRoute.of("POST", "/biz/store-orders/" + ID + "/terminal-refunds"),
            HostRoute.of("GET", "/biz/store-orders/" + ID + "/terminal-refunds/" + ID),
            HostRoute.of("POST", "/biz/store-orders/" + ID + "/terminal-payments/" + ID + "/return"),
            // 订单改造 C4 出码与付款链接、C8 统一退款与查进度（单号都在请求体）：权限码由控制器判
            HostRoute.of("POST", "/biz/store-orders/collections"),
            // 门店订单分帐（餐饮点餐 M9 步骤 6，单号在请求体）：权限码 mch:pay:collect 由控制器判
            HostRoute.of("POST", "/biz/store-orders/split-plans/(?:create|get|cancel)"),
            HostRoute.of("POST", "/biz/store-orders/refunds(?:/get|/preview)?"),
            // 异常收款待办与确认退回：控制器 canBiz mch:pay:refund，按所选门店查
            HostRoute.of("GET", "/biz/store-orders/abnormal-payments"),
            HostRoute.of("POST", "/biz/store-orders/abnormal-payments/return"),
            // 店长授权（06 §6.10）：控制器 memberOfSelectedStore
            HostRoute.of("POST", "/biz/auth/manager-grants(?:/offline)?"),
            // 离线号段（D1）：控制器 merchantAccount
            HostRoute.of("POST", "/biz/number/segment/allocate"),
            // 门店照片（台湾 P0 S7b）：所选门店，控制器 canBiz biz:store:admin
            HostRoute.of("GET,POST", "/biz/store/photos"),
            HostRoute.of("GET", "/biz/store/photo/preview"),
            // 通知设置
            HostRoute.of("GET,PUT", "/biz/notify/(?:setting|sms-phones|email|wecom)"),
            // 自提与自提点
            HostRoute.of("GET,POST", "/biz/pickup(?:/.*)?"),
            HostRoute.of("GET,POST", "/biz/pickup-points(?:/candidates)?"),
            // 进销存，及本店线下销售、库存总览 / 对齐 / 对账（sell-rules、stock-sync 见上）
            HostRoute.of("GET,POST,PUT", "/biz/inventory/.+"),
            HostRoute.of("GET,POST", STORE + "(?:offline-sale|stock-overview|stock-alignment|stock-reconcile)(?:/.*)?"),
            // 门店级配送方式（App W05 多选；取代主体级 fulfillmentReach 单选。TDD-商户App接口字段对齐「已拍板 2」）
            HostRoute.of("GET,PUT", "/biz/store/fulfillment"),
            // 关掉一路前的影响清单（…/fulfillment/{channel}/impact）**刻意不在这里登记**：它走 LEGACY_PREVIEW，
            // 老模型账号的「目标店必须在本人范围内」靠那条通道校验（CommerceAccessSecurityFlowTest#assertLegacyImpact）。
            // 登记成门店成员路由会让老账号跳过它。新模型门店怎么开放另行处理（TDD-商户App接口字段对齐 §6）
            // 餐饮插件（门店功能矩阵开发计划 E3）：242 个商家接口各自 @PreAuthorize 判权、按所选门店取数据范围，
            // 这里只放进门店上下文。按方案拦截（END_FNB）留到 App 接入业务端令牌后改走 END_PROTECTED（TDD-B端门店功能矩阵与方案准入 §4-4）
            HostRoute.of("GET,POST,PUT", "/biz/x/food/.+"),
            // 外卖平台接单 / 拒单、渠道连接与对账（餐饮首批的外送部分）：68 个商家接口同样各自 @PreAuthorize
            HostRoute.of("GET,POST,PUT", "/biz/x/commerce/.+"),
            // 外卖接单策略（含暂停 / 恢复接单的 enabled 开关；类级 @PreAuthorize biz:store:admin）：App 餐饮 14-14
            HostRoute.of("GET,POST", STORE_PLURAL + "channel-order-policies(?:/[A-Za-z0-9_.:-]{1,64}(?:/enabled)?)?"),
            // 业务单收款汇总（TDD-业务单收款汇总）：@PreAuthorize mch:pay:order:view，路径门店须等于所选门店
            HostRoute.of("GET", STORE_PLURAL + "receivables/[A-Za-z0-9_.:-]{1,64}"),
            // 美业插件（开发计划 B3）：26 个商家接口在服务层判权（AppointmentAccess / ReceptionAccess /
            // ServiceSubmissionAccess / ServiceExecutionAccess），另 5 个 @PreAuthorize；逐条审计见开发计划第八节
            HostRoute.of("GET,POST", "/biz/x/beauty/.+"),
            // 服务业共用的人员（shop-merchant）：各接口 @PreAuthorize biz:store:admin。资源与周排班的旧端点已随平台预约引擎
            // 删除（TDD-美业预约收口行业库 B5/Q5），美业的维护入口在 /biz/x/beauty 下（美业清单 P2），不再登记旧路径
            HostRoute.of("GET,POST", "/biz/personnel(?:/.*)?"),
            // 预约时段与停约（BizStoreFulfillmentController，@PreAuthorize biz:store）：App 服务业 15-13 停约要用
            HostRoute.of("GET,POST", "/biz/stores/[A-Za-z0-9_-]{1,64}/appointment-slots"),
            HostRoute.of("POST", "/biz/appointment-slots/[A-Za-z0-9_-]{1,64}/close"),
            // 会员、标签、分群、设置、触达
            HostRoute.of("GET,POST,PUT", "/biz/(?:members|member-tags|member-segments|member-reach)(?:/.*)?"),
            HostRoute.of("GET", "/biz/member/(?:order|coupon)/list"),
            HostRoute.of("POST", "/biz/member-tag/idle-rule/update"),
            HostRoute.of("POST", "/biz/member/birthday/update"),
            HostRoute.of("GET,PUT", "/biz/member-settings"),
            HostRoute.of("GET", "/biz/member-grade/get"),
            HostRoute.of("POST", "/biz/member-grade/(?:publish|stop)"),
            // 优惠券与核销、门店积分
            HostRoute.of("GET,POST,PUT", "/biz/coupons(?:/.*)?"),
            HostRoute.of("GET", "/biz/coupon-issues"),
            HostRoute.of("GET", "/biz/coupon/usage/list"),
            HostRoute.of("GET,POST", "/biz/coupon-redeem(?:/.*)?"),
            HostRoute.of("GET", "/biz/auto-coupon/list"),
            HostRoute.of("POST", "/biz/auto-coupon/update"),
            HostRoute.of("GET", "/biz/times-card/(?:list|get)"),
            HostRoute.of("POST", "/biz/times-card/(?:create|update|status/update|usage/cancel)"),
            HostRoute.of("GET,POST", "/biz/points/store-[a-z-]+(?:/[a-z-]+)?"),
            // 团购 / 接龙 / 报价、账期
            HostRoute.of("GET,POST", "/biz/(?:groups|group|group-request|quote|period)(?:/.*)?"),
            // 平台活动与营销活动
            HostRoute.of("GET,POST", "/biz/(?:platform-activity|activities|campaign)(?:/.*)?"),
            HostRoute.of("GET,POST", "/biz/(?:activity-presets|activity-conflicts|marketing-summary|marketing/summary)"),
            // —— App 第三批（2026-11-19 清点：准入表里关着、而商户 App 在调用的入口，docs/api/B端门店准入-补登记建议.md 第一组）——
            // 结算、发票、保证金与欠款（「我的 › 结算」；权限码 biz:finance 由控制器判）
            HostRoute.of("GET", "/biz/platform-subsidy/list"),
            HostRoute.of("GET", "/biz/settle/(?:batch|bills|daily-flow|income|invoice-pending|invoice-title|invoices|rate-card|statement)"),
            HostRoute.of("POST", "/biz/settle/invoices"),
            HostRoute.of("GET", "/biz/(?:deposit|deposit/txns|merchant/debt)"),
            // 配送规则、申请服务社区（biz:store）
            HostRoute.of("GET,POST", "/biz/delivery/rule"),
            HostRoute.of("GET", "/biz/communities/applies"),
            HostRoute.of("POST", "/biz/communities/(?:apply|from-map)"),
            // 客户、会员码识别、跨店统计（biz:customer；跨店统计另有档位检查 70023，登记后那条检查才轮得到）
            HostRoute.of("GET", "/biz/(?:customers|cross-store/compare|cross-store/overview)"),
            HostRoute.of("POST", "/biz/member-code/resolve"),
            // 行政区划与小区（公共数据；端上只在选了门店之后的页面用：配送范围、商品列表）
            HostRoute.of("GET", "/biz/regions(?:/path|/search|/villages)?"),
            HostRoute.of("POST", "/biz/regions/parse"),
            HostRoute.of("GET", "/biz/geo/estates(?:/counts)?"),
            // 零散漏掉的：活动上下架此前只登记了 GET/POST；规格漏了一个名字；通知漏了测试发送；消息漏了订阅
            HostRoute.of("PUT", "/biz/activities/[A-Za-z0-9_-]{1,64}/status"),
            HostRoute.of("GET", "/biz/(?:store-spec-dims|fulfillment/carriers)"),
            HostRoute.of("POST", "/biz/(?:notify/wecom/test|message/subscribe)"),
            // 设默认门店：/biz/store 不按族登记（pay-setting 要业务端权益），这一条单列；门店号在请求体（09-API设计 §0.6）
            HostRoute.of("POST", "/biz/store/default"),
            // —— 储值（门店侧）：2026-11-19 用户确认对新模型门店开放（docs/api/B端门店准入-补登记建议.md 第二组）——
            // 方案、充值、消费、账户查询。逐条登记，不按族放开：以后新增的储值入口仍然默认关闭，要用时在这里加。
            // 权限码 pay:sv:* 由控制器判；/biz/stores/{门店}/… 下的，路径里的门店须等于所选门店
            HostRoute.of("GET", "/biz/stored-value/account-directory"),
            HostRoute.of("GET", "/biz/stored-value/accounts/" + ID),
            HostRoute.of("GET", "/biz/stored-value/brand-capability"),
            HostRoute.of("POST", "/biz/stored-value/consumptions"),
            HostRoute.of("GET", "/biz/stored-value/consumptions/orders/" + ID),
            HostRoute.of("POST", "/biz/stored-value/consumptions/orders/" + ID + "/cancel"),
            HostRoute.of("POST", "/biz/stored-value/consumptions/order/" + ID + "/refund"),
            HostRoute.of("POST", "/biz/stored-value/consumptions/preview"),
            HostRoute.of("POST", "/biz/stored-value/consumptions/resolve"),
            HostRoute.of("GET", "/biz/stored-value/context"),
            HostRoute.of("GET", "/biz/stored-value/customer-candidates"),
            HostRoute.of("POST", "/biz/stored-value/customer-selections"),
            HostRoute.of("GET", "/biz/stored-value/governance-capability"),
            HostRoute.of("POST", "/biz/stored-value/plan-recharges"),
            HostRoute.of("GET", "/biz/stored-value/plan-recharges/" + ID),
            HostRoute.of("POST", "/biz/stored-value/plan-recharges/" + ID + "/cancel"),
            HostRoute.of("POST", "/biz/stored-value/plan-recharges/" + ID + "/receive"),
            HostRoute.of("POST", "/biz/stored-value/plan-recharges/" + ID + "/submit"),
            HostRoute.of("GET,POST", "/biz/stored-value/plans"),
            HostRoute.of("GET", "/biz/stored-value/plans/" + ID),
            HostRoute.of("PUT", "/biz/stored-value/plans/" + ID + "/status"),
            HostRoute.of("POST", "/biz/stores/" + ID + "/members"),
            HostRoute.of("GET", "/biz/stores/" + ID + "/stored-value/customer-candidates"),
            HostRoute.of("POST", "/biz/stores/" + ID + "/stored-value/customer-selections"),
            HostRoute.of("GET", "/biz/stores/" + ID + "/stored-value/customer-selections/" + ID + "/accounts"),
            HostRoute.of("GET", "/biz/stores/" + ID + "/stored-value/customer-selections/" + ID + "/records"),
            HostRoute.of("POST", "/biz/stores/" + ID + "/stored-value/issuer-recharges/cancel-create"),
            HostRoute.of("POST", "/biz/stores/" + ID + "/stored-value/issuer-recharges/confirm-offline"),
            HostRoute.of("POST", "/biz/stores/" + ID + "/stored-value/issuer-recharges/resolve"),
            HostRoute.of("GET", "/biz/stores/" + ID + "/stored-value/issuer-recharges/" + ID),
            HostRoute.of("POST", "/biz/stores/" + ID + "/stored-value/issuer-recharges/" + ID + "/cancel"),
            HostRoute.of("GET", "/biz/stores/" + ID + "/stored-value/issuer-records"),
            HostRoute.of("GET", "/biz/stores/" + ID + "/stored-value/issuer-records/" + ID),
            HostRoute.of("GET", "/biz/stores/" + ID + "/stored-value/issuers"),
            HostRoute.of("GET", "/biz/stores/" + ID + "/stored-value/recharge-options"),
            HostRoute.of("GET", "/biz/stores/" + ID + "/stored-value/store-summary"),
            // —— 方法合规（TDD-零售接口方法合规 §2）：原来 PUT 的 POST 写法、POST 查询的 GET 写法、活动新模型的独立地址。
            // 与各自的旧写法同一判法（RetailMethodPairsTest 逐对核对）；落在上面按族登记里的（/biz/payment、/biz/inventory、
            // /biz/invoices）不重复登记。/biz/store/ 下的两条第二段是资源名不是门店号，用 storeless
            HostRoute.storeless("POST", "/biz/store/(?:ship-setting|fulfillment)/update"),
            HostRoute.of("POST", "/biz/invoice-setup/(?:profile|store-settings)/update"),
            HostRoute.of("POST", "/biz/member-settings/update"),
            HostRoute.of("POST", "/biz/notify/(?:setting|sms-phones|email|wecom)/update"),
            HostRoute.of("GET", "/biz/store-orders/(?:refund|split-plan)"),
            HostRoute.of("GET", "/biz/unified-activity/(?:list|get)"),
            HostRoute.of("POST", "/biz/unified-activity/(?:update|status/update|publish)"));

    private ShopStoreMemberRoutes() {
    }
}
