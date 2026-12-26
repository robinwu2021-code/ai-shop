package ai.neargo.shop.reportbridge;

import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.common.time.BusinessCalendar;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import ai.neargo.shop.report.dao.ReportDailyGoodsDao;
import ai.neargo.shop.report.dao.ReportDailyStoreDao;
import ai.neargo.shop.report.dao.ReportWatermarkDao;
import ai.neargo.shop.report.dto.DailyGoodsRow;
import ai.neargo.shop.report.dto.DailyStoreRow;
import ai.neargo.shop.report.dto.Watermark;
import ai.neargo.shop.trade.service.MoneySummaryService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * 「近几日」报表的读侧（TDD-B端报表库与日结 §2.4）。
 *
 * <p><b>今天与历史来自两个地方</b>：
 * <ul>
 *   <li><b>今天</b>走现算，与门店首页读同一份汇总（{@link MoneySummaryService}）—— 今天的数还在变，
 *       落表就会比实际少，而日结要到明天凌晨才跑到它；</li>
 *   <li><b>T-1 及以前</b>读 {@code rpt_daily_store}。</li>
 * </ul>
 * 不写清这条分界的后果很具体：「近 7 天」里今天那一格恒为 0，而界面上看不出为什么。
 *
 * <p><b>缺口要标出来，不能当成 0。</b>日结没跑到的那几天，
 * 在报表里的表现与「那天真的没单」一模一样 —— 靠 {@code rpt_job_watermark} 区分，
 * 落到每一行的 {@code complete} 上。
 */
@ConditionalOnProperty(prefix = "shop.report", name = "enabled", havingValue = "true")
@Service
public class DailyReportService {

    private final ReportDailyStoreDao dailyStoreDao;
    private final ReportDailyGoodsDao dailyGoodsDao;
    private final ReportWatermarkDao watermarkDao;
    private final MoneySummaryService money;
    private final ReportCurrency currencies;

    public DailyReportService(ReportDailyStoreDao dailyStoreDao,
                              ReportDailyGoodsDao dailyGoodsDao,
                              ReportWatermarkDao watermarkDao,
                              MoneySummaryService money,
                              ReportCurrency currencies) {
        this.dailyStoreDao = dailyStoreDao;
        this.dailyGoodsDao = dailyGoodsDao;
        this.watermarkDao = watermarkDao;
        this.money = money;
        this.currencies = currencies;
    }

    /**
     * 近 {@code days} 天（含今天）的逐日与合计，并带上一个等长区间的合计用于环比。
     *
     * @param storeNos 门店范围；{@code null} 表示该商户全部门店
     */
    public DailyReport recent(String merchantNo, Collection<String> storeNos, int days) {
        LocalDate today = BusinessCalendar.current().today();
        LocalDate from = today.minusDays(days - 1L);
        LocalDate yesterday = today.minusDays(1);

        // 本期：[from, 昨天] 读汇总 + 今天现算
        Map<LocalDate, DailyStoreRow> rolled = byDate(
                from.isAfter(yesterday) ? List.of()
                        : dailyStoreDao.findRange(merchantNo, storeNos, from, yesterday));

        LocalDate through = watermarkDao.find(ReportDailyRollupJob.WATERMARK_KEY)
                .map(Watermark::lastStatDate).orElse(null);

        List<DailyRow> rows = new ArrayList<>();
        for (LocalDate d = today; !d.isBefore(from); d = d.minusDays(1)) {
            if (d.equals(today)) {
                var s = money.summary(merchantNo, storeNos, today, today).business();
                // 今天永远是「完整」的：它来自现算，不依赖日结
                rows.add(new DailyRow(d.toString(), (int) s.soldCount(), s.soldMinor(), (int) s.refundedCount(),
                        s.refundedMinor(), s.discountMinor(), s.receivedMinor(), true));
                continue;
            }
            DailyStoreRow r = rolled.get(d);
            // 日结还没算到这一天 → complete=false。**不是 0，是「还不知道」**
            boolean complete = through != null && !through.isBefore(d);
            rows.add(new DailyRow(d.toString(),
                    r == null ? 0 : r.orders(),
                    r == null ? 0L : r.gmvMinor(),
                    r == null ? 0 : r.refundOrders(),
                    r == null ? 0L : r.refundMinor(),
                    // 那天没有行：日结算过就是没生意；加列之前算的行是「没统计过」
                    r == null ? Long.valueOf(0) : r.discountAmount(),
                    r == null ? Long.valueOf(0) : r.receivedAmount(),
                    complete));
        }

        // 上一个等长区间，整段都在汇总里
        LocalDate prevTo = from.minusDays(1);
        LocalDate prevFrom = prevTo.minusDays(days - 1L);
        List<DailyStoreRow> prev = dailyStoreDao.findRange(merchantNo, storeNos, prevFrom, prevTo);

        return new DailyReport(days, currencies.of(merchantNo),
                rows.stream().mapToInt(DailyRow::orders).sum(),
                rows.stream().mapToLong(DailyRow::gmvMinor).sum(),
                prev.stream().mapToInt(DailyStoreRow::orders).sum(),
                prev.stream().mapToLong(DailyStoreRow::gmvMinor).sum(),
                through == null ? null : through.toString(),
                rows);
    }

