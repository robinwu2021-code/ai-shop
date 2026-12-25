package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.BenefitSelection;
import ai.neargo.shop.common.pricing.MoneyMinor;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.PricingEngine;
import ai.neargo.shop.common.pricing.PricingFeeTaxEngine;
import ai.neargo.shop.common.pricing.PricingFeeTaxEngine.Result;
import ai.neargo.shop.common.pricing.PricingFormula;
import ai.neargo.shop.common.pricing.PricingPortion;
import ai.neargo.shop.common.pricing.PricingResult;
import ai.neargo.shop.common.pricing.PricingRuleFacts;
import ai.neargo.shop.common.pricing.PricingRuleFacts.AccessContext;
import ai.neargo.shop.common.pricing.PricingRuleFacts.PricingRole;
import ai.neargo.shop.common.pricing.PricingRuleFacts.ScopeStatus;
import ai.neargo.shop.common.pricing.PricingRuleFacts.UnitPolicy;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.common.pricing.TaxEngine;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.MemberPrice;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort.Policy;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort.SkuRef;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Discount;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.LineVO;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.Manual;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.QuoteVO;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.Selection;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.TotalsVO;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Credentials;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.trade.assembler.PricingQuoteAssembler;
import ai.neargo.shop.trade.dto.PricingPreparation.Prepared;
import ai.neargo.shop.trade.dto.PricingQuoteCommands;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Allocation;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Amounts;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Benefits;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Context;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Funder;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Funding;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Intent;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Line;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.LineKind;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Phase;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.SaveReq;
import ai.neargo.shop.trade.policy.QuoteConfirmationDigest;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.CounterQuoteService.DiscountView;
import ai.neargo.shop.trade.service.PriceQuoteService;
import ai.neargo.shop.trade.service.PricingCheckoutService;
import ai.neargo.shop.trade.service.PricingManualAdjustmentService;
import ai.neargo.shop.trade.service.PricingPreparationService;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.impl.StoreOrderBenefitPricing.Buyer;
import ai.neargo.shop.trade.service.impl.StoreOrderBenefitPricing.Choice;
import ai.neargo.shop.trade.service.impl.StoreOrderBenefitPricing.Priced;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 先付单的报价。活动、券、整单折扣与整桌结帐同一套算法（{@link StoreOrderBenefitPricing}）；点数与储值是付款方式，不在这里收。
 */
@Service
public class PricingCheckoutServiceImpl implements PricingCheckoutService {
    private final PricingPreparationService preparations;
    private final PriceQuoteService quotes;
    private final PricingQuoteAssembler assembler;
    private final GoodsQueryPort goods;
    private final StoreOrderBenefitPricing pricing;
    private final PosSaleMemberPort members;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder().build();

    @Autowired(required = false)
    private ObjectProvider<PricingManualAdjustmentService> manualAdjustments;

    @Autowired
    public PricingCheckoutServiceImpl(
            PricingPreparationService preparations,
            PriceQuoteService quotes,
            PricingQuoteAssembler assembler,
            GoodsQueryPort goods,
            OrderBenefitPort benefits,
            PosSaleMemberPort members,
            CashSteps cashSteps) {
        this(preparations, quotes, assembler, goods, benefits, members, cashSteps, Clock.systemUTC());
    }

    public PricingCheckoutServiceImpl(
            PricingPreparationService preparations,
            PriceQuoteService quotes,
            PricingQuoteAssembler assembler,
            GoodsQueryPort goods,
            OrderBenefitPort benefits,
            PosSaleMemberPort members,
            CashSteps cashSteps,
            Clock clock) {
        this.preparations = preparations;
        this.quotes = quotes;
        this.assembler = assembler;
        this.goods = goods;
        this.pricing = new StoreOrderBenefitPricing(benefits, cashSteps);
        this.members = members;
        this.clock = clock;
    }

    @Override
    public boolean configured(Scope scope, String sourceSystem) {
        return preparations.configured(scope, sourceSystem);
    }

    @Override
    public QuoteVO quoteStaff(
            Scope scope, String actor, PricingSourceRef source, Selection selection, String key) {
        supported(selection);
        var prepared = preparations.staff(scope, source);
        return save(
                prepared,
                actor,
                asked(selection, memberUser(scope, selection)),
                key,
                () -> preparations.confirmStaff(scope, source, prepared.preparationHash()));
    }

