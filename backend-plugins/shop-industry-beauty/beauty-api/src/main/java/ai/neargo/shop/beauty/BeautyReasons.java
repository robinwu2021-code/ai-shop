package ai.neargo.shop.beauty;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 美业返回给端上的全部明细码。文案由各端按码查自己的词条，这里不拼（TDD-美业旧柜台单收尾与明细码词条 §2.3）。
 *
 * <p>新增一个码：在这里加常量（顾客会遇到的再放进 {@link #CUSTOMER}），然后补 {@code beauty-reasons.txt}、ops-web、H5 与 Pocket 的词条；
 * 缺哪一处由 {@code BeautyReasonsTest} 报出来。
 */
public final class BeautyReasons {
    /** 当前门店不是服务业门店，用不了美业。 */
    public static final String STORE_NOT_BEAUTY = "STORE_NOT_BEAUTY";

    // 技师本人（10403）：我的任务、我的排班、开工、完工、任务单
    /** 账号没有「做自己的服务任务」权限。 */
    public static final String NO_PERMISSION = "NO_PERMISSION";
    /** 登录账号没绑到技师。 */
    public static final String ACCOUNT_NOT_LINKED = "ACCOUNT_NOT_LINKED";
    /** 绑了技师，但不在当前门店任职。 */
    public static final String NOT_IN_STORE = "NOT_IN_STORE";
    /** 在本店有任职，还没生效或已过期。 */
    public static final String ASSIGNMENT_NOT_EFFECTIVE = "ASSIGNMENT_NOT_EFFECTIVE";
    /** 技师已停用，在本店暂停。 */
    public static final String STORE_PAUSED = "STORE_PAUSED";

    // 预约与资源
    /** 预留已经不在了（过期或已放掉）。 */
    public static final String HOLD_NOT_LIVE = "HOLD_NOT_LIVE";
    /** 预留还没到期，不能按过期释放。 */
    /** 早于预约的开始时间。 */
    public static final String ACTUAL_OUTSIDE_BOOKING = "ACTUAL_OUTSIDE_BOOKING";
    /** 这个时段的技师或房间已经占满。 */
    public static final String CAPACITY_UNAVAILABLE = "CAPACITY_UNAVAILABLE";
    /** 技师、房间不可用（没排班、停用、不在这家店）。 */
    public static final String RESOURCE_UNAVAILABLE = "RESOURCE_UNAVAILABLE";
    /** 选的时间已经过去。 */
    public static final String PLAN_START_IN_PAST = "PLAN_START_IN_PAST";
    /** 选的到店时间不在这个项目的售卖时段内。 */
    public static final String OUTSIDE_SALE_HOURS = "OUTSIDE_SALE_HOURS";
    /** 项目标价 0 元（多半是还没定价），不能约也不能开单。合计 0 元付不了款的是 {@link #ZERO_AMOUNT}。 */
    public static final String SERVICE_PRICE_ZERO = "SERVICE_PRICE_ZERO";
    /** 看好时间之后，项目的价格、时长或内容改过：重新选时间。 */
    public static final String SERVICE_CHANGED = "SERVICE_CHANGED";
    /** 同一来源已经占着一段时间。 */
    public static final String CURRENT_HOLD_EXISTS = "CURRENT_HOLD_EXISTS";
    /** 延长会压到后面的预约。 */
    public static final String NEXT_BOOKING_OVERLAP = "NEXT_BOOKING_OVERLAP";

    /** 预约被别人改过，重新读一次再试。 */
    public static final String APPOINTMENT_CHANGED = "APPOINTMENT_CHANGED";
    /** 预约已经登记了别的顾客。 */
    public static final String APPOINTMENT_CUSTOMER_SET = "APPOINTMENT_CUSTOMER_SET";
    /** 已经开了服务单，不能再改预约上的。 */
    public static final String WORK_ORDER_OPENED = "WORK_ORDER_OPENED";
    /** 这条接待异常已经用别的方式了结。 */
    public static final String EXCEPTION_RESOLVED = "EXCEPTION_RESOLVED";
    /** 这条补做已经排了预约。 */
    public static final String REDO_SCHEDULED = "REDO_SCHEDULED";
    /** 补做只能是原来那一项。 */
    public static final String REDO_ITEMS_FIXED = "REDO_ITEMS_FIXED";
    /** 免费补做，不用付款。 */
    public static final String REDO_FREE = "REDO_FREE";
    /** 选的项目正在另一次结账里，还没付清：接着那一次做，见 {@code service-submission/list}。 */
    public static final String CHECKOUT_IN_PROGRESS = "CHECKOUT_IN_PROGRESS";
    /** 这次结账建不成门店订单，已经收场或正在收场：重新结账。 */
    public static final String CHECKOUT_FAILED = "CHECKOUT_FAILED";
    /** 还不确定这次结账有没有建成订单，暂时不能取消，稍后再试。 */
    public static final String CHECKOUT_UNCONFIRMED = "CHECKOUT_UNCONFIRMED";
    /** 选的项目已经付过款。 */
    public static final String TASK_BILLED = "TASK_BILLED";
    /** 还没到约定的开始时间，不能记爽约。 */
    public static final String APPOINTMENT_NOT_STARTED = "APPOINTMENT_NOT_STARTED";
    /** 过了自助取消的时间，或门店不让顾客自己取消：联系门店。 */
    public static final String SELF_CANCEL_CLOSED = "SELF_CANCEL_CLOSED";
    /** 可约的时间没能查全，不能说没有。 */
    public static final String SEARCH_INCOMPLETE = "SEARCH_INCOMPLETE";
    /** 系统暂时不可用，可以重试。 */
    public static final String DEPENDENCY_UNAVAILABLE = "DEPENDENCY_UNAVAILABLE";

    // 班表与人员
    /** 还有未完成的预约会受影响。 */
    public static final String BOOKINGS_AFFECTED = "BOOKINGS_AFFECTED";
    /** 和其他班次或别家门店的班重叠。 */
    public static final String SCHEDULE_OVERLAP = "SCHEDULE_OVERLAP";
    /** 这位技师在本店没有班表，本来就约不到，不用请假。 */
    public static final String NO_SCHEDULE = "NO_SCHEDULE";
    /** 换不到这位技师。 */
    public static final String STAFF_UNAVAILABLE = "STAFF_UNAVAILABLE";
    /** 当前技师已经被别人改过。 */
    public static final String STAFF_CHANGED = "STAFF_CHANGED";

    // 工单与服务
    /** 单还没付清，不能开工。 */
    public static final String TRADE_ORDER_UNPAID = "TRADE_ORDER_UNPAID";
    /** 步骤没做完，不能完工。 */
    public static final String STEPS_UNFINISHED = "STEPS_UNFINISHED";
    /** 还有没付的商品，不能关单。 */
    public static final String GOODS_UNPAID = "GOODS_UNPAID";
    /** 还没安排技师或房间。 */
    public static final String RESOURCE_PLAN_REQUIRED = "RESOURCE_PLAN_REQUIRED";
    /** 已经开工，不能改。 */
    public static final String TASK_STARTED = "TASK_STARTED";
    /** 项目数超过一张单的上限。 */
    public static final String TOO_MANY_ITEMS = "TOO_MANY_ITEMS";
    /** 门店要顾客确认加项：先请顾客确认，或选代确认的原因。 */
    public static final String ITEM_CONFIRM_REQUIRED = "ITEM_CONFIRM_REQUIRED";
    /** 门店没开加项确认，不用请顾客确认。 */
    public static final String ITEM_CONFIRM_OFF = "ITEM_CONFIRM_OFF";
    /** 这张单已经有一条加项在等顾客确认：先收回。 */
    public static final String PROPOSAL_PENDING = "PROPOSAL_PENDING";
    /** 这条加项已经过期、收回或拒绝。 */
    public static final String PROPOSAL_CLOSED = "PROPOSAL_CLOSED";
    /** 加项的价格或时间与顾客看到的不一样了：重新发起。 */
    public static final String ITEM_TERMS_CHANGED = "ITEM_TERMS_CHANGED";
    /** 结账时临时加项目：要先加到服务单上。 */
    public static final String ADD_ITEM_FIRST = "ADD_ITEM_FIRST";

    // 结账与付款
    public static final String ALREADY_PAID = "ALREADY_PAID";
    /** 门店没让顾客自己付，或这张单只能由柜台结。 */
    public static final String CUSTOMER_PAY_OFF = "CUSTOMER_PAY_OFF";
    /** 应付与顾客看到的不一样了，重看账单再付。 */
    public static final String DUE_CHANGED = "DUE_CHANGED";
    /** 合计 0 元，没有可以付的，到柜台处理。 */
    public static final String ZERO_AMOUNT = "ZERO_AMOUNT";
    /** 顾客正在付款。 */
    public static final String PAYMENT_IN_PROGRESS = "PAYMENT_IN_PROGRESS";
    /** 预约已付款，要改要取消得找门店。 */
    public static final String APPOINTMENT_PAID_CONTACT_STORE = "APPOINTMENT_PAID_CONTACT_STORE";
    public static final String PRICING_QUOTE_FAILED = "PRICING_QUOTE_FAILED";
    public static final String PRICING_QUOTE_UNAVAILABLE = "PRICING_QUOTE_UNAVAILABLE";
    public static final String PRICING_QUOTE_EXPIRED = "PRICING_QUOTE_EXPIRED";

    // 售后
    /** 服务还没结束。 */
    public static final String TASK_UNFINISHED = "TASK_UNFINISHED";
    /** 已经有售后在处理。 */
    public static final String AFTERSALE_OPEN = "AFTERSALE_OPEN";
    /** 超过还能退的金额。 */
    public static final String REFUND_EXCEEDS = "REFUND_EXCEEDS";
    /** 自己提的不能自己批。 */
    public static final String OWN_APPLICATION = "OWN_APPLICATION";

    // 账单不完整的原因（返回体 blockingReasons）
    /** 有随单买的商品还没出账。 */
    public static final String UNBILLED_GOODS = "UNBILLED_GOODS";
    /** 有服务还没结账。 */
    public static final String UNBOUND_TASKS = "UNBOUND_TASKS";
    /** 一张订单都没有。 */
    public static final String NO_SOURCE = "NO_SOURCE";
    /** 零售门店订单来源还没付清（含还在建单）。 */
    public static final String SOURCE_UNPAID = "SOURCE_UNPAID";
    /** 零售读不到这张订单，金额未知。 */
    public static final String SOURCE_UNAVAILABLE = "SOURCE_UNAVAILABLE";
    public static final String SOURCE_INCOMPLETE = "SOURCE_INCOMPLETE";
    public static final String CURRENCY_AGGREGATE_INCOMPLETE = "CURRENCY_AGGREGATE_INCOMPLETE";
    /** 读账单时服务单被改过。 */
    public static final String LOCAL_SNAPSHOT_CHANGED = "LOCAL_SNAPSHOT_CHANGED";

    // 到店开单没成的原因（返回体 failureCode）
    public static final String RESOURCE_REJECTED = "RESOURCE_REJECTED";
    /** 过了约定的时间：开单时已过开始，或签到时已过结束。 */
    public static final String ARRIVAL_REQUIRES_RESCHEDULE = "ARRIVAL_REQUIRES_RESCHEDULE";
    public static final String RESOURCE_RELEASE_REQUIRED = "RESOURCE_RELEASE_REQUIRED";
    public static final String CONFLICT = "CONFLICT";

    /** 零售拒绝时原样带回的错误码名里，端上要专门说明的那几个；其余由端上的通用提示兜底。 */
    public static final Set<String> RETAIL = Set.of(ErrorCode.STOCK_SHORT_ITEMS.name(), ErrorCode.GOODS_SALE_PAUSED.name(),
            ErrorCode.GOODS_SALE_LIMIT_SHORT.name(), ErrorCode.SV_PARTIAL_REFUND.name(),
            ErrorCode.PAY_REFUND_EXCEEDS.name(), ErrorCode.STORE_ORDER_STATE_INVALID.name(),
            ErrorCode.AFTERSALE_AMOUNT_INVALID.name());

    /** 顾客自己的接口（{@code /mp/x/beauty}）会返回的，H5 要有词条。 */
    public static final Set<String> CUSTOMER = Set.of(HOLD_NOT_LIVE, CAPACITY_UNAVAILABLE, RESOURCE_UNAVAILABLE,
            PLAN_START_IN_PAST, CURRENT_HOLD_EXISTS, RESOURCE_PLAN_REQUIRED, ALREADY_PAID, PAYMENT_IN_PROGRESS,
            APPOINTMENT_PAID_CONTACT_STORE, PRICING_QUOTE_FAILED, PRICING_QUOTE_UNAVAILABLE, PRICING_QUOTE_EXPIRED,
            RESOURCE_REJECTED, ARRIVAL_REQUIRES_RESCHEDULE, APPOINTMENT_CHANGED, SEARCH_INCOMPLETE,
            DEPENDENCY_UNAVAILABLE, REDO_ITEMS_FIXED, REDO_FREE, CHECKOUT_FAILED, SELF_CANCEL_CLOSED,
            OUTSIDE_SALE_HOURS, SERVICE_PRICE_ZERO, SERVICE_CHANGED, CUSTOMER_PAY_OFF, DUE_CHANGED, ZERO_AMOUNT,
            PROPOSAL_CLOSED, ITEM_TERMS_CHANGED, TOO_MANY_ITEMS, CHECKOUT_UNCONFIRMED,
            ErrorCode.STOCK_SHORT_ITEMS.name(), ErrorCode.GOODS_SALE_PAUSED.name(),
            ErrorCode.GOODS_SALE_LIMIT_SHORT.name());

    /** 错误码自己就说明了原因的，明细码照样给，端上只认一处。 */
    private static final Map<ErrorCode, String> OF_CODE = Map.of(
            ErrorCode.BEAUTY_SEARCH_INCOMPLETE, SEARCH_INCOMPLETE,
            ErrorCode.BEAUTY_ARRIVAL_REQUIRES_RESCHEDULE, ARRIVAL_REQUIRES_RESCHEDULE,
            ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE, DEPENDENCY_UNAVAILABLE);

    private BeautyReasons() {}

    /** 按错误码补上它的明细码；没有对应的就是一般的错误。 */
    public static BizException of(ErrorCode code) {
        String reason = OF_CODE.get(code);
        return reason == null ? BizException.of(code) : of(code, reason);
    }

    /** 10409，原因放在信封的 {@code data.reason}；没有原因时就是一般的冲突。 */
    public static BizException conflict(String reason) {
        return reason == null ? BizException.of(ErrorCode.CONFLICT) : of(ErrorCode.CONFLICT, reason);
    }

    public static BizException of(ErrorCode code, String reason) {
        return new BizDetailedException(code, Map.of("reason", reason), reason);
    }

    /** 异常里带的明细码；没有为空。 */
    public static String reasonOf(BizException failure) {
        return failure instanceof BizDetailedException detailed
                && detailed.details().get("reason") instanceof String reason ? reason : null;
    }

    /** 全部明细码：每个常量加上 {@link #RETAIL}，按字母排。 */
    public static List<String> all() {
        return java.util.stream.Stream.concat(RETAIL.stream(), java.util.Arrays.stream(BeautyReasons.class.getFields())
                .filter(field -> field.getType() == String.class).map(BeautyReasons::value)).sorted().toList();
    }

    private static String value(java.lang.reflect.Field field) {
        try {
            return (String) field.get(null);
        } catch (IllegalAccessException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
