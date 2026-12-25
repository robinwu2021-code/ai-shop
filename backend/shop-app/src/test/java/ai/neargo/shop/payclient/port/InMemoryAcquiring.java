package ai.neargo.shop.payclient.port;

import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.pay.client.AcquiringOrderApi;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.payclient.PaySourceLinkApi;
import ai.neargo.shop.spi.pay.PaymentPort;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.mockito.Mockito;

/**
 * 进程内的 near-pay 收单 v2 接口，规则照 near-pay {@code InternalOrderEntry} / {@code StartPaymentUseCase}：
 * 同调用方 × 业务类型 × 订单号一张单，内容不同拒绝；有未决尝试就复用；已付、已关的不能再发起；关单只关未付的。
 */
public final class InMemoryAcquiring implements AcquiringOrderApi {

    private static final class Order {
        CreateOrder cmd;
        String no;
        String status = "CREATED";
        String method;
        final List<AttemptView> attempts = new ArrayList<>();
    }

    private final Map<String, Order> orders = new LinkedHashMap<>();
    /** 接下来几次发起：渠道受理了，但调用方等不到应答 */
    public int loseStartReplies;

    public final AcquiringPaymentInitiationPort initiation;
    public final AcquiringPaymentPort payments;
    public final AcquiringPayOrderPort payOrders;

    public InMemoryAcquiring(String industryBizType, PaymentPort refunds) {
        var links = Mockito.mock(PaySourceLinkApi.class);
        Mockito.when(links.status(Mockito.anyString(), Mockito.anyString()))
                .thenReturn(new PaySourceLinkApi.Status("APPROVED", "PM1", "VERIFIED", null, null));
        var credentials = Map.of("MALL", "cred");
        initiation = new AcquiringPaymentInitiationPort(this, links, "MAIN", credentials,
                new CashSteps(new TaiwanMarketPort()), Clock.systemUTC(),
                Duration.ofMinutes(30), industryBizType, no -> List.of());
        payments = new AcquiringPaymentPort(this, initiation, credentials, industryBizType);
        payOrders = new AcquiringPayOrderPort(this, refunds, credentials);
    }

    public int orderCount() {
        return orders.size();
    }

    public int attemptCount(String outOrderNo) {
        return find(outOrderNo).attempts.size();
    }

    public String status(String outOrderNo) {
        return find(outOrderNo).status;
    }

    public String bizType(String outOrderNo) {
        return find(outOrderNo).cmd.bizType();
    }

    public CreateOrder command(String outOrderNo) {
        return find(outOrderNo).cmd;
    }

    /** 顾客在渠道付完 */
    public void pay(String outOrderNo) {
        pay(outOrderNo, null);
    }

    /** @param method near-pay 查单回的付款方式；没声明的产品为空 */
    public void pay(String outOrderNo, String method) {
        Order o = find(outOrderNo);
        o.method = method;
        o.status = "SUCCEEDED";
        o.attempts.add(with(o.attempts.removeLast(), "SUCCEEDED"));
    }

    @Override
    public PortResult<OrderView> create(String caller, String credential, String source, CreateOrder c) {
        String key = caller + "|" + c.bizType() + "|" + c.outOrderNo();
        Order o = orders.get(key);
        if (o == null) {
            o = new Order();
            o.cmd = c;
            o.no = "PO" + (orders.size() + 1);
            orders.put(key, o);
        } else if (o.cmd.amountMinor() != c.amountMinor() || !Objects.equals(o.cmd.owner(), c.owner())
                || !Objects.equals(o.cmd.currency(), c.currency())) {
            return PortResult.rejected("PAY_ORDER_CONFLICT", List.of());
        }
        return PortResult.ok(view(o));
    }

    @Override
    public PortResult<StartView> start(String caller, String credential, String source, StartOrder c) {
        Order o = locate(caller, c.bizType(), c.payOrderNo(), null);
        if (o == null) return PortResult.rejected("PAY_ORDER_NOT_FOUND", List.of());
        if (!open(o)) return PortResult.rejected("PAY_ORDER_STATE", List.of());
        if (o.attempts.isEmpty() || "FAILED".equals(o.attempts.getLast().status())) {
            int n = o.attempts.size() + 1;
            o.attempts.add(new AttemptView(o.no + "-PAY" + n, o.no + "-RQ" + n, "CH", "PROCESSING",
                    o.cmd.amountMinor(), o.cmd.currency(), "ACCEPTED", c.platformProduct()));
        }
        o.status = "AWAITING_PAYMENT";
        if (loseStartReplies > 0) {
            loseStartReplies--;
            throw new IllegalStateException("start reply lost");
        }
        return PortResult.ok(new StartView(view(o), o.attempts.getLast(), "ACCEPTED",
                Map.of("url", "https://pay.example/" + o.attempts.getLast().outTradeNo())));
    }

    @Override
    public PortResult<OrderView> query(String caller, String credential, String source, OrderQuery q) {
        Order o = locate(caller, q.bizType(), q.payOrderNo(), q.outOrderNo());
        return o == null ? PortResult.rejected("PAY_ORDER_NOT_FOUND", List.of()) : PortResult.ok(view(o));
    }

    @Override
    public PortResult<OrderView> close(String caller, String credential, String source, CloseOrder c) {
        Order o = locate(caller, c.bizType(), c.payOrderNo(), c.outOrderNo());
        if (o == null) return PortResult.rejected("PAY_ORDER_NOT_FOUND", List.of());
        if (open(o)) o.status = "CLOSED";
        return PortResult.ok(view(o));
    }

    private static boolean open(Order o) {
        return "CREATED".equals(o.status) || "AWAITING_PAYMENT".equals(o.status);
    }

    private Order locate(String caller, String bizType, String payOrderNo, String outOrderNo) {
        return orders.entrySet().stream().filter(e -> e.getKey().startsWith(caller + "|" + bizType + "|"))
                .map(Map.Entry::getValue)
                .filter(o -> payOrderNo != null ? o.no.equals(payOrderNo) : o.cmd.outOrderNo().equals(outOrderNo))
                .findFirst().orElse(null);
    }

    private Order find(String outOrderNo) {
        return orders.values().stream().filter(o -> o.cmd.outOrderNo().equals(outOrderNo)).findFirst().orElseThrow();
    }

    private static AttemptView with(AttemptView a, String status) {
        return new AttemptView(a.paymentNo(), a.outTradeNo(), a.payChannel(), status, a.amountMinor(), a.currency(),
                a.dispatchStatus(), a.platformProduct());
    }

    private static OrderView view(Order o) {
        return new OrderView(o.no, o.cmd.bizType(), o.cmd.bizNo(), o.cmd.outOrderNo(), o.cmd.owner(), o.status,
                o.cmd.amountMinor(), o.cmd.currency(), "SUCCEEDED".equals(o.status) ? o.cmd.amountMinor() : 0,
                List.copyOf(o.attempts), o.attempts.isEmpty() ? null : o.attempts.getLast().platformProduct(),
                null, null, null, null, null, null, o.method);
    }
}
