package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.MyWorkOrderBillVO;
import ai.neargo.shop.beauty.dto.MyWorkOrderBillVO.Item;
import ai.neargo.shop.beauty.dto.PayMyWorkOrderReq;
import ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq.Policy;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.dto.WorkOrderPaymentLinkVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.Action;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.CustomerCheckoutService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 顾客看账单、自己付：付哪一张、要不要先建单由这里定，建单走送审、收款走零售门店订单。 */
public final class CustomerCheckout implements CustomerCheckoutService {
    /** 一次送审最多几项（{@link SubmitServicesReq}）；更多的由柜台分开结。 */
    private static final int MAX_TASKS = 10;
    /** 与柜台撞在一起时重看账单的次数。 */
    private static final int ATTEMPTS = 3;

    private final AppointmentPersistence db;
    private final WorkOrderVisitors visitors;
    private final ServiceSubmissionQuery query;
    private final BeautyMappers.ServiceSubmissionMapper submissions;
    private final BeautyMappers.TradeBindingMapper bindings;
    private final ServiceSubmissionServiceImpl checkout;
    private final StoreSaleCheckout storeSales;
    private final PricedCheckout priced;
    private final StoreCapabilities capabilities;
    private final StorePrices prices;
    private final RedoAppointments redos;
    private final DisplayNames names;
    private final ItemProposals proposals;
    private final ObjectProvider<IndustryOrderRefundPort> refunds;

    public CustomerCheckout(AppointmentPersistence db, WorkOrderVisitors visitors, ServiceSubmissionQuery query,
            BeautyMappers.ServiceSubmissionMapper submissions, BeautyMappers.TradeBindingMapper bindings,
            ServiceSubmissionServiceImpl checkout, StoreSaleCheckout storeSales, PricedCheckout priced,
            StoreCapabilities capabilities, StorePrices prices, RedoAppointments redos, DisplayNames names,
            ItemProposals proposals, ObjectProvider<IndustryOrderRefundPort> refunds) {
        this.db = db;
        this.visitors = visitors;
        this.query = query;
        this.submissions = submissions;
        this.bindings = bindings;
        this.checkout = checkout;
        this.storeSales = storeSales;
        this.priced = priced;
        this.capabilities = capabilities;
        this.prices = prices;
        this.redos = redos;
        this.names = names;
        this.proposals = proposals;
        this.refunds = refunds;
    }

    @Override
    public MyWorkOrderBillVO bill(String user, String number) {
        var visit = visitors.visit(user, number);
        var order = visit.order();
        catchUp(order, false);
        var books = books(order);
        var account = account(books);
        long paid = 0, refunded = 0;
        for (var row : books.rows()) {
            var view = books.retail().get(row.getStoreOrderNo());
            boolean all = TradeState.REFUNDED.equals(row.getTradeState());
            long received = view == null ? row.getTradePaidAmount() == null ? 0 : row.getTradePaidAmount()
                    : all ? view.totalMinor() : view.paidMinor();
            paid += received;
            refunded += all ? received : view == null ? 0 : view.refundedMinor();
        }
        var proposal = visit.consents() ? proposals.waiting(books.root().order()) : null;
        var market = prices.market(order.getEntityNo());
        return new MyWorkOrderBillVO(number, books.root().order().getVersion(), market.currency(),
                items(books, account), account.due(), paid, refunded, account.state(), account.reason(), proposal,
                proposal == null || account.due() == null ? null
                        : Long.valueOf(Math.addExact(account.due(), proposal.priceMinor())),
                names.storeName(order.getStoreNo()), market.timeZone());
    }

