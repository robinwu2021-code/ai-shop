package ai.neargo.shop.payclient.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.pay.client.AcquiringOrderApi;
import ai.neargo.shop.pay.client.AcquiringOrderApi.CreateOrder;
import ai.neargo.shop.pay.client.AcquiringOrderApi.Owner;
import ai.neargo.shop.pay.client.AcquiringOrderApi.StartOrder;
import ai.neargo.shop.pay.client.AcquiringOrderApi.StartView;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.payclient.PaySourceLinkApi;
import ai.neargo.shop.payclient.nearpay.NearPayClients;
import ai.neargo.shop.spi.pay.CallSourceCodec;
import ai.neargo.shop.spi.pay.CallSources;
import ai.neargo.shop.spi.pay.PayInstruction;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.spi.settle.OrdinaryPaymentInitiationPort;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCalls;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 付款发起走 near-pay 收单库新链路：建支付单（按订单号幂等）→ 发起（TDD-订单支付改走near-pay收单v2）。
 *
 * <p>ai-shop 端口里的「我方支付单号」（{@code outTradeNo}）取 near-pay 的 {@code payOrderNo}（D2）：
 * 建单即有、多次尝试不变。渠道单号属于某一次尝试，不对外。
 */
@Component
@ConditionalOnProperty(name = "shop.pay.acquiring.mode", havingValue = "v2")
public class AcquiringPaymentInitiationPort implements OrdinaryPaymentInitiationPort {

    private static final Logger log = LoggerFactory.getLogger(AcquiringPaymentInitiationPort.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BIZ_TYPE = PaymentPort.MALL_ORDER;

    private final AcquiringOrderApi api;
    private final PaySourceLinkApi sourceLinks;
    private final String sourceScope;
    private final Map<String, String> credentials;
    private final Clock clock;
    private final Duration orderTtl;

    @Autowired
    public AcquiringPaymentInitiationPort(AcquiringOrderApi api, PaySourceLinkApi sourceLinks,
                                          ObjectProvider<StoreSyncProperties> storeSync, Environment env) {
        this(api, sourceLinks,
                storeSync.getIfAvailable() == null ? "MAIN" : storeSync.getIfAvailable().sourceScope(),
                NearPayClients.credentials(env), Clock.systemUTC(),
                env.getProperty("shop.pay.acquiring.order-ttl", Duration.class, Duration.ofMinutes(30)));
    }

    AcquiringPaymentInitiationPort(AcquiringOrderApi api, PaySourceLinkApi sourceLinks, String sourceScope,
                                   Map<String, String> credentials, Clock clock, Duration orderTtl) {
        this.api = api;
        this.sourceLinks = sourceLinks;
        this.sourceScope = sourceScope;
        this.credentials = Map.copyOf(credentials);
        this.clock = clock;
        this.orderTtl = orderTtl;
    }

    @Override
    public SettlePort.PayInitResult initiate(SettlePort.PaymentOpen request) {
        // near-pay 对 TWD 只收整数元（G4）：在这里拦，不让它进渠道组包
        if ("TWD".equals(request.currency()) && request.amountMinor() % 100 != 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        Owner owner = owner(request);
        String app = AcquiringCallers.appOf(BIZ_TYPE);
        String credential = AcquiringCallers.credential(credentials, app);
        String source = CallSourceCodec.encode(CallSources.current());

        var cmd = new CreateOrder(BIZ_TYPE, request.orderNo(), request.orderNo(), owner, request.amountMinor(),
                request.currency(), request.subject(), clock.millis() + orderTtl.toMillis());
        PortResult<AcquiringOrderApi.OrderView> created =
                ServiceCalls.call(ServiceName.PAY, () -> api.create(app, credential, source, cmd));
        if (created.errorCode() != null) return rejected(request, null, created.errorCode());
        String payOrderNo = created.value().payOrderNo();

        var start = new StartOrder(BIZ_TYPE, payOrderNo, owner, request.payChannel());
        PortResult<StartView> started = ServiceCalls.call(ServiceName.PAY, () -> api.start(app, credential, source, start));
        if (started.errorCode() != null) return rejected(request, payOrderNo, started.errorCode());
        StartView view = started.value();
        if (!"ACCEPTED".equals(view.dispatchStatus())) {
            // REJECTED / UNKNOWN / CLAIMED 都不给端上参数：UNKNOWN 由查单收口，不能当失败重开
            return new SettlePort.PayInitResult(false, payOrderNo, request.payChannel(), Map.of(), view.dispatchStatus());
        }
        return new SettlePort.PayInitResult(true, payOrderNo, request.payChannel(), params(view.payParams()), null);
    }

    /** 门店取支付路由里的门店号（只允许一家），平台商户号取主体来源关联的 merchantRef */
    private Owner owner(SettlePort.PaymentOpen request) {
        var stores = request.stores().stream()
                .map(s -> s.route() == null ? null : s.route().storeNo())
                .filter(Objects::nonNull).distinct().toList();
        if (stores.size() != 1) throw BizException.of(ErrorCode.BAD_REQUEST);
        PaySourceLinkApi.Status status = ServiceCalls.call(ServiceName.PAY,
                () -> sourceLinks.status(sourceScope, request.entityNo()));
        if (status == null || status.merchantRef() == null || status.merchantRef().isBlank()) {
            throw BizException.of(ErrorCode.PAY_CHANNEL_UNAVAILABLE);
        }
        return new Owner(status.merchantRef(), stores.getFirst());
    }

    private static SettlePort.PayInitResult rejected(SettlePort.PaymentOpen request, String payOrderNo, String code) {
        log.warn("[acquiring] near-pay 拒绝 order={} channel={} code={}", request.orderNo(), request.payChannel(), code);
        return new SettlePort.PayInitResult(false, payOrderNo, request.payChannel(), Map.of(), code);
    }

    /**
     * FORM_POST 转成与 {@link PayInstruction.FormPost#asParams()} 同形（字段 + {@code formAction}），端上照旧自动提交。
     * near-pay 给的 {@code expiresAt} 不透传：现有端上契约没有参数有效期。其他类型原样透传。
     */
    static Map<String, String> params(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) return Map.of();
        String type = raw.get("instructionType");
        if (type == null || !"FORM_POST".equals(type.toUpperCase(Locale.ROOT))) return Map.copyOf(raw);
        try {
            Map<String, String> fields = JSON.readValue(raw.get("fieldsJson"), new TypeReference<LinkedHashMap<String, String>>() { });
            return new PayInstruction.FormPost(raw.get("action"), fields).asParams();
        } catch (Exception e) {
            throw new IllegalStateException("PAY_REMOTE_INSTRUCTION_UNREADABLE", e);
        }
    }
}
