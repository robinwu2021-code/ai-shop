package ai.neargo.shop.common;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * 实体业务键生成：{@code 前缀 + yyMMdd + 10 位 Crockford 随机串}。
 * 人工业务单号使用 numbering.DocumentNumberGenerator；安全凭证及内部幂等标识另按所属协议生成。
 *
 * <p>为什么不用 UUID：业务键会被人念（客服问「您的订单号是」）、会被打印在取货码小票上、
 * 会按时间排序做运营查询。UUID 三样都不占。
 *
 * <p>为什么带随机位：单机自增序在多实例部署下会撞号；随机位把碰撞概率压到可忽略，
 * 真撞了也有唯一索引兜底（业务键在库里一律建 UNIQUE）。
 */
public final class BizKey {
    public static final String OPERATING_ENTITY = "OE";
    public static final String MANAGEMENT_SPACE = "MGS";
    public static final String MANAGEMENT_GRANT = "MGG";
    /** 店长授权单（06 号契约 §6.1 manager-grants，TDD-POS统一登录与角色权限 S-4） */
    public static final String MANAGER_APPROVAL = "MGA";
    public static final String BRAND = "BR";
    public static final String BRAND_FINANCIAL_ACTIVATION = "BRFA";
    public static final String BRAND_BINDING = "BRB";
    /** 连锁（mch_chain.chain_no）；存量迁移的连锁号沿用原品牌号 */
    public static final String CHAIN = "CHN";
    /** 结算指定（mch_settlement_designation.designation_no） */
    public static final String SETTLEMENT_DESIGNATION = "SDN";
    /** 总部下发（mch_hq_release.release_no，对外叫 dispatchNo） */
    public static final String HQ_DISPATCH = "HQD";
    /** 加盟合约（mch_chain_franchise.franchise_no） */
    public static final String CHAIN_FRANCHISE = "CFR";
    /** 连锁内门店分组（mch_store_group.group_no） */
    public static final String STORE_GROUP = "SGP";