    /**
     * 按月营收（R2）。**从日汇总聚合**，不读对账单。
     *
     * <p>与 {@code /biz/settle/statement} 的分工：那一个是<b>单期对账</b>，
     * 逐笔能还原到订单号，是争议时说得清的那份；这一个是<b>跨月趋势</b>，
     * 回答「这几个月走势怎么样」，并补上对账单答不了的<b>订单数</b>
     * （{@code Statement} 只有 billCount，那是结算笔数）。
     *
     * @param months 回看几个月（含本月）
     */
    public MonthlyReport monthly(String merchantNo, Collection<String> storeNos, int months) {
        LocalDate today = BusinessCalendar.current().today();
        LocalDate to = today;
        LocalDate from = today.withDayOfMonth(1).minusMonths(months - 1L);
        List<ReportDailyStoreDao.MonthlyRow> rows =
                dailyStoreDao.monthlyRange(merchantNo, storeNos, from, to);
        String through = watermarkDao.find(ReportDailyRollupJob.WATERMARK_KEY)
                .map(Watermark::lastStatDate).map(LocalDate::toString).orElse(null);
        return new MonthlyReport(months, currencies.of(merchantNo), through,
                rows.stream().mapToInt(ReportDailyStoreDao.MonthlyRow::orders).sum(),
                rows.stream().mapToLong(ReportDailyStoreDao.MonthlyRow::netMinor).sum(),
                rows);
    }

    /**
     * @param statsThrough 日结算到哪一天；**本月那一行多半是不全的** ——
     *                     日结只算到 T-1，今天的单还没进去
     */
    public record MonthlyReport(int months, String currency, String statsThrough,
                                int totalOrders, long totalNetMinor,
                                List<ReportDailyStoreDao.MonthlyRow> rows) {
    }

    /**
     * 商品销售榜（R3）。
     *
     * <p><b>只读汇总，不含今天</b> —— 与「近几日」那条不同：那边今天的数字还能现算出来，
     * 而「今天哪个商品卖得最好」要扫当天全部订单行，代价与收益不匹配。
     * 榜单看的是一段时间的趋势，少今天一天不改变结论。
     *
     * @param orderBy 只认件数与销售额；别的值落到件数
     */
    public GoodsRank goodsRank(String merchantNo, Collection<String> storeNos,
                               int days, String orderBy, int limit) {
        LocalDate to = BusinessCalendar.current().today().minusDays(1);
        LocalDate from = to.minusDays(days - 1L);
        ReportDailyGoodsDao.OrderBy by = "amount".equalsIgnoreCase(orderBy)
                ? ReportDailyGoodsDao.OrderBy.AMOUNT
                : ReportDailyGoodsDao.OrderBy.QTY;
        List<DailyGoodsRow> rows = dailyGoodsDao.rank(merchantNo, storeNos, from, to, by,
                PageBounds.size(limit, 50));
        String through = watermarkDao.find(ReportDailyRollupJob.GOODS_WATERMARK_KEY)
                .map(Watermark::lastStatDate).map(LocalDate::toString).orElse(null);
        return new GoodsRank(days, by.name().toLowerCase(), currencies.of(merchantNo), through,
                rows.stream().map(r -> new GoodsRankRow(r.goodsNo(), r.title(), r.spec(),
                        r.qty(), r.amountMinor(), r.giftQty())).toList());
    }

