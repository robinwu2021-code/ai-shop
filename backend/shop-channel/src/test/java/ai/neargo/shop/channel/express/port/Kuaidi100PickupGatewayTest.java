package ai.neargo.shop.channel.express.port;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ExpressCompanies;
import ai.neargo.shop.spi.fulfillment.ExpressPickupPort;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 快递100 的签名与报文。期望的签名值是用 Python hashlib 独立算出来的，不是拿被测代码自己算一遍再比。
 */
@DisplayName("快递100 网关：签名、回调解析、单位换算、公司码")
class Kuaidi100PickupGatewayTest {

    private static final String CB = "{\"kuaidicom\":\"zhongtong\",\"kuaidinum\":\"ZT123\",\"status\":\"200\","
            + "\"message\":\"成功\",\"data\":{\"orderId\":\"O1\",\"status\":10,\"courierName\":\"王大\","
            + "\"courierMobile\":\"13800138000\",\"weight\":\"2.5\",\"defPrice\":\"15.0\",\"freight\":\"5.1\"}}";

    @Test
    @DisplayName("★★ 请求签名 = MD5(param + t + key + secret) 大写")
    void requestSign() {
        assertThat(Kuaidi100PickupGateway.requestSign("{\"kuaidicom\":\"zhongtong\"}", "1700000000000", "KEY", "SECRET"))
                .isEqualTo("2CBF8E5C0B184D21AC4DE2C632D4D38A");
    }

    @Test
    @DisplayName("★★★ 回调：签名对才解析；状态取 data.status，运单号、运费、计费重量都换成我们的单位")
    void callbackParsed() {
        var cb = Kuaidi100PickupGateway.parse("TASK1", "7F5668A04E442C73C42DEC314AF17008", CB, "SALT").orElseThrow();
        assertThat(cb.providerStatus()).as("外层 status 是推送结果码（200），状态码在 data 里").isEqualTo(10);
        assertThat(cb.trackingNo()).isEqualTo("ZT123");
        assertThat(cb.freightMinor()).isEqualTo(510L);
        assertThat(cb.listPriceMinor()).isEqualTo(1500L);
        assertThat(cb.chargedWeightG()).isEqualTo(2500);
        assertThat(cb.courierName()).isEqualTo("王大");
        assertThat(cb.orderId()).as("认单靠签名覆盖到的 orderId").isEqualTo("O1");
        assertThat(cb.taskId()).as("表单里的 taskId 不在签名里，不能原样当成可信标识带出去").isNull();
    }

    /** data 里带 taskId 的回调（签名算法同上，期望签名用 Python hashlib 独立算出） */
    private static final String CB_WITH_TASK = "{\"kuaidicom\":\"zhongtong\",\"kuaidinum\":\"ZT123\","
            + "\"status\":\"200\",\"message\":\"成功\",\"data\":{\"taskId\":\"TASK1\",\"orderId\":\"O1\",\"status\":10}}";

    @Test
    @DisplayName("★★★ 表单 taskId 与签名里的 taskId 对不上：不认 —— 否则拿自己的合法回调就能改别人的取件单")
    void unsignedTaskIdMustAgreeWithSigned() {
        String sign = "806410EE0EB4BB80ED350587C0AB6836";
        assertThat(Kuaidi100PickupGateway.parse("TASK-VICTIM", sign, CB_WITH_TASK, "SALT")).isEmpty();
        var cb = Kuaidi100PickupGateway.parse("TASK1", sign, CB_WITH_TASK, "SALT").orElseThrow();
        assertThat(cb.taskId()).isEqualTo("TASK1");
        assertThat(cb.orderId()).isEqualTo("O1");
    }

    @Test
    @DisplayName("★★★ 回调签名不对、盐不对、报文被改一个字：一律不认")
    void callbackRejected() {
        assertThat(Kuaidi100PickupGateway.parse("T", "7F5668A04E442C73C42DEC314AF17008", CB, "OTHER")).isEmpty();
        assertThat(Kuaidi100PickupGateway.parse("T", "7F5668A04E442C73C42DEC314AF17008",
                CB.replace("5.1", "0.1"), "SALT")).isEmpty();
        assertThat(Kuaidi100PickupGateway.parse("T", null, CB, "SALT")).isEmpty();
    }

    @Test
    @DisplayName("★ 元→分、公斤→克：空与坏值是「没给」，不当成 0")
    void units() {
        assertThat(Kuaidi100PickupGateway.minor("12.345")).isEqualTo(1235L);
        assertThat(Kuaidi100PickupGateway.minor("")).isNull();
        assertThat(Kuaidi100PickupGateway.minor("abc")).isNull();
        assertThat(Kuaidi100PickupGateway.grams("0.1")).isEqualTo(100);
        assertThat(Kuaidi100PickupGateway.kg(2500)).isEqualTo("2.5");
        assertThat(Kuaidi100PickupGateway.kg(3000)).isEqualTo("3");
    }

