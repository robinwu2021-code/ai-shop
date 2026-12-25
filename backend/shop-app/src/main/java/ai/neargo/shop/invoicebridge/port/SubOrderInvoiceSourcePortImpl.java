package ai.neargo.shop.invoicebridge.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.ProportionalShares;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import ai.neargo.shop.spi.invoice.InvoiceSourcePort;
import ai.neargo.shop.spi.trade.PricingFeeFacts;
import ai.neargo.shop.spi.trade.PricingFeeRulePort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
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
import ai.neargo.shop.trade.order.refund.policy.LineShares;
import ai.neargo.shop.trade.policy.InvoiceReadinessPolicy;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 已付核心子单 → 发票来源（来源类型 {@code SUB_ORDER}）。零售、餐饮、美业共用这一个实现：
 * 三个行业结账最终都落成 {@code ord_sub_order} + {@code ord_item}，行业码取自 {@code ord_industry_order_source}。
 *
 * <p><b>金额组成</b>：商品明细 + 运费 + 服务费等费用 − 优惠 − 积分折抵 ± 称重调整 − 已退 = 净收，每一项一行（折扣类为负数）。
 * 对不上、整单退完、退款还在途时回 {@code INVOICE_SOURCE_NOT_READY}，不开一张与收款对不上的票。
 *
 * <p><b>品名与课税别</b>：订单行带开票资料（门店零售单，V692 {@code invoice_name / tax_class}）时以它为准，
 * 缺任何一项回 {@code INVOICE_SOURCE_NOT_READY} 且 {@code data.missing} 列出缺哪几行哪几项（与订单准备度同一口径，
 * {@link InvoiceReadinessPolicy}）。没有这两列的旧订单保持原规则：取行业单冻结的报价行税类
 * （{@code allocations_json} 把订单行连到报价源行），没有行业绑定的普通零售单按应税。
 * STANDARD → 应税、ZERO_RATED → 零税率、EXEMPT → 免税。
 *
 * <p><b>混合税别</b>时优惠与积分折抵按行实付归：减在哪一行，就算哪一行的税别（用户 2026-12-23 定，
 * TDD-试算与报价统一 Q13）。没有行实付的旧单、行实付与优惠对不上的单，和称重调整，按各税别的明细金额比例
 * （最大余数法，与 {@link LineShares} 同一算法）分。每个税别各出一行（TDD-统一订单与开票资料 AC10）。
 * 开票前已退的钱同样各税别一行：退在哪一行就算哪一行的税别，只填金额退的按各税别剩下的比例（发票-部分退款后开票方案 §2.3）。
 * 每一份落在币种的步长上（{@link CashSteps}）：台湾的发票只收整元的明细（TDD-试算与报价统一 §6.6）。
 *
 * <p>主体与门店已由发票域按登录上下文收窄后传入，这里显式按它们查，所以绕开数据域拦截器（同一事实不判两次）。
 */
@Component
public class SubOrderInvoiceSourcePortImpl implements InvoiceSourcePort {

    static final String SOURCE_TYPE = "SUB_ORDER";
    private static final Set<String> PAID =
            Set.of(OrdSubOrder.WAIT_FULFILL, OrdSubOrder.FULFILLING, OrdSubOrder.COMPLETED);

    private final SubOrderMapper subOrders;
    private final OrderMapper orders;
    private final OrderItemMapper items;
    private final IndustryOrderSourceMapper industrySources;
    private final PriceQuoteLineMapper quoteLines;
    private final PricingFeeRulePort fees;
    private final ObjectMapper json;
    private final CashSteps cashSteps;

    public SubOrderInvoiceSourcePortImpl(SubOrderMapper subOrders, OrderMapper orders, OrderItemMapper items,
            IndustryOrderSourceMapper industrySources, PriceQuoteLineMapper quoteLines, PricingFeeRulePort fees,
            ObjectMapper json, CashSteps cashSteps) {
        this.subOrders = subOrders;
        this.orders = orders;
        this.items = items;
        this.industrySources = industrySources;
        this.quoteLines = quoteLines;
        this.fees = fees;
        this.json = json;
        this.cashSteps = cashSteps;
    }

    @Override
    public Set<String> sourceTypes() {
        return Set.of(SOURCE_TYPE);
    }

    @Override
    public InvoiceSource load(Scope scope, String sourceType, String subOrderNo) {
        return DataScopeContext.executeWithoutScope(() -> read(scope, subOrderNo));
    }