    @Override
    public QuoteVO quoteCustomer(
            PricingSourceRef source, Credentials credentials, Selection selection, String key) {
        supported(selection);
        // 整单折扣只有店员能给；顾客是谁看凭据，不看请求
        if (selection.manual() != null || selection.memberNo() != null) throw BizException.of(ErrorCode.BAD_REQUEST);
        var prepared = preparations.customer(source, credentials);
        String actor = customer(prepared, credentials);
        return save(
                prepared,
                actor,
                asked(selection, credentials.buyerNo()),
                key,
                () ->
                        preparations.confirmCustomer(
                                source, credentials, prepared.preparationHash()));
    }

    @Override
    public QuoteVO getStaff(Scope scope, String actor, PricingSourceRef source, String quoteNo) {
        outsideTransaction();
        return read(preparations.staff(scope, source), actor, quoteNo);
    }

    @Override
    public QuoteVO getCustomer(PricingSourceRef source, Credentials credentials, String quoteNo) {
        outsideTransaction();
        var prepared = preparations.customer(source, credentials);
        return read(prepared, customer(prepared, credentials), quoteNo);
    }

    @Override
    public QuoteVO revalidateStaff(
            Scope scope, String actor, PricingSourceRef source, String quoteNo, String digest) {
        outsideTransaction();
        hash(digest);
        return revalidateStaff(preparations.staff(scope, source), actor, quoteNo, digest);
    }

    @Override
    public QuoteVO revalidateStaff(Prepared prepared, String actor, String quoteNo, String digest) {
        outsideTransaction();
        hash(digest);
        var scope = prepared.source().scope();
        return reread(prepared, actor, quoteNo, digest,
                asked -> asked(asked.selection(), memberUser(scope, asked.selection())));
    }

    @Override
    public QuoteVO revalidateCustomer(
            PricingSourceRef source, Credentials credentials, String quoteNo, String digest) {
        outsideTransaction();
        hash(digest);
        return revalidateCustomer(preparations.customer(source, credentials), credentials, quoteNo, digest);
    }

    @Override
    public QuoteVO revalidateCustomer(Prepared prepared, Credentials credentials, String quoteNo, String digest) {
        outsideTransaction();
        hash(digest);
        return reread(prepared, customer(prepared, credentials), quoteNo, digest,
                asked -> asked(asked.selection(), credentials.buyerNo()));
    }

    private QuoteVO save(Prepared prepared, String actor, Asked asked, String key, Supplier<Prepared> confirm) {
        var context = context(prepared, actor);
        var command = calculate(prepared, actor, asked);
        var stored = quotes.save(context, command, key);
        // Source and owner calls deliberately stay outside the quote store's short database
        // transaction.
        confirm.get();
        stored = quotes.get(context, stored.quoteNo());
        var result = view(stored);
        verify(prepared, context, stored, result.confirmationDigest(), saved -> asked);
        return result;
    }

    private QuoteVO read(Prepared prepared, String actor, String no) {
        return view(sourced(prepared, context(prepared, actor), no));
    }

    /** @param current 报价里选的优惠，换成按现在这位顾客算 */
    private QuoteVO reread(Prepared prepared, String actor, String no, String digest, UnaryOperator<Asked> current) {
        var context = context(prepared, actor);
        var stored = sourced(prepared, context, no);
        verify(prepared, context, stored, digest, current);
        return view(stored);
    }

    private PricingQuoteCommands.QuoteVO sourced(Prepared prepared, Context context, String no) {
        var stored = quotes.get(context, no);
        var facts = json.readTree(stored.factsSnapshot());
        // Source authority has already re-authorized the caller. A quote number never grants source
        // access.
        if (!assembler
                .canonical(prepared.source().source())
                .equals(assembler.canonical(facts.path("source")))) throw conflict();
        return stored;
    }

    private void verify(
            Prepared prepared,
            Context context,
            PricingQuoteCommands.QuoteVO stored,
            String digest,
            UnaryOperator<Asked> asked) {
        if (!"READY".equals(stored.status())
                || !clock.instant().isBefore(Instant.parse(stored.expiresAt()))
                || !digest(stored).equals(digest)) throw conflict();
        var manual = manualAdjustments == null ? null : manualAdjustments.getIfUnique();
        if (manual != null && manual.handles(stored)) {
            manual.verify(prepared, context, stored);
            return;
        }
        var facts = json.readTree(stored.factsSnapshot());
        if (!prepared.preparationHash().equals(facts.path("orchestrationHash").asText()))
            throw conflict();
        var benefits = benefits(json.readTree(stored.resultSnapshot()));
        var current =
                assembler.prepare(
                        context,
                        recalculate(prepared, context.actorNo(), benefits == null ? null
                                : asked.apply(new Asked(benefits.selection(), benefits.userNo()))),
                        prepared.rules().config().canonicalJson());
        if (!stored.factsHash().equals(current.factsHash())
                || !stored.requestHash().equals(current.requestHash())
                || !stored.economicsHash().equals(current.economicsHash())) throw conflict();
    }

