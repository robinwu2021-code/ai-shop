package ai.neargo.shop.invoicebridge.port;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.ProportionalShares;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import ai.neargo.shop.spi.invoice.InvoiceSourcePort.InvoiceSource;
import ai.neargo.shop.spi.invoice.InvoiceSourcePort.Line;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdPriceQuoteLine;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteLineMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 已付子单 → 发票来源的金额组成与课税别（PRD AC5、AC13，TDD-发票模块 §2.4）。 */
class SubOrderInvoiceSourcePortImplTest {

    static final Scope SCOPE = new Scope("T1", "E1", "S1", "U1");

    SubOrderMapper subs = mock(SubOrderMapper.class);
    OrderMapper orders = mock(OrderMapper.class);
    OrderItemMapper items = mock(OrderItemMapper.class);
    IndustryOrderSourceMapper bindings = mock(IndustryOrderSourceMapper.class);
    PriceQuoteLineMapper quoteLines = mock(PriceQuoteLineMapper.class);
    MarketPort markets = mock(MarketPort.class);
    SubOrderInvoiceSourcePortImpl port = new SubOrderInvoiceSourcePortImpl(subs, orders, items, bindings, quoteLines,
            JsonMapper.builder().build(), new CashSteps(markets));
    OrdSubOrder sub = new OrdSubOrder();
    OrdOrder order = new OrdOrder();

    @BeforeEach
    void paidRetailOrder() {
        when(markets.all()).thenReturn(List.of(
                new MarketPort.MarketBrief("TW", "中国台湾", "TWD", 2, "Asia/Taipei", 1, true)));
        sub.setStoreOrderNo("SUB1");
        sub.setPayGroupNo("SO1");
        sub.setStatus(OrdSubOrder.COMPLETED);
        sub.setFreightAmount(6_000L);
        sub.setDiscountAmount(1_000L);
        sub.setPointsDeductMinor(2_000L);
        sub.setWeighAdjustMinor(-500L);
        sub.setPayAmount(30_000L - 1_000 - 2_000 - 500 + 6_000);
        when(subs.selectOne(any())).thenReturn(sub);
        order.setCurrency("TWD");
        order.setPaidAt(1_763_700_000_000L);
        when(orders.selectOne(any())).thenReturn(order);
        when(items.selectList(any())).thenReturn(List.of(item(11L, "牛肉麵", 20_000L), item(12L, "滷味", 10_000L)));
    }

    @Test
    void retailOrderBecomesItemsFreightDiscountPointsAndWeighLinesThatSumToThePayment() {
        var source = port.load(SCOPE, "SUB_ORDER", "SUB1");
        assertEquals("RETAIL", source.industryCode());
        assertEquals(List.of("牛肉麵", "滷味", "運費", "折扣", "點數折抵", "秤重調整"),
                source.lines().stream().map(Line::name).toList());
        assertEquals(source.totalMinor(), source.lines().stream().mapToLong(Line::amountMinor).sum());
        assertEquals(List.of(Line.TAXABLE), source.lines().stream().map(Line::taxType).distinct().toList());
    }

    @Test
    void foodOrderTakesIndustryAndTaxClassFromTheFrozenQuote() {
        sub.setDiscountAmount(0L);
        sub.setPointsDeductMinor(0L);
        sub.setWeighAdjustMinor(0L);
        sub.setPayAmount(36_000L);
        when(bindings.selectOne(any())).thenReturn(binding());
        when(quoteLines.selectList(any())).thenReturn(List.of(quote("L1", "STANDARD"), quote("L2", "EXEMPT")));
        var source = port.load(SCOPE, "SUB_ORDER", "SUB1");
        assertEquals("FOOD", source.industryCode());
        assertEquals(List.of(Line.TAXABLE, Line.EXEMPT, Line.TAXABLE),
                source.lines().stream().map(Line::taxType).toList(), "items + freight");
    }

