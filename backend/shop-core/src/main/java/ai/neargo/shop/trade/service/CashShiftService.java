package ai.neargo.shop.trade.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 收银班次与钱箱（TDD-班次钱箱日结上服务端）：开班、存入取出、点钞、交班，以及班次的应有现金。
 *
 * <p><b>为什么收款链不需要知道班次</b>：一笔现金归哪个班由一条规则定 —— 收款人是当班收银员、实收时间落在当班时间内。
 * 当班中按规则现算，交班时把班次号写到收款记录上。收款、退款怎么落 {@code ord_payment} 一行都不用改；
 * 离线后补传的现金带着原来的实收时间，同样按这条规则归。
 *
 * <p>门店、主体、操作人由调用方从登录上下文取，请求里不收。金额都是整数，最小货币单位。
 */
public interface CashShiftService {

    /**
     * 服务端认定的作用域。
     *
     * @param canOthers 操作人有没有「看别人的班次」权限；没有时只能动、只能看自己的班
     */
    record Counter(String entity, String store, String actor, boolean canOthers) {}

    /**
     * @param deviceShiftId 收银机本机的班次号；同一台机同一个号只建一个班
     * @param openedAt      收银机上的开班时间（离线开班后补传时给）；{@code null} = 现在
     */
    record OpenCmd(String deviceNo, String deviceShiftId, long openingMinor, Instant openedAt) {}

    /**
     * @param shiftNo       {@code null} = 操作人自己当班中的班
     * @param kind          {@link CashShiftCodes.EntryKind#PAY_IN} 或 {@link CashShiftCodes.EntryKind#PAY_OUT}
     * @param deviceEntryId 收银机本机的流水号；同一班同一个号只记一笔
     */
    record EntryCmd(String shiftNo, String kind, long amountMinor, String reasonCode, String note,
                    String deviceEntryId, Instant occurredAt) {}

    /**
     * @param shiftNo {@code null} = 操作人自己当班中的班
     * @param pieces  面额 → 张数；没按面额点时为 {@code null}
     */
    record CountCmd(String shiftNo, long countedMinor, Map<Integer, Integer> pieces, String reason) {}

    /** @param closedAt 收银机上的交班时间（离线交班后补传时给）；{@code null} = 现在 */
    record CloseCmd(String shiftNo, long countedMinor, Map<Integer, Integer> pieces, String reason, Instant closedAt) {}

    /**
     * 一个班次。当班中：现金收款、退款、应有现金是现算的，实点与差异为空。
     * 已交班：这几项是交班时定格的；{@code lateCashMinor} 是交班后才补进来、按规则归到本班的现金净额。
     * 时间是 ISO 8601，带门店市场的时区偏移。
     *
     * @param moneyByMethod 这个班经手的钱按付款方式分，查单个班、当前班与交班时才有；按现在的记录算，交班后才补进来的也在里面，
     *                      所以现金一行的净额对的是 {@code cashSaleMinor - cashRefundMinor + lateCashMinor}；
     *                      储值充值收的现金例外，它在 {@code SV_RECHARGE} 那一行
     * @param discountMinor 这个班卖掉的订单一共优惠多少，何时有同上
     * @param orderCount    这个班卖掉几单，与 {@code discountMinor} 是同一批订单，何时有同上
     * @param externalCard  {@code moneyByMethod} 的 {@code CARD} 里，用店里自己的外接刷卡机收、由店员记下的那部分，
     *                      {@code method} 是 {@code EXTERNAL_POS}；没有时各数是 0，何时有同上
     */
    record ShiftView(String shiftNo, String status, String businessDate, String deviceNo, String cashierNo,
                     String currency, String openedAt, String closedAt, String closedBy, long openingMinor,
                     long payInMinor, long payOutMinor, long cashSaleMinor, long cashRefundMinor, long expectedMinor,
                     Long countedMinor, Long varianceMinor, String varianceReason, long lateCashMinor,
                     @JsonInclude(JsonInclude.Include.NON_NULL) List<MethodMoney> moneyByMethod,
                     @JsonInclude(JsonInclude.Include.NON_NULL) Long discountMinor,
                     @JsonInclude(JsonInclude.Include.NON_NULL) Long orderCount,
                     @JsonInclude(JsonInclude.Include.NON_NULL) MethodMoney externalCard) {
        public ShiftView withMoney(List<MethodMoney> money, long discount, long orders, MethodMoney external) {
            return new ShiftView(shiftNo, status, businessDate, deviceNo, cashierNo, currency, openedAt, closedAt,
                    closedBy, openingMinor, payInMinor, payOutMinor, cashSaleMinor, cashRefundMinor, expectedMinor,
                    countedMinor, varianceMinor, varianceReason, lateCashMinor, money, discount, orders, external);
        }
    }

    /** 一种付款方式的收与退，各字段的意思同 {@link MoneySummaryService.Money} */
    record MethodMoney(String method, long collectedCount, long collectedMinor, long refundedMinor,
                       long returnedMinor, long refundedCount) {
        public MethodMoney as(String word) {
            return new MethodMoney(word, collectedCount, collectedMinor, refundedMinor, returnedMinor, refundedCount);
        }
    }

    record EntryView(String entryNo, String shiftNo, String kind, long amountMinor, String currency,
                     String reasonCode, String note, String operatorNo, String occurredAt) {}

    record CountView(String countNo, String shiftNo, String purpose, long expectedMinor, long countedMinor,
                     long varianceMinor, Map<Integer, Integer> pieces, String reason, String countedBy,
                     String countedAt) {}

    /** 开班。已有没交的班回 80201，营业日已日结回 80202；同一个本机班次号重发返回原来那个班。 */
    ShiftView open(Counter counter, OpenCmd cmd);

    /** 操作人自己当班中的班；没有返回 {@code null}。 */
    ShiftView current(Counter counter);

    /** 一个班次；别人的班要 {@code canOthers}。 */
    ShiftView get(Counter counter, String shiftNo);

    /** 本店某个营业日的班次；没有 {@code canOthers} 只列自己的。 */
    List<ShiftView> list(Counter counter, LocalDate businessDate);

    /** 存入或取出；取出不能超过应有现金。同一个本机流水号重发返回原来那一笔。 */
    EntryView record(Counter counter, EntryCmd cmd);

    /** 一个班次的钱箱流水，按发生时间。 */
    List<EntryView> entries(Counter counter, String shiftNo);

    /** 班中点钞：只留记录，不动账。 */
    CountView count(Counter counter, CountCmd cmd);

    /** 交班：归现金、记清点、差异不为零时记长短款、班次改已交班。已交的班再交返回原结果。 */
    ShiftView close(Counter counter, CloseCmd cmd);

    /**
     * 给收款链用的接法（TDD §2.4，现在没有调用方）：这位收银员当班中的班次号，没有返回 {@code null}。
     * 落现金收款记录时把它写进 {@code ord_payment.cash_shift_no}，交班时就只补没写的行。
     */
    String openShiftNo(String entityNo, String storeNo, String cashierNo);
}
