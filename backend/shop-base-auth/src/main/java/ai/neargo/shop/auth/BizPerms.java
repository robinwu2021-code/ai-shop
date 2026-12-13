package ai.neargo.shop.auth;
import java.util.stream.Collectors;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * B 端权限码与角色定义。
 *
 * <p><b>与运营端的 {@link Perms} 刻意不合并</b>：两端的角色词表没有交集
 * （店长/店员 vs BD/客服），合成一个类只会让人每次都要先想「这是哪端的码」。
 * 常规经营权限带 {@code biz:} 前缀；权益权限沿支付域冻结契约使用 {@code pay:ent:}。
 *
 * <h2>分界线画在「出错的后果」上</h2>
 * 不按「功能重要性」这种模糊的东西分，而是问：这件事做错了会怎样。
 * <ul>
 *   <li><b>动钱</b>（结算、进件、积分开关）→ 只有老板</li>
 *   <li><b>改结构</b>（建店、停用、挂收款号）→ 只有老板</li>
 *   <li><b>改经营</b>（商品与价格、营销、评价、售后）→ 老板 + 店长</li>
 *   <li><b>日常履约</b> → 按「面对谁」再分三档，见下</li>
 * </ul>
 *
 * <h2>履约不是一件事，是三件</h2>
 * 分拣面对<b>货</b>、核销面对<b>顾客</b>、发货面对<b>收件人</b>。
 * 而接口早就分开了 —— {@code /biz/pickup/picking} 返回的分拣单
 * 只有商品与件数，<b>天然不含金额与买家</b>（当初为「按商品汇总点数」设计时
 * 顺带排除的）。所以拆成三个码不是硬切，是顺着已有的形状：
 * 拆开之后理货员与配送员才装得下。
 *
 * <h2>一人一店可多角色，权限取并集</h2>
 * 小店的常态是一人多岗 —— 站收银台的顺手把货送了。
 * 硬要一人一角色，结果只会是「都给店长」，那等于没分。
 * 并集也意味着<b>不需要为每种组合发明一个角色名</b>。
 */
public final class BizPerms {

    /** 查看当前授权商家的有效税配置。 */
    public static final String PRICING_TAX_READ = "biz:pricing:tax:read";
    /** 修改全主体所有门店的税配置，仅主体属主，不可按门店委派。 */
    public static final String PRICING_TAX_UPDATE = "biz:pricing:tax:update";

    /** Shared pricing configuration: read, draft edit and publication are independent grants. */
    public static final String PRICING_CONFIG_READ = "biz:pricing:config:read";
    public static final String PRICING_CONFIG_UPDATE = "biz:pricing:config:update";
    public static final String PRICING_CONFIG_PUBLISH = "biz:pricing:config:publish";


    // ---------------------------------------------------------------- 履约（按「面对谁」分三档）

    /** 到货登记、分拣单、短少上报。只对货，不对人 —— 分拣单本就不含金额与买家 */
    public static final String RECEIVE = "biz:receive";
    /** 核销、批量核销、按码搜索。<b>交付确认，等于签收</b>，要面对顾客 */
    public static final String VERIFY = "biz:verify";
    /** 发货、标记自送送达。要看收件地址 */
    public static final String SHIP = "biz:ship";

    // ---------------------------------------------------------------- 经营

    /** 订单列表与详情、工作台待办。<b>含金额</b> */
    public static final String ORDER_VIEW = "biz:order:view";

    /**
     * 门店零售单（TDD-统一订单与开票资料）：店员在 POS 给散客建单。成交价与商品价不同要另有 {@link #ORDER_REPRICE}，
     * 自订行选零税率 / 免税要另有 {@link #INVOICE_TAX_OVERRIDE} —— 建单本身不带这两样。
     */
    public static final String ORDER_CREATE = "biz:order:create";
    /** 建门店零售单时按不同于商品价的成交价卖（改价）。 */
    public static final String ORDER_REPRICE = "biz:order:reprice";