    @Override
    public WorkOrderPaymentLinkVO pay(String user, PayMyWorkOrderReq req, String key) {
        String requestKey = IdempotencyScope.requireKey(key);
        var order = visitors.require(user, req.workOrderNo());
        catchUp(order, true);
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            var books = books(order);
            var account = account(books);
            requirePayable(account);
            if (!req.expectedDueMinor().equals(account.due())) throw changed();
            if (account.next() != null) {
                var next = account.next();
                var link = storeSales.link(next.row(), IdempotencyScope.requestHash("BEAUTY_WORK_ORDER_PAYMENT", user,
                        next.row().getStoreOrderNo(), requestKey));
                return new WorkOrderPaymentLinkVO(link.storeOrderNo(), link.payUrl(), link.expireAt(),
                        next.outstanding(), account.due() - next.outstanding());
            }
            // 同键重送时单已经建好，走不到这里；版本只在要新建时核对
            if (req.expectedRevision() != books.root().order().getVersion()) throw changed();
            place(books, account, user, requestKey);
        }
        throw BeautyReasons.conflict(BeautyReasons.PAYMENT_IN_PROGRESS);
    }

    private static void requirePayable(Account account) {
        switch (account.state()) {
            case MyWorkOrderBillVO.PAYABLE -> { }
            case MyWorkOrderBillVO.PAID -> throw BeautyReasons.conflict(BeautyReasons.ALREADY_PAID);
            case MyWorkOrderBillVO.NONE -> throw changed();
            default -> throw BeautyReasons.conflict(account.reason() == null ? BeautyReasons.PAYMENT_IN_PROGRESS
                    : account.reason());
        }
    }

    private static BizException changed() {
        return BeautyReasons.conflict(BeautyReasons.DUE_CHANGED);
    }

    /** 用全部没结的建一张；柜台抢先了就什么都不建，由调用者重看账单。 */
    private void place(Books books, Account account, String user, String key) {
        var order = books.root().order();
        var request = new SubmitServicesReq(order.getVersion(), order.getScopeRevision(),
                books.tasks().stream().map(task -> new SubmitServicesReq.TaskSelection(task.getTaskNo(),
                        task.getVersion(), task.getBindingRevision())).toList(), List.of(),
                new SubmitServicesReq.SourceSelection(SubmitServicesReq.SourceSelection.STORE_SALE, null, null, null,
                        null, null, null, account.unbilled()));
        ServiceSubmissionVO placed;
        try {
            placed = checkout.submitForCustomer(SecurityUtils.requireUser(), order, request,
                    IdempotencyScope.requestHash(user, key, String.valueOf(order.getVersion())));
        } catch (BizException refused) {
            if (refused.errorCode() == ErrorCode.CONFLICT) return;
            throw refused;
        }
        if (TradeState.REJECTED.equals(placed.tradeState())) {
            String reason = placed.blockingReasons().getFirst();
            throw ErrorCode.PRICE_CHANGED.name().equals(reason) ? changed() : BeautyReasons.conflict(reason);
        }
    }

    // ------------------------------------------------------------------ 账

    /** 同一时刻的服务单、没结的项目与商品、门店订单；{@code retail} 按单号，查不到的不在里面。 */
    private record Books(ServiceSubmissionQuery.Root root, List<BtyServiceSubmission> rows, List<BtyServiceTask> tasks,
            List<BtyServiceTask> free, List<WorkOrderGoods.Line> goods, Map<String, View> retail) {
        boolean unbilled() {
            return !tasks.isEmpty() || !goods.isEmpty();
        }
    }

    /** 一张还没付清的门店订单。 */
    private record Owed(BtyServiceSubmission row, long outstanding) {}

    /**
     * @param due 现在能付的；不知道为空
     * @param unbilled 没结的那些要收多少；没有、或算不出为空
     * @param next 先付哪一张；没有就要新建
     */
    private record Account(String state, String reason, Long due, Long unbilled, Owed next) {}

    /** 没结的要收多少；{@code reason} 有值就是顾客自己结不了。 */
    private record Priced(Long total, String reason) {}

    /**
     * 先让本地跟上零售：预约线上付的补挂到服务单，待付的问一次结果；付款时（{@code push}）还在建单的也再推一次。
     * 问不到就用本地进度，不打断顾客看账单。
     */
    private void catchUp(BtyWorkOrder order, boolean push) {
        String entity = order.getEntityNo(), store = order.getStoreNo(), number = order.getWorkOrderNo();
        if (!unattached(order).isEmpty()) {
            quietly(() -> {
                storeSales.bindAppointmentOrder(entity, store, number);
                return null;
            });
        }
        for (var row : db.read(() -> submissions.selectActiveForWorkOrder(entity, store, number))) {
            if (TradeState.AWAITING_PAYMENT.equals(row.getTradeState())) {
                quietly(() -> storeSales.refresh(entity, store, row.getStoreOrderNo()));
            } else if (push && row.getStoreOrderNo() == null) {
                quietly(() -> storeSales.recover(entity, row.getSubmissionNo()));
            }
        }
    }

    private static <T> void quietly(Supplier<T> action) {
        DisplayNames.quietly("服务单付款进度", null, action);
    }

    /** 预约线上付、还没挂到服务单上的。 */
    private List<BtyServiceSubmission> unattached(BtyWorkOrder order) {
        if (order.getAppointmentNo() == null) return List.of();
        return db.read(() -> submissions.selectActivePrepay(order.getEntityNo(), order.getStoreNo(),
                order.getAppointmentNo())).stream().filter(row -> row.getWorkOrderNo() == null).toList();
    }

    private Books books(BtyWorkOrder seen) {
        String entity = seen.getEntityNo(), store = seen.getStoreNo(), number = seen.getWorkOrderNo();
        var local = db.industryTx(() -> {
            var root = query.root(entity, store, number);
            var order = root.order();
            var rows = new ArrayList<>(submissions.selectList(Wrappers.<BtyServiceSubmission>lambdaQuery()
                    .eq(BtyServiceSubmission::getTenantNo, BeautyTenant.NO)
                    .eq(BtyServiceSubmission::getEntityNo, entity).eq(BtyServiceSubmission::getStoreNo, store)
                    .eq(BtyServiceSubmission::getWorkOrderNo, number)
                    .in(BtyServiceSubmission::getAction, Action.TRADE)
                    .in(BtyServiceSubmission::getTradeState, Stream.concat(TradeState.ACTIVE.stream(),
                            Stream.of(TradeState.REFUNDED)).toList())
                    .orderByAsc(BtyServiceSubmission::getId)));
            rows.addAll(unattached(order));
            String redo = redos.aftersaleOf(order);
            var open = order.getScopeFrozen() || !BtyWorkOrder.WORKING.contains(order.getStatus())
                    ? List.<BtyServiceTask>of()
                    : root.tasks().stream().filter(task -> !RedoAppointments.free(redo, task)
                            && TaskBindingState.open(task, bindings)).toList();
            var free = root.tasks().stream().filter(task -> RedoAppointments.free(redo, task)
                    && !BtyServiceTask.VOIDED.equals(task.getStatus())).toList();
            var goods = order.billable() ? WorkOrderGoods.unbilled(WorkOrderGoods.stated(db, order, rows))
                    : List.<WorkOrderGoods.Line>of();
            return new Books(root, List.copyOf(rows), open, free, goods, Map.of());
        });
        return new Books(local.root(), local.rows(), local.tasks(), local.free(), local.goods(),
                new HashMap<>(storeSales.retailOrders(local.rows())));
    }

    private Account account(Books books) {
        var order = books.root().order();
        var unpaid = books.rows().stream().filter(row -> TradeState.AWAITING_PAYMENT.equals(row.getTradeState()))
                .toList();
        // 还没建好、正在取消、还没挂上服务单，或零售那边已经变了本地还没跟上：钱的结果没定，不能再收
        if (books.rows().stream().anyMatch(row -> unsettled(row, books.retail().get(row.getStoreOrderNo())))) {
            return new Account(MyWorkOrderBillVO.PROCESSING, null, null, null, null);
        }
        if (unpaid.stream().anyMatch(row -> !books.retail().containsKey(row.getStoreOrderNo()))) {
            return new Account(MyWorkOrderBillVO.PROCESSING, BeautyReasons.DEPENDENCY_UNAVAILABLE, null, null, null);
        }
        if (unpaid.isEmpty() && !books.unbilled()) {
            boolean paid = books.rows().stream().anyMatch(row -> TradeState.PAID.equals(row.getTradeState()));
            return new Account(paid ? MyWorkOrderBillVO.PAID : MyWorkOrderBillVO.NONE, null, 0L, null, null);
        }
        var owed = unpaid.stream().map(row -> {
            var view = books.retail().get(row.getStoreOrderNo());
            return new Owed(row, Math.max(0, view.totalMinor() - view.paidMinor()));
        }).filter(each -> each.outstanding() > 0).toList();
        long billed = owed.stream().mapToLong(Owed::outstanding).sum();
        var rest = books.unbilled() ? price(books) : new Priced(0L, null);
        // 剩下的要柜台结时，先付已经结好的那些
        Long due = rest.total() != null ? Long.valueOf(billed + rest.total()) : billed > 0 ? Long.valueOf(billed) : null;
        if (!capabilities.enabled(order.getEntityNo(), order.getStoreNo(), Policy.CUSTOMER_PAY)) {
            return new Account(MyWorkOrderBillVO.STAFF_ONLY, BeautyReasons.CUSTOMER_PAY_OFF, due, null, null);
        }
        if (due == null) return new Account(MyWorkOrderBillVO.STAFF_ONLY, rest.reason(), null, null, null);
        // 0 元的门店订单零售没有结清的办法，不建单也不要链接
        if (due == 0) return new Account(MyWorkOrderBillVO.STAFF_ONLY, BeautyReasons.ZERO_AMOUNT, 0L, null, null);
        return new Account(MyWorkOrderBillVO.PAYABLE, rest.reason(), due, rest.total(),
                owed.isEmpty() ? null : owed.getFirst());
    }

    private static boolean unsettled(BtyServiceSubmission row, View view) {
        String state = row.getTradeState();
        if (row.getWorkOrderNo() == null || row.getStoreOrderNo() == null || TradeState.CANCELLING.equals(state)) {
            return true;
        }
        return TradeState.AWAITING_PAYMENT.equals(state) && view != null
                && !View.AWAITING_PAYMENT.equals(view.status());
    }

    /** 零售此刻会收多少，与建单同一口径（会员价算在内）；走试算结账的、项目太多的要柜台结。 */
    private Priced price(Books books) {
        var order = books.root().order();
        try {
            if (books.tasks().size() > MAX_TASKS || priced.enabled(order.getEntityNo(), order.getStoreNo())) {
                return new Priced(null, BeautyReasons.CUSTOMER_PAY_OFF);
            }
            return new Priced(checkout.customerTotal(order, books.tasks(), books.goods()), null);
        } catch (BizException refused) {
            String code = refused.errorCode().name();
            return new Priced(null, BeautyReasons.CUSTOMER.contains(code) ? code : BeautyReasons.DEPENDENCY_UNAVAILABLE);
        } catch (RuntimeException unavailable) {
            return new Priced(null, BeautyReasons.DEPENDENCY_UNAVAILABLE);
        }
    }

    // ------------------------------------------------------------------ 各项

    /** 一行：哪个 SKU、几份、多少钱、付没付。 */
    private record Row(String skuNo, int quantity, Long amountMinor, String state) {}

    private List<Item> items(Books books, Account account) {
        var order = books.root().order();
        String entity = order.getEntityNo(), store = order.getStoreNo();
        var rows = new ArrayList<Row>();
        books.rows().forEach(row -> rows.addAll(billed(row)));
        var unbilled = new TreeMap<String, Integer>();
        books.tasks().forEach(task -> unbilled.merge(task.getSkuNo(), task.getQty().intValueExact(), Integer::sum));
        // 项目被还没建好的单占着时，它们已经列在那张单里
        if (!MyWorkOrderBillVO.PROCESSING.equals(account.state()) || account.reason() != null) {
            unbilled.forEach((sku, quantity) -> rows.add(new Row(sku, quantity, amount(account, quantity,
                    () -> prices.price(entity, store, sku).minor()), Item.UNPAID)));
            books.goods().forEach(line -> rows.add(new Row(line.skuNo(), line.quantity(), amount(account,
                    line.quantity(), () -> prices.goods(entity, store, line.skuNo()).minor()), Item.UNPAID)));
        }
        books.free().forEach(task -> rows.add(new Row(task.getSkuNo(), task.getQty().intValueExact(), 0L, Item.FREE)));
        var titles = titles(books, rows);
        return rows.stream().map(row -> new Item(row.skuNo(), titles.get(row.skuNo()), row.quantity(),
                row.amountMinor(), row.state())).toList();
    }

    private static Long amount(Account account, int quantity, LongSupplier price) {
        return account.due() == null ? null : DisplayNames.quietly("门店价", null,
                () -> Long.valueOf(Math.multiplyExact(price.getAsLong(), (long) quantity)));
    }

    /** 已经结的看零售那张单的行，实付已分摊优惠；单还没建好、零售查不到就只列项目。 */
    private List<Row> billed(BtyServiceSubmission row) {
        String state = switch (row.getTradeState()) {
            case TradeState.PAID -> Item.PAID;
            case TradeState.REFUNDED -> Item.REFUNDED;
            case TradeState.AWAITING_PAYMENT -> Item.UNPAID;
            default -> Item.PROCESSING;
        };
        var lines = row.getStoreOrderNo() == null ? null : DisplayNames.quietly("门店订单各行", null,
                () -> refunds.getObject().items(row.getEntityNo(), row.getStoreNo(), row.getStoreOrderNo()));
        if (lines != null) {
            return lines.stream().map(line -> new Row(line.skuNo(), line.quantity(), line.paidMinor(),
                    line.refundedQuantity() >= line.quantity() ? Item.REFUNDED : state)).toList();
        }
        var frozen = StoreSaleCheckout.frozen(db, row);
        var quantities = new TreeMap<String, Integer>();
        frozen.tasks().forEach(task -> quantities.merge(task.skuNo(), task.qty().intValueExact(), Integer::sum));
        return Stream.concat(quantities.entrySet().stream().map(e -> new Row(e.getKey(), e.getValue(), null, state)),
                frozen.goods().stream().map(line -> new Row(line.skuNo(), line.quantity(), null, state))).toList();
    }

    /** SKU → 名称：服务的商品号记在任务里，随单买的商品现查。 */
    private Map<String, String> titles(Books books, List<Row> rows) {
        var order = books.root().order();
        String entity = order.getEntityNo(), store = order.getStoreNo();
        var goodsNos = new HashMap<>(books.root().tasks().stream().collect(Collectors.toMap(BtyServiceTask::getSkuNo,
                task -> db.json.readValue(task.getExecutionSnapshot(), WorkOrderCoordinator.TaskExecutionSnapshot.class)
                        .taskSnapshot().goodsNo(), (one, same) -> one)));
        rows.stream().map(Row::skuNo).distinct().filter(sku -> sku != null && !goodsNos.containsKey(sku)).toList()
                .forEach(sku -> goodsNos.put(sku, DisplayNames.quietly("商品", null,
                        () -> prices.goods(entity, store, sku).goodsNo())));
        var found = names.services(entity, store, goodsNos.values());
        return goodsNos.keySet().stream().filter(sku -> found.containsKey(goodsNos.get(sku)))
                .collect(Collectors.toMap(Function.identity(), sku -> found.get(goodsNos.get(sku))));
    }
}
