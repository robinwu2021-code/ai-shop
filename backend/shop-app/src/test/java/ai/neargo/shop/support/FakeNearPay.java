package ai.neargo.shop.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.CallSource;
import ai.neargo.shop.spi.pay.PaymentPort;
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
 *
 * <p>也顶替支付单入口 {@link PaymentPort}（{@code /internal/pay/v1/payments}）：建单按调用方单号幂等，
 * 查单 / 关单按该订单的收款状态回答；退款找得到单、业务类型也对就直接成功，否则与 near-pay 一样回 PAY_ORDER_NOT_FOUND。
 */
@Primary
@Component
public class FakeNearPay implements OrdinaryPaymentInitiationPort, OrdinaryPaymentPort, PaymentPort {

    private final AtomicLong seq = new AtomicLong();
    private final List<Attempt> attempts = new ArrayList<>();
    private final Map<String, String> payOrders = new java.util.HashMap<>();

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

    /** 渠道把订单已成功的收款判为失败（对账冲正）：此后按订单查不到成功收款。 */
    public synchronized void revoke(String orderNo) {
        find(a -> a.orderNo().equals(orderNo) && "SUCCESS".equals(a.status())).ifPresent(a ->
                attempts.set(attempts.indexOf(a), new Attempt(a.paymentNo(), a.outTradeNo(), a.orderNo(), a.userNo(),
                        a.entityNo(), a.payChannel(), a.tradeNo(), a.amountMinor(), a.currency(), "FAILED", null)));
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

    @Override
    public synchronized PaymentHandle createPayment(InternalCreatePaymentCmd cmd) {
        String no = payOrders.computeIfAbsent(cmd.bizType() + ":" + cmd.outOrderNo(), k -> "FPO-" + seq.incrementAndGet());
        return handle(no, cmd.outOrderNo());
    }

    @Override
    public synchronized PaymentHandle queryPayment(String bizType, String payOrderNo, CallSource source) {
        return orderOf(bizType, payOrderNo).map(orderNo -> handle(payOrderNo, orderNo)).orElse(null);
    }

    @Override
    public synchronized PaymentHandle closePayment(String bizType, String outOrderNo, String reason, CallSource source) {
        String no = payOrders.get(bizType + ":" + outOrderNo);
        if (no == null) return null;
        PaymentHandle h = handle(no, outOrderNo);
        return "SUCCEEDED".equals(h.status()) ? h : new PaymentHandle(null, no, "CLOSED");
    }

    @Override
    public PaymentHandle cancelPayment(String bizType, String outOrderNo, String reason, CallSource source) {
        return closePayment(bizType, outOrderNo, reason, source);
    }

    @Override
    public synchronized RefundHandle requestRefund(InternalRefundCmd cmd) {
        if (orderOf(cmd.bizType(), cmd.payOrderNo()).isEmpty()) throw BizException.of(ErrorCode.PAY_ORDER_NOT_FOUND);
        return new RefundHandle("FPR-" + seq.incrementAndGet(), "SUCCEEDED", null);
    }

    /** 这种业务类型下，支付单是哪张订单的。真的 near-pay 里支付单号就是收款的商户单号，这里是两套号，都认 */
    private Optional<String> orderOf(String bizType, String payOrderNo) {
        String paidOrder = find(a -> a.outTradeNo().equals(payOrderNo)).map(Attempt::orderNo).orElse(null);
        String prefix = bizType + ":";
        return payOrders.entrySet().stream().filter(e -> e.getKey().startsWith(prefix))
                .filter(e -> e.getValue().equals(payOrderNo) || e.getKey().equals(prefix + paidOrder))
                .map(e -> e.getKey().substring(prefix.length())).findFirst();
    }

    private PaymentHandle handle(String payOrderNo, String orderNo) {
        boolean paid = find(a -> a.orderNo().equals(orderNo) && "SUCCESS".equals(a.status())).isPresent();
        return new PaymentHandle(null, payOrderNo, paid ? "SUCCEEDED" : "PENDING");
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
