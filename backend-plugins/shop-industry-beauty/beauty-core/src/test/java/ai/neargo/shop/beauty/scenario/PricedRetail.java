package ai.neargo.shop.beauty.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.spi.trade.PricingSourceRef;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * 受控的零售试算、行业建单与记履约。照零售现有实现的规则（{@code PricingCheckoutServiceImpl}、{@code IndustryOrderServiceImpl}、
 * {@code IndustryFulfillmentServiceImpl}）：每次都回读来源并比哈希；报价归提出人、两分钟过期；同键重放先比指纹；一个来源版本
 * 只建一张单；履约按累计数、按子单版本核对，退掉的不能再记。
 */
final class PricedRetail implements PricingCheckoutPort, IndustryOrderPort, IndustryFulfillmentPort {
    /** 一张行业先付单。 */
    static final class Order {
        String payGroupNo;
        String storeOrderNo;
        Command command;
        String key;
        long payable;
        long version = 1;
        boolean completed;
        final Map<String, Item> items = new LinkedHashMap<>();
    }

    static final class Item {
        long id;
        BigDecimal qty;
        BigDecimal fulfilled = BigDecimal.ZERO;
        BigDecimal refunded = BigDecimal.ZERO;
    }

    private record Quote(QuoteVO view, String actor, PricingSourceRef source, String hash) {}

    boolean enabled;
    /** 每张试算单让价多少：代表零售按会员、活动、改价算出来的差额。 */
    long concession;
    RuntimeException configuredFailure;
    RuntimeException quoteFailure;
    RuntimeException placeFailure;
    RuntimeException fulfillFailure;
    /** 接下来这么多张试算单一给出就过期（零售按五分钟整点截断有效期）。 */
    int shortQuotes;
    /** 接下来这么多次试算正好跨过整点，零售判冲突。 */
    int crossedQuotes;
    /** 报履约之前跑一次：另一位技师抢先报了。 */
    Runnable beforeFulfill = () -> {};
    /** 单建成了，但答复丢了。 */
    boolean loseResponse;
    /** 试算之后、建单之前跑一下（工单在这时被改）。 */
    Runnable beforePlace = () -> {};
    final List<PricingSourceRef> quoted = new CopyOnWriteArrayList<>();
    final List<Command> placed = new CopyOnWriteArrayList<>();
    final List<Fulfill> fulfilled = new CopyOnWriteArrayList<>();
    final Map<String, Order> orders = new LinkedHashMap<>();
    private final Map<String, Quote> quotes = new HashMap<>();
    private final Map<String, Receipt> receipts = new HashMap<>();
    private final Map<String, View> retail;
    private final Supplier<String> storeOrderNo;
    private final Supplier<PricingSourceFactsPort> source;
    private final Clock clock;
    private final Runnable outside;

    PricedRetail(Map<String, View> retail, Supplier<String> storeOrderNo, Supplier<PricingSourceFactsPort> source,
            Clock clock, Runnable outside) {
        this.retail = retail;
        this.storeOrderNo = storeOrderNo;
        this.source = source;
        this.clock = clock;
        this.outside = outside;
    }

    // ---------------------------------------------------------------- 试算

    @Override
    public boolean configured(PricingSourceFactsPort.Scope scope, String sourceSystem) {
        outside.run();
        if (configuredFailure != null) throw configuredFailure;
        return enabled && "BEAUTY".equals(sourceSystem);
    }

    @Override
    public QuoteVO quoteStaff(PricingSourceFactsPort.Scope scope, String actorNo, PricingSourceRef ref,
            Selection selection, String key) {
        outside.run();
        quoted.add(ref);
        if (quoteFailure != null) throw quoteFailure;
        if (crossedQuotes-- > 0) throw conflict();
        var snapshot = read(scope, ref);
        if (!snapshot.snapshotHash().equals(read(scope, ref).snapshotHash())) throw conflict();
        long goods = snapshot.prices().units().stream().mapToLong(unit -> unit.baseAmount().minor()).sum();
        String number = "PQ" + (quotes.size() + 1);
        var view = new QuoteVO(number, "READY", clock.instant().plusSeconds(shortQuotes-- > 0 ? 0 : 120).toString(), ref.sourceVersion(),
                snapshot.snapshotHash(), snapshot.prices().currency(), List.of(),
                new TotalsVO(goods, concession, goods - concession, 0, goods - concession, goods - concession),
                PricingSnapshotHash.of(List.of(number, snapshot.snapshotHash())));
        quotes.put(number, new Quote(view, actorNo, ref, snapshot.snapshotHash()));
        return view;
    }