    /** 前缀是语义的一部分：看到 {@code SUB} 就知道这是子订单，不用去查表。 */
    public static final String ACTIVITY_VERSION = "AV";
    public static final String ORDER = "SO";
    public static final String SUB_ORDER = "SUB";
    public static final String AFTER_SALE = "AS";
    /** 购物车行（ord_cart_item.cart_item_no） */
    public static final String CART_ITEM = "CRT";
    /** App 外收款记录（{@code ord_offline_record}）：商家自报流水，与支付单号空间不重叠，退款接口按它查不到 */
    public static final String OFFLINE_RECORD = "OFR";
    /** 收银班次（{@code ord_cash_shift.shift_no}，TDD-班次钱箱日结上服务端） */
    public static final String CASH_SHIFT = "CSH";
    /** 钱箱流水（{@code ord_cash_entry.entry_no}） */
    public static final String CASH_ENTRY = "CSE";
    /** 现金清点单（{@code ord_cash_count.count_no}） */
    public static final String CASH_COUNT = "CSC";
    /** 日结单（{@code ord_day_close.close_no}） */
    public static final String DAY_CLOSE = "DCL";
    /** 营业日（{@code ord_business_day.day_no}） */
    public static final String BUSINESS_DAY = "BDY";
    /** 门店销售单的指定终端收款尝试（TDD-门店销售单指定终端收款）；即 near-pay outOrderNo，结果推送按此前缀分流 */
    public static final String TERMINAL_PAYMENT_ATTEMPT = "TPA";
    /** 门店销售单的终端退款尝试（TDD-POS统一登录与角色权限 S-7）；即 near-pay 退款预建的 outRefundNo */
    public static final String TERMINAL_REFUND_ATTEMPT = "TRA";
    /** 预约时段（{@code mch_appointment_slot}）。门店的服务容量，不是商品的 */
    public static final String APPOINTMENT_SLOT = "APS";
    public static final String USER = "U";
    /**
     * 平台人档（{@code usr_person}）。
     *
     * <p><b>与 {@link #USER} 分开是有意的</b>：账号要注册才有，人档不用 ——
     * 商家录进来的手机号，本人可能还没在平台出现过。会员挂在人档上，不挂账号上。
     */
    public static final String PERSON = "PS";
    /** 会员：一个人 × 一家主体的关系。与 PERSON 分开 —— 一份人档可以是好几家店的会员 */
    public static final String MEMBER = "MB";
    public static final String STORED_VALUE_PLAN = "SVP";
    public static final String STORED_VALUE_PLAN_VERSION = "SVNV";
    public static final String STORED_VALUE_RELEASE_LINK = "SVLK";
    public static final String STORED_VALUE_ACTIVITY_APPROVAL = "SVAP";
    /** 轻量审批单（{@code sys_approval}）：店内、商户侧的快速审批 */
    public static final String LIGHT_APPROVAL = "LAP";
    public static final String STORED_VALUE_ISSUE_POLICY = "SVIP";
    public static final String STORED_VALUE_POLICY_VERSION = "SVPV";
    public static final String STORED_VALUE_ISSUER = "SVI";
    public static final String STORED_VALUE_ISSUER_VERSION = "SIV";
    public static final String STORED_VALUE_ISSUER_ACCESS = "SIA";
    public static final String STORED_VALUE_MIGRATION = "SVM";
    public static final String STORED_VALUE_QUOTA = "SVQ";
    public static final String STORED_VALUE_QUOTA_RESERVATION = "SVQR";
    public static final String STORED_VALUE_HOLD_ALLOCATION = "SVHA";
    public static final String STORED_VALUE_CLEARING = "SVCL";
    public static final String STORED_VALUE_RELEASE = "SVRL";
    public static final String STORED_VALUE_RELEASE_TIER = "SVRT";
    /** 品牌、门店范围会员的旧号，不再发（新号用 {@link #MEMBER}）；存量重发完再删 */
    public static final String SCOPE_MEMBER = "MSM";
    public static final String STORE_MEMBER_PROFILE = "MSP";
    /** 旧对照表的号，不再发 */
    public static final String MEMBER_SCOPE_LINK = "MSL";
    /** 会员来源明细。每一次来源一行 */
    public static final String MEMBER_SOURCE = "MS";
    /** 会员标签。号不可变，名字可改 —— 关系表存的是它 */
    public static final String MEMBER_TAG = "MT";
    /** 人群：一组筛选条件。发券、活动受众、触达共用它，避免同一群人算出三个数 */
    public static final String MEMBER_SEGMENT = "SG";
    /** 券模板 */
    public static final String PROMO_COUPON = "PC";
    public static final String PROMO_COUPON_VERSION = "PCV";
    /** 用户券（新模型）。发到某个人手上的那一张 */
    public static final String PROMO_USER_COUPON = "PU";
    /** 发放批次：一次定向发券 */
    public static final String PROMO_ISSUE = "PI";
    /** 一次发放（{@code ent_grant}） */
    public static final String PROMO_GRANT = "PG";
    /** 卡券流水（{@code ent_ledger}） */
    public static final String PROMO_LEDGER = "ELG";
    /** 一次用券意图（{@code ent_use_intent}） */
    public static final String PROMO_USE = "EUI";
    /** 券到期提醒的一批 */
    public static final String PROMO_EXPIRY_BATCH = "EXB";
    /** 使用记录（{@code ent_usage}） */
    public static final String PROMO_USAGE = "EUG";
    /** 活动名额的一次占用（{@code pmt_reservation}） */
    public static final String PROMO_RESERVATION = "ERS";
    /** 活动（新模型 pmt_activity）。与老 mkt_campaign 的号分开 */
    public static final String PROMO_ACTIVITY = "PT";
    /** 集单的一期（cmt_period） */
    public static final String PROMO_PERIOD = "PD";
    /** 平台活动报名单（pmt_enrollment） */
    public static final String PROMO_ENROLLMENT = "PE";
    /** 平台补贴明细（{@code pmt_platform_subsidy}），也是送支付服务的幂等键 */
    public static final String PROMO_SUBSIDY = "PSB";
    /** 触达记录：谁在什么时候被发过什么 */
    public static final String REACH = "RC";
    /** 内容位（首页楼层/轮播/频道）。与预约时段 APS 分开：那是时间段，这是版位 */
    public static final String CONTENT_SLOT = "SL";
    /** Payment-owned rights template and immutable definition version. */
    public static final String ENTITLEMENT_TEMPLATE = "ETP";
    public static final String ENTITLEMENT_VERSION = "ETV";
    public static final String ENTITLEMENT_INTENT = "EI";
    public static final String ENTITLEMENT_AUTHORIZATION = "EA";
    public static final String ENTITLEMENT_DECISION = "ED";
    /** One immutable entitlement unit issued by a paid card order. */
    public static final String CARD_SALE_SNAPSHOT = "CSS";
    public static final String ADDRESS = "AD";
    public static final String TICKET = "TK";
    public static final String MESSAGE = "MSG";
    public static final String MERCHANT = "M";
    public static final String MERCHANT_APPLY = "MA";
    /** 平台运营员工（ops_staff）。原为 "ST"，与 STORE 撞，2026-10-09 改 STF（ADR-033） */
    public static final String STAFF = "STF";
    public static final String PICKUP_POINT = "PP";
    /** 社区（小区/网格）。运营开的点，或商家提报审过之后建出来的 */
    public static final String COMMUNITY = "C";
    /** 商家提报的新社区（ADR-013 阶段三） */
    public static final String COMMUNITY_APPLY = "CA";
    public static final String GOODS = "G";
    public static final String SKU = "SK";
    /** 报价资金来源日志，仅绑定报价生命周期，不代表扣款授权。 */
    public static final String PRICING_FUNDING_SOURCE = "PFS";
    /** Store SKU promotion eligibility and merchant tax classification. */
    public static final String SKU_PRICING_POLICY = "SPP";
    public static final String SPEC_TEMPLATE = "SPT";
    /** 平台标准品（TDD-标准品库）。种子用的是 STD1xxx/STD2xxx，新建走这个前缀 */
    public static final String SPU_STD = "STD";
    /** 主题分类（陈列）。与活动的 CP 分开：摆到一起 ≠ 降价 */
    public static final String TOPIC = "TP";
    public static final String STORE = "ST";
    public static final String MERCHANT_STAFF = "SF";
    public static final String GROUP_BUY = "GB";
    public static final String GROUP_REQUEST = "GR";
    public static final String QUOTE = "Q";
    public static final String COUPON = "CP";
    /** 营销活动。与 COUPON 分开：一个活动可以发出成千上万张券，两者不是一回事 */
    public static final String CAMPAIGN = "CM";
    public static final String REVIEW = "RV";
    public static final String APPEAL = "AP";
    public static final String SETTLE_BILL = "STL";
    /** 账期批次。一个主体一个通道一个账期一批 */
    public static final String SETTLE_BATCH = "STB";
    /** 开票申请（平台开给消费者）。与 STL 的采购发票是两回事：那是进项，这是销项 */
    public static final String INVOICE_REQUEST = "INV";
    /** 费率规则版本 */
    public static final String FEE_RULE = "FR";
    /** 交付要求（prd_fulfillment_requirement）：服务定义发布时按行生成 */
    public static final String FULFILLMENT_REQUIREMENT = "PFQ";
    /** 收款流水（stl_payment）。与结算单 STL 分开：那是「该给商家多少」，这是「用户付了多少」 */
    public static final String PAYMENT = "PY";
    /** 商家提现单（stl_withdraw）。V288 起商家可申请，此前这张表从没被写过 */
    public static final String WITHDRAW = "WD";
    /** 放款记录（stl_payout，V391）。账期批次 × 收款号一笔；凭证号挂在它上面 */
    public static final String PAYOUT = "PO";
    /** 渠道报文（stl_channel_message，V286）。发送与回调共用一个前缀 —— 靠 msg_type 分 */
    /** 渠道报文（stl_channel_message）。原为 "CM"，与 CAMPAIGN 撞，改 CHM（ADR-033） */
    public static final String CHANNEL_MESSAGE = "CHM";
    public static final String EVENT = "EVT";
    /** 短信/邮件发送记录 */
    public static final String NOTIFY_LOG = "NL";
    /** 平台营销广播推送任务（N6） */
    public static final String PUSH_TASK = "NPT";
    /**
     * 类目。运营新建的类目走这个前缀；种子里那批（CAT100…CAT400）是手写的主数据，
     * 编号与 ops-web 的 mock 对齐，联调时不用在两套编号之间换算。
     */
    public static final String CATEGORY = "CAT";
    /** 违规处置记录 */
    public static final String VIOLATION = "VL";
    /** 店招/公告人审单 */
    public static final String STORE_AUDIT = "SA";
    /** 商家的一条地理覆盖项（ADR-013） */
    public static final String SERVICE_AREA = "SVA";