    @Test
    @DisplayName("★★ 公司码：键都是微信认得的码；不放顺丰（微信上报要收件人手机号，还没接）")
    void carrierCodes() {
        assertThat(Kuaidi100PickupGateway.CODES.keySet()).allMatch(c -> ExpressCompanies.isValidFor("CN", c));
        assertThat(Kuaidi100PickupGateway.CODES).doesNotContainKey("SF");
    }

    @Test
    @DisplayName("★ 600 / 601 是平台账户的事（余额不足、未开通），不能把「KEY已过期」原话丢给商家")
    void accountErrorsAreTranslated() throws Exception {
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        assertThat(Kuaidi100PickupGateway.reason(json.readTree("{\"returnCode\":\"601\",\"message\":\"KEY已过期\"}"), "x"))
                .isEqualTo("平台快递账户余额不足或未开通，请联系平台");
        assertThat(Kuaidi100PickupGateway.reason(json.readTree("{\"returnCode\":\"400\",\"message\":\"收件地址有误\"}"), "x"))
                .as("其余照原话").isEqualTo("收件地址有误");
    }

    // ── 下单结果的三种归类（TDD §10 AC30）。本机起假服务，不碰外部渠道 ──────────────

    private static ExpressPickupPort.Booked createAgainst(int httpStatus, String body) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/order/borderapi.do", exchange -> {
            exchange.getRequestBody().readAllBytes();
            if (body == null) {
                exchange.close();   // 收下请求后断线：对方可能已经处理
                return;
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(httpStatus, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        try {
            return create("http://127.0.0.1:" + server.getAddress().getPort());
        } finally {
            server.stop(0);
        }
    }

    private static ExpressPickupPort.Booked create(String host) {
        var party = new ExpressPickupPort.Party("测试", "13700000000", "测试地址 1 号");
        return new Kuaidi100PickupGateway(host, host, "K", "S", "SALT", "http://127.0.0.1/cb")
                .create(new ExpressPickupPort.CreateCmd("EP1", "ZTO", 1000, "日用品", party, party, false));
    }

    @Test
    @DisplayName("★★★ 断线、回应读不懂、500/501、成功却没给任务号：都是结果未知，不是失败")
    void ambiguousAnswersAreUnknown() throws Exception {
        assertThat(createAgainst(200, null).unknown()).as("断线").isTrue();
        for (String body : new String[]{"<html>502 Bad Gateway</html>", "", "{}",
                "{\"result\":false,\"returnCode\":\"500\",\"message\":\"服务器错误\"}",
                "{\"result\":false,\"returnCode\":\"501\",\"message\":\"重复提交\"}",
                "{\"result\":true,\"returnCode\":\"200\",\"data\":{}}"}) {
            var b = createAgainst(200, body);
            assertThat(b.unknown()).as(body).isTrue();
            assertThat(b.ok()).as(body).isFalse();
        }
    }

    @Test
    @DisplayName("★★ 明确拒绝、根本没连上：是失败；成功照常拿到任务号")
    void definiteAnswers() throws Exception {
        var rejected = createAgainst(200, "{\"result\":false,\"returnCode\":\"400\",\"message\":\"收件地址有误\"}");
        assertThat(rejected.unknown()).isFalse();
        assertThat(rejected.message()).isEqualTo("收件地址有误");
        int closedPort;
        try (var socket = new java.net.ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        var notSent = create("http://127.0.0.1:" + closedPort);
        assertThat(notSent.ok()).isFalse();
        assertThat(notSent.unknown()).as("请求没发出去，对方不可能收单").isFalse();
        var ok = createAgainst(200, "{\"result\":true,\"returnCode\":\"200\",\"data\":{\"taskId\":\"T1\",\"orderId\":\"O1\"}}");
        assertThat(ok.ok()).isTrue();
        assertThat(ok.taskId()).isEqualTo("T1");
    }

    @Test
    @DisplayName("★★ 回调里的我方单号在签名范围内，要带出来")
    void callbackCarriesOurOrderNo() {
        String param = "{\"data\":{\"orderId\":\"O1\",\"status\":1,\"thirdOrderId\":\"EP1\"}}";
        var cb = Kuaidi100PickupGateway.parse("T1", Kuaidi100PickupGateway.md5Upper(param + "SALT"), param, "SALT")
                .orElseThrow();
        assertThat(cb.thirdOrderNo()).isEqualTo("EP1");
    }
}