    private InvoiceSource read(Scope scope, String subOrderNo) {
        var query = new QueryWrapper<OrdSubOrder>().eq("tenant_no", scope.tenantNo())
                .eq("entity_no", scope.entityNo()).eq("store_no", scope.storeNo()).eq("store_order_no", subOrderNo);
        var sub = subOrders.selectOne(query);
        if (sub != null && "STORE_SALE".equals(sub.getAdmissionKind())) {
            // Read the current state under the same row lock used by cash refund.
            sub = subOrders.selectOne(query.last("FOR UPDATE"));
        }
        if (sub == null || !PAID.contains(sub.getStatus())) throw notReady();
        // 订单改造 K3：币别、付款时间读门店订单；第 2 波回填前的旧单退回合并支付单
        String currency = sub.getCurrency();
        Long paidAt = sub.getPaidAt();
        if (paidAt == null && sub.getPayGroupNo() != null) {
            var order = orders.selectOne(new QueryWrapper<OrdOrder>().eq("tenant_no", scope.tenantNo())
                    .eq("pay_group_no", sub.getPayGroupNo()));
            if (order != null) {
                currency = order.getCurrency();
                paidAt = order.getPaidAt();
            }
        }
        if (paidAt == null || currency == null) throw notReady();
        final String saleCurrency = currency;
        final long salePaidAt = paidAt;
        var binding = industrySources.selectOne(new QueryWrapper<OrdIndustryOrderSource>()
                .eq("tenant_no", scope.tenantNo()).eq("sub_order_no", subOrderNo).last("LIMIT 1"));
        var rows = items.selectList(new QueryWrapper<OrdItem>().eq("store_order_no", subOrderNo).orderByAsc("id"));
        long step = cashSteps.of(saleCurrency);
        if (InvoiceReadinessPolicy.refundBlocks(sub, rows, step)) throw notReady();
        boolean frozenData = InvoiceReadinessPolicy.carriesInvoiceData(rows);
        if (frozenData) {
            var missing = InvoiceReadinessPolicy.missing(rows);
            if (!missing.isEmpty()) throw new BizDetailedException(ErrorCode.INVOICE_SOURCE_NOT_READY,
                    Map.of("missing", missing.stream().map(InvoiceReadinessPolicy.Missing::asMap).toList()));
        }
        var taxTypes = frozenData ? Map.<Long, String>of() : taxTypesByItem(binding);
        long freight = value(sub.getFreightAmount()), discount = value(sub.getDiscountAmount()),
                points = value(sub.getPointsDeductMinor()), weigh = value(sub.getWeighAdjustMinor());
        long[] amounts = rows.stream().mapToLong(OrdItem::getAmount).toArray();
        long tail = Arrays.stream(amounts).sum() % step;
        boolean wholeLines = weigh == 0 && tail <= discount && Arrays.stream(amounts).anyMatch(a -> a % step != 0)
                && value(sub.getPayAmount()) % step == 0 && freight % step == 0 && points % step == 0;
        if (wholeLines) {
            amounts = wholeAmounts(amounts, step);
            discount -= tail;
        }
        var charged = feeEntries(scope, binding, value(sub.getFeeMinor()));
        var feeByItem = feeByItem(binding, charged);
        var lines = new ArrayList<Line>();
        var weightByType = new LinkedHashMap<String, Long>();
        var deductedByType = new LinkedHashMap<String, Long>();
        var refundedByType = new HashMap<String, Long>();
        for (int i = 0; i < amounts.length; i++) {
            var item = rows.get(i);
            long amount = amounts[i];
            BigDecimal quantity = item.getSaleQuantity() != null ? item.getSaleQuantity()
                    : BigDecimal.valueOf(item.getQty());
            String type = frozenData ? lineType(item.getTaxClass()) : taxTypes.getOrDefault(item.getId(), Line.TAXABLE);
            String name = frozenData ? item.getInvoiceName() : item.getTitle();
            weightByType.merge(type, Math.max(0L, amount), Math::addExact);
            // 行实付里含摊到这一行的费用；费用另有自己的行，这里只看商品减了多少
            var itemFees = feeByItem.getOrDefault(item.getId(), Map.of());
            long goodsPaid = value(item.getPaidShareMinor())
                    - itemFees.values().stream().reduce(0L, Math::addExact);
            deductedByType.merge(type, amount - goodsPaid, Math::addExact);
            addItemRefund(refundedByType, value(item.getRefundedMinor()), type, goodsPaid, itemFees);
            lines.add(new Line(String.valueOf(item.getId()), name, quantity, item.getQuantityUnit(),
                    amount == item.getAmount() ? item.getPrice() : BigDecimal.valueOf(amount)
                            .divide(quantity, 0, RoundingMode.HALF_UP).longValue(), amount, type));
        }
        lines.addAll(feeLines(charged));
        if (freight > 0) lines.add(new Line("FREIGHT", "運費", BigDecimal.ONE, null, freight, freight, Line.TAXABLE));
        boolean byLinePaid = weigh == 0 && deductedByType.values().stream().allMatch(d -> d >= 0)
                && deductedByType.values().stream().reduce(0L, Math::addExact) == discount + points;
        var balance = byLinePaid ? toStep(deductedByType, step) : weightByType;
        boolean drawDown = byLinePaid || step > 1;
        if (discount > 0) addSplit(lines, balance, "DISCOUNT", "折扣", -discount, step, drawDown);
        if (points > 0) addSplit(lines, balance, "POINTS", "點數折抵", -points, step, drawDown);
        if (weigh != 0) addSplit(lines, balance, "WEIGH", "秤重調整", weigh, step, drawDown);
        long refunded = value(sub.getRefundedMinor());
        if (refunded > 0) addRefund(lines, refundedByType, refunded, step);
        String industry = binding == null || "CORE".equals(binding.getSourceSystem()) ? "RETAIL"
                : binding.getSourceSystem();
        return new InvoiceSource(industry, saleCurrency, Instant.ofEpochMilli(salePaidAt),
                value(sub.getPayAmount()) - refunded, lines, blankToNull(sub.getUserNo()));
    }

