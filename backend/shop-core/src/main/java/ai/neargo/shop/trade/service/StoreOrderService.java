package ai.neargo.shop.trade.service;

import ai.neargo.shop.trade.dto.ServiceDeliveryVO;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.MemberPrice;
import java.util.List;
import java.util.Map;

/**
 * 门店零售单（TDD-统一订单与开票资料，ADR-065）：店员在 POS 给散客建单，订单行自带开票品名与课税别。
 *
 * <p><b>为什么另开一条建单路径</b>：C 端结账、行业单都按 SKU 走统一试算，自订行（直接输入金额）进不去；
 * 美业柜台单只收到店核销服务。这里直接落 {@code ord_store_order / ord_item}，不建合并支付单（订单改造 K3），
 * 不经促销引擎 —— POS 的改价、整单优惠由店员录入、按成交价收款。
 *
 * <p>作用域（主体、门店、操作人）与操作人持有的两项附加权限由调用方从 {@code BizContext} 取，请求体不收。
 */
public interface StoreOrderService {

    /**
     * 建单。门店内同一 {@code clientOrderNo} 只落一单，再送（含离线补传）返回原单；
     * 同一幂等键换了 {@code clientOrderNo} 回 10409。
     */
    StoreSaleView create(Scope scope, CreateCmd cmd);

    /**
     * 收银机断网时卖的单，联网后补进来（TDD-手持收银机离线同步-第二批）。只记账：不锁也不扣库存（收银机另报线下卖出）、
     * 不自动开票；按当时的成交价收，货号已不在就记成手输行；停业、停用的店也收（钱已经收了）。同一 {@code clientOrderNo} 回原单。
     * 餐饮整桌：对得上那桌还没结的帐就回结帐建的门店订单（收款记在它上面，付清后自动关桌），对不上照旧另记一张。
     */
    OfflineImportResult importOffline(Scope scope, OfflineImportCmd cmd);

    /** 离线补传的单在 {@code ord_store_order.pay_scene} 上的标记：付清时间取实收时间，不补打小票、不提醒来新单 */
    String SCENE_OFFLINE = "POS_OFFLINE";

    /** @param staffNo 当时收银的店员；@param orderedAt 当时的下单时间；@param tableCode 餐饮整桌收款的桌号，其余为空 */
    record OfflineImportCmd(String idempotencyKey, String clientOrderNo, String localNo, String deviceId, String staffNo,
            java.time.Instant orderedAt, String currency, long totalMinor, String memberNo, boolean quickPay,
            String tableCode, List<OfflineLine> lines) {}

    record OfflineLine(String skuNo, String name, int quantity, long unitPriceMinor, long discountMinor, boolean gift,
            String taxType) {}

    record OfflineImportResult(String orderNo, String subOrderNo, String memberNo, boolean duplicate) {}

    /** 挂单先取号并取得门店归属锁，交易事务内由收银流程锁定挂单，再决定是否建单。 */
    <T> T withHeldSale(Scope scope, CreateCmd cmd,
            java.util.function.Function<java.util.function.Supplier<StoreSaleView>, T> checkout);

    StoreSaleView get(Scope scope, String storeOrderNo);

    /**
     * 一次读一批单的状态与金额，与 {@link #get} 同一口径，不带行、发票与退款明细；查询次数不随张数增长。查不到的不在结果里。
     * 不按门店过滤，归属由调用方核对。
     */
    List<SaleAmounts> amounts(java.util.Collection<String> storeOrderNos);

    /**
     * 按建单时的端上单号找，查法与 {@link #create} 认重放的同一个：只认本店的门店零售单，已付、已取消的也回。
     * 没有就是空，别的门店用过同一个号也是空（TDD-收银读端补字段与小修 §2.17）。
     */
    java.util.Optional<SaleAmounts> byClientOrderNo(Scope scope, String clientOrderNo);

    /** @param lineMinor 各行金额合计；没有行为空 */
    record SaleAmounts(String entityNo, String storeNo, String storeOrderNo, String clientOrderNo, String status,
            String currency, long totalMinor, long paidMinor, long refundedMinor, Long lineMinor) {}

