package ai.neargo.shop.payclient.port;

import ai.neargo.shop.common.BizException;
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
import ai.neargo.shop.spi.pay.PaymentPort;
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
 * <p>一期借用 {@code MALL_ORDER}（用户 2026-12-10 J-2）：outOrderNo 是尝试号（TPA…），结果推送据此分流到门店销售单。
 * 订单改造 C3：建单的业务类型由 {@code shop.pay.terminal.biz-type} 定，{@code STORE_ORDER}（near-pay C1 起认得，事件发到
 * {@code STORE_ORDER} 目的地，ai-shop C2 接收）或 {@code MALL_ORDER}（缺省，与之前逐字相同）。near-pay 查单、关单要带建单时的
 * 业务类型，这里不记每笔用的是哪种：先按当前配置查，查不到再按另一种查一次，切换前后建的尝试都能查到、关掉。
 * 只建单不发起：终端刷卡时 near-pay 自己开卡片尝试，这里调 {@code /start} 反而可能开出别的支付形态。
 */
@Component
@ConditionalOnProperty(name = "shop.pay.acquiring.mode", havingValue = "v2")
public class AcquiringStoreTerminalPaymentPort implements StoreTerminalPaymentPort {

    private static final Logger log = LoggerFactory.getLogger(AcquiringStoreTerminalPaymentPort.class);
    static final String STORE_ORDER = "STORE_ORDER";
    static final String BIZ_TYPE_PROPERTY = "shop.pay.terminal.biz-type";
    private static final Set<String> PAID = Set.of("SUCCEEDED", "PARTIALLY_REFUNDED", "REFUNDED");
    private static final String NOT_FOUND = "PAY_ORDER_NOT_FOUND";

    private final AcquiringOrderApi api;
    private final PaySourceLinkApi sourceLinks;
    private final String sourceScope;
    private final Map<String, String> credentials;
    /** 建单用的业务类型；查单、关单查不到时退回 {@link #other} */
    private final String bizType;
    private final String other;

    @Autowired
    public AcquiringStoreTerminalPaymentPort(AcquiringOrderApi api, PaySourceLinkApi sourceLinks,
                                             ObjectProvider<StoreSyncProperties> storeSync, Environment env) {
        this(api, sourceLinks,
                storeSync.getIfAvailable() == null ? "MAIN" : storeSync.getIfAvailable().sourceScope(),
                NearPayClients.credentials(env), env.getProperty(BIZ_TYPE_PROPERTY, PaymentPort.MALL_ORDER));
    }

    AcquiringStoreTerminalPaymentPort(AcquiringOrderApi api, PaySourceLinkApi sourceLinks, String sourceScope,
                                      Map<String, String> credentials) {
        this(api, sourceLinks, sourceScope, credentials, PaymentPort.MALL_ORDER);
    }

    AcquiringStoreTerminalPaymentPort(AcquiringOrderApi api, PaySourceLinkApi sourceLinks, String sourceScope,
                                      Map<String, String> credentials, String bizType) {
        if (!PaymentPort.MALL_ORDER.equals(bizType) && !STORE_ORDER.equals(bizType)) {
            throw new IllegalStateException(BIZ_TYPE_PROPERTY + " must be MALL_ORDER or STORE_ORDER: " + bizType);
        }
        this.api = api;
        this.sourceLinks = sourceLinks;
        this.sourceScope = sourceScope;
        this.credentials = Map.copyOf(credentials);
        this.bizType = bizType;
        this.other = STORE_ORDER.equals(bizType) ? PaymentPort.MALL_ORDER : STORE_ORDER;
    }

    @Override
    public Created create(Create r) {
        // near-pay 对 TWD 只收整数元（G4）
        if ("TWD".equals(r.currency()) && r.amountMinor() % 100 != 0) throw BizException.of(ErrorCode.BAD_REQUEST);
        Owner owner = owner(r.entityNo(), r.storeNo());
        var cmd = new CreateOrder(bizType, r.subOrderNo(), r.attemptNo(), owner, r.amountMinor(), r.currency(),
                r.subject(), r.expireAt().toEpochMilli(), r.terminalNo(), r.operatorNo(),
                // 06 号契约 §7.9：刷卡不带（空 = CARD，请求与之前逐字相同），钱包带 WALLET_QR；门店没开通 near-pay 回 70045
                CARD.equals(r.method()) ? null : r.method());
        String app = AcquiringCallers.appOf(bizType);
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
        Owner owner = owner(entityNo, storeNo);
        PortResult<OrderView> r = eitherType(type -> {
            var q = new OrderQuery(type, payOrderNo, payOrderNo == null ? attemptNo : null, owner);
            return call((app, credential, source) -> api.query(app, credential, source, q));
        });
        if (NOT_FOUND.equals(r.errorCode())) return Optional.empty();
        if (r.errorCode() != null) throw rejected("query", attemptNo, r.errorCode());
        return Optional.of(payment(checked(r.value(), payOrderNo, attemptNo)));
    }

    @Override
    public Optional<Payment> close(String entityNo, String storeNo, String payOrderNo, String attemptNo) {
        Owner owner = owner(entityNo, storeNo);
        PortResult<OrderView> r = eitherType(type -> {
            var cmd = new CloseOrder(type, payOrderNo, payOrderNo == null ? attemptNo : null, owner);
            return call((app, credential, source) -> api.close(app, credential, source, cmd));
        });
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

    /** 先按当前配置的业务类型，near-pay 说没有这张单再按另一种（切换前建的尝试）；两种都没有才是真没有 */
    private PortResult<OrderView> eitherType(java.util.function.Function<String, PortResult<OrderView>> byType) {
        PortResult<OrderView> r = byType.apply(bizType);
        return NOT_FOUND.equals(r.errorCode()) ? byType.apply(other) : r;
    }

    private PortResult<OrderView> call(Call call) {
        // MALL_ORDER、STORE_ORDER 在 near-pay 是同一个调用方（MALL）
        String app = AcquiringCallers.appOf(bizType);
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