    /** 确认整笔线下实收；独立收款授权，旧到货登记与订单查看权限不能代替。 */
    public static final String CASH_RECEIVE = "pay:cash:receive";

    /** 准备报价不授权购买，必须单独显式授予。 */
    public static final String CHECKOUT_PREPARE = "trade:checkout:prepare";

    /** Merchant declaration approval is separate from existing cash-account authorization. */
    public static final String MANUAL_CONFIRM = "trade:manual-service:confirm";
    /** 改库存（含门店库存）。高频日常动作，且<b>不出钱</b> —— 与改价是两件事 */
    public static final String STOCK = "biz:stock";
    public static final String REPORT_EXPORT = "biz:report:export";
    /** 建/改商品、上下架、规格模板、识图。<b>含价格</b> */
    public static final String GOODS = "biz:goods";
    /** 营销活动、开团、报价。让利与报价都是对钱的承诺 */
    public static final String CAMPAIGN = "biz:campaign";
    /** 评价回复、差评申诉。回复是<b>公开</b>的，代表店铺说话 */
    public static final String REVIEW = "biz:review";
    /** 售后同意/驳回/收货。同意仅退款 = 直接出钱 */
    public static final String AFTERSALE = "biz:aftersale";
    /** 顾客列表（含累计消费额）、经营数据。<b>客户资产</b> */
    public static final String CUSTOMER = "biz:customer";

    // ---------------------------------------------------------------- 门店与钱

    /**
     * 门店经营面：装修、配送规则、店铺码、分享物料。
     *
     * <p>与 {@link #STORE_ADMIN} 分开，抄的是运营端 {@code community:view} 与
     * {@code industry:manage} 分家那次的教训：<b>一个码同时管「日常经营」和
     * 「改结构」时，只要有任何一个角色需要前者，它就会被迫拿到后者。</b>
     * 店长该能改自己店的装修，不该能把这家店停掉。
     */
    public static final String STORE = "biz:store";
    /** 建店、改名、停用、设默认店、挂收款号。<b>改的是主体结构</b> */
    public static final String STORE_ADMIN = "biz:store:admin";
    /** 结算账单、费率卡、收款进件、积分开关。<b>钱</b> */
    public static final String FINANCE = "biz:finance";

    /** 查看主体级权益目录，不授予变更能力。 */
    public static final String SV_PLAN_READ = "pay:sv:plan:read";
    public static final String SV_PLAN_MANAGE = "pay:sv:plan:manage";
    public static final String SV_RECHARGE_CREATE = "pay:sv:recharge:create";
    public static final String SV_RECHARGE_RECEIVE = "pay:sv:recharge:receive";
    public static final String SV_RECHARGE_READ = "pay:sv:recharge:read";
    public static final String SV_ACCOUNT_READ = "pay:sv:account:read";
    public static final String SV_CONSUME_CREATE = "pay:sv:consume:create";
    public static final String ENT_USE = "pay:ent:use";
    public static final String ENT_ISSUE = "pay:ent:issue";
    public static final String ENT_READ = "pay:ent:read";
    public static final String ENT_TEMPLATE_READ = "pay:ent:template:read";
    /** 编辑权益草稿，不能发布。 */
    public static final String ENT_TEMPLATE_WRITE = "pay:ent:template:write";
    /** 发布与停发影响全主体，需单独授权。 */
    public static final String ENT_TEMPLATE_PUBLISH = "pay:ent:template:publish";
    /** 调整发行容量，不直接发放实例。 */
    public static final String ENT_ISSUE_MANAGE = "pay:ent:issue:manage";

    /** Cross-industry appointment reading; grants no management capability. Seeded: MANAGER, CLERK. */
    public static final String BOOKING_VIEW = "biz:booking:view";
    /** Explicit appointment management, independently assignable from fulfillment permissions. Seeded: MANAGER. */
    public static final String BOOKING_MANAGE = "biz:booking:manage";

    /** Independently assignable service action; no seeded role grant. */
    public static final String SERVICE_TASK_SELF = "biz:service:task:self";