    /**
     * AC10（TDD-统一订单与开票资料）：混合税别的整单优惠 / 积分 / 称重调整按税别明细金额比例（最大余数法）分摊，
     * 每个税别一行 —— 原先这种单回 NOT_READY（TDD-发票模块 §4），2026-11-24 用户决定改为自动分摊。
     * 有角分的币种摊到分。
     */
    @Test
    void mixedTaxWholeOrderAmountsAreSplitByTaxTypeWithLargestRemainder() {
        order.setCurrency("CNY");
        when(bindings.selectOne(any())).thenReturn(binding());
        when(quoteLines.selectList(any())).thenReturn(List.of(quote("L1", "STANDARD"), quote("L2", "ZERO_RATED")));
        sub.setDiscountAmount(1_001L);
        sub.setPointsDeductMinor(2_000L);
        sub.setWeighAdjustMinor(-500L);
        sub.setPayAmount(30_000L - 1_001 - 2_000 - 500 + 6_000);
        var source = port.load(SCOPE, "SUB_ORDER", "SUB1");
        assertEquals(List.of("牛肉麵|20000|TAXABLE", "滷味|10000|ZERO", "運費|6000|TAXABLE",
                        "折扣|-667|TAXABLE", "折扣|-334|ZERO", "點數折抵|-1333|TAXABLE", "點數折抵|-667|ZERO",
                        "秤重調整|-333|TAXABLE", "秤重調整|-167|ZERO"),
                shown(source));
        assertEquals(source.totalMinor(), source.lines().stream().mapToLong(Line::amountMinor).sum());
    }

    @Test
    void unknownTaxClassIsStillNotInvoiced() {
        sub.setDiscountAmount(0L);
        sub.setPointsDeductMinor(0L);
        sub.setWeighAdjustMinor(0L);
        when(bindings.selectOne(any())).thenReturn(binding());
        when(quoteLines.selectList(any())).thenReturn(List.of(quote("L1", "STANDARD"), quote("L2", "OUT_OF_SCOPE")));
        notReady();
    }

    /** 门店零售单：品名与课税别取订单行冻结的开票资料，不看行业绑定 */
    @Test
    void storeOrderLinesUseFrozenInvoiceNameAndTaxClass() {
        order.setCurrency("CNY");
        sub.setFreightAmount(0L);
        sub.setPointsDeductMinor(0L);
        sub.setWeighAdjustMinor(0L);
        sub.setDiscountAmount(350L);
        sub.setPayAmount(30_000L - 350);
        when(items.selectList(any())).thenReturn(List.of(frozen(item(11L, "SKU 標題", 20_000L), "牛肉麵", "STANDARD"),
                frozen(item(12L, null, 10_000L), "書籍", "EXEMPT")));
        var source = port.load(SCOPE, "SUB_ORDER", "SUB1");
        assertEquals(List.of("牛肉麵|20000|TAXABLE", "書籍|10000|EXEMPT", "折扣|-233|TAXABLE", "折扣|-117|EXEMPT"),
                shown(source));
    }

    /** 只有一种课税别：整笔一行，不摊，台币旧单带的角分也照原样 */
    @Test
    void singleTaxTypeKeepsEachWholeOrderAmountOnOneLine() {
        var source = sale("TWD", 1_001, 2_050, goods("STANDARD", 20_000), goods("STANDARD", 10_000));
        assertEquals(List.of("品項1|20000|TAXABLE", "品項2|10000|TAXABLE", "折扣|-1001|TAXABLE", "點數折抵|-2050|TAXABLE"),
                shown(source));
        assertEquals(List.of("DISCOUNT", "POINTS"), source.lines().stream().skip(2).map(Line::sourceLineRef).toList());
    }

    /**
     * 台币只有整元：带角分的明细行 {@code TwEguiRegime} 不收。应税 90 元特价 80，加免税 25 元，
     * 优惠 10 元摊到分是 7.83 与 2.17，这张单就开不出发票（TDD-试算与报价统一 §6.6）。
     */
    @Test
    void taiwanSplitsTheDiscountInWholeDollars() {
        var source = sale("TWD", 1_000, 0, goods("STANDARD", 9_000), goods("EXEMPT", 2_500));
        assertEquals(List.of("品項1|9000|TAXABLE", "品項2|2500|EXEMPT", "折扣|-800|TAXABLE", "折扣|-200|EXEMPT"),
                shown(source));
        assertEquals(List.of("DISCOUNT:TAXABLE", "DISCOUNT:EXEMPT"),
                source.lines().stream().skip(2).map(Line::sourceLineRef).toList());
        assertEquals(10_500, source.totalMinor());
    }