    /**
     * 没付款的快捷支付单自动取消（订单领域 N3）：一分没收、没有进行中的收款、{@code idle} 以来也没再发起收款的。收款码、链接只有
     * near-pay 确认关闭后才不算进行中；取消前照店员取消的同一套再作废一次，作废不了的这一轮不取消。返回取消张数。
     */
    int cancelAbandonedQuickPay(java.time.Duration idle, int limit);

    /**
     * 补开票资料：只补空着的行品名、课税别与买受人；已有值的给不同值回 {@code INVOICE_DATA_FROZEN}，
     * 已开票回 {@code INVOICE_DATA_LOCKED}。每补一项写一条稽核；同一幂等键再送返回当前视图。
     */
    StoreSaleView fillInvoiceData(Scope scope, String storeOrderNo, FillCmd cmd);

    /**
     * 取消未付款的单；已取消的原样返回，已付款或已挂了收款（部分付款）的回 {@code STORE_ORDER_STATE_INVALID}
     * —— 先作废现金记录 / 退收款，再取消。
     */
    StoreSaleView cancel(Scope scope, String storeOrderNo, String reason);

    /**
     * 行业取消自己没付款的单：门店销售单同 {@link #cancel}；到店服务的先付单连合并支付单一起关，券、活动名额照超时关单归还。
     * 已取消的原样返回，已付、收过一部分、收款进行中的拒绝。
     */
    StoreSaleView cancelForIndustry(Scope scope, String storeOrderNo, String reason);

    /**
     * @param mayReprice     操作人有 {@code biz:order:reprice}：SKU 行可按不同于商品价的成交价卖
     * @param mayOverrideTax 操作人有 {@code biz:invoice:tax-override}：可选零税率 / 免税
     */
    record Scope(String entityNo, String storeNo, String operatorNo, boolean mayReprice, boolean mayOverrideTax) {}

    /**
     * @param buyer         买受人（可空）：建单同一事务预存
     * @param invoiceTiming 本单开票时机 ON_PAID / MANUAL / LATER（P2）：存在订单上，null = 跟门店开票设定
     */
    /**
     * @param replacesStoreOrderNo 22 号 D2：原单刷卡结果不明、收银端「保留原單，另開新單」时带上原门店订单号（OS）。原单须是本店的门店销售单；
     *                        原单那笔收款之后才付成功时，判为异常收款 {@code DUPLICATE_AFTER_REORDER}，不挂原单，走 B5 退回
     */
    /** 订单类型（{@code ord_store_order.order_kind}）：业务订单、快捷支付（只输金额收款）、餐饮后付点菜单 */
    String KIND_NORMAL = ai.neargo.shop.trade.order.StoreOrderValues.Kind.NORMAL,
            KIND_QUICK_PAY = ai.neargo.shop.trade.order.StoreOrderValues.Kind.QUICK_PAY,
            KIND_DINE_BATCH = ai.neargo.shop.trade.order.StoreOrderValues.Kind.DINE_BATCH;

    /**
     * 订单从哪来、是什么类型；类型由收银端传，不靠后端猜（查不到货号的商品也会当手输金额上传）。
     *
     * @param caller      订单改造 V2：行业结帐建的门店订单（{@code FOOD}、{@code BEAUTY}）；空 = 零售收银（{@code RETAIL}）。行业单的行由行业算好
     *                    金额（{@link LineCmd#amountMinor}），不锁核心库存（库存归行业自己的生命周期）；允许的履约方式与行价规则见
     *                    {@link ai.neargo.shop.trade.order.StoreOrderIndustryPolicy}
     * @param fulfillment 履约方式：空 = 零售结帐即交付；餐饮后付堂食 {@code DINE_IN}、美业到店服务 {@code STORE_VERIFY}（P1 同样进 COMPLETED）
     * @param orderKind   空 = {@link #KIND_NORMAL}；{@link #KIND_QUICK_PAY} 只收手输金额行
     * @param buyerUserNo 行业代顾客自己下的单（美业 H5 预约）：买家 userNo 直接记为订单买家；只收行业单，与 {@link CreateCmd#memberNo} 至多给一个
     */
    record Source(String caller, String fulfillment, String orderKind, Offline offline, String buyerUserNo) {
        public Source(String caller, String fulfillment, String orderKind) { this(caller, fulfillment, orderKind, null); }