    /** Independently assignable service action; no seeded role grant. */
    public static final String SERVICE_TASK_VIEW = "biz:service:task:view";

    /** Independently assignable service action; no seeded role grant. */
    public static final String SERVICE_TASK_COORDINATE = "biz:service:task:coordinate";

    /** Independently assignable service action; no seeded role grant. */
    public static final String SERVICE_TASK_APPROVE = "biz:service:task:approve";

    /** Independently assignable service action; no seeded role grant. */
    public static final String SERVICE_TASK_CLOSE = "biz:service:task:close";

    // ---------------------------------------------------------------- 角色

    public static final String OWNER = "OWNER";
    public static final String MANAGER = "MANAGER";
    public static final String CLERK = "CLERK";
    public static final String PICKER = "PICKER";
    public static final String COURIER = "COURIER";
    public static final String CS = "CS";

    /**
     * 预置角色 → 权限码：<b>只是种子与测试基线，不参与运行时判权</b>（TDD-B端角色授权单一真源 AC2）。
     * 运行时判权只读 {@code mch_role_point}（{@code BizContext#can}）；库里的预置行由
     * {@code BizRoleSeedTest} 钉住与这里一致，生产补种见 {@code deploy/ume/n-base-four-domains/05-seed-biz-roles.sql}。
     *
     * <p>几条容易被问到的判断：
     * <ul>
     *   <li><b>店长碰不了结算的钱。</b> 他不是主体负责人，结算账户绑的是执照。
     *       门店收银台上的收款、原路退款与本店流水例外（15 号执行方案 §2.5，2026-12-13 确认）：
     *       手持 POS 上没有老板在场，店长要能收、能退、能对账。
     *       老板真要让某个店长看结算账单，<b>给他加一个角色</b>，
     *       而不是放宽「店长」这个词的定义 —— 多角色模型让这个回答成立。</li>
     *   <li><b>店长不能管员工。</b> 授权别人 = 扩散权限，
     *       他能给自己加店、或把店员提成店长。</li>
     *   <li><b>店员不改库存（D-4，2026-12-13）。</b> 站收银台的人收钱，库存交给理货员；
     *       一人兼两岗时给他同时挂 CLERK 与 PICKER，权限取并集。</li>
     *   <li><b>理货员没有 ORDER_VIEW。</b> 分拣单本身够他用且不含金额，给了是多给。</li>
     * </ul>
     */
    /*
     * 商家端支付（TDD-支付服务-I5接入层 S8，接口清单 §5）。
     * 店长默认有收款、退款、流水；店员默认只有收款（15 号执行方案 §2.5）。其余码老板按需建角色勾选。
     */
    /**
     * 门店收银台：生成、再次分享、作废付款链接（TDD-门店收银台与付款链接 L7）。店长默认有；店员不默认，由店主在角色里勾选。
     */
    public static final String PAY_COLLECT = "mch:pay:collect";
    public static final String PAY_REFUND = "mch:pay:refund";
    public static final String PAY_STATEMENT = "mch:pay:statement";
    public static final String PAY_APP_GRANT = "mch:pay:app-grant";
    public static final String PAY_QR = "mch:pay:qr";
    /**
     * 按门店开关付款方式（TDD-门店付款方式-App设置 Q2）：只授予主体属主（OWNER 的 *），不进店长、店员模板 ——
     * 关掉一种付款方式会直接影响顾客能不能付钱。
     */
    public static final String PAY_STORE_METHOD = "mch:pay:store-method";
    /**
     * 看本店「收款」Tab 的支付订单列表与详情（TDD-B端收款订单与商城接口对齐 P1）。只读、不含汇总与手续费：
     * 店员要能对着顾客手机查「这笔付了没」，所以店长、店员默认都有；汇总仍是 {@link #PAY_STATEMENT}，退款仍是 {@link #PAY_REFUND}。
     */
    public static final String PAY_ORDER_VIEW = "mch:pay:order:view";
    /**
     * 记一笔 App 外收款（TDD-商户App外部记账）：现金、外部刷卡机、银行转账在 App 里留痕。
     * 平台不经手、不进拨款、不能退款，所以与 {@link #PAY_COLLECT}、{@link #CASH_RECEIVE} 分开 ——
     * 后两者会出码收钱或把订单推成已付，给店员范围太大；店员模板默认有本码。读列表复用 {@link #PAY_ORDER_VIEW}。
     */
    public static final String PAY_OFFLINE_RECORD = "mch:pay:offline:record";
    /** 更正与作废 App 外收款记录（原因必填、留痕）。店长默认有，店员没有 —— 改账的人与记账的人分开。 */
    public static final String PAY_OFFLINE_MANAGE = "mch:pay:offline:manage";