    /** 第二笔按第一笔摊完剩下的摊：都按原金额摊的话，应税先扣 2 元再扣 4 元，5 元不够扣，成了 -1 */
    @Test
    void taiwanSplitsTheNextAmountOverWhatIsLeft() {
        assertEquals(List.of("品項1|500|TAXABLE", "品項2|2000|ZERO", "品項3|5000|EXEMPT",
                        "折扣|-200|TAXABLE", "折扣|-500|ZERO", "折扣|-1300|EXEMPT",
                        "點數折抵|-300|TAXABLE", "點數折抵|-1400|ZERO", "點數折抵|-3300|EXEMPT"),
                shown(sale("TWD", 2_000, 5_000, goods("STANDARD", 500), goods("ZERO_RATED", 2_000),
                        goods("EXEMPT", 5_000))));
    }

    /** 随机的台币单：每行整元、合计等于实付、每个课税别都不为负；以前就摊得成整元的单，明细与以前一样 */
    @Test
    void taiwanSplitsAlwaysLandOnWholeDollarsAndNeverOverdrawATaxType() {
        var random = new Random(20261223);
        int unchanged = 0;
        for (int n = 0; n < 3_000; n++) {
            var rows = new ArrayList<OrdItem>();
            for (String taxClass : List.of("STANDARD", "EXEMPT", "ZERO_RATED")) {
                if (random.nextInt(4) > 0) rows.add(goods(taxClass, 100L * random.nextInt(random.nextBoolean() ? 5 : 300)));
            }
            long goods = rows.stream().mapToLong(OrdItem::getAmount).sum();
            if (goods == 0) continue;
            long discount = 100L * random.nextLong(goods / 100 + 1);
            long points = 100L * random.nextLong((goods - discount) / 100 + 1);
            var source = sale("TWD", discount, points, rows.toArray(OrdItem[]::new));
            String about = shown(source).toString();
            assertEquals(source.totalMinor(), source.lines().stream().mapToLong(Line::amountMinor).sum(), about);
            var byType = new HashMap<String, Long>();
            for (var l : source.lines()) {
                assertEquals(0, l.amountMinor() % 100, about);
                byType.merge(l.taxType(), l.amountMinor(), Long::sum);
            }
            assertTrue(byType.values().stream().allMatch(v -> v >= 0), about);

            long[] weights = rows.stream().mapToLong(OrdItem::getAmount).toArray();
            long[] discountInCents = ProportionalShares.allocate(discount, weights);
            long[] pointsInCents = ProportionalShares.allocate(points, weights);
            boolean wasIssuable = IntStream.range(0, weights.length).allMatch(i -> discountInCents[i] % 100 == 0
                    && pointsInCents[i] % 100 == 0 && discountInCents[i] + pointsInCents[i] <= weights[i]);
            if (!wasIssuable) continue;
            unchanged++;
            var before = new ArrayList<Long>();
            for (long[] split : List.of(discountInCents, pointsInCents)) {
                for (long part : split) if (part != 0) before.add(-part);
            }
            assertEquals(before, source.lines().stream().skip(rows.size()).map(Line::amountMinor).toList(), about);
        }
        assertTrue(unchanged > 100, "以前就开得出的单一张都没比到");
    }

    /** 旧单的优惠本身带角分：一分不丢地摊下去，零头只留在一行上，由开票规则照旧拒 */
    @Test
    void taiwanDiscountWithCentsIsNeitherRoundedNorDropped() {
        assertEquals(List.of("品項1|2500|TAXABLE", "品項2|1000|ZERO", "折扣|-200|TAXABLE", "折扣|-133|ZERO"),
                shown(sale("TWD", 333, 0, goods("STANDARD", 2_500), goods("ZERO_RATED", 1_000))));
    }

    /** 减得比商品还多：每个课税别都不够扣，不开 */
    @Test
    void taiwanDeductionsBeyondTheGoodsAreNotInvoiced() {
        var e = assertThrows(BizException.class,
                () -> sale("TWD", 3_000, 1_000, goods("STANDARD", 2_500), goods("EXEMPT", 1_000)));
        assertEquals(ErrorCode.INVOICE_SOURCE_NOT_READY, e.errorCode());
    }