    /** 收款商户号业务键。**不是二级商户号本身** —— 那个由通道给，存在 sub_mchid */
    public static final String PAY_MERCHANT = "PM";
    /** 进件单号（pay_onboarding.onboarding_no，TDD-支付服务-I4进件与收款商户 S7） */
    public static final String PAY_ONBOARDING = "PON";
    /** 支付单号（pay_order.pay_order_no，TDD-支付服务-I3支付单退款流水） */
    public static final String PAY_ORDER = "PYO";
    /** 退款单号（pay_refund.pay_refund_no） */
    public static final String PAY_REFUND = "PYR";
    /** 记账凭证号（pay_ledger_voucher.voucher_no） */
    public static final String LEDGER_VOUCHER = "LVC";
    /** 对账差异单 */
    public static final String RECON_DIFF = "RD";
    /** 资金风控影子期日志 */
    public static final String RISK_SHADOW = "RSK";
    /** 保证金流水 */
    public static final String DEPOSIT_TXN = "DP";
    /** 欠款流水。与保证金流水分开：两者方向相反，混号会让对账时分不清 */
    public static final String DEBT_TXN = "DBT";
    /** 积分流水 */
    public static final String POINTS_LEDGER = "PL";
    /** 积分资金池流水 */
    /** 积分池。原为 "PP"，与 PICKUP_POINT 撞，改 PPL（ADR-033） */
    public static final String POINTS_POOL = "PPL";
    /** 榜单 */
    public static final String RANKING = "RK";
    /** 运营素材 */
    /** 素材（content_material）。原为 "MT"，与 MEMBER_TAG 撞，改 MAT（ADR-033） */
    public static final String MATERIAL = "MAT";
    /** 商品问答（买家在商品页提问，运营在后台回答） */
    public static final String QUESTION = "QA";
    /** 员工与授权的操作日志（B-11.10.3） */
    /** 员工操作日志。原为 "SL"，与 CONTENT_SLOT 撞，改 SFL（ADR-033） */
    public static final String STAFF_LOG = "SFL";
    /** 商家自定义角色（V71）。预置角色的码是 OWNER/MANAGER… 这类词，不走这里 */
    public static final String MERCHANT_ROLE = "R";
    /** 商家的类目授权（mch_category_license，一个授权码一行；原为 mch_entity.category_codes 的 JSON） */
    public static final String CATEGORY_LICENSE = "CLS";

