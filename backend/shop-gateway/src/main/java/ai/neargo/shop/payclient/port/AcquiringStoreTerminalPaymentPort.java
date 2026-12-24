package ai.neargo.shop.payclient.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.pay.client.AcquiringOrderApi;
import ai.neargo.shop.pay.client.AcquiringOrderApi.CloseOrder;
import ai.neargo.shop.pay.client.AcquiringOrderApi.CreateOrder;
import ai.neargo.shop.pay.client.AcquiringOrderApi.OrderQuery;
import ai.neargo.shop.pay.client.AcquiringOrderApi.OrderView;
import ai.neargo.shop.pay.client.AcquiringOrderApi.Owner;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.payclient.PaySourceLinkApi;
import ai.neargo.shop.payclient.nearpay.NearPayClients;
import ai.neargo.shop.spi.pay.CallSourceCodec;
import ai.neargo.shop.spi.pay.CallSources;
import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCalls;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 指定终端收款走 near-pay 收单库新链路（TDD-门店销售单指定终端收款 §2）。
 *
 * <p>业务类型固定 {@code STORE_ORDER}（28 号 AS2）：{@code bizNo} 是门店订单号，{@code outOrderNo} 是尝试号（TPA…），
 * 结果推送据尝试号分流到门店销售单。
 * 只建单不发起：终端刷卡时 near-pay 自己开卡片尝试，这里调 {@code /start} 反而可能开出别的支付形态。
 */
@Component
@ConditionalOnProperty(name = "shop.pay.acquiring.mode", havingValue = "v2")
public class AcquiringStoreTerminalPaymentPort implements StoreTerminalPaymentPort {

    private static final Logger log = LoggerFactory.getLogger(AcquiringStoreTerminalPaymentPort.class);
    static final String STORE_ORDER = "STORE_ORDER";
    private static final Set<String> PAID = Set.of("SUCCEEDED", "PARTIALLY_REFUNDED", "REFUNDED");
    private static final String NOT_FOUND = "PAY_ORDER_NOT_FOUND";

    private final AcquiringOrderApi api;
    private final PaySourceLinkApi sourceLinks;
    private final String sourceScope;
    private final Map<String, String> credentials;
    private final CashSteps cashSteps;

    @Autowired
    public AcquiringStoreTerminalPaymentPort(AcquiringOrderApi api, PaySourceLinkApi sourceLinks,
                                             ObjectProvider<StoreSyncProperties> storeSync, Environment env,
                                             CashSteps cashSteps) {
        this(api, sourceLinks,
                storeSync.getIfAvailable() == null ? "MAIN" : storeSync.getIfAvailable().sourceScope(),
                NearPayClients.credentials(env), cashSteps);
    }

    AcquiringStoreTerminalPaymentPort(AcquiringOrderApi api, PaySourceLinkApi sourceLinks, String sourceScope,
                                      Map<String, String> credentials, CashSteps cashSteps) {
        this.api = api;
        this.sourceLinks = sourceLinks;
        this.sourceScope = sourceScope;
        this.credentials = Map.copyOf(credentials);
        this.cashSteps = cashSteps;
    }

    @Override
    public Created create(Create r) {
        // near-pay 对 TWD 只收整数元（G4）
        if (!cashSteps.onStep(r.amountMinor(), r.currency())) throw BizException.of(ErrorCode.BAD_REQUEST);
        Owner owner = owner(r.entityNo(), r.storeNo());
        var cmd = new CreateOrder(STORE_ORDER, r.subOrderNo(), r.attemptNo(), owner, r.amountMinor(), r.currency(),
                r.subject(), r.expireAt().toEpochMilli(), r.terminalNo(), r.operatorNo(),
                // 06 号契约 §7.9：刷卡不带（空 = CARD，请求与之前逐字相同），钱包带 WALLET_QR；门店没开通 near-pay 回 70045
                CARD.equals(r.method()) ? null : r.method());
        String app = AcquiringCallers.appOf(STORE_ORDER);
        String credential = AcquiringCallers.credential(credentials, app);
        String source = CallSourceCodec.encode(CallSources.current());
        PortResult<OrderView> created = ServiceCalls.call(ServiceName.PAY, () -> api.create(app, credential, source, cmd));
        if (created.errorCode() != null) {
            log.warn("[terminal-payment] near-pay 拒绝建单 attempt={} terminal={} code={}",
                    r.attemptNo(), r.terminalNo(), created.errorCode());
            return new Created(null, created.errorCode());
        }
        OrderView v = created.value();
        if (v == null || !r.attemptNo().equals(v.outOrderNo())) throw new IllegalStateException("PAY_REMOTE_REFERENCE_CONFLICT");
        return new Created(payment(v), null);
    }

    @Override
    public Optional<Payment> query(String entityNo, String storeNo, String payOrderNo, String attemptNo) {
        return query(entityNo, storeNo, payOrderNo, attemptNo, false);
    }