        public Source(String caller, String fulfillment, String orderKind, Offline offline) {
            this(caller, fulfillment, orderKind, offline, null);
        }

        public static final Source RETAIL = new Source(null, null, null);
    }

    /** 离线补传：当时的下单时间与店员 */
    record Offline(java.time.Instant orderedAt, String staffNo) {}

    /** 调整项种类。{@link #ADJUSTMENT_COUPON}、{@link #ADJUSTMENT_MEMBER_PRICE} 只来自服务端报价（{@link Quoted}），端上不能直接送 */
    String ADJUSTMENT_DISCOUNT = "DISCOUNT", ADJUSTMENT_ACTIVITY = "ACTIVITY", ADJUSTMENT_COUPON = "COUPON",
            ADJUSTMENT_MEMBER_PRICE = "MEMBER_PRICE";

    /**
     * 按柜台报价建的单（TDD-零售柜台服务端算价）：调整项取自报价，建单同一事务把报价标成已用、占用这张券。
     *
     * @param couponNo  报价里用的券（顾客持有的那张的号）；没用券为空
     * @param itemLines 报价里每个单品活动减在哪几行（活动号 → 从 0 数的行）：占名额时按同样的行重算
     * @param memberPrice 报价里的会员价；没有为空
     */
    record Quoted(String quoteNo, String couponNo, Map<String, List<Integer>> itemLines, MemberPrice memberPrice) {
        public Quoted {
            if (itemLines == null) itemLines = Map.of();
        }

        public Quoted(String quoteNo, String couponNo) {
            this(quoteNo, couponNo, null, null);
        }
    }

    /**
     * @param memberNo 会员号：有没有选活动都记到订单上（N4）
     * @param quoted   按柜台报价建单时带；空 = 调整项由调用方给（旧写法、离线补传、行业结帐）
     */
    record CreateCmd(String idempotencyKey, String clientOrderNo, String channel, String currency,
            List<LineCmd> lines, List<AdjustmentCmd> adjustments, BuyerCmd buyer, String invoiceTiming,
            Integer activityFactsVersion, String memberNo, String replacesStoreOrderNo, Source source,
            String remark, Quoted quoted) {
        public CreateCmd {
            if (source == null) source = Source.RETAIL;
        }

        public CreateCmd(String key, String client, String channel, String currency, List<LineCmd> lines,
                List<AdjustmentCmd> adjustments, BuyerCmd buyer, String timing, Integer activityFactsVersion,
                String memberNo, String replacesStoreOrderNo, Source source, String remark) {
            this(key, client, channel, currency, lines, adjustments, buyer, timing, activityFactsVersion, memberNo,
                    replacesStoreOrderNo, source, remark, null);
        }

        public CreateCmd(String key, String client, String channel, String currency, List<LineCmd> lines,
                List<AdjustmentCmd> adjustments, BuyerCmd buyer, String timing, Integer activityFactsVersion,
                String memberNo, String replacesStoreOrderNo) {
            this(key, client, channel, currency, lines, adjustments, buyer, timing, activityFactsVersion, memberNo,
                    replacesStoreOrderNo, Source.RETAIL, null, null);
        }

        public CreateCmd(String key, String client, String channel, String currency, List<LineCmd> lines,
                List<AdjustmentCmd> adjustments, BuyerCmd buyer, String timing) {
            this(key, client, channel, currency, lines, adjustments, buyer, timing, null, null, null);
        }

        public CreateCmd(String key, String client, String channel, String currency, List<LineCmd> lines,
                List<AdjustmentCmd> adjustments, BuyerCmd buyer, String timing, Integer activityFactsVersion,
                String memberNo) {
            this(key, client, channel, currency, lines, adjustments, buyer, timing, activityFactsVersion, memberNo,
                    null);
        }
    }