    /** 到货批次（P-5.1.1）。一个自提点一天一批，配车信息挂在它上面 */
    public static final String ARRIVAL_BATCH = "BAT";
    /**
     * 快递运单记录（P-5.2.1）。<b>不是快递单号</b> —— 那个由承运商给，存在 waybill_no。
     * 分成两个键是因为换单号时运单记录必须还是同一条，否则轨迹会断
     */
    public static final String SHIPMENT = "SH";
    /** 运费模板（P-5.2.3） */
    public static final String FREIGHT_TEMPLATE = "FT";

    /**
     * 风险事件（P-16.2）。<b>不复用 {@link #EVENT}</b> —— 那个是 Outbox 的领域事件，
     * 两者是完全不同的东西，共用前缀之后「EVT... 是哪种事件」要靠猜
     */
    public static final String RISK_EVENT = "RE";
    /** 黑名单记录（P-16.2.4） */
    public static final String BLACKLIST = "BL";
    /** 归因链路（P-9.1.3）。运营端按它检索一次归因判定 */
    public static final String ATTRIBUTION_TRACE = "AT";
    /** 裂变活动（P-9.2.1） */
    public static final String FISSION = "FS";
    /** 门店访问埋点。扫码落地即记，**匿名也记** —— 获客漏斗的第一层靠它 */
    public static final String STORE_VISIT = "VS";
    /** 店铺码印刷量登记。线下事实，运营录入 */
    public static final String QRCODE_PRINT = "QP";
    /** Immutable business printing fact (refund / stored-value receipt). */
    public static final String BUSINESS_PRINT_FACT = "BF";
    /** 发票（ADR-063）。内部单号；法定字轨号码另存 fiscal_number，二者不互换 */
    public static final String INVOICE = "IVC";
    /** 发票折让单 */
    public static final String INVOICE_ALLOWANCE = "IVA";
    /** 发票字轨号段登记 */
    public static final String INVOICE_RANGE = "IVR";
    /** 发票上传任务（开立 / 作废 / 折让各一条） */
    public static final String INVOICE_TRANSMISSION = "IVT";
    /** 发票邮件交付编号。 */
    public static final String INVOICE_DELIVERY = "IVD";
    /** 买家常用发票载具 */
    public static final String INVOICE_CARRIER = "IVK";
    /** 门店常用品项（TDD-统一订单与开票资料 AC11） */
    public static final String INVOICE_STORE_ITEM = "IVS";
    /** 快递代下单的取件单（TDD-快递100商家寄件）。作为 thirdOrderId 传给通道，长度要 ≤32 */
    public static final String EXPRESS_PICKUP = "EP";
    /**
     * 供应商收款账户（ADR-011 自营供应商模式）。
     *
     * <p><b>不复用 {@code WITHDRAW}</b> —— 那个是提现单（一次取钱的动作），
     * 这个是账户（钱打到哪里）。共用前缀之后「PAC… 是一笔还是一张卡」要靠猜。
     */
    public static final String PAYOUT_ACCOUNT = "PAC";

