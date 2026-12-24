package ai.neargo.shop.trade.service;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/**
 * 金额统计（TDD-统一订单-订单类型与快捷支付 N1）：卖了多少、收了多少、退了多少，按渠道、订单类型、付款方式分，店里所有统计同一口径。
 * 卖按结帐时间算成交的订单（含之后退掉的）；收、退按钱进出的时间算，与收款记录逐笔对得上。
 */
public interface MoneySummaryService {

    /**
     * @param sold     按渠道、类型分的成交；餐饮后付的点菜单不算（钱在结账单上）
     * @param money    按渠道、类型、付款方式分的收与退；没挂订单的线下收款 {@code orderKind} 为空
     * @param totals   每个币别一行合计
     */
    record Summary(List<Sold> sold, List<Money> money, List<Total> totals) {

        /** 营业口径的合计：门店首页与营业日报都用它。门店只有一个币别，不分币别列 */
        public Business business() {
            var trade = money.stream().filter(m -> !RECHARGE.equals(m.method())).toList();
            return new Business(sold.stream().mapToLong(Sold::count).sum(),
                    sold.stream().mapToLong(Sold::amountMinor).sum(),
                    sold.stream().mapToLong(Sold::discountMinor).sum(),
                    trade.stream().mapToLong(Money::collectedMinor).sum(),
                    trade.stream().mapToLong(Money::refundedMinor).sum(),
                    trade.stream().mapToLong(Money::returnedMinor).sum(),
                    trade.stream().mapToLong(Money::refundedCount).sum());
        }
    }

    /** {@link Money#method()}：储值充值。预收，不算营业额 */
    String RECHARGE = "SV_RECHARGE";

    /**
     * 营业口径：储值充值不算，用余额付的算（与 {@link Total} 相反，那边是钱进出的合计）。
     *
     * @param soldMinor     成交额，已经减掉优惠，没减退款
     * @param refundedMinor 这几天退的，不管是哪天的单
     */
    record Business(long soldCount, long soldMinor, long discountMinor, long collectedMinor, long refundedMinor,
                    long returnedMinor, long refundedCount) {

        /** 首页的「營業額」：收进来的减去退出去的 */
        public long receivedMinor() {
            return collectedMinor - refundedMinor - returnedMinor;
        }
    }

    /** @param discountMinor 这些单的优惠合计，{@code amountMinor} 已经减掉它 */
    record Sold(String orderChannel, String orderKind, String currency, long count, long amountMinor,
                long discountMinor) { }

    /**
     * @param method         {@code SV_RECHARGE} 是储值充值（预收），{@code STORED_VALUE} 是用余额付的，后者不进 {@link Total}
     * @param collectedMinor 收进来的全部款，含重复款、晚到款
     * @param refundedMinor  订单退款
     * @param returnedMinor  退回的异常收款（重复、晚到、金额不符），不算订单退款
     * @param refundedCount  订单退款几笔，数的是退出去的收款记录：一次退款拆到两笔原收款算两笔
     */
    record Money(String orderChannel, String orderKind, String method, String currency, long collectedCount,
                 long collectedMinor, long refundedMinor, long returnedMinor, long refundedCount) { }

    record Total(String currency, long soldCount, long soldMinor, long collectedMinor, long refundedMinor,
                 long returnedMinor, long netMinor, long refundedCount, long discountMinor) { }

    /** {@code storeNos} 为空集合时全是 0；为 null 时不按门店过滤。{@code from}、{@code to} 都含当天，空 = 今天 */
    Summary summary(String entityNo, Collection<String> storeNos, LocalDate from, LocalDate to);
}