    /** 报价之后点名的活动停了、名额没了：价已经不是那个价，要重新报。券用不上仍回它自己的错误码 */
    private SaveReq recalculate(Prepared prepared, String actor, Asked asked) {
        try {
            return calculate(prepared, actor, asked);
        } catch (BizException refused) {
            throw refused.errorCode() == ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE ? conflict() : refused;
        }
    }

    /** @param asked 没选优惠、也没带会员号为空 */
    private SaveReq calculate(Prepared prepared, String actor, Asked asked) {
        if (!clock.instant().isBefore(prepared.expiresAt())) throw conflict();
        var source = prepared.source();
        var policies = new HashMap<SkuRef, Policy>();
        prepared.goodsPolicies()
                .policies()
                .forEach(p -> policies.put(new SkuRef(p.goodsNo(), p.skuNo()), p));
        var eligibility =
                source.prices().units().stream()
                        .map(
                                unit -> {
                                    var policy =
                                            policies.get(new SkuRef(unit.goodsNo(), unit.skuNo()));
                                    if (policy == null) throw unsupported();
                                    // Source owner has already excluded included-only bundle
                                    // components and supplied exact charged units.
                                    return new UnitPolicy(
                                            PricingPortion.from(unit),
                                            policy.promotionEligible(),
                                            ScopeStatus.OPEN,
                                            null,
                                            PricingRole.NONE);
                                })
                        .toList();
        var access =
                new AccessContext(
                        actor,
                        source.scope().storeNo(),
                        Objects.requireNonNullElse(
                                source.source().scopeNo(), source.source().sourceNo()),
                        "SOURCE_BASE",
                        clock.instant());
        var facts =
                new PricingRuleFacts(source.prices(), access, eligibility, List.of(), List.of());
        var business =
                new PricingEngine()
                        .calculate(
                                new PricingFormula.Input(
                                        facts, prepared.rules().config(), List.of(), List.of()));
        if (business.status() != PricingResult.Status.CALCULATED) throw unsupported();
        var reduced = asked == null || !asked.concession() ? null : reduce(prepared, asked);
        // 税按每行折后的金额算，发票也是按它开
        var charged = reduced == null ? source.prices().units() : reduced.units();
        var bases = new HashMap<String, Long>();
        if (reduced == null) source.invoiceBases().forEach(b -> bases.put(b.invoiceLineRef(), b.amount().minor()));
        else charged.forEach(u -> bases.merge(u.taxInvoiceLineRef(), u.baseAmount().minor(), Math::addExact));
        var taxLines =
                charged.stream()
                        .map(
                                unit ->
                                        new TaxEngine.Line(
                                                unit,
                                                policies.get(
                                                                new SkuRef(
                                                                        unit.goodsNo(),
                                                                        unit.skuNo()))
                                                        .taxClass(),
                                                prepared.tax().priceTaxMode(),
                                                new MoneyMinor(
                                                        source.prices().currency(),
                                                        bases.get(unit.taxInvoiceLineRef()))))
                        .toList();
        final Result feeTax;
        try {
            feeTax =
                    new PricingFeeTaxEngine()
                            .calculate(
                                    taxLines,
                                    prepared.feePlan(),
                                    prepared.tax(),
                                    source.prices().sourceSnapshotHash(),
                                    source.source().sourceVersion());
        } catch (IllegalArgumentException invalid) {
            throw unsupported();
        }
        var taxByPortion = feeTax.taxes();
        var kinds = new HashMap<PricingPortion, LineKind>();
        source.composition()
                .forEach(
                        c ->
                                kinds.put(
                                        PricingPortion.from(c.unit()),
                                        switch (c.kind()) {
                                            case MAIN -> LineKind.GOODS;
                                            case ADDON -> LineKind.ADDON;
                                            case BUNDLE_INCLUDED, BUNDLE_ADD, BUNDLE_DIFFERENCE ->
                                                    LineKind.BUNDLE_COMPONENT;
                                        }));
        var lines = new ArrayList<Line>();
        for (int i = 0; i < business.lines().size(); i++) {
            var calculated = business.lines().get(i);
            var unit = calculated.source();
            var portion = PricingPortion.from(unit);
            long fee = feeTax.fees().getOrDefault(portion, 0L);
            long amount = Math.addExact(charged.get(i).baseAmount().minor(), fee);
            long tax = taxByPortion.get(portion);
            long net =
                    prepared.tax().priceTaxMode() == PriceTaxMode.EXCLUSIVE ? amount : amount - tax;
            long gross = Math.addExact(net, tax);
            var amounts =
                    new Amounts(
                            unit.baseAmount().minor(),
                            0,
                            reduced == null ? 0 : reduced.activity()[i],
                            reduced == null ? 0 : reduced.coupon()[i],
                            reduced == null ? 0 : reduced.manual()[i],
                            0,
                            0,
                            fee,
                            net,
                            tax,
                            gross,
                            0);
            lines.add(
                    new Line(
                            unit,
                            kinds.get(portion) == LineKind.GOODS ? null : unit.sourceLineNo(),
                            kinds.get(portion),
                            policies.get(new SkuRef(unit.goodsNo(), unit.skuNo())).taxClass(),
                            amounts,
                            bases.get(unit.taxInvoiceLineRef()),
                            eligibility.get(i)));
        }
        int lifetime =
                (int)
                        Math.min(
                                120,
                                Duration.between(clock.instant(), prepared.expiresAt())
                                        .getSeconds());
        if (lifetime < 1) throw conflict();
        return new SaveReq(
                source.source(),
                prepared.rules().industry(),
                source.channel(),
                Phase.LIVE,
                prepared.rules().revisionNo(),
                prepared.rules().templateRevisionNo(),
                prepared.rules().engineSpecVersion(),
                source.prices(),
                prepared.tax(),
                new Intent(
                        new BenefitSelection(BenefitSelection.Mode.EXPLICIT, List.of(), List.of()),
                        new Funding(0, 0, 0, null)),
                lines,
                reduced == null ? List.of() : allocations(prepared, reduced),
                lifetime,
                prepared.preparationHash(),
                prepared.feePlan(),
                asked == null ? null : reduced == null
                        ? new Benefits(asked.selection(), asked.userNo(), null, null, null)
                        : new Benefits(asked.selection(), asked.userNo(), reduced.discounts(), reduced.itemLines(),
                                reduced.memberPrice()));
    }

