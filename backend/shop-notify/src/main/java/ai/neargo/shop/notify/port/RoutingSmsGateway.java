package ai.neargo.shop.notify.port;

import ai.neargo.shop.spi.notify.SendResult;
import ai.neargo.shop.spi.notify.SmsPort;
import ai.neargo.shop.spi.notify.SmsRoutes;
import ai.neargo.shop.spi.notify.SmsRouting;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 短信按收件号码的区号分流（TDD-短信按号码区号路由）：路由表 {@code shop.sms.routes} 决定渠道，与市场无关。
 * 路由不到、或路由到的渠道在本部署没配凭证 → 不发（{@code sms_route_missing}），不调用任何渠道。
 * {@code shop.sms.stub=true} 时路由表照常决定能不能发，但所有渠道都换成模拟网关。
 */
@Component("smsGateway")
public class RoutingSmsGateway implements SmsPort, SmsRouting {

    private static final Logger log = LoggerFactory.getLogger(RoutingSmsGateway.class);
    static final String ROUTE_MISSING = "sms_route_missing";
    private static final List<String> DEPRECATED_KEYS =
            List.of("shop.sms.provider", "shop.sms.calling-prefixes", "shop.sms.channel-ready-markets");

    private final SmsRoutes routes;
    private final Map<String, SmsPort> channels;

    @Autowired
    public RoutingSmsGateway(@Value("${shop.sms.routes:}") String routes,
                             @Value("${shop.sms.stub:true}") boolean stub,
                             @Qualifier("smsStub") ObjectProvider<SmsPort> stubGateway,
                             @Qualifier("smsMitake") ObjectProvider<SmsPort> mitake,
                             @Qualifier("smsAli") ObjectProvider<SmsPort> ali,
                             Environment env) {
        this(SmsRoutes.parse(routes), available(stub, stubGateway.getIfAvailable(), mitake.getIfAvailable(), ali.getIfAvailable()));
        for (String key : DEPRECATED_KEYS) {
            if (env.containsProperty(key)) {
                log.warn("[sms-route] {} 已废弃、不再生效；短信渠道只看 {}", key, SmsRoutes.PROPERTY);
            }
        }
    }

    /** @param channels 本部署可用的渠道（渠道名 → 网关）；不在里面的渠道视为没配凭证 */
    RoutingSmsGateway(SmsRoutes routes, Map<String, SmsPort> channels) {
        this.routes = routes;
        this.channels = Map.copyOf(channels);
        for (String channel : routes.channels()) {
            if (!this.channels.containsKey(channel)) {
                log.warn("[sms-route] 渠道 {} 在路由表里但本部署没有配凭证，路由到它的号码一律不发", channel);
            }
        }
        if (routes.entries().isEmpty()) {
            log.warn("[sms-route] {} 未配置：所有号码都不发短信", SmsRoutes.PROPERTY);
        }
    }

    private static Map<String, SmsPort> available(boolean stub, SmsPort stubGateway, SmsPort mitake, SmsPort ali) {
        var out = new HashMap<String, SmsPort>();
        if (stub) {
            if (stubGateway != null) {
                for (String channel : SmsRoutes.CHANNELS) {
                    out.put(channel, stubGateway);
                }
            }
            return out;
        }
        if (mitake != null) {
            out.put("mitake", mitake);
        }
        if (ali != null) {
            out.put("ali", ali);
        }
        return out;
    }

    @Override
    public Optional<String> readyChannelOf(String phone) {
        return routes.channelOf(phone).filter(c -> channels.containsKey(c));
    }

    @Override
    public List<Route> routes() {
        return routes.entries().stream()
                .map(e -> new Route(e.getKey(), e.getValue(),
                        channels.containsKey(e.getValue())))
                .toList();
    }

    private SmsPort channelFor(String phone) {
        return readyChannelOf(phone).map(channels::get)
                .orElseThrow(() -> new SmsException(ROUTE_MISSING, false));
    }

    @Override public void requireOtpScene(String scene) {
        for (String channel : routes.channels()) {
            var port = channels.get(channel);
            if (port != null) {
                port.requireOtpScene(scene);
            }
        }
    }

    @Override public void requireOtpScene(String phone, String scene) {
        channelFor(phone).requireOtpScene(phone, scene);
    }

    @Override public SendResult sendOtp(String phone, String code) {
        return channelFor(phone).sendOtp(phone, code);
    }

    @Override public SendResult sendOtp(String phone, String code, String bizType, String operatorNo) {
        return channelFor(phone).sendOtp(phone, code, bizType, operatorNo);
    }

    @Override public SendResult sendOtpForScene(String phone, String code, String scene, String bizType,
                                                String operatorNo) {
        return channelFor(phone).sendOtpForScene(phone, code, scene, bizType, operatorNo);
    }

    @Override public SendResult sendOrderPaid(String phone, String subOrderNo, String amountYuan) {
        return channelFor(phone).sendOrderPaid(phone, subOrderNo, amountYuan);
    }

    @Override public SendResult sendAfterSaleApplied(String phone, String afterSaleNo) {
        return channelFor(phone).sendAfterSaleApplied(phone, afterSaleNo);
    }

    @Override public SendResult sendShipToRecipient(String phone, String receiverName, String trackUrl) {
        return channelFor(phone).sendShipToRecipient(phone, receiverName, trackUrl);
    }
}
