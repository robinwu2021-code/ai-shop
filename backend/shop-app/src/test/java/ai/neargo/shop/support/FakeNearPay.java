package ai.neargo.shop.support;

import ai.neargo.shop.spi.settle.OrdinaryPaymentInitiationPort;
import ai.neargo.shop.spi.settle.OrdinaryPaymentPort;
import ai.neargo.shop.spi.settle.SettlePort;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * 进程内的假 near-pay：普通收款的发起与成功查询。
 *
 * <p>主应用不再内嵌支付域（2026-12-03），收款只经 near-pay 的 HTTP 接口。测试里没有 near-pay 进程，
 * 这里顶替 {@link OrdinaryPaymentInitiationPort} 与 {@link OrdinaryPaymentPort} 的远程实现（{@link Primary}），
 * 业务代码一行不变：下单 → {@code /mp/order/{no}/pay} 发起 → {@link #markPaid} 模拟顾客付完 →
 * {@code /mp/order/{no}/pay-result} 回查转已支付。0 元单（FREE）发起即成功，与 near-pay 一致。
 */
@Primary
@Component
public class FakeNearPay implements OrdinaryPaymentInitiationPort, OrdinaryPaymentPort {

    private final AtomicLong seq = new AtomicLong();
    private final List<Attempt> attempts = new ArrayList<>();

    @Override
    public synchronized SettlePort.PayInitResult initiate(SettlePort.PaymentOpen request) {
        Attempt opened = open(request);
        if ("FREE".equals(request.payChannel()) && request.amountMinor() == 0L) {
            settle(opened);
        }
        return new SettlePort.PayInitResult(true, opened.outTradeNo(), request.payChannel(),
                Map.of("outTradeNo", opened.outTradeNo(), "prepayId", "fake-prepay-" + opened.outTradeNo()), null);
    }

    @Override
    public synchronized Attempt open(SettlePort.PaymentOpen request) {
        long n = seq.incrementAndGet();
        Attempt a = new Attempt("FNP-" + n, "FNPOUT-" + n, request.orderNo(), request.userNo(),
                request.entityNo(), request.payChannel(), null, request.amountMinor(),
                request.currency(), "PENDING", null);
        attempts.add(a);
        return a;
    }

    @Override
    public synchronized Lookup query(Reference reference) {
        return lookup(find(a -> a.outTradeNo().equals(reference.outTradeNo())
                && a.orderNo().equals(reference.orderNo()) && a.userNo().equals(reference.userNo())));
    }

    @Override
    public Lookup refresh(Reference reference) {
        return query(reference);
    }

    @Override
    public synchronized Lookup success(OrderReference reference) {
        return lookup(find(a -> a.orderNo().equals(reference.orderNo()) && a.userNo().equals(reference.userNo())
                && "SUCCESS".equals(a.status())));
    }

    @Override
    public synchronized ChannelEvidence queryChannel(Reference reference) {
        return find(a -> a.outTradeNo().equals(reference.outTradeNo()))
                .map(a -> new ChannelEvidence(a.outTradeNo(),
                        "SUCCESS".equals(a.status()) ? ChannelStatus.PAID : ChannelStatus.UNPAID,
                        a.amountMinor(), a.currency(), a.tradeNo()))
                .orElse(new ChannelEvidence(reference.outTradeNo(), ChannelStatus.NOT_FOUND, null, null, null));
    }

    /** 顾客在渠道付完：订单最近一笔待支付的收款转成功，返回渠道交易号。没有待支付的收款返回 null。 */
    public synchronized String markPaid(String orderNo) {
        return find(a -> a.orderNo().equals(orderNo) && "PENDING".equals(a.status()))
                .map(this::settle).map(Attempt::tradeNo).orElse(null);
    }

    /** 按商户单号（near-pay 的 outTradeNo）把待支付的收款转成功；找不到或已不是待支付返回 false。 */
    public synchronized boolean markPaidByOutTradeNo(String outTradeNo) {
        return find(a -> a.outTradeNo().equals(outTradeNo) && "PENDING".equals(a.status()))
                .map(this::settle).isPresent();
    }

    /** 订单最近一笔已成功的收款；没有返回 null。 */
    public synchronized Attempt paid(String orderNo) {
        return find(a -> a.orderNo().equals(orderNo) && "SUCCESS".equals(a.status())).orElse(null);
    }

    /** 订单最近一笔收款的商户单号（near-pay 的 outTradeNo）。 */
    public synchronized Optional<String> outTradeNo(String orderNo) {
        return find(a -> a.orderNo().equals(orderNo)).map(Attempt::outTradeNo);
    }

    /**
     * 支付成功通知：按商户单号找收款，老用例直接拿订单号当商户单号的也认。已成功的原样返回（渠道重推）；
     * near-pay 上还没有这笔收款时由 {@code opener} 按订单开一笔再转成功。找不到也开不出返回 null。
     */
    public synchronized Attempt confirm(String key, String tradeNo,
                                        java.util.function.Function<String, SettlePort.PaymentOpen> opener) {
        Optional<Attempt> found = find(a -> a.outTradeNo().equals(key));
        if (found.isEmpty()) found = find(a -> a.orderNo().equals(key) && "SUCCESS".equals(a.status()));
        if (found.isEmpty()) found = find(a -> a.orderNo().equals(key) && "PENDING".equals(a.status()));
        if (found.isEmpty()) {
            SettlePort.PaymentOpen open = opener.apply(key);
            if (open == null) return null;
            found = Optional.of(open(open));
        }
        Attempt a = found.get();
        return "SUCCESS".equals(a.status()) ? a : settle(a, tradeNo == null ? "TX-" + a.outTradeNo() : tradeNo);
    }

    private Attempt settle(Attempt a) {
        return settle(a, "TX-" + a.outTradeNo());
    }

    private Attempt settle(Attempt a, String tradeNo) {
        Attempt paid = new Attempt(a.paymentNo(), a.outTradeNo(), a.orderNo(), a.userNo(), a.entityNo(),
                a.payChannel(), tradeNo, a.amountMinor(), a.currency(), "SUCCESS", null);
        attempts.set(attempts.indexOf(a), paid);
        return paid;
    }

    private Optional<Attempt> find(java.util.function.Predicate<Attempt> match) {
        for (int i = attempts.size() - 1; i >= 0; i--) {
            if (match.test(attempts.get(i))) return Optional.of(attempts.get(i));
        }
        return Optional.empty();
    }

    private static Lookup lookup(Optional<Attempt> found) {
        return found.map(a -> new Lookup(true, a)).orElse(new Lookup(false, null));
    }
}
