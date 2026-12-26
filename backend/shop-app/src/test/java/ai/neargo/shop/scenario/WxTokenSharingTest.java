package ai.neargo.shop.scenario;

import ai.neargo.shop.common.wx.WxAccessTokens;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.channel.notify.port.WxAcodeGateway;
import ai.neargo.shop.channel.notify.port.WxPhoneGateway;
import ai.neargo.shop.channel.notify.port.WxShippingGateway;
import ai.neargo.shop.channel.notify.port.WxUrlLinkGateway;
import ai.neargo.shop.logistics.capability.WaybillTokenBinder;
import ai.neargo.shop.logistics.channel.wx.WxLogisticsClient;
import ai.neargo.shop.logistics.channel.wx.WxWaybillBinder;
import ai.neargo.shop.notify.port.WxSubscribeGateway;
import ai.neargo.shop.spi.notify.WxSubscribePort;
import ai.neargo.shop.spi.trade.WxShippingPort;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 六个微信通道共用一个令牌：谁遇到失效都能换新重试一次，业务错误不碰令牌。对面是本机假微信，不出网。 */
@DisplayName("微信令牌：六个通道共用一份")
class WxTokenSharingTest {

    private static final String PHONE = "/wxa/business/getuserphonenumber";
    private static final String ACODE = "/wxa/getwxacodeunlimit";
    private static final String LINK = "/wxa/generate_urllink";
    private static final String UPLOAD = "/wxa/sec/order/upload_shipping_info";
    private static final String CONFIRM = "/wxa/sec/order/notify_confirm_receive";
    private static final String SUBSCRIBE = "/cgi-bin/message/subscribe/send";
    private static final String TRACE = "/cgi-bin/express/delivery/open_msg/trace_waybill";

    private final Map<String, String> answers = new ConcurrentHashMap<>(Map.of(
            PHONE, "{\"errcode\":0,\"phone_info\":{\"purePhoneNumber\":\"13800000000\"}}",
            ACODE, "PNG",
            LINK, "{\"errcode\":0,\"url_link\":\"https://wxaurl.cn/x\"}",
            UPLOAD, "{\"errcode\":0}",
            CONFIRM, "{\"errcode\":0}",
            SUBSCRIBE, "{\"errcode\":0,\"msgid\":\"1\"}",
            TRACE, "{\"errcode\":0,\"waybill_token\":\"WT\"}"));
    /** 每次业务请求一条：接口路径 */
    private final List<String> calls = new CopyOnWriteArrayList<>();
    /** 每次取令牌一条：true = 强刷 */
    private final List<Boolean> fetches = new CopyOnWriteArrayList<>();
    private volatile int generation = 1;
    private volatile int status = 200;

    private HttpServer server;
    private WxPhoneGateway phone;
    private WxAcodeGateway acode;
    private WxUrlLinkGateway link;
    private WxShippingGateway shipping;
    private WxSubscribeGateway subscribe;
    private WxWaybillBinder waybill;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String path = exchange.getRequestURI().getPath();
            String reply;
            int code = 200;
            if (path.equals("/cgi-bin/stable_token")) {
                boolean force = body.contains("\"force_refresh\":true");
                fetches.add(force);
                if (force) {
                    generation++;
                }
                reply = "{\"access_token\":\"TOKEN-" + generation + "\",\"expires_in\":7200}";
            } else {
                calls.add(path);
                boolean current = ("access_token=TOKEN-" + generation).equals(exchange.getRequestURI().getQuery());
                reply = current ? answers.get(path)
                        : "{\"errcode\":40001,\"errmsg\":\"invalid credential, access_token is invalid or not latest\"}";
                code = status;
            }
            byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        String host = "http://127.0.0.1:" + server.getAddress().getPort();
        WxAccessTokens tokens = new WxAccessTokens();
        phone = new WxPhoneGateway(host, "app", "secret", tokens);
        acode = new WxAcodeGateway(host, "app", "secret", false, tokens);
        link = new WxUrlLinkGateway(host, "app", "secret", 5, "release", tokens);
        shipping = new WxShippingGateway(host, "app", "secret", "mch", tokens);
        subscribe = new WxSubscribeGateway(host, "app", "secret", "arrived", "", "", "formal", false, tokens);
        waybill = new WxWaybillBinder(new WxLogisticsClient(host, "app", "secret", true, tokens));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void everyChannelWorks() {
        assertThat(phone.phoneOf("code")).as("换手机号").isEqualTo("13800000000");
        assertThat(acode.unlimited("S1", null)).as("小程序码").isEqualTo("PNG".getBytes(StandardCharsets.UTF_8));
        assertThat(link.generate("p", "q")).as("短信链接").contains("https://wxaurl.cn/x");
        assertThat(upload().success()).as("发货上报").isTrue();
        assertThat(confirm().success()).as("确认收货提醒").isTrue();
        assertThat(subscribe.sendOrderArrived("O", 1, "p", "t").providerMsgId()).as("订阅消息").isEqualTo("1");
        assertThat(waybill.bind(new WaybillTokenBinder.BindCmd("O", "T", "W", null, null, "[]", null)).isOk())
                .as("微信物流").isTrue();
    }

    private WxShippingPort.Result upload() {
        return shipping.upload(new WxShippingPort.Command("PAY", 1, "商品", "STO-1", "STO", "OPEN"));
    }

