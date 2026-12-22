package ai.neargo.shop.trade.service;

import ai.neargo.shop.trade.service.CashShiftService.Counter;
import ai.neargo.shop.trade.service.CashShiftService.ShiftView;
import java.time.LocalDate;
import java.util.List;

/**
 * 日结（TDD-班次钱箱日结上服务端 §2.5）：门店一个营业日一张日结单，把当天各班的现金交接数字定格。
 *
 * <p><b>日结单里只有现金交接的事实</b>（班次数、备用金、存取、现金收退、应有、实点、差异）。
 * 营业额、各付款方式合计、笔数、折扣是按日统计，可以重算，归报表模块，不在这里。
 *
 * <p>日结不拦收款与退款，只拦开班：营业日已日结后当天不能再开班。
 */
public interface DayCloseService {

    /**
     * 一个营业日的现金合计。
     *
     * @param status              营业日状态：营业中时各项是现在的合计（预览），已日结时是日结单上定格的
     * @param closeNo             日结单号；没结为 {@code null}
     * @param openShiftCount      还没交的班数；不为零不能日结
     * @param lateCashMinor       交班后才补进来、归到这些班的现金净额
     * @param unassignedCashMinor 营业日内不属于任何班次的现金净额
     * @param lateAfterCloseMinor 日结之后又补进来的现金净额（日结单不改，这里现算）；没结为 0
     * @param shifts              这个营业日的班次
     */
    record DayView(String businessDate, String status, String closeNo, String currency, int shiftCount,
                   int openShiftCount, long openingMinor, long cashSaleMinor, long cashRefundMinor, long payInMinor,
                   long payOutMinor, long expectedMinor, long countedMinor, long varianceMinor, long lateCashMinor,
                   long unassignedCashMinor, long lateAfterCloseMinor, String closedBy, String closedAt,
                   List<ShiftView> shifts) {}

    /** 日结。还有没交的班回 80203；已日结返回同一张。 */
    DayView close(Counter counter, LocalDate businessDate);

    /** 某个营业日：没结是预览，结了是日结单。{@code businessDate} 为 {@code null} = 门店今天。 */
    DayView get(Counter counter, LocalDate businessDate);

    /** 一段日期内已经结了的日结单，不带班次明细，新的在前。 */
    List<DayView> list(Counter counter, LocalDate from, LocalDate to);
}
