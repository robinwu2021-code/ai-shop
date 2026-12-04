package ai.neargo.shop.trade.payment.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.trade.PaymentPort;
import ai.neargo.shop.store.entity.OrdFulfillmentUnit;
import ai.neargo.shop.store.entity.OrdItem;
import ai.neargo.shop.store.entity.OrdOrder;
import ai.neargo.shop.store.entity.OrdPayment;
import ai.neargo.shop.store.entity.OrdPriceQuote;
import ai.neargo.shop.store.entity.OrdSubOrder;
import ai.neargo.shop.store.mapper.FulfillmentMappers;
import ai.neargo.shop.store.mapper.OrderMappers;
import ai.neargo.shop.store.mapper.PaymentMappers;
import ai.neargo.shop.store.mapper.QuoteMappers;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.machine.payment.PaymentContext;
import ai.neargo.shop.trade.order.machine.payment.PaymentEvent;
import ai.neargo.shop.trade.order.machine.payment.PaymentStatus;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.state.TradeStates;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * T2 收款（TDD-主干挂接端口 §2.7）。只用交易句柄，单库单事务；状态经 {@link TradeStates}（T7）迁移，不新增表或列。
 *
 * <p>每记一笔、作废一笔都给支付单加版本，{@code settle} 用调用方读到的版本围住：收款与结清不会交错。
 */
@Service
@ConditionalOnProperty(name = "shop.store.mappers.trade.enabled", havingValue = "true")
public class PaymentPortImpl implements PaymentPort {
    private static final String CONFIRMED = "CONFIRMED";
    private static final String REVERSED = "REVERSED";
    private static final String OFFLINE_DUE = TradeStates.code(PaymentStatus.WAIT_OFFLINE_PAY);
    private static final String PAID = TradeStates.code(PaymentStatus.PAID);

    private final OrderMappers.OrderMapper orders;
    private final OrderMappers.SubOrderMapper subOrders;
    private final OrderMappers.ItemMapper items;
    private final PaymentMappers.PaymentMapper payments;
    private final QuoteMappers.PriceQuoteMapper quotes;
    private final FulfillmentMappers.FulfillmentUnitMapper units;

    public PaymentPortImpl(OrderMappers.OrderMapper orders, OrderMappers.SubOrderMapper subOrders,
            OrderMappers.ItemMapper items, PaymentMappers.PaymentMapper payments, QuoteMappers.PriceQuoteMapper quotes,
            FulfillmentMappers.FulfillmentUnitMapper units) {
        this.orders = orders;
        this.subOrders = subOrders;
        this.items = items;
        this.payments = payments;
        this.quotes = quotes;
        this.units = units;
    }