    // ------------------------------------------------------------------ 优惠（零售-先付单用活动券与整单折扣）

    /** 选了什么优惠、按谁算 */
    private record Asked(Selection selection, String userNo) {
        private Choice choice() {
            var activities = selection.activities();
            return StoreOrderBenefitPricing.choice(activities == null ? null : activities.mode(),
                    activities == null ? null : activities.activityNos(),
                    selection.couponNos().isEmpty() ? null : selection.couponNos().getFirst());
        }

        /** 只带会员号、或明说不用活动的，价钱与没选一样 */
        private boolean concession() {
            var choice = choice();
            return choice.couponNo() != null || selection.manual() != null
                    || !CounterQuoteService.ACTIVITY_NONE.equals(choice.activityMode());
        }
    }

    /**
     * @param units      每行折后的金额，次序同来源
     * @param activity   每行减在活动与会员价上的
     */
    private record Reduced(List<PricingUnit> units, long[] activity, long[] coupon, long[] manual,
            List<Discount> discounts, Map<String, List<Integer>> itemLines, MemberPrice memberPrice) {}

    private static Asked asked(Selection selection, String userNo) {
        return Selection.none().equals(selection) ? null : new Asked(selection, userNo);
    }

    /** 先付单按哪位会员报价，就要由他本人的账号下单，所以没有账号的会员选不了，说清楚原因 */
    private String memberUser(Scope scope, Selection selection) {
        if (selection.memberNo() == null) return null;
        String user = DataScopeContext.executeWithoutScope(() -> members.userOf(
                scope.tenantNo(), scope.entityNo(), scope.storeNo(), selection.memberNo()));
        if (user == null) throw BizException.of(ErrorCode.MEMBER_ACCOUNT_REQUIRED);
        return user;
    }