    public static final String PRINT_READ = "biz:print:read";
    public static final String PRINT_SUBMIT = "biz:print:submit";
    public static final String PRINT_REPRINT = "biz:print:reprint";
    public static final String PRINT_EXTRA = "biz:print:extra";
    public static final String PRINT_DEVICE = "biz:print:device";
    public static final String PRINT_CONFIG = "biz:print:config";
    public static final String PRINT_RESOLVE = "biz:print:resolve";
    public static final String PRINT_SIMULATE = "biz:print:simulate";
    public static final String PRINT_EXPORT = "biz:print:export";
    /** 发票（ADR-063）：查、开、作废与折让、税制与号段设置 */
    public static final String INVOICE_READ = "biz:invoice:read";
    public static final String INVOICE_ISSUE = "biz:invoice:issue";
    public static final String INVOICE_VOID = "biz:invoice:void";
    public static final String INVOICE_SETUP = "biz:invoice:setup";
    /** 自订行（直接输入金额）选零税率或免税：会少报税，与改价同级，默认只给店长。 */
    public static final String INVOICE_TAX_OVERRIDE = "biz:invoice:tax-override";

    /*
     * 手持 POS（Pocket）的门店动作（15 号执行方案 §2.4、06 号契约 §6.4）。
     * 只在 Pocket 有入口；店长默认全有，店员只有「交自己的班」。
     */
    /** 开班、交自己的班 */
    public static final String POS_SHIFT_OWN = "pos:shift:own";
    /** 看别人的班次 */
    public static final String POS_SHIFT_OTHERS = "pos:shift:others";
    /** 日结 */
    public static final String POS_SHIFT_DAYEND = "pos:shift:dayend";
    /** 开钱箱（不收款） */
    public static final String POS_CASH_DRAWER = "pos:cash:drawer";
    /** 从钱箱取出现金、现金进出 */
    public static final String POS_CASH_OUT = "pos:cash:out";
    /** 无单据退货 */
    public static final String POS_REFUND_NORECEIPT = "pos:refund:noreceipt";
    /** 餐饮：退菜 */
    public static final String POS_DINE_VOID = "pos:dine:void";
    /** 餐饮：赠送 */
    public static final String POS_DINE_GIFT = "pos:dine:gift";
    /** 餐饮：并台拆单 */
    public static final String POS_DINE_MERGE = "pos:dine:merge";
    /** 离线时收超过门槛的金额（Pocket 离线大额收款） */
    public static final String POS_OFFLINE_LARGE = "pos:offline:large";
    /**
     * 给本店门店型员工重发临时密码（19 号方案 §15.3，V755）。店长预置有；老板用 {@link #STORE_ADMIN}。
     * 不进自定义角色（{@link #assignableCodes()} 排除）：发密码等于能以那个员工的身份登录，只给预置的店长。
     */
    public static final String STAFF_PWD_RESET = "biz:staff:pwd-reset";
    /** 启用刷卡终端 */
    public static final String POS_TERMINAL_ACTIVATE = "pos:terminal:activate";
    /** 装置管理 */
    public static final String POS_DEVICE = "pos:device";
    /** 装置软件更新 */
    public static final String POS_DEVICE_UPDATE = "pos:device:update";