    /**
     * @param statsThrough 商品日结算到哪一天（{@code yyyy-MM-dd}）；{@code null} 表示从没跑过
     */
    public record GoodsRank(int days, String orderBy, String currency,
                            String statsThrough, List<GoodsRankRow> rows) {
    }

    /**
     * @param qty     卖出件数，**不含赠品**
     * @param giftQty 赠出件数。与 {@code qty} 分开 —— 「送出去 100 件」不是「卖了 100 件」
     */
    public record GoodsRankRow(String goodsNo, String title, String spec,
                               int qty, long amountMinor, int giftQty) {
    }

    /** 同一天多家店时按天合并 —— 查询层决定合不合并，表里不落合计行。 */
    private static Map<LocalDate, DailyStoreRow> byDate(List<DailyStoreRow> rows) {
        return rows.stream().collect(Collectors.toMap(DailyStoreRow::statDate,
                Function.identity(),
                (a, b) -> new DailyStoreRow(a.statDate(), a.entityNo(), "*",
                        a.orders() + b.orders(), a.gmvMinor() + b.gmvMinor(),
                        a.refundOrders() + b.refundOrders(), a.refundMinor() + b.refundMinor(),
                        a.buyers() + b.buyers(), a.newBuyers() + b.newBuyers(),
                        a.ownedOrders() + b.ownedOrders(), a.ownedGmvMinor() + b.ownedGmvMinor(),
                        a.attributedOrders() + b.attributedOrders(),
                        a.commissionMinor() + b.commissionMinor(),
                        a.serviceFeeMinor() + b.serviceFeeMinor(),
                        a.freightIncomeMinor() + b.freightIncomeMinor(),
                        a.netMinor() + b.netMinor(), a.currency(),
                        sum(a.discountAmount(), b.discountAmount()), sum(a.receivedAmount(), b.receivedAmount()))));
    }

    /** 有一家不知道，合起来就是不知道 */
    private static Long sum(Long a, Long b) {
        return a == null || b == null ? null : Long.valueOf(a + b);
    }

    /**
     * <b>日期一律是 {@code yyyy-MM-dd} 的字符串，不是 {@code LocalDate}。</b>
     * 本仓库 wire 上的日期都是字符串（{@code arriveDate} 10 处、{@code period}），
     * 而 {@code LocalDate} 落到 JSON 上长什么样取决于 Jackson 有没有关
     * {@code WRITE_DATES_AS_TIMESTAMPS} —— 这个仓库没有显式配置，
     * 不该赌默认行为（赌错了是 {@code [2026,9,30]}，端上按字符串解析会静默拿到空）。
     *
     * @param statsThrough 日结算到哪一天；{@code null} 表示从没跑过。
     *                     端上据它提示「统计中」，而不是把缺口画成 0
     */
    public record DailyReport(int days, String currency,
                              int totalOrders, long totalGmvMinor,
                              int prevOrders, long prevGmvMinor,
                              String statsThrough,
                              List<DailyRow> rows) {
    }

    /**
     * @param date     {@code yyyy-MM-dd}
     * @param discountMinor 成交单的优惠合计（整单优惠、券、会员价等），{@code gmvMinor} 已经减掉它；
     *                      {@code null} = 那天是加这个数之前统计的，不知道
     * @param receivedMinor 实收 = 收 − 退 − 退回的异常收款，就是门店首页的营业额；{@code null} 同上
     * @param complete 这一天的数是不是齐的。{@code false} 表示日结还没算到它 ——
     *                 **与「那天没单」不是一回事**，端上要区分显示
     */
    public record DailyRow(String date, int orders, long gmvMinor,
                           int refundOrders, long refundMinor, Long discountMinor, Long receivedMinor,
                           boolean complete) {
    }

    /** 给测试用：让水位可读，不必起整个作业。 */
    Optional<Watermark> watermark() {
        return watermarkDao.find(ReportDailyRollupJob.WATERMARK_KEY);
    }
}