    private Reduced reduce(Prepared prepared, Asked asked) {
        var source = prepared.source();
        var scope = source.scope();
        var units = source.prices().units();
        String currency = source.prices().currency();
        long fee = prepared.feePlan() == null ? 0 : prepared.feePlan().fees().stream()
                .flatMap(f -> f.entries().stream()).mapToLong(e -> e.amountMinor()).reduce(0, Math::addExact);
        var choice = asked.choice();
        var priced = DataScopeContext.executeWithoutScope(() -> pricing.price(
                new StoreOrderService.Scope(scope.entityNo(), scope.storeNo(), null, false, false),
                new Buyer(null, asked.userNo()), currency, PrepaidBenefits.cart(units, categories(scope, units)), choice,
                (base, step) -> manual(asked.selection().manual(), base, step)));
        long due = Math.addExact(priced.receivableMinor(), fee);
        // 整单免费走赠菜，不走折扣：至少收 1 元，与整桌结帐同一个下限
        long least = asked.selection().manual() == null ? 1
                : (long) Math.pow(10, Currency.getInstance(currency).getDefaultFractionDigits());
        if (due < least && !priced.discounts().isEmpty())
            throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
        return reduced(units, currency, priced);
    }

    private Map<String, String> categories(Scope scope, List<PricingUnit> units) {
        var skus = goods.snapshot(units.stream().map(PricingUnit::skuNo).distinct().toList(),
                Map.of(scope.entityNo(), scope.storeNo()));
        var out = new HashMap<String, String>();
        skus.forEach((no, sku) -> out.put(no, sku.categoryNo()));
        return out;
    }

    /** 只减菜，不减服务费：比菜钱还多、取整后一分没减，都拒绝 */
    private static List<DiscountView> manual(Manual manual, long base, long step) {
        if (manual == null) return List.of();
        var off = StoreOrderBenefitPricing.reprice(manual.kind(), manual.amountMinor(), manual.payableRateBp(),
                manual.reason(), base, step);
        if (off.amountMinor() > base || CashStepPolicy.floor(off.amountMinor(), step) == 0)
            throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
        return List.of(off);
    }

    /** 每行减的拆成活动、券、人工三份。券与人工一起出现只有「取整」那一点零头，从前面的行依次扣出来 */
    private static Reduced reduced(List<PricingUnit> units, String currency, Priced priced) {
        long[] activity = new long[units.size()];
        long[] coupon = new long[units.size()];
        long[] manual = new long[units.size()];
        var charged = new ArrayList<PricingUnit>();
        long manualLeft = priced.manualMinor();
        for (int i = 0; i < units.size(); i++) {
            var unit = units.get(i);
            long payable = priced.payable()[i];
            activity[i] = priced.activityLines()[i];
            long rest = unit.baseAmount().minor() - activity[i] - payable;
            manual[i] = Math.min(rest, manualLeft);
            manualLeft -= manual[i];
            coupon[i] = rest - manual[i];
            charged.add(new PricingUnit(unit.sourceLineNo(), unit.componentRef(), unit.goodsNo(), unit.skuNo(),
                    unit.priceRevision(), unit.taxInvoiceLineRef(), unit.quantityStart(), unit.quantityEnd(),
                    unit.unitPrice(), new MoneyMinor(currency, payable)));
        }
        return new Reduced(charged, activity, coupon, manual, priced.discounts().stream()
                .map(d -> new Discount(d.kind(), d.refNo(), d.name(), d.amountMinor())).toList(), priced.itemLines(),
                priced.memberPrice());
    }

    /** 报价时先按活动、券、人工三项记；建单占用之后再补上是哪一个活动、哪一张券 */
    private static List<Allocation> allocations(Prepared prepared, Reduced reduced) {
        var out = new ArrayList<Allocation>();
        var units = prepared.source().prices().units();
        for (int i = 0; i < units.size(); i++) {
            long basis = units.get(i).baseAmount().minor();
            long[] off = {reduced.activity()[i], reduced.coupon()[i], reduced.manual()[i]};
            for (int k = 0; k < off.length; k++) {
                if (off[k] == 0) continue;
                String kind = CONCESSIONS.get(k).name();
                out.add(new Allocation(PricingPortion.from(units.get(i)), CONCESSIONS.get(k), k, kind, "MERCHANT", kind,
                        kind, kind, "1", basis, off[k], null, CounterQuoteService.ENGINE,
                        List.of(new Funder("MERCHANT", off[k]))));
                basis -= off[k];
            }
        }
        return out;
    }

    private static final List<PricingQuoteCommands.Kind> CONCESSIONS = List.of(
            PricingQuoteCommands.Kind.ACTIVITY_DISCOUNT, PricingQuoteCommands.Kind.COUPON_DISCOUNT,
            PricingQuoteCommands.Kind.MANUAL_DISCOUNT);