    /** 减在哪一行就归哪一行的课税别：应税 1,000 特价 800，免税 1,000 没有减（TDD-试算与报价统一 §6.6） */
    @Test
    void discountGoesToTheTaxTypeOfTheLineItWasTakenFrom() {
        for (String currency : List.of("TWD", "CNY")) {
            assertEquals(List.of("品項1|100000|TAXABLE", "品項2|100000|EXEMPT", "折扣|-20000|TAXABLE"),
                    shown(sale(currency, 20_000, 0, paid(goods("STANDARD", 100_000), 80_000),
                            paid(goods("EXEMPT", 100_000), 100_000))));
        }
    }

    /** 优惠与点数都有：两项各自的合计不变，每个课税别剩下的正好是行实付之和 */
    @Test
    void discountAndPointsLeaveEachTaxTypeWithWhatItsLinesWerePaid() {
        for (String currency : List.of("TWD", "CNY")) {
            var source = sale(currency, 2_000, 1_500, paid(goods("STANDARD", 9_000), 6_300),
                    paid(goods("EXEMPT", 2_500), 1_700), paid(goods("STANDARD", 1_000), 1_000));
            assertEquals(Map.of(Line.TAXABLE, 7_300L, Line.EXEMPT, 1_700L), netByType(source));
            assertEquals(-2_000, sumOf(source, "折扣"));
            assertEquals(-1_500, sumOf(source, "點數折抵"));
        }
    }

    /** 线上单的行实付摊到分：台币按课税别收到整元，合计不变 */
    @Test
    void lineSharesInCentsAreBroughtToWholeDollarsPerTaxType() {
        var source = sale("TWD", 1_000, 0, paid(goods("STANDARD", 9_000), 8_217), paid(goods("EXEMPT", 2_500), 2_283));
        assertEquals(List.of("品項1|9000|TAXABLE", "品項2|2500|EXEMPT", "折扣|-800|TAXABLE", "折扣|-200|EXEMPT"),
                shown(source));
    }

    /** 随机单，每行减多少随意：台币每行整元，每个课税别剩下的正好是行实付之和 */
    @Test
    void everyTaxTypeEndsAtWhatItsLinesWerePaid() {
        var random = new Random(20261223);
        for (int n = 0; n < 3_000; n++) {
            String currency = n % 2 == 0 ? "TWD" : "CNY";
            long unit = n % 2 == 0 ? 100 : 1;
            var rows = new ArrayList<OrdItem>();
            var expected = new HashMap<String, Long>();
            long deducted = 0;
            for (String taxClass : List.of("STANDARD", "EXEMPT", "ZERO_RATED", "STANDARD")) {
                long amount = unit * random.nextInt(300);
                long paid = unit * random.nextLong(amount / unit + 1);
                deducted += amount - paid;
                rows.add(paid(goods(taxClass, amount), paid));
                expected.merge(switch (taxClass) {
                    case "STANDARD" -> Line.TAXABLE;
                    case "EXEMPT" -> Line.EXEMPT;
                    default -> Line.ZERO;
                }, paid, Long::sum);
            }
            long points = unit * random.nextLong(deducted / unit + 1);
            var source = sale(currency, deducted - points, points, rows.toArray(OrdItem[]::new));
            assertEquals(expected, netByType(source), shown(source).toString());
            assertTrue(source.lines().stream().allMatch(l -> l.amountMinor() % unit == 0), shown(source).toString());
        }
    }

    /** 没有行实付的旧单、行实付与优惠对不上的单：退回按金额比例 */
    @Test
    void withoutUsableLineSharesTheDiscountIsSplitByAmount() {
        var expected = List.of("品項1|9000|TAXABLE", "品項2|2500|EXEMPT", "折扣|-800|TAXABLE", "折扣|-200|EXEMPT");
        assertEquals(expected, shown(sale("TWD", 1_000, 0, paid(goods("STANDARD", 9_000), 0),
                paid(goods("EXEMPT", 2_500), 0))));
        assertEquals(expected, shown(sale("TWD", 1_000, 0, paid(goods("STANDARD", 9_000), 8_000),
                paid(goods("EXEMPT", 2_500), 2_400))));
        assertEquals(expected, shown(sale("TWD", 1_000, 0, paid(goods("STANDARD", 9_000), 7_900),
                paid(goods("EXEMPT", 2_500), 2_600))), "有一个课税别的实付比金额还多");
    }