    private WxShippingPort.Result confirm() {
        return shipping.notifyConfirmReceive(new WxShippingPort.ConfirmCmd("PAY", 1_791_500_000L));
    }

    @Test
    @DisplayName("★★★ 六个通道合起来只取一次令牌")
    void channelsShareOneToken() {
        everyChannelWorks();

        assertThat(fetches).containsExactly(false);
    }

    @Test
    @DisplayName("★★★ 令牌在别处被换掉：每个通道当场换新重试成功，不强刷")
    void everyChannelRecoversWhenTheTokenWasReplacedElsewhere() {
        everyChannelWorks();
        for (Runnable use : List.<Runnable>of(
                () -> assertThat(phone.phoneOf("code")).isNotNull(),
                () -> assertThat(acode.unlimited("S1", null)).isNotNull(),
                () -> assertThat(link.generate("p", "q")).isPresent(),
                () -> assertThat(upload().success()).isTrue(),
                () -> assertThat(confirm().success()).isTrue(),
                () -> assertThat(subscribe.sendOrderArrived("O", 1, "p", "t").providerMsgId()).isEqualTo("1"),
                () -> assertThat(waybill.bind(new WaybillTokenBinder.BindCmd("O", "T", "W", null, null, "[]", null))
                        .isOk()).isTrue())) {
            generation++;
            calls.clear();
            use.run();
            assertThat(calls).as("被拒一次、换新后再发一次").hasSize(2);
        }

        assertThat(fetches).doesNotContain(true);
    }

    @Test
    @DisplayName("★★★ 业务错误不换令牌、不重试，别的通道不受影响")
    void businessErrorsLeaveTheTokenAlone() {
        everyChannelWorks();
        answers.put(PHONE, "{\"errcode\":40029,\"errmsg\":\"invalid code\"}");
        answers.put(ACODE, "{\"errcode\":41030,\"errmsg\":\"invalid page\"}");
        calls.clear();

        assertThat(phone.phoneOf("used-code")).isNull();
        assertThat(acode.unlimited("S1", "nope")).isNull();
        assertThat(link.generate("p", "q")).isPresent();

        assertThat(calls).containsExactly(PHONE, ACODE, LINK);
        assertThat(fetches).containsExactly(false);
    }

    @Test
    @DisplayName("★★ 发货上报遇到系统繁忙、频率超限：仍可重试，但不重取令牌")
    void temporaryShippingErrorsKeepTheToken() {
        for (int code : new int[] {-1, 45009, 45011}) {
            answers.put(UPLOAD, "{\"errcode\":" + code + "}");
            answers.put(CONFIRM, "{\"errcode\":" + code + "}");
            assertThat(upload().retryable()).isTrue();
            assertThat(confirm().retryable()).isTrue();
        }

        assertThat(calls).hasSize(6);
        assertThat(fetches).containsExactly(false);
    }

    @Test
    @DisplayName("★★★ 没有得到有效答复的请求不重发，哪怕响应里写着令牌失效")
    void unknownOutcomesAreNeverResent() {
        everyChannelWorks();
        status = 502;
        generation++;
        calls.clear();

        assertThat(upload().retryable()).isTrue();
        assertThat(confirm().retryable()).isTrue();
        assertThatThrownBy(() -> subscribe.sendOrderArrived("O", 1, "p", "t"))
                .isInstanceOfSatisfying(WxSubscribePort.WxSubscribeException.class,
                        e -> assertThat(e.outcomeUnknown()).isTrue());

        assertThat(calls).containsExactly(UPLOAD, CONFIRM, SUBSCRIBE);
    }

    @Test
    @DisplayName("★★ 装配：只开一个通道就只有它；全开也各自起得来；没有凭据时物流按未配置处理")
    void channelsAreWiredIndependently() {
        var runner = new ApplicationContextRunner().withUserConfiguration(WxAccessTokens.class, WxPhoneGateway.class,
                WxAcodeGateway.class, WxUrlLinkGateway.class, WxShippingGateway.class, WxSubscribeGateway.class,
                WxLogisticsClient.class);
        runner.run(context -> assertThat(context).hasNotFailed().hasSingleBean(WxLogisticsClient.class)
                .doesNotHaveBean(WxPhoneGateway.class)
                .getBean(WxLogisticsClient.class).returns(false, WxLogisticsClient::configured));
        var credentials = runner.withPropertyValues("shop.wx.appid=app", "shop.wx.secret=secret");
        credentials.withPropertyValues("shop.wx.phone.stub=false").run(context -> assertThat(context).hasNotFailed()
                .hasSingleBean(WxPhoneGateway.class).doesNotHaveBean(WxSubscribeGateway.class));
        credentials.withPropertyValues("shop.wx.phone.stub=false", "shop.wx.acode.stub=false",
                        "shop.wx.urllink.stub=false", "shop.wx.shipping.stub=false", "shop.pay.wechat.mchid=mch",
                        "shop.wx.login.stub=false", "shop.wx.subscribe.stub=false",
                        "shop.wx.templates.order-arrived=T", "shop.wx.logistics.enabled=true")
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(WxAccessTokens.class)
                        .hasSingleBean(WxSubscribeGateway.class).hasSingleBean(WxShippingGateway.class));
    }
}