    private static final Map<String, List<String>> ROLE_PERMS = Map.of(
            OWNER, List.of("*"),
            MANAGER, List.of(RECEIVE, VERIFY, SHIP, ORDER_VIEW, STOCK,
                    GOODS, CAMPAIGN, REVIEW, AFTERSALE, CUSTOMER, STORE, PAY_ORDER_VIEW, PAY_COLLECT,
                    PAY_OFFLINE_RECORD, PAY_OFFLINE_MANAGE,
                    // 预约：店长看与管、店员只看（TDD-B端门店功能矩阵与方案准入 §4-1，V640）
                    BOOKING_VIEW, BOOKING_MANAGE,
                    PRINT_READ, PRINT_SUBMIT, PRINT_REPRINT, PRINT_EXTRA, PRINT_DEVICE, PRINT_CONFIG,
                    PRINT_RESOLVE, PRINT_SIMULATE, PRINT_EXPORT,
                    INVOICE_READ, INVOICE_ISSUE, INVOICE_VOID, INVOICE_SETUP,
                    // 门店零售单（V694）：店长建单、改价、自订行选零税率 / 免税；店员只建单
                    ORDER_CREATE, ORDER_REPRICE, INVOICE_TAX_OVERRIDE,
                    // 手持 POS（15 号执行方案 §2.5，D-4）：店长收退款、看流水、确认现金实收、全部 pos:*
                    PAY_REFUND, PAY_STATEMENT, CASH_RECEIVE,
                    POS_SHIFT_OWN, POS_SHIFT_OTHERS, POS_SHIFT_DAYEND, POS_CASH_DRAWER, POS_CASH_OUT,
                    POS_REFUND_NORECEIPT, POS_DINE_VOID, POS_DINE_GIFT, POS_DINE_MERGE,
                    POS_TERMINAL_ACTIVATE, POS_DEVICE, POS_DEVICE_UPDATE, POS_OFFLINE_LARGE,
                    // 店长导出经营报表（16 号权限方案第一部分 §4-①，V752）
                    REPORT_EXPORT,
                    // 店长给本店门店型员工重发临时密码（19 号方案 §15.3，V755）
                    STAFF_PWD_RESET),
            // 店员站收银台：收现金、刷卡收款、交自己的班；库存交给理货员（D-4）
            CLERK, List.of(RECEIVE, VERIFY, SHIP, ORDER_VIEW, PAY_ORDER_VIEW, PAY_OFFLINE_RECORD, BOOKING_VIEW,
                    PRINT_READ, PRINT_SUBMIT, PRINT_REPRINT, PRINT_SIMULATE, PRINT_EXPORT,
                    INVOICE_READ, INVOICE_ISSUE, ORDER_CREATE,
                    CASH_RECEIVE, PAY_COLLECT, POS_SHIFT_OWN),
            PICKER, List.of(RECEIVE, STOCK),
            COURIER, List.of(SHIP, ORDER_VIEW),
            // 只对着顾客说话：回评价、处理售后、看得到那张单。不碰货、不碰钱
            CS, List.of(REVIEW, AFTERSALE, ORDER_VIEW));