    @Override
    public List<BuyerSource> sourcesOfBuyerOrder(String tenantNo, String buyerUserNo, String orderNo) {
        return DataScopeContext.executeWithoutScope(() -> subOrders.selectList(new QueryWrapper<OrdSubOrder>()
                        .eq("tenant_no", tenantNo).eq("pay_group_no", orderNo).eq("user_no", buyerUserNo)
                        .notIn("status", OrdSubOrder.CANCELLED, OrdSubOrder.REFUNDED).orderByAsc("id"))
                .stream().filter(s -> s.getEntityNo() != null && s.getStoreNo() != null)
                .map(s -> new BuyerSource(SOURCE_TYPE, s.getStoreOrderNo(), s.getEntityNo(), s.getStoreNo(),
                        PAID.contains(s.getStatus())))
                .toList());
    }

    /**
     * 标价带角分的商品（NT$30.50）在台湾开不出明细：发票只收整元。应收本来就是整元，这里只把每行收成整元，
     * 合计里不足一元的那一点已经在优惠里抹掉了，从折扣行里等额拿走，开票总额仍等于实收。
     */
    private static long[] wholeAmounts(long[] amounts, long step) {
        long[] units = LineShares.allocate(Arrays.stream(amounts).sum() / step, amounts, 1);
        return Arrays.stream(units).map(u -> u * step).toArray();
    }

    private record Fee(PricingFeeFacts.Kind kind, PricingFeeFacts.Entry entry) {}

    /**
     * 应收里的服务费、包装费等，取冻结在报价里的明细。报价里没有费用明细的（渠道单的平台收费）不猜课税别，
     * 仍因明细对不上实付而不开；有明细却与订单上的费用不等的，不开。
     */
    private List<Fee> feeEntries(Scope scope, OrdIndustryOrderSource binding, long fee) {
        if (fee == 0 || binding == null || binding.getQuoteNo() == null) return List.of();
        var plan = fees.ofQuote(new PricingSourceFactsPort.Scope(scope.tenantNo(), scope.entityNo(), scope.storeNo()),
                binding.getQuoteNo());
        if (plan == null) return List.of();
        var out = plan.fees().stream().flatMap(f -> f.entries().stream().map(e -> new Fee(f.source().kind(), e)))
                .toList();
        if (out.stream().mapToLong(f -> f.entry().amountMinor()).sum() != fee) throw notReady();
        return out;
    }