    /**
     * @param storeItemNo 门店常用品项（仅自订行，与 name / taxType 互斥）：带出品名与课税别，选零税率 / 免税不需
     *                    {@code biz:invoice:tax-override}；不存在或已停用回 {@code STORE_ORDER_STORE_ITEM_UNAVAILABLE}
     * @param taxType     自订行没填（也没选品项）时取门店默认课税别（{@code STORE_DEFAULT}），门店没设则待补
     */
    /**
     * @param sourceBatchNo 订单改造 V2：行业结帐汇总行的来源批次（餐饮 {@code fnb_order_batch.batch_no}），写 {@code ord_item.source_batch_no}
     * @param amountMinor   行业结帐行的行金额（退菜、优惠后）；空 = 单价 × 件数。只收行业单（{@link Source#caller} 非空）
     */
    record LineCmd(String kind, String skuNo, int quantity, long unitPriceMinor, String name, String taxType,
            String storeItemNo, String sourceBatchNo, Long amountMinor) {
        public LineCmd(String kind, String skuNo, int quantity, long unitPriceMinor, String name, String taxType,
                String storeItemNo) {
            this(kind, skuNo, quantity, unitPriceMinor, name, taxType, storeItemNo, null, null);
        }
    }

    record AdjustmentCmd(String kind, String name, long amountMinor, String activityNo) {
        public AdjustmentCmd(String kind, String name, long amountMinor) { this(kind, name, amountMinor, null); }
    }

    /** 买受人四选一：CONSUMER / COMPANY（taxId + name）/ CARRIER（carrierType + carrierId）/ DONATE（donateCode） */
    record BuyerCmd(String type, String taxId, String name, String carrierType, String carrierId, String donateCode) {}

    record FillCmd(String idempotencyKey, List<FillLineCmd> lines, BuyerCmd buyer, String reason) {}

    /** @param storeItemNo 门店常用品项：补空着的品名与课税别（与 name / taxType 互斥），零税率 / 免税不需另授权 */
    record FillLineCmd(int lineNo, String name, String taxType, String storeItemNo) {}

    /**
     * 对外视图（POS 契约，TDD §2「关键数据结构」）。{@code status}：AWAITING_PAYMENT / PAID / CANCELLED / REFUNDED。
     * {@code paidMinor}：已挂收款合计（未作废的现金记录 + 已成功的收款码 / 付款链接，同币别），付清后可大于
     * {@code totalMinor}（收款码付完又到一笔），退款不减；{@code refundedMinor}：退成的累计；{@code invoiceTiming}：本单开票时机，null = 跟门店设定；
     * {@code deliveries}：每行服务做了几份，没有登记过的给空数组；{@code discountMinor}：优惠总额，已经从 {@code totalMinor} 里减掉。
     */
    record StoreSaleView(String storeOrderNo, String clientOrderNo, String status, String currency,
            long totalMinor, long paidMinor, long refundedMinor, String invoiceTiming, List<LineView> lines,
            InvoiceReadinessView invoiceReadiness, List<RefundView> refunds, String orderKind, String remark,
            List<ServiceDeliveryVO> deliveries, long discountMinor) {}

    /**
     * 终端退款与它的发票处理（P3 刷卡 T-10）。
     *
     * @param kind          VOID 撤销 / REFUND 退款 / RETURN 退回异常收款（P3 review B5，不是本单销售收入，发票处理恒为 NONE）
     * @param invoiceAction VOIDED 已作废原发票 / ALLOWANCE 已开折让 / NONE 没有可处理的发票 / PENDING 待处理
     *                      （自动处理关着、在重试、或须人工）
     */
    record RefundView(String refundNo, long amountMinor, String kind, java.time.LocalDateTime refundedAt,
            String invoiceAction, String invoiceNo, String allowanceNo) {}

    /**
     * @param taxType       TAXABLE / ZERO_RATED / EXEMPT；null = 待补
     * @param discountMinor 这一行分到的优惠合计；{@code payableMinor = amountMinor - discountMinor}
     * @param payableMinor  这一行优惠后要付的，各行之和是 {@code totalMinor}，退款不减；没存过行实付的旧单、行业先付单两个都为空
     * @param name          开票品名，没填时是菜名、服务名；都没有为空。{@code frozen} 只看开票品名
     */
    record LineView(int lineNo, String kind, String skuNo, String name, String taxType, int quantity,
            long unitPriceMinor, long amountMinor, boolean frozen, Long discountMinor, Long payableMinor) {}

    /** @param state NOT_PAID / NEEDS_INFO / READY / ISSUED / REFUNDED */
    record InvoiceReadinessView(String state, List<MissingView> missing, boolean buyerSet, String invoiceNo) {}

    record MissingView(int lineNo, List<String> fields) {}
}