    private Benefits benefits(JsonNode result) {
        return result.has("benefits") ? json.treeToValue(result.get("benefits"), Benefits.class) : null;
    }

    private Context context(Prepared prepared, String actor) {
        var scope = prepared.source().scope();
        var context =
                new Context(
                        scope.tenantNo(),
                        scope.entityNo(),
                        scope.storeNo(),
                        prepared.source().subjectNo(),
                        actor);
        try {
            assembler.context(context);
        } catch (IllegalArgumentException | NullPointerException invalid) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return context;
    }

    private String customer(Prepared prepared, Credentials credentials) {
        if (prepared.source().subjectNo() == null) throw unsupported();
        return credentials.buyerNo() == null
                ? prepared.source().subjectNo()
                : credentials.buyerNo();
    }

    private QuoteVO view(PricingQuoteCommands.QuoteVO stored) {
        var facts = json.readTree(stored.factsSnapshot()).path("facts");
        var result = json.readTree(stored.resultSnapshot());
        var lines = new ArrayList<LineVO>();
        for (var line : result.path("lines")) {
            var source = line.path("source");
            var amounts = line.path("amounts");
            lines.add(
                    new LineVO(
                            source.path("sourceLineNo").asText(),
                            nullable(source.path("componentRef")),
                            source.path("taxInvoiceLineRef").asText(),
                            line.path("kind").asText(),
                            source.path("goodsNo").asText(),
                            source.path("skuNo").asText(),
                            source.path("quantityStart").decimalValue(),
                            source.path("quantityEnd").decimalValue(),
                            amounts.path("goodsMinor").asLong(),
                            amounts.path("netMinor").asLong(),
                            amounts.path("taxMinor").asLong(),
                            amounts.path("receivableMinor").asLong(),
                            result.has("feePlan") ? amounts.path("feeMinor").asLong() : null,
                            stored.lineNos().get(PricingQuoteCommands.QuoteVO.lineKey(
                                    source.path("sourceLineNo").asText(), nullable(source.path("componentRef")),
                                    source.path("quantityStart").decimalValue()))));
        }
        var a = result.path("amounts");
        long discounts =
                Math.addExact(
                        Math.addExact(
                                a.path("activityDiscountMinor").asLong(),
                                a.path("couponDiscountMinor").asLong()),
                        Math.addExact(
                                a.path("manualDiscountMinor").asLong(),
                                Math.addExact(
                                        a.path("pointsDiscountMinor").asLong(),
                                        a.path("waiverMinor").asLong())));
        var totals =
                new TotalsVO(
                        a.path("goodsMinor").asLong(),
                        discounts,
                        a.path("netMinor").asLong(),
                        a.path("taxMinor").asLong(),
                        a.path("receivableMinor").asLong(),
                        result.path("remainingDueMinor").asLong(),
                        result.has("feePlan") ? a.path("feeMinor").asLong() : null);
        String status =
                "READY".equals(stored.status())
                                && !clock.instant().isBefore(Instant.parse(stored.expiresAt()))
                        ? "EXPIRED"
                        : stored.status();
        var benefits = benefits(result);
        return new QuoteVO(
                stored.quoteNo(),
                status,
                stored.expiresAt(),
                facts.path("sourceVersion").asLong(),
                facts.path("sourceSnapshotHash").asText(),
                facts.path("currency").asText(),
                lines,
                totals,
                digest(stored),
                benefits == null ? null : benefits.discounts(),
                benefits == null ? null : benefits.selection().manual());
    }

    private static String nullable(JsonNode value) {
        return value.isNull() || value.isMissingNode() ? null : value.asText();
    }

    private static String digest(PricingQuoteCommands.QuoteVO quote) {
        return QuoteConfirmationDigest.of(quote.quoteNo(), quote.economicsHash(), quote.expiresAt());
    }

    private static void supported(Selection selection) {
        outsideTransaction();
        if (selection == null || selection.couponNos().size() > 1
                || !selection.couponNos().isEmpty() && selection.manual() != null)
            throw BizException.of(ErrorCode.BAD_REQUEST);
        if (selection.storedValueAccountNo() != null
                || selection.pointsToUse() != null) throw unsupported();
    }

    private static void hash(String digest) {
        if (digest == null || !digest.matches("[0-9a-f]{64}"))
            throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static void outsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw unsupported();
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }

    private static BizException unsupported() {
        return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }
}