    /** 每种费用、每个课税别一行（TDD-试算与报价统一 §3.5） */
    private static List<Line> feeLines(List<Fee> fees) {
        var amounts = new TreeMap<PricingFeeFacts.Kind, Map<String, Long>>();
        for (var fee : fees) {
            amounts.computeIfAbsent(fee.kind(), k -> new TreeMap<>())
                    .merge(lineType(fee.entry().taxClass().name()), fee.entry().amountMinor(), Math::addExact);
        }
        var lines = new ArrayList<Line>();
        amounts.forEach((kind, byType) -> byType.forEach((type, amount) -> {
            if (amount > 0) lines.add(new Line("FEE:" + kind + ":" + type, feeName(kind), BigDecimal.ONE, null,
                    amount, amount, type));
        }));
        return lines;
    }

    private static String feeName(PricingFeeFacts.Kind kind) {
        return switch (kind) {
            case TEA -> "茶位費";
            case HOTPOT -> "鍋底費";
            case PACKAGING -> "包裝費";
            case SERVICE -> "服務費";
            case MINIMUM -> "最低消費差額";
        };
    }

    /** 订单行 id → 摊到这一行的费用，按费用的课税别分开 */
    private Map<Long, Map<String, Long>> feeByItem(OrdIndustryOrderSource binding, List<Fee> fees) {
        var out = new HashMap<Long, Map<String, Long>>();
        if (fees.isEmpty()) return out;
        var byLine = new HashMap<List<String>, Map<String, Long>>();
        for (var fee : fees) {
            var portion = fee.entry().portion();
            byLine.computeIfAbsent(Arrays.asList(portion.sourceLineNo(), blankToNull(portion.componentRef())),
                    k -> new TreeMap<>())
                    .merge(lineType(fee.entry().taxClass().name()), fee.entry().amountMinor(), Math::addExact);
        }
        for (var a : json.readTree(binding.getAllocationsJson()).path("allocations")) {
            var item = out.computeIfAbsent(a.path("orderItemId").asLong(), k -> new TreeMap<>());
            byLine.getOrDefault(Arrays.asList(a.path("sourceLineNo").asText(),
                    blankToNull(a.path("componentRef").asString(null))), Map.of())
                    .forEach((type, amount) -> item.merge(type, amount, Math::addExact));
        }
        return out;
    }

    /** 订单行 id → 课税别：经行业绑定里的分摊（订单行 ↔ 报价源行）取报价行的冻结税类。 */
    private Map<Long, String> taxTypesByItem(OrdIndustryOrderSource binding) {
        var out = new HashMap<Long, String>();
        if (binding == null || binding.getAllocationsJson() == null || binding.getQuoteNo() == null) return out;
        var classes = new HashMap<String, String>();
        for (var q : quoteLines.selectList(new QueryWrapper<OrdPriceQuoteLine>()
                .eq("quote_no", binding.getQuoteNo()))) {
            String type = switch (q.getTaxClass()) {
                case "STANDARD" -> Line.TAXABLE;
                case "ZERO_RATED" -> Line.ZERO;
                case "EXEMPT" -> Line.EXEMPT;
                default -> throw notReady(); // 不在课税范围 / 税类未知：不能出现在发票上
            };
            var previous = classes.putIfAbsent(q.getSourceLineNo(), type);
            if (previous != null && !previous.equals(type)) throw notReady();
        }
        for (var a : json.readTree(binding.getAllocationsJson()).path("allocations")) {
            String type = classes.get(a.path("sourceLineNo").asText());
            if (type == null) throw notReady();
            out.put(a.path("orderItemId").asLong(), type);
        }
        return out;
    }

    /** 线上单的行实付摊到分，按税别加起来会带角分，收到步长上 */
    private static Map<String, Long> toStep(Map<String, Long> byType, long step) {
        long[] amounts = ProportionalShares.toStep(byType.values().stream().mapToLong(Long::longValue).toArray(), step);
        var out = new LinkedHashMap<String, Long>();
        for (String type : byType.keySet()) out.put(type, amounts[out.size()]);
        return out;
    }