    @Override
    public QuoteVO revalidateStaff(PricingSourceFactsPort.Scope scope, String actorNo, PricingSourceRef ref,
            String quoteNo, String digest) {
        outside.run();
        var quote = quotes.get(quoteNo);
        if (quote == null || !quote.actor().equals(actorNo) || !quote.source().equals(ref)
                || !quote.view().confirmationDigest().equals(digest)
                || !clock.instant().isBefore(Instant.parse(quote.view().expiresAt()))
                || !quote.hash().equals(read(scope, ref).snapshotHash())) throw conflict();
        return quote.view();
    }

    private PricingSourceFactsPort.Snapshot read(PricingSourceFactsPort.Scope scope, PricingSourceRef ref) {
        return PricingSourceFacts.expected(source.get().staff(scope, ref), scope, ref, null);
    }

    // ---------------------------------------------------------------- 建单

    @Override
    public Result placeForService(Command command, String key, String fulfillment, boolean staff) {
        outside.run();
        placed.add(command);
        beforePlace.run();
        if (placeFailure != null) throw placeFailure;
        if (!staff || !Fulfillments.STORE_VERIFY.equals(fulfillment) || command.mode() != Mode.PREPAY
                || !source.get().declaration().orderTypes().contains(command.source().sourceType())) {
            throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        }
        var prior = orders.get(key);
        if (prior != null) {
            if (!prior.command.equals(command)) throw conflict();
            return result(prior);
        }
        var id = command.identity();
        var scope = new PricingSourceFactsPort.Scope(id.tenantNo(), id.entityNo(), id.storeNo());
        var quote = revalidateStaff(scope, id.actorNo(), command.source(), command.quoteNo(),
                command.confirmationDigest());
        if (id.partyNo() == null) {
            PricingSourceFacts.key(id.buyerNo());
        } else if (!id.partyNo().equals(source.get().party(command).partyNo())) {
            throw conflict();
        }
        if (orders.values().stream().anyMatch(other -> other.command.source().equals(command.source()))) {
            throw conflict();
        }
        var order = new Order();
        order.key = key;
        order.command = command;
        order.storeOrderNo = storeOrderNo.get();
        order.payGroupNo = "PG" + order.storeOrderNo;
        order.payable = quote.totals().receivableMinor();
        for (var unit : read(scope, command.source()).prices().units()) {
            var item = new Item();
            item.id = 100L + order.items.size();
            item.qty = unit.quantity();
            order.items.put(unit.componentRef(), item);
        }
        orders.put(key, order);
        retail.put(key, new View(order.storeOrderNo, key, View.AWAITING_PAYMENT, quote.currency(), order.payable, 0));
        if (loseResponse) throw new IllegalStateException("controlled lost place response");
        return result(order);
    }

    private Result result(Order order) {
        return new Result(order.payGroupNo, order.storeOrderNo, order.command.quoteNo(), "BOUND", "TWD", order.payable,
                order.command.source().sourceVersion(), 2, List.of());
    }

    Order order(String storeOrderNo) {
        return orders.values().stream().filter(o -> o.storeOrderNo.equals(storeOrderNo)).findFirst().orElseThrow();
    }

    // ---------------------------------------------------------------- 履约

    /** 退掉一项任务的全部份数；子单版本随之前进。 */
    void refundLine(String storeOrderNo, String taskNo) {
        var order = order(storeOrderNo);
        var item = order.items.get(ai.neargo.shop.idem.IdempotencyScope.requestHash("BEAUTY_SERVICE_TASK", taskNo));
        item.refunded = item.qty;
        order.version++;
    }

    /** 各行已退几份；不是试算建的单为 null。 */
    List<ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Item> refundItems(String storeOrderNo) {
        return orders.values().stream().filter(o -> o.storeOrderNo.equals(storeOrderNo)).findFirst()
                .map(order -> order.items.entrySet().stream()
                        .map(e -> new ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Item(e.getValue().id, null,
                                e.getKey(), "SKU", e.getValue().qty.intValue(), e.getValue().refunded.intValue(),
                                order.payable / order.items.size(), order.payable / order.items.size()
                                        * e.getValue().refunded.intValue() / e.getValue().qty.intValue()))
                        .toList()).orElse(null);
    }