    /**
     * 权限码 → 给店主看的一句话（V71）。
     *
     * <p><b>为什么要有它</b>：自定义角色之后，老板要在界面上勾权限码。
     * 而 `biz:order:view` 这种字符串对他没有意义 —— 他要看到的是「看订单与金额」。
     *
     * <p>说明只放这一份，由 {@code /biz/roles} 下发；<b>前端不抄</b>。
     * 抄一份的下场今天演过：文档里的角色表抄了三份，三处不一致。
     * {@code BizRoleSeedTest} 断言这里覆盖了全部权限码 —— 加码忘了加说明就红。
     */
    public static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry(PRINT_READ, "查看打印任务"),
            Map.entry(PRINT_SUBMIT, "提交打印"),
            Map.entry(PRINT_REPRINT, "补打小票"),
            Map.entry(PRINT_EXTRA, "加印小票"),
            Map.entry(PRINT_DEVICE, "管理打印设备"),
            Map.entry(PRINT_CONFIG, "配置打印模板与路由"),
            Map.entry(PRINT_RESOLVE, "核实打印异常"),
            Map.entry(PRINT_SIMULATE, "模拟打印"),
            Map.entry(PRINT_EXPORT, "导出打印PDF"),
            Map.entry(INVOICE_READ, "查看发票"),
            Map.entry(INVOICE_ISSUE, "开立发票"),
            Map.entry(INVOICE_VOID, "作废发票与开折让"),
            Map.entry(INVOICE_SETUP, "发票设置（税制与号段）"),
            Map.entry(INVOICE_TAX_OVERRIDE, "自订品项选零税率或免税"),
            Map.entry(ORDER_CREATE, "门店收银建单"),
            Map.entry(ORDER_REPRICE, "收银时改成交价"),
            Map.entry(PRICING_TAX_READ, "查看商家税配置"),
            Map.entry(PRICING_TAX_UPDATE, "维护商家税配置（仅主体属主）"),
            Map.entry(PRICING_CONFIG_READ, "查看门店结账规则"),
            Map.entry(PRICING_CONFIG_UPDATE, "编辑门店结账规则草稿"),
            Map.entry(PRICING_CONFIG_PUBLISH, "发布门店结账规则"),
            Map.entry(SERVICE_TASK_SELF, "操作本人服务任务"),
            Map.entry(SERVICE_TASK_VIEW, "查看门店服务任务"),
            Map.entry(SERVICE_TASK_COORDINATE, "协调服务任务"),
            Map.entry(SERVICE_TASK_APPROVE, "审核服务调整"),
            Map.entry(SERVICE_TASK_CLOSE, "关闭已结清服务工单"),
            Map.entry(BOOKING_VIEW, "查看预约"),
            Map.entry(BOOKING_MANAGE, "创建、调整及取消预约"),
            Map.entry(RECEIVE, "到货登记与分拣"),
            Map.entry(VERIFY, "核销取货"),
            Map.entry(SHIP, "发货与标记送达"),
            Map.entry(ORDER_VIEW, "看订单与金额"),
            Map.entry(CASH_RECEIVE, "确认线下实收"),
            Map.entry(CHECKOUT_PREPARE, "准备服务购买报价"),
            Map.entry(MANUAL_CONFIRM, "人工确认服务收款"),
            Map.entry(STOCK, "看商品、改库存"),
            Map.entry(REPORT_EXPORT, "导出经营报表"),
            Map.entry(GOODS, "建商品、改价、上下架"),
            Map.entry(CAMPAIGN, "营销活动与报价"),
            Map.entry(REVIEW, "回评价、差评申诉"),
            Map.entry(AFTERSALE, "处理售后"),
            Map.entry(CUSTOMER, "顾客列表与经营数据"),
            Map.entry(STORE, "店铺装修与配送规则"),
            Map.entry(STORE_ADMIN, "建店、停用、挂收款号、管员工"),
            Map.entry(SV_PLAN_READ, "查看门店储值方案"),
            Map.entry(SV_PLAN_MANAGE, "管理门店储值方案"),
            Map.entry(SV_RECHARGE_CREATE, "办理与取消未实收储值"),
            Map.entry(SV_RECHARGE_RECEIVE, "核验储值实收"),
            Map.entry(SV_RECHARGE_READ, "查看储值办理进度"),
            Map.entry(SV_ACCOUNT_READ, "查看顾客储值可用余额"),
            Map.entry(SV_CONSUME_CREATE, "使用储值核销服务"),
            Map.entry(ENT_USE, "核销权益"),
            Map.entry(ENT_ISSUE, "定向发放权益"),
            Map.entry(ENT_READ, "查看权益与核销记录"),
            Map.entry(ENT_TEMPLATE_READ, "查看权益模板"),
            Map.entry(ENT_TEMPLATE_WRITE, "编辑权益模板"),
            Map.entry(ENT_TEMPLATE_PUBLISH, "发布与停用权益模板"),
            Map.entry(ENT_ISSUE_MANAGE, "管理权益发行规则"),
            Map.entry(PAY_COLLECT, "代客收款（出动态收款码）"),
            Map.entry(PAY_REFUND, "发起原路退款"),
            Map.entry(PAY_STATEMENT, "看本店收款流水"),
            Map.entry(PAY_APP_GRANT, "授权第三方代本店收款或退款"),
            Map.entry(PAY_QR, "生成与停用本店收款码"),
            Map.entry(PAY_ORDER_VIEW, "查看本店收款记录（列表与详情）"),
            Map.entry(PAY_OFFLINE_RECORD, "记录 App 外收款"),
            Map.entry(PAY_OFFLINE_MANAGE, "更正与作废 App 外收款"),
            Map.entry(FINANCE, "结算账单与收款进件"),
            Map.entry(POS_SHIFT_OWN, "开班、交自己的班"),
            Map.entry(POS_SHIFT_OTHERS, "看别人的班次"),
            Map.entry(POS_SHIFT_DAYEND, "日结"),
            Map.entry(POS_CASH_DRAWER, "开钱箱（不收款）"),
            Map.entry(POS_CASH_OUT, "从钱箱取出现金、现金进出"),
            Map.entry(POS_REFUND_NORECEIPT, "无单据退货"),
            Map.entry(POS_DINE_VOID, "退菜（餐饮）"),
            Map.entry(POS_DINE_GIFT, "赠送（餐饮）"),
            Map.entry(POS_DINE_MERGE, "并台拆单（餐饮）"),
            Map.entry(POS_TERMINAL_ACTIVATE, "启用刷卡终端"),
            Map.entry(POS_DEVICE, "装置管理"),
            Map.entry(POS_DEVICE_UPDATE, "装置软件更新"),
            Map.entry(POS_OFFLINE_LARGE, "离线大额收款"),
            Map.entry(STAFF_PWD_RESET, "重发员工临时密码"));

    /**
     * 权限码 → 给人看的一句话；认不出的码原样返回。
     *
     * <p>给 70006 的错误消息用：**「这一步需要什么」比「你不能做这件事」有用得多**。
     * 认不出时返回码本身而不是一句兜底文案 —— 前者至少能让人搜到，
     * 后者会让「码写错了」和「他确实没这个权限」长得一模一样。
     */
    public static String labelOf(String code) {
        return LABELS.getOrDefault(code, code);
    }

    /**
     * 商家<b>自定义</b>角色可以勾的权限码 —— 不含主体结构、跨店税配置及发票设置（统编、QR 加密密钥、号段）写权限。
     *
     * <p>那是「管人」的码：授出去等于让被授权的人能改所有人的授权、
     * 能给自己加任何角色，<b>一次授权就绕开了整个模型</b>。
     * 界面上它根本不出现，后端再校验一次 —— 两道都要，
     * 界面那道是体验，后端这道才是边界。
     */
    public static Set<String> assignableCodes() {
        return LABELS.keySet().stream()
                .filter(c -> !STORE_ADMIN.equals(c) && !PRICING_TAX_UPDATE.equals(c) && !INVOICE_SETUP.equals(c)
                        && !STAFF_PWD_RESET.equals(c))
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * App 里<b>还没有入口</b>的权限码：页面与组件里都没有对它们的判断，勾了在 App 里看不出任何变化。
     *
     * <p>只影响角色页的勾选项（{@link #selectableCodes()}）；{@link #assignableCodes()} 不变 ——
     * 服务任务的码没有任何预置角色带，存量自定义角色也已经带着预约、服务任务的码，后端拒收会让它们改不了。
     * App 接入对应功能后，从这里删掉那一行即可（TDD-B端角色页收起未接入App的权限码）。
     */
    private static final Set<String> NO_APP_ENTRY = Set.of(
            ORDER_CREATE, ORDER_REPRICE, INVOICE_TAX_OVERRIDE,
            BOOKING_VIEW, BOOKING_MANAGE,
            SERVICE_TASK_SELF, SERVICE_TASK_VIEW, SERVICE_TASK_COORDINATE, SERVICE_TASK_APPROVE, SERVICE_TASK_CLOSE,
            PRICING_CONFIG_READ, PRICING_CONFIG_UPDATE, PRICING_CONFIG_PUBLISH, PRICING_TAX_READ, PRICING_TAX_UPDATE,
            PAY_ORDER_VIEW, PAY_OFFLINE_RECORD, PAY_OFFLINE_MANAGE,
            ENT_USE, ENT_ISSUE, ENT_READ, ENT_TEMPLATE_READ, ENT_TEMPLATE_WRITE, ENT_TEMPLATE_PUBLISH, ENT_ISSUE_MANAGE,
            CASH_RECEIVE, CHECKOUT_PREPARE, MANUAL_CONFIRM,
            REPORT_EXPORT);

    /** 角色页下发的勾选项：可持有的码里去掉 App 还没有入口的。 */
    public static Set<String> selectableCodes() {
        return assignableCodes().stream()
                .filter(c -> !NO_APP_ENTRY.contains(c))
                .collect(Collectors.toUnmodifiableSet());
    }

    private BizPerms() {
    }

    /**
     * 这组角色合起来有没有这个权限 —— <b>取并集</b>。
     *
     * <p>不做「取最小」那种聪明事：老板给一个人同时勾了店员与配送，
     * 他要的就是这个人两样都能干。
     *
     * @param roles 当前门店上持有的全部角色；<b>空集合 = 零权限</b>，
     *              不是「默认店员」—— 认不出角色时给权限，是这类判定最坏的失败方式
     */
    public static boolean can(Set<String> roles, String code) {
        if (roles == null || roles.isEmpty() || code == null) {
            return false;
        }
        return roles.stream().anyMatch(r -> {
            List<String> granted = ROLE_PERMS.get(r);
            return granted != null && (granted.contains("*") || granted.contains(code));
        });
    }

    /**
     * 这个人的订单视图要不要<b>裁到配送员那一档</b>（不含金额、不含核销码）。
     *
     * <p>为什么不是「有没有 COURIER 这个角色」：小店的常态是一人多岗，
     * <b>店员兼配送</b>时他本来就该看到完整订单 —— 按角色存在与否判，
     * 会把店员的订单页也裁掉，而那是他站收银台要用的。
     *
     * <p>所以判的是：<b>给他 {@link #ORDER_VIEW} 的是不是只有 COURIER 这一个角色</b>。
     * 是 → 裁；只要还有别的角色也给了他这个码 → 不裁。这与 {@link #can} 的并集语义一致：
     * 并集里更宽的那一档说了算。
     *
     * <p>老板不走这里（他的角色集合是 {@code {OWNER}}，不含 COURIER）。
     */
    public static boolean onlyCourierOrderView(Set<String> roles) {
        if (roles == null || !roles.contains(COURIER)) {
            return false;
        }
        return roles.stream()
                .filter(r -> !COURIER.equals(r))
                .noneMatch(r -> {
                    List<String> granted = ROLE_PERMS.getOrDefault(r, List.of());
                    return granted.contains("*") || granted.contains(ORDER_VIEW);
                });
    }

    /** 这组角色合起来有哪些权限码 —— 下发给端上做入口裁剪 */
    public static Set<String> of(Set<String> roles) {
        if (roles == null || roles.isEmpty()) {
            return Set.of();
        }
        if (roles.stream().anyMatch(r -> ROLE_PERMS.getOrDefault(r, List.of()).contains("*"))) {
            return Set.of("*");
        }
        return roles.stream()
                .flatMap(r -> ROLE_PERMS.getOrDefault(r, List.of()).stream())
                .collect(Collectors.toUnmodifiableSet());
    }
}