    /**
     * 整单级金额（折扣 / 积分为负，称重调整可正可负）按 {@code balance} 的比例分到各税别，最大余数法：
     * Σ 恰等于原额。只有一个税别时就是一行；分到 0 的税别不出行。
     *
     * @param balance 按行实付归时是各税别一共减了多少（优惠与积分两笔分完，恰好用尽）；按比例时是各税别的明细金额
     * @param drawDown 每分一笔就从 {@code balance} 里减掉，下一笔按剩下的分。有步长的币种（台币整元）余数一次就是一元，
     *     几笔都按原金额分，快扣完的单会有一个税别被扣成负数；比剩下的还多就不开。没有步长又按比例分的，照旧按原金额分到分
     */
    private static void addSplit(List<Line> lines, Map<String, Long> balance, String ref, String name,
            long amount, long step, boolean drawDown) {
        List<String> types = balance.isEmpty() ? List.of(Line.TAXABLE) : new ArrayList<>(balance.keySet());
        if (types.size() == 1) {
            lines.add(new Line(ref, name, BigDecimal.ONE, null, amount, amount, types.getFirst()));
            return;
        }
        long[] weights = types.stream().mapToLong(balance::get).toArray();
        if (drawDown && Math.abs(amount) > Arrays.stream(weights).sum()) throw notReady();
        // 原额本身带的零头不舍不补，留在一份上，由税制按「不是整元不开」处理
        long[] shares = LineShares.allocate(Math.abs(amount), weights, step);
        if (Arrays.stream(shares).sum() != Math.abs(amount)) throw notReady(); // 明细全为 0：分不了
        for (int i = 0; i < types.size(); i++) {
            if (shares[i] == 0) continue;
            long part = amount < 0 ? -shares[i] : shares[i];
            lines.add(new Line(ref + ":" + types.get(i), name, BigDecimal.ONE, null, part, part, types.get(i)));
            if (drawDown) balance.merge(types.get(i), part, Long::sum);
        }
    }

    /** 一行已退的钱记到课税别上：行实付里含摊到的费用，那一份按费用的课税别算 */
    private static void addItemRefund(Map<String, Long> byType, long refunded, String type, long goodsPaid,
            Map<String, Long> fees) {
        var paid = new LinkedHashMap<String, Long>();
        paid.put(type, goodsPaid);
        fees.forEach((feeType, amount) -> paid.merge(feeType, amount, Math::addExact));
        if (paid.size() == 1) {
            byType.merge(type, refunded, Math::addExact);
            return;
        }
        long[] shares = LineShares.allocate(refunded,
                paid.values().stream().mapToLong(Long::longValue).toArray(), 1);
        int i = 0;
        for (String paidType : paid.keySet()) byType.merge(paidType, shares[i++], Math::addExact);
    }

    /**
     * 开票前已经退成的钱，每个课税别一行负数，合计恰等于已退额（发票-部分退款后开票方案 §2.3）。先减各行自己退掉的；
     * 行上对不到的（只填金额退、退运费）按各课税别剩下的金额比例减。任何课税别都不会减成负数，减不下就不开。
     *
     * @param byItem 各课税别的行一共退了多少，可以带零头
     */
    private static void addRefund(List<Line> lines, Map<String, Long> byItem, long refunded, long step) {
        var net = new LinkedHashMap<String, Long>();
        for (var line : lines) net.merge(line.taxType(), line.amountMinor(), Math::addExact);
        var types = new ArrayList<>(net.keySet());
        long[] left = net.values().stream().mapToLong(Long::longValue).toArray();
        long[] known = types.stream().mapToLong(t -> byItem.getOrDefault(t, 0L)).toArray();
        long[] back = LineShares.allocate(Arrays.stream(known).sum() / step, known, 1);
        long rest = refunded;
        for (int i = 0; i < back.length; i++) {
            back[i] = Math.min(back[i] * step, Math.max(0, left[i]));
            left[i] -= back[i];
            rest -= back[i];
        }
        if (rest > Arrays.stream(left).filter(l -> l > 0).sum()) throw notReady();
        long[] more = LineShares.allocate(rest, left, step);
        for (int i = 0; i < back.length; i++) {
            long amount = -(back[i] + more[i]);
            if (amount == 0) continue;
            lines.add(new Line(types.size() == 1 ? Line.REFUND : Line.REFUND + ":" + types.get(i), "退款",
                    BigDecimal.ONE, null, amount, amount, types.get(i)));
        }
    }

    /** 订单行冻结的课税别 → 发票明细税别；准备度已保证三者之一 */
    private static String lineType(String taxClass) {
        return switch (taxClass) {
            case "STANDARD" -> Line.TAXABLE;
            case "ZERO_RATED" -> Line.ZERO;
            case "EXEMPT" -> Line.EXEMPT;
            default -> throw notReady();
        };
    }

    private static long value(Long v) {
        return v == null ? 0 : v;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static BizException notReady() {
        return BizException.of(ErrorCode.INVOICE_SOURCE_NOT_READY);
    }
}