    /** 日期段：yyMMdd。到天即可——排序有 created_at，没人靠单号排序（ADR-033） */
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyMMdd");

    /**
     * Crockford base32 字母表：去掉 I/L/O/U —— 它们与 1/0 混淆，电话报号/手抄最易错。
     * 32 个字符 = 每位 5 bit。
     */
    private static final char[] CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
    /** Crockford 里的字母部分（去 I/L/O/U）。短码首位用它 —— 见 {@link #shortCode} 的注释 */
    private static final char[] CROCKFORD_LETTERS = "ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();

    /** 随机段位数。10 位 = 50 bit。短 ↔ 碰撞余量的取舍见 ADR-033；高量类型另有 DB 唯一索引兜底 */
    private static final int RAND_LEN = 10;

    private static final SecureRandom RANDOM = new SecureRandom();

    private BizKey() {
    }

    /**
     * 生成一个业务码：{@code <前缀> + yyMMdd + 10 位 Crockford base32 随机段}。
     *
     * <p><b>随机段替掉了原来的「每 JVM 递增 seq」</b>——那是单量泄露源，也是多实例碰撞源。
     * 现在无共享状态：天然多实例安全，且枚举不出单量（ADR-033）。
     *
     * <p>碰撞兜底：50 bit 已足够稀；订单/支付等高量类型另有唯一索引，万一撞上
     * insert 抛唯一冲突、调用方重试取新号。生成本身仍是纯内存、无 DB 往返。
     */
    public static String next(String prefix) {
        char[] rnd = new char[RAND_LEN];
        for (int i = 0; i < RAND_LEN; i++) {
            rnd[i] = CROCKFORD[RANDOM.nextInt(CROCKFORD.length)];
        }
        return prefix + LocalDate.now().format(FMT) + new String(rnd);
    }

    /**
     * 纯随机短码：{@code len} 位 Crockford base32，**不带前缀也不带日期**。
     *
     * <p>给短链这种「要塞进短信、越短越省钱、又不念不抄」的场景用 ——
     * 7 位 = 35 bit，配上库里的唯一索引与「撞了重取」足够稀。
     * 与业务键共用同一张字母表（去 I/L/O/U），但不共用那套可排序结构：短链不需要。
     */
    public static String shortCode(int len) {
        char[] c = new char[len];
        // **首字母必须是字母**：阿里云短信「域名/${code}」的链接变量要求值首字母为英文、
        // 英数字、≤8 位（CreateSmsTemplate 链接变量规则）。Crockford 含数字，数字开头会被拒。
        c[0] = CROCKFORD_LETTERS[RANDOM.nextInt(CROCKFORD_LETTERS.length)];
        for (int i = 1; i < len; i++) {
            c[i] = CROCKFORD[RANDOM.nextInt(CROCKFORD.length)];
        }
        return new String(c);
    }
}