    String subOrderStatus(Order order) {
        String status = retail.get(order.key).status();
        if (!View.PAID.equals(status)) return status;
        if (order.completed) return "COMPLETED";
        return "FULFILLING"; // 到店服务单付清就进履约中
    }

    @Override
    public Receipt query(Reference reference, String actorNo, String key) {
        outside.run();
        if (fulfillFailure != null) throw fulfillFailure;
        return receipt(find(reference));
    }

    @Override
    public Receipt fulfill(Fulfill command, String key) {
        outside.run();
        if (fulfillFailure != null) throw fulfillFailure;
        fulfilled.add(command);
        var first = beforeFulfill;
        beforeFulfill = () -> {};
        first.run();
        if (receipts.containsKey(key)) return receipts.get(key);
        var order = find(command.reference());
        if (!Fulfillments.STORE_VERIFY.equals(command.kind()) || command.planHash() != null
                || command.expectedVersion() != order.version
                || !List.of(WAIT_FULFILL, "FULFILLING").contains(subOrderStatus(order))) throw conflict();
        var next = new HashMap<Item, BigDecimal>();
        for (var line : command.lines()) {
            var item = order.items.get(line.sourceComponentRef());
            var limit = item.qty.subtract(item.refunded).max(item.fulfilled);
            if (item.id != line.orderItemId() || line.cumulativeQty().compareTo(item.fulfilled) < 0
                    || line.cumulativeQty().compareTo(limit) > 0) throw conflict();
            next.put(item, line.cumulativeQty());
        }
        next.forEach((item, quantity) -> item.fulfilled = quantity);
        order.version++;
        order.completed = order.items.values().stream()
                .allMatch(item -> item.fulfilled.compareTo(item.qty.subtract(item.refunded)) >= 0);
        var receipt = receipt(order);
        receipts.put(key, receipt);
        return receipt;
    }

    private Order find(Reference reference) {
        return orders.values().stream().filter(order -> order.payGroupNo.equals(reference.orderNo())
                        && order.storeOrderNo.equals(reference.subOrderNo())
                        && Objects.equals(order.command.source(), reference.source())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    private Receipt receipt(Order order) {
        var lines = new ArrayList<FulfilledLine>();
        order.items.forEach((ref, item) -> lines.add(new FulfilledLine(item.id, ref, item.fulfilled, "EA")));
        return new Receipt("IFUL", null, "DONE", subOrderStatus(order), false, false, null, null, 2, order.version,
                lines);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }

    // ---------------------------------------------------------------- 美业不该用到的

    @Override public QuoteVO quoteCustomer(PricingSourceRef ref, PricingSourceFactsPort.Credentials credentials,
            Selection selection, String key) { throw new AssertionError(); }
    @Override public QuoteVO getStaff(PricingSourceFactsPort.Scope scope, String actorNo, PricingSourceRef ref,
            String quoteNo) { throw new AssertionError(); }
    @Override public QuoteVO getCustomer(PricingSourceRef ref, PricingSourceFactsPort.Credentials credentials,
            String quoteNo) { throw new AssertionError(); }
    @Override public QuoteVO revalidateCustomer(PricingSourceRef ref, PricingSourceFactsPort.Credentials credentials,
            String quoteNo, String digest) { throw new AssertionError(); }
    @Override public Result acceptUnpaid(Identity identity, String orderNo) { throw new AssertionError(); }
    @Override public Result place(Command command, String key) { throw new AssertionError(); }
    @Override public Result cancel(Command command, String key) { throw new AssertionError(); }
    @Override public Result query(Identity identity, String key) { throw new AssertionError(); }
    @Override public Result get(Identity identity, String orderNo) { throw new AssertionError(); }
    @Override public Result getForStore(PricingSourceFactsPort.Scope scope, String actorNo, String orderNo) {
        throw new AssertionError();
    }
    @Override public Receipt verifyPickup(VerifyPickup command, String key) { throw new AssertionError(); }
}