    @Override
    public Optional<Payment> query(String entityNo, String storeNo, String payOrderNo, String attemptNo, boolean refresh) {
        Owner owner = owner(entityNo, storeNo);
        PortResult<OrderView> r = call((app, credential, source) -> api.query(app, credential, source,
                new OrderQuery(STORE_ORDER, payOrderNo, payOrderNo == null ? attemptNo : null, owner, refresh ? true : null)));
        if (NOT_FOUND.equals(r.errorCode())) return Optional.empty();
        if (r.errorCode() != null) throw rejected("query", attemptNo, r.errorCode());
        return Optional.of(payment(checked(r.value(), payOrderNo, attemptNo)));
    }

    @Override
    public Optional<Payment> close(String entityNo, String storeNo, String payOrderNo, String attemptNo) {
        Owner owner = owner(entityNo, storeNo);
        PortResult<OrderView> r = call((app, credential, source) -> api.close(app, credential, source,
                new CloseOrder(STORE_ORDER, payOrderNo, payOrderNo == null ? attemptNo : null, owner)));
        // PAY_ORDER_STATE：near-pay 补查结果不明，暂不能关；稍后由补偿任务再试
        if ("PAY_ORDER_STATE".equals(r.errorCode())) return Optional.empty();
        // 建单没到达支付服务（CREATING / UNKNOWN 撤回）：明确告诉调用方「没有这张单」，由它按宽限期决定是否释放
        if (NOT_FOUND.equals(r.errorCode())) return Optional.of(Payment.notFound(payOrderNo, attemptNo));
        if (r.errorCode() != null) throw rejected("close", attemptNo, r.errorCode());
        return Optional.of(payment(checked(r.value(), payOrderNo, attemptNo)));
    }

    /**
     * 支付服务的业务拒绝。不用 {@code ErrorCode.valueOf}：没登记的码会抛 IllegalArgumentException，被调用方当成
     * 「不可达」，撤回就停在 CLOSING。已登记的码原样透出，没登记的一律 {@code PAY_CHANNEL_UNAVAILABLE}（原码进日志）。
     */
    private static BizException rejected(String action, String attemptNo, String code) {
        ErrorCode known = java.util.Arrays.stream(ErrorCode.values()).filter(c -> c.name().equals(code)).findFirst()
                .orElse(null);
        if (known == null) {
            log.warn("[terminal-payment] near-pay {} 回了未登记的错误码 attempt={} code={}", action, attemptNo, code);
        }
        return BizException.of(known == null ? ErrorCode.PAY_CHANNEL_UNAVAILABLE : known);
    }

    private interface Call {
        PortResult<OrderView> run(String app, String credential, String source);
    }

    private PortResult<OrderView> call(Call call) {
        String app = AcquiringCallers.appOf(STORE_ORDER);
        String credential = AcquiringCallers.credential(credentials, app);
        String source = CallSourceCodec.encode(CallSources.current());
        return ServiceCalls.call(ServiceName.PAY, () -> call.run(app, credential, source));
    }

    private static OrderView checked(OrderView v, String payOrderNo, String attemptNo) {
        if (v == null || payOrderNo != null && !payOrderNo.equals(v.payOrderNo())
                || payOrderNo == null && !attemptNo.equals(v.outOrderNo())) {
            throw new IllegalStateException("PAY_REMOTE_REFERENCE_CONFLICT");
        }
        return v;
    }

    /** 平台商户号取主体来源关联的 merchantRef（同 {@link AcquiringPaymentInitiationPort}） */
    private Owner owner(String entityNo, String storeNo) {
        PaySourceLinkApi.Status status = ServiceCalls.call(ServiceName.PAY, () -> sourceLinks.status(sourceScope, entityNo));
        if (status == null || status.merchantRef() == null || status.merchantRef().isBlank()) {
            throw BizException.of(ErrorCode.PAY_CHANNEL_UNAVAILABLE);
        }
        return new Owner(status.merchantRef(), storeNo);
    }

    private static Payment payment(OrderView v) {
        boolean paid = PAID.contains(v.status());
        String status = paid ? "SUCCEEDED" : "CLOSED".equals(v.status()) ? "CLOSED" : "PENDING";
        return new Payment(v.payOrderNo(), v.outOrderNo(), v.bizNo(), v.owner() == null ? null : v.owner().storeNo(),
                status, v.amountMinor(), v.paidMinor(), v.currency(), v.platformProduct(),
                // 契约 §3.2：渠道交易号取顶层 channelTradeNo；attempts[].outTradeNo 是 near-pay 发给渠道的请求号，不用
                paid ? v.channelTradeNo() : null, v.status(), v.authCode(),
                v.card() == null ? null : new Card(v.card().brand(), v.card().last4(), v.card().entryMode()),
                v.paidAt(), v.refundedMinor(), v.terminalNo(), v.paymentMethod());
    }
}
