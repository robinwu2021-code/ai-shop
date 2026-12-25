package ai.neargo.shop.spi.trade;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.TaxClass;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 行业结帐建门店订单（订单改造 V2，调用链 §2.2 第 3 步）：餐饮后付一桌结帐时把所有加菜合成一张门店订单，美业送审、
 * H5 预约线上付把一批服务建成一张门店订单（TDD-美业结账改走零售门店订单），
 * 之后刷卡、扫码、付款链接、现金都走通用的门店订单收款（C3–C5、C8），行业不再有自己的收款路径。
 *
 * <p>嵌入部署直接调核心；餐饮独立部署经 {@link IndustryStoreOrderInternalApi}（{@code POST /internal/trade/store-orders}）。
 * 同一门店同一 {@code clientOrderNo} 只建一张，再送回原单（餐饮用结帐单号）。
 */
public interface IndustryStoreOrderPort {

    /**
     * 一行汇总后的商品。
     *
     * @param sourceBatchNo 来源批次（{@code ord_item.source_batch_no}）；整桌的费用不属于哪一批，为空
     * @param skuNo         商品 SKU；空 = 费用行（按 {@code name} 记自订行）
     * @param amountMinor   行金额（已扣退菜、优惠），{@code quantity} 只作显示
     * @param taxClass      费用行的课税别，用收费规则定的；空 = 用门店默认的。有货号的行按商品算，给了就拒绝
     */
    record Line(String sourceBatchNo, String skuNo, String name, int quantity, long amountMinor,
            @JsonInclude(JsonInclude.Include.NON_NULL) TaxClass taxClass) {
        public Line(String sourceBatchNo, String skuNo, String name, int quantity, long amountMinor) {
            this(sourceBatchNo, skuNo, name, quantity, amountMinor, null);
        }
    }

    /**
     * @param caller        行业：{@code FOOD}、{@code BEAUTY}（允许的履约方式与行价规则见零售的行业策略表）
     * @param fulfillment   履约方式：餐饮后付堂食 {@code DINE_IN}；美业到店服务 {@code STORE_VERIFY}
     * @param discountMinor 整单优惠（≥ 0）：行合计 − 应收
     * @param memberNo      柜台会员号（可空）：同零售收银，换成会员的 userNo 记为订单买家，不是本店会员回 NOT_FOUND
     * @param buyerUserNo   顾客自己下单（H5）的 userNo（可空）：直接记为订单买家。与 {@code memberNo} 至多给一个
     * @param benefit       用哪些活动、哪张券（可空 = 都不用）；金额由零售算，{@code discountMinor} 排在它们之后扣
     */
    record CreateCommand(String entityNo, String storeNo, String operatorNo, String caller, String fulfillment,
            String clientOrderNo, String idempotencyKey, String currency, List<Line> lines, long discountMinor,
            String memberNo, String buyerUserNo, @JsonInclude(JsonInclude.Include.NON_NULL) Benefit benefit) {
        public CreateCommand {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }

        /** 不用活动和券 */
        public CreateCommand(String entityNo, String storeNo, String operatorNo, String caller, String fulfillment,
                String clientOrderNo, String idempotencyKey, String currency, List<Line> lines, long discountMinor,
                String memberNo, String buyerUserNo) {
            this(entityNo, storeNo, operatorNo, caller, fulfillment, clientOrderNo, idempotencyKey, currency, lines,
                    discountMinor, memberNo, buyerUserNo, null);
        }

        /** 没有买家（餐饮整桌结帐） */
        public CreateCommand(String entityNo, String storeNo, String operatorNo, String caller, String fulfillment,
                String clientOrderNo, String idempotencyKey, String currency, List<Line> lines, long discountMinor) {
            this(entityNo, storeNo, operatorNo, caller, fulfillment, clientOrderNo, idempotencyKey, currency, lines,
                    discountMinor, null, null, null);
        }
    }