    // —— 开支付单 ——

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Payable open(Open c) {
        requireScope(c.scope());
        ref(c.actorNo(), 64);
        ref(c.operationNo(), 64);
        if (c.subOrderNos() == null || c.subOrderNos().isEmpty()) throw bad();
        Set<String> wanted = new HashSet<>();
        for (String no : c.subOrderNos()) {
            ref(no, 32);
            if (!wanted.add(no)) throw bad();
        }
        Scope s = c.scope();
        String orderNo = "PO" + hash30(s.tenantNo() + "|" + s.storeNo() + "|" + c.operationNo());
        OrdOrder byOperation = order(s, orderNo);
        if (byOperation != null) {
            if (!c.operationNo().equals(byOperation.getOperationNo()) || !wanted.equals(subNos(byOperation))) {
                throw conflict();
            }
            return view(byOperation);
        }

        List<OrdSubOrder> subs = new ArrayList<>();
        Set<String> existing = new HashSet<>();
        int withoutOrder = 0;
        for (String no : c.subOrderNos()) {
            OrdSubOrder sub = subOrders.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                    .eq(OrdSubOrder::getTenantNo, s.tenantNo()).eq(OrdSubOrder::getSubOrderNo, no)
                    .eq(OrdSubOrder::getEntityNo, s.entityNo()).eq(OrdSubOrder::getStoreNo, s.storeNo()));
            if (sub == null) throw BizException.of(ErrorCode.NOT_FOUND);
            if (!TradeStates.UNPAID.contains(sub.getStatus())) throw conflict();
            subs.add(sub);
            if (sub.getOrderNo() == null) {
                withoutOrder++;
            } else {
                existing.add(sub.getOrderNo());
            }
        }
        if (withoutOrder == 0 && existing.size() == 1) {
            return sealExisting(s, c, existing.iterator().next(), wanted);
        }
        if (withoutOrder != subs.size()) throw conflict();
        return create(c, orderNo, subs);
    }

    private Payable sealExisting(Scope s, Open c, String orderNo, Set<String> wanted) {
        OrdOrder o = order(s, orderNo);
        if (o == null || !wanted.equals(subNos(o))) throw conflict();
        boolean offline = OFFLINE_DUE.equals(o.getStatus());
        if (offline != c.offline() || !(offline || TradeStates.UNPAID.contains(o.getStatus()))) throw conflict();
        if (o.getPayableSealedAt() == null) {
            if (orders.update(null, Wrappers.<OrdOrder>lambdaUpdate()
                    .eq(OrdOrder::getId, o.getId()).eq(OrdOrder::getVersion, o.getVersion())
                    .set(OrdOrder::getPayableSealedAt, System.currentTimeMillis())
                    .set(OrdOrder::getUpdatedBy, c.actorNo()).setSql("version = version + 1")) != 1) {
                throw conflict();
            }
        }
        return view(order(s, orderNo));
    }

    private Payable create(Open c, String orderNo, List<OrdSubOrder> subs) {
        Scope s = c.scope();
        long goods = 0, discount = 0, fee = 0, pay = 0;
        for (OrdSubOrder sub : subs) {
            goods += nz(sub.getGoodsAmount());
            discount += nz(sub.getDiscountAmount());
            fee += nz(sub.getFeeMinor());
            pay += nz(sub.getPayAmount());
        }
        OrdOrder o = new OrdOrder();
        o.setTenantNo(s.tenantNo());
        o.setOrderNo(orderNo);
        o.setEntityNo(s.entityNo());
        o.setStoreNo(s.storeNo());
        o.setUserNo(same(subs, OrdSubOrder::getUserNo));
        o.setCaller(same(subs, OrdSubOrder::getCaller));
        o.setCurrency(currency(subs));
        o.setGoodsAmount(goods);
        o.setDiscountAmount(discount);
        o.setFeeMinor(fee);
        o.setPayAmount(pay);
        o.setStatus(TradeStates.payment(null, PaymentEvent.PLACE, Actor.PLATFORM,
                new PaymentContext(c.offline(), true, true, false)));
        o.setOperationNo(c.operationNo());
        o.setVisitNo(opt(c.checkNo(), 32));
        o.setPayScene(opt(c.payScene(), 16));
        o.setPayableSealedAt(System.currentTimeMillis());
        o.setCreatedBy(c.actorNo());
        o.setUpdatedBy(c.actorNo());
        try {
            orders.insert(o);
        } catch (DuplicateKeyException race) {
            throw conflict();
        }
        for (OrdSubOrder sub : subs) {
            if (subOrders.update(null, Wrappers.<OrdSubOrder>lambdaUpdate()
                    .eq(OrdSubOrder::getId, sub.getId()).eq(OrdSubOrder::getVersion, sub.getVersion())
                    .isNull(OrdSubOrder::getOrderNo).in(OrdSubOrder::getStatus, TradeStates.UNPAID)
                    .set(OrdSubOrder::getOrderNo, orderNo).set(OrdSubOrder::getUpdatedBy, c.actorNo())
                    .setSql("version = version + 1")) != 1) {
                throw conflict();
            }
            items.update(null, Wrappers.<OrdItem>lambdaUpdate()
                    .eq(OrdItem::getSubOrderNo, sub.getSubOrderNo()).set(OrdItem::getOrderNo, orderNo));
            units.update(null, Wrappers.<OrdFulfillmentUnit>lambdaUpdate()
                    .eq(OrdFulfillmentUnit::getTenantNo, s.tenantNo())
                    .eq(OrdFulfillmentUnit::getSubOrderNo, sub.getSubOrderNo())
                    .set(OrdFulfillmentUnit::getOrderNo, orderNo));
        }
        return view(order(s, orderNo));
    }

    @Override
    public Optional<Payable> find(Scope scope, String orderNo) {
        requireScope(scope);
        ref(orderNo, 32);
        OrdOrder o = order(scope, orderNo);
        return o == null ? Optional.empty() : Optional.of(view(o));
    }

    // —— 逐笔收款 ——

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Payable record(Record c) {
        requireScope(c.scope());
        ref(c.actorNo(), 32);
        ref(c.requestKey(), 64);
        ref(c.source(), 16);
        ref(c.method(), 16);
        if (c.amountMinor() <= 0) throw bad();
        OrdOrder o = existing(c.scope(), c.orderNo());
        String recordNo = "PR" + hash30(o.getTenantNo() + "|" + o.getOrderNo() + "|" + c.requestKey());
        String digest = hash64(c.source() + "|" + c.method() + "|" + c.amountMinor() + "|" + c.payOrderNo() + "|"
                + c.tradeNo());
        OrdPayment prior = payment(o.getTenantNo(), recordNo);
        if (prior != null) {
            if (!digest.equals(prior.getOfflineRequestHash())) throw conflict();
            return view(o);
        }
        if (!unpaid(o) || o.getPayableSealedAt() == null) throw conflict();
        if (paid(o) + c.amountMinor() > nz(o.getPayAmount())) throw conflict();
        OrdPayment p = new OrdPayment();
        p.setTenantNo(o.getTenantNo());
        p.setRecordNo(recordNo);
        p.setEntityNo(o.getEntityNo());
        p.setStoreNo(o.getStoreNo());
        p.setAmountMinor(c.amountMinor());
        p.setCurrency(o.getCurrency());
        p.setMethod(c.method());
        p.setOrderNo(o.getOrderNo());
        p.setBizType("ORDER");
        p.setBizNo(o.getOrderNo());
        p.setSource(c.source());
        p.setPurpose("PAY");
        p.setNote(opt(c.note(), 400));
        p.setReceivedAt(LocalDateTime.now());
        p.setStatus(CONFIRMED);
        p.setRecordedBy(c.actorNo());
        p.setCashShiftNo(opt(c.cashShiftNo(), 32));
        p.setPayOrderNo(opt(c.payOrderNo(), 64));
        p.setTradeNo(opt(c.tradeNo(), 128));
        p.setRequestKey(recordNo);
        p.setOfflineRequestHash(digest);
        p.setCreatedBy(c.actorNo());
        p.setUpdatedBy(c.actorNo());
        try {
            payments.insert(p);
        } catch (DuplicateKeyException race) {
            throw conflict();
        }
        bump(o, c.actorNo());
        return view(order(c.scope(), o.getOrderNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Payable reverse(Reverse c) {
        requireScope(c.scope());
        ref(c.actorNo(), 32);
        ref(c.recordNo(), 32);
        OrdOrder o = existing(c.scope(), c.orderNo());
        OrdPayment p = payment(o.getTenantNo(), c.recordNo());
        if (p == null || !o.getOrderNo().equals(p.getOrderNo())) throw BizException.of(ErrorCode.NOT_FOUND);
        if (REVERSED.equals(p.getStatus())) return view(o);
        if (!unpaid(o) || !CONFIRMED.equals(p.getStatus())) throw conflict();
        if (payments.update(null, Wrappers.<OrdPayment>lambdaUpdate()
                .eq(OrdPayment::getId, p.getId()).eq(OrdPayment::getStatus, CONFIRMED)
                .set(OrdPayment::getStatus, REVERSED).set(OrdPayment::getCorrected, 1)
                .set(OrdPayment::getNote, opt(c.reason(), 400)).set(OrdPayment::getUpdatedBy, c.actorNo())
                .setSql("version = version + 1")) != 1) {
            throw conflict();
        }
        bump(o, c.actorNo());
        return view(order(c.scope(), o.getOrderNo()));
    }

    // —— 结清 ——

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Payable settle(Settle c) {
        requireScope(c.scope());
        ref(c.actorNo(), 32);
        OrdOrder o = existing(c.scope(), c.orderNo());
        if (PAID.equals(o.getStatus())) return view(o);
        if (!unpaid(o) || !Objects.equals(o.getVersion(), c.expectedVersion())) throw conflict();
        List<OrdSubOrder> subs = subsOf(o);
        long due = nz(o.getPayAmount());
        if (paid(o) != due || subs.stream().mapToLong(x -> nz(x.getPayAmount())).sum() != due) throw conflict();

        boolean offline = OFFLINE_DUE.equals(o.getStatus());
        String to = offline
                ? TradeStates.payment(o.getStatus(), PaymentEvent.OFFLINE_CONFIRMED, Actor.MERCHANT,
                        new PaymentContext(true, true, true, false))
                : TradeStates.payment(o.getStatus(), PaymentEvent.PAY_SUCCEEDED, Actor.CHANNEL,
                        new PaymentContext(false, true, true, false));
        List<OrdPayment> got = receipts(o).stream().filter(p -> CONFIRMED.equals(p.getStatus())).toList();
        Set<String> methods = new HashSet<>();
        got.forEach(p -> methods.add(p.getMethod()));
        long now = System.currentTimeMillis();
        var update = Wrappers.<OrdOrder>lambdaUpdate()
                .eq(OrdOrder::getId, o.getId()).eq(OrdOrder::getVersion, c.expectedVersion())
                .in(OrdOrder::getStatus, o.getStatus())
                .set(OrdOrder::getStatus, to).set(OrdOrder::getPaidAt, now)
                .set(OrdOrder::getPayChannel, methods.size() == 1 ? methods.iterator().next() : "MIXED")
                .set(OrdOrder::getReceiptProvenance, offline ? "MERCHANT_DECLARED" : "PAY_DOMAIN")
                .set(OrdOrder::getUpdatedBy, c.actorNo()).setSql("version = version + 1");
        if (offline) {
            update.set(OrdOrder::getOfflineConfirmedBy, c.actorNo()).set(OrdOrder::getOfflineConfirmedAt, now);
        } else if (got.size() == 1) {
            update.set(OrdOrder::getPayTradeNo, got.get(0).getTradeNo());
        }
        if (orders.update(null, update) != 1) throw TradeStates.lost();
        for (OrdSubOrder sub : subs) {
            boolean service = units.selectCount(Wrappers.<OrdFulfillmentUnit>lambdaQuery()
                    .eq(OrdFulfillmentUnit::getTenantNo, sub.getTenantNo())
                    .eq(OrdFulfillmentUnit::getSubOrderNo, sub.getSubOrderNo())) > 0;
            String next = TradeStates.order(sub.getStatus(), OrderEvent.PAY_CONFIRMED, Actor.SYSTEM,
                    OrderContext.authorizedOnly().withServiceClass(service));
            if (subOrders.update(null, Wrappers.<OrdSubOrder>lambdaUpdate()
                    .eq(OrdSubOrder::getId, sub.getId()).in(OrdSubOrder::getStatus, TradeStates.UNPAID)
                    .set(OrdSubOrder::getStatus, next).set(OrdSubOrder::getUpdatedBy, c.actorNo())
                    .setSql("version = version + 1")) != 1) {
                throw TradeStates.lost();
            }
        }
        return view(order(c.scope(), o.getOrderNo()));
    }

    // —— 内部 ——

    private void bump(OrdOrder o, String actorNo) {
        if (orders.update(null, Wrappers.<OrdOrder>lambdaUpdate()
                .eq(OrdOrder::getId, o.getId()).eq(OrdOrder::getVersion, o.getVersion())
                .set(OrdOrder::getUpdatedBy, actorNo).setSql("version = version + 1")) != 1) {
            throw conflict();
        }
    }

    private Payable view(OrdOrder o) {
        List<SubOrder> subs = subsOf(o).stream()
                .map(x -> new SubOrder(x.getSubOrderNo(), x.getStatus(), nz(x.getPayAmount()))).toList();
        List<Receipt> receipts = receipts(o).stream()
                .map(p -> new Receipt(p.getRecordNo(), p.getSource(), p.getMethod(), nz(p.getAmountMinor()), p.getStatus()))
                .toList();
        return new Payable(o.getOrderNo(), o.getStatus(), o.getCurrency(), nz(o.getPayAmount()), paid(o),
                o.getVersion() == null ? 0 : o.getVersion(), subs, receipts);
    }

    private long paid(OrdOrder o) {
        return receipts(o).stream().filter(p -> CONFIRMED.equals(p.getStatus())).mapToLong(p -> nz(p.getAmountMinor())).sum();
    }

    private List<OrdPayment> receipts(OrdOrder o) {
        return payments.selectList(Wrappers.<OrdPayment>lambdaQuery()
                .eq(OrdPayment::getTenantNo, o.getTenantNo()).eq(OrdPayment::getStoreNo, o.getStoreNo())
                .eq(OrdPayment::getOrderNo, o.getOrderNo()).orderByAsc(OrdPayment::getId));
    }

    private List<OrdSubOrder> subsOf(OrdOrder o) {
        return subOrders.selectList(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getTenantNo, o.getTenantNo()).eq(OrdSubOrder::getOrderNo, o.getOrderNo())
                .orderByAsc(OrdSubOrder::getId));
    }

    private Set<String> subNos(OrdOrder o) {
        Set<String> out = new HashSet<>();
        subsOf(o).forEach(x -> out.add(x.getSubOrderNo()));
        return out;
    }

    private String currency(List<OrdSubOrder> subs) {
        Set<String> found = new HashSet<>();
        for (OrdSubOrder sub : subs) {
            if (sub.getQuoteNo() == null) continue;
            OrdPriceQuote q = quotes.selectOne(Wrappers.<OrdPriceQuote>lambdaQuery()
                    .eq(OrdPriceQuote::getTenantNo, sub.getTenantNo()).eq(OrdPriceQuote::getQuoteNo, sub.getQuoteNo()));
            if (q != null && q.getCurrency() != null) found.add(q.getCurrency());
        }
        if (found.size() > 1) throw conflict();
        return found.isEmpty() ? null : found.iterator().next();
    }

    private static String same(List<OrdSubOrder> subs, Function<OrdSubOrder, String> f) {
        String first = f.apply(subs.get(0));
        for (OrdSubOrder s : subs) {
            if (!Objects.equals(first, f.apply(s))) return null;
        }
        return first;
    }

    private boolean unpaid(OrdOrder o) {
        return OFFLINE_DUE.equals(o.getStatus()) || TradeStates.UNPAID.contains(o.getStatus());
    }

    private OrdOrder existing(Scope s, String orderNo) {
        ref(orderNo, 32);
        OrdOrder o = order(s, orderNo);
        if (o == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return o;
    }

    private OrdOrder order(Scope s, String orderNo) {
        return orders.selectOne(Wrappers.<OrdOrder>lambdaQuery()
                .eq(OrdOrder::getTenantNo, s.tenantNo()).eq(OrdOrder::getOrderNo, orderNo)
                .eq(OrdOrder::getEntityNo, s.entityNo()).eq(OrdOrder::getStoreNo, s.storeNo()));
    }

    private OrdPayment payment(String tenantNo, String recordNo) {
        return payments.selectOne(Wrappers.<OrdPayment>lambdaQuery()
                .eq(OrdPayment::getTenantNo, tenantNo).eq(OrdPayment::getRecordNo, recordNo));
    }

    private static String hash30(String text) {
        return hash64(text).substring(0, 30);
    }

    private static String hash64(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void requireScope(Scope s) {
        if (s == null) throw bad();
        ref(s.tenantNo(), 32);
        ref(s.entityNo(), 32);
        ref(s.storeNo(), 32);
    }

    private static void ref(String v, int max) {
        if (v == null || v.isBlank() || v.length() > max) throw bad();
    }

    private static String opt(String v, int max) {
        if (v != null && v.length() > max) throw bad();
        return v;
    }

    private static long nz(Long v) {
        return v == null ? 0 : v;
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}