    private static Map<String, Long> netByType(InvoiceSource source) {
        var out = new HashMap<String, Long>();
        source.lines().forEach(l -> out.merge(l.taxType(), l.amountMinor(), Long::sum));
        return out;
    }

    private static long sumOf(InvoiceSource source, String name) {
        return source.lines().stream().filter(l -> name.equals(l.name())).mapToLong(Line::amountMinor).sum();
    }

    private static OrdItem paid(OrdItem item, long paidShareMinor) {
        item.setPaidShareMinor(paidShareMinor);
        return item;
    }

    /** 门店零售单，没有运费与称重 */
    private InvoiceSource sale(String currency, long discount, long points, OrdItem... rows) {
        order.setCurrency(currency);
        long id = 0;
        for (var row : rows) {
            row.setId(++id);
            row.setInvoiceName("品項" + id);
        }
        sub.setFreightAmount(0L);
        sub.setWeighAdjustMinor(0L);
        sub.setDiscountAmount(discount);
        sub.setPointsDeductMinor(points);
        sub.setPayAmount(Arrays.stream(rows).mapToLong(OrdItem::getAmount).sum() - discount - points);
        when(items.selectList(any())).thenReturn(List.of(rows));
        return port.load(SCOPE, "SUB_ORDER", "SUB1");
    }

    private static OrdItem goods(String taxClass, long amount) {
        var i = item(0L, null, amount);
        i.setLineKind("CUSTOM");
        i.setTaxClass(taxClass);
        return i;
    }

    private static List<String> shown(InvoiceSource source) {
        return source.lines().stream().map(l -> l.name() + "|" + l.amountMinor() + "|" + l.taxType()).toList();
    }

    /** AC9：缺品名 / 课税别回 26002，data.missing 与订单准备度同形 */
    @Test
    void storeOrderWithPendingFieldsReportsWhatIsMissing() {
        when(items.selectList(any())).thenReturn(List.of(frozen(item(11L, "x", 20_000L), "牛肉麵", "STANDARD"),
                frozen(item(12L, null, 10_000L), null, null)));
        var e = assertThrows(BizDetailedException.class, () -> port.load(SCOPE, "SUB_ORDER", "SUB1"));
        assertEquals(ErrorCode.INVOICE_SOURCE_NOT_READY, e.errorCode());
        assertEquals(List.of(Map.of("lineNo", 2, "fields", List.of("name", "taxType"))), e.details().get("missing"));
    }

    private static OrdItem frozen(OrdItem item, String invoiceName, String taxClass) {
        item.setLineKind(item.getId() == 11L ? "SKU" : "CUSTOM");
        item.setInvoiceName(invoiceName);
        item.setTaxClass(taxClass);
        return item;
    }

    @Test
    void unpaidOrPartlyRefundedOrdersAreNotInvoiced() {
        sub.setRefundedMinor(1_000L);
        notReady();
        sub.setRefundedMinor(0L);
        sub.setStatus(OrdSubOrder.WAIT_PAY);
        notReady();
    }

    private void notReady() {
        var e = assertThrows(BizException.class, () -> port.load(SCOPE, "SUB_ORDER", "SUB1"));
        assertEquals(ErrorCode.INVOICE_SOURCE_NOT_READY, e.errorCode());
    }

    private static OrdItem item(long id, String title, long amount) {
        var i = new OrdItem();
        i.setId(id);
        i.setTitle(title);
        i.setQty(1);
        i.setPrice(amount);
        i.setAmount(amount);
        return i;
    }

    private static OrdIndustryOrderSource binding() {
        var b = new OrdIndustryOrderSource();
        b.setSourceSystem("FOOD");
        b.setQuoteNo("Q1");
        b.setAllocationsJson("{\"allocations\":[{\"sourceLineNo\":\"L1\",\"orderItemId\":11},"
                + "{\"sourceLineNo\":\"L2\",\"orderItemId\":12}],\"evidence\":[]}");
        return b;
    }

    private static OrdPriceQuoteLine quote(String sourceLineNo, String taxClass) {
        var q = new OrdPriceQuoteLine();
        q.setSourceLineNo(sourceLineNo);
        q.setTaxClass(taxClass);
        return q;
    }
}