    /**
     * 这一单怎么用活动和券（TDD-行业结账用活动和券）。活动名额与券在建门店订单的同一事务里占用；付清确认、取消放回、
     * 整单退完退回都由零售做，行业不用管。
     *
     * @param activityMode       {@link #AUTO} 自动带出本店进行中的 / {@link #EXPLICIT} 只用 {@code activityNos} /
     *                           {@link #NONE} 不用；空 = 有 {@code activityNos} 按点名，没有就不用
     * @param couponNo           顾客持有的那张券的号；要有买家（会员号或 userNo）
     * @param expectedTotalMinor 行业冻结的应收（可空）：算出来不一样就回 {@code PRICE_CHANGED}，不建单
     * @param manual             店员改价（可空），排在活动和券之后；与 {@code discountMinor} 至多给一个
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Benefit(String activityMode, List<String> activityNos, String couponNo, Long expectedTotalMinor,
            Manual manual) {
        public static final String AUTO = "AUTO";
        public static final String EXPLICIT = "EXPLICIT";
        public static final String NONE = "NONE";

        /** 不改价 */
        public Benefit(String activityMode, List<String> activityNos, String couponNo, Long expectedTotalMinor) {
            this(activityMode, activityNos, couponNo, expectedTotalMinor, null);
        }
    }

    /**
     * 店员改价：整单减一笔，减多少由零售按柜台同一算法换算。有没有权限由行业先查（{@code biz:order:reprice}）。
     *
     * @param kind          {@link #AMOUNT} 减 {@code amountMinor} / {@link #PERCENT} 按 {@code payableRateBp} 实付（万分比，九折 9000）
     * @param reason        原因，必填；作为这笔优惠的名字记在订单和报价上
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Manual(String kind, Long amountMinor, Integer payableRateBp, String reason) {
        public static final String AMOUNT = "AMOUNT";
        public static final String PERCENT = "PERCENT";
        private static final int REASON_MAX = 64;

        public Manual {
            boolean shaped = AMOUNT.equals(kind)
                    ? amountMinor != null && amountMinor > 0 && payableRateBp == null
                    : PERCENT.equals(kind) && amountMinor == null && payableRateBp != null && payableRateBp > 0
                            && payableRateBp < 10_000;
            if (!shaped || reason == null || reason.isBlank() || reason.length() > REASON_MAX)
                throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    /** 试算结果：{@code totalMinor = goodsMinor − discounts 合计} */
    record Quote(long goodsMinor, long totalMinor, List<Discount> discounts) {
        public Quote {
            discounts = discounts == null ? List.of() : List.copyOf(discounts);
        }
    }

    /**
     * 一项优惠。
     *
     * @param kind  {@link #ACTIVITY} / {@link #MEMBER_PRICE} / {@link #COUPON} / {@link #MANUAL}（店员改价，或 {@code discountMinor} 那一笔）
     * @param refNo 活动号 / 等级编码 / 券号；改价与整单优惠为空，{@code name} 是改价原因
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Discount(String kind, String refNo, String name, long amountMinor) {
        public static final String ACTIVITY = "ACTIVITY";
        /** 会员价，按权益等级打折 */
        public static final String MEMBER_PRICE = "MEMBER_PRICE";
        public static final String COUPON = "COUPON";
        public static final String MANUAL = "MANUAL";
    }

    /**
     * @param storeOrderNo 门店订单号
     * @param status       AWAITING_PAYMENT / PAID / CANCELLED / REFUNDED（门店销售单的对外状态）
     * @param paidMinor    收进来的合计，退款不减
     * @param refundedMinor 退成的累计；净收 = {@code paidMinor − refundedMinor}
     * @param discountMinor 整单优惠合计（活动、券、整单优惠）；对方是旧版本时为空
     * @param paymentMethods 收进来的钱用过哪几种方式（CASH、CARD、BANK_TRANSFER、EXTERNAL_POS 等，与订单页同一套词）；
     *                       还没收是空表。只有按单号读（{@link #get}）给，其余为空
     */
    record View(String storeOrderNo, String clientOrderNo, String status, String currency, long totalMinor,
            long paidMinor, long refundedMinor, @JsonInclude(JsonInclude.Include.NON_NULL) Long discountMinor,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<String> paymentMethods) {
        public View(String storeOrderNo, String clientOrderNo, String status, String currency, long totalMinor,
                long paidMinor, long refundedMinor, Long discountMinor) {
            this(storeOrderNo, clientOrderNo, status, currency, totalMinor, paidMinor, refundedMinor, discountMinor,
                    null);
        }

        public View(String storeOrderNo, String clientOrderNo, String status, String currency, long totalMinor,
                long paidMinor, long refundedMinor) {
            this(storeOrderNo, clientOrderNo, status, currency, totalMinor, paidMinor, refundedMinor, null);
        }

        /** 没退过款 */
        public View(String storeOrderNo, String clientOrderNo, String status, String currency, long totalMinor,
                long paidMinor) {
            this(storeOrderNo, clientOrderNo, status, currency, totalMinor, paidMinor, 0);
        }

        /** 对外状态：已建单、未付清。 */
        public static final String AWAITING_PAYMENT = "AWAITING_PAYMENT";
        /** 对外状态：已付清。 */
        public static final String PAID = "PAID";
        /** 对外状态：已取消。 */
        public static final String CANCELLED = "CANCELLED";
        /** 对外状态：已全额退款。 */
        public static final String REFUNDED = "REFUNDED";
    }

    /**
     * 带活动、券建单时的明确拒绝：单没有建成，换个选择可以重来。其余失败（超时、依赖不可用）结果不明，要用同一单号再送。
     * {@code NOT_FOUND} 是会员或商品已不在本店，{@code MEMBER_ACCOUNT_REQUIRED} 是会员还没有顾客帐号。
     */
    Set<ErrorCode> REFUSALS = Set.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE, ErrorCode.COUPON_NOT_APPLICABLE,
            ErrorCode.PRICE_CHANGED, ErrorCode.STORE_ORDER_TOTAL_INVALID, ErrorCode.CHECKOUT_QUOTE_STALE,
            ErrorCode.NOT_FOUND, ErrorCode.MEMBER_ACCOUNT_REQUIRED);

    /** 内部接口带回的错误码名还原成 {@link #REFUSALS} 里的一个；不认识的为空，由调用方按状态码处理 */
    static Optional<ErrorCode> refusal(String errorCodeName) {
        return REFUSALS.stream().filter(code -> code.name().equals(errorCodeName)).findFirst();
    }

    View create(CreateCommand command);

    /**
     * 只读试算：同一条命令此刻建单会减多少。不落库、不占名额和券。点名的活动或券用不上，与 {@link #create} 一样整笔拒绝。
     * 没接这一项的实现按「暂不支持」拒绝，行业不能当成没有优惠继续结。
     */
    default Quote quote(CreateCommand command) {
        throw BizException.of(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION);
    }

    View get(String entityNo, String storeNo, String storeOrderNo);

    /** 一张门店订单的位置 */
    record Ref(String entityNo, String storeNo, String storeOrderNo) { }

    /**
     * 一次读一批（列表页用）：每张与 {@link #get} 相同，顺序不保证，查不到的不在结果里。零售自己的实现查询次数不随张数增长；
     * 没有另写的（独立部署的远程实现）逐张读。
     */
    default List<View> list(Collection<Ref> refs) {
        var found = new ArrayList<View>();
        for (var ref : new LinkedHashSet<>(refs)) {
            try {
                found.add(get(ref.entityNo(), ref.storeNo(), ref.storeOrderNo()));
            } catch (BizException failure) {
                if (failure.errorCode() != ErrorCode.NOT_FOUND) throw failure;
            }
        }
        return found;
    }

    /** {@link #closings} 一次至多问几张 */
    int CLOSINGS_MAX = 100;

    /**
     * 一批门店订单各是怎么结束的：谁收清的、每一笔谁收的，或谁取消的（零售-门店订单收款与取消记录只读接口）。
     * 查不到的、别家门店的、还没付清也没取消的，不在结果里；超过 {@link #CLOSINGS_MAX} 张回 {@code BAD_REQUEST}。
     */
    default List<Closing> closings(String entityNo, String storeNo, List<String> storeOrderNos) {
        return List.of();
    }

    /**
     * @param action     {@link #PAID} / {@link #CANCELLED}；付清后又退款的仍是 PAID，退款不在这里
     * @param occurredAt 毫秒时间戳
     * @param actor      取消的人；付清时是最后一笔收款的人。不知道是谁时为空
     * @param reason     取消原因，付清为空
     * @param receipts   收进来的每一笔，先收的在前；取消的为空表
     */
    record Closing(String storeOrderNo, String action, long occurredAt, Actor actor, String reason,
            List<Receipt> receipts) {
        public static final String PAID = "PAID";
        public static final String CANCELLED = "CANCELLED";
    }

    /**
     * 一笔收款。
     *
     * @param method     与 {@link View#paymentMethods} 同一套词
     * @param receivedAt 毫秒时间戳
     * @param actor      收款的人；收款码、付款链接是出码的店员。不知道是谁时为空
     */
    record Receipt(String method, long amountMinor, String currency, long receivedAt, Actor actor) { }

    /**
     * @param kind {@link #STAFF} / {@link #CUSTOMER} / {@link #SYSTEM}
     * @param no   店员的员工号，其余为空
     */
    record Actor(String kind, String no) {
        public static final String STAFF = "STAFF";
        public static final String CUSTOMER = "CUSTOMER";
        public static final String SYSTEM = "SYSTEM";
    }

    /**
     * 取消没付款的单（美业预约改项目、取消、爽约）：同门店订单的取消 —— 已取消的原样返回；已付、部分付款、收款进行中的拒绝
     * （{@code STORE_ORDER_STATE_INVALID} / {@code STORE_ORDER_COLLECTION_PENDING} / {@code STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS}）。
     *
     * @param operatorNo 操作人；没有店员（H5、定时任务）记 {@code SYSTEM}
     */
    View cancel(String entityNo, String storeNo, String operatorNo, String storeOrderNo, String reason);
}
