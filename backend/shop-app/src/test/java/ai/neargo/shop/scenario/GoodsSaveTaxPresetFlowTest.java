package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.invoice.InvoicePort.StoreSettings;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort.Scope;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort.SkuRef;
import ai.neargo.shop.support.MerchantApplications;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.support.TestStoreCategory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 建商品带门店预设税别（TDD-建商品带门店预设税别）：店长建好就能试算，不用等老板补税别。 */
@SpringBootTest
@ActiveProfiles("test")
class GoodsSaveTaxPresetFlowTest {

    @Autowired
    private OtpStore otpStore;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private GoodsPricingPolicyPort policies;
    @MockitoBean
    private InvoicePort invoices;

    /** 每次读发票设定时，当时有没有开着事务 */
    private final List<Boolean> readInTransaction = new ArrayList<>();
    private final List<InvoicePort.Scope> readFor = new ArrayList<>();

    @Test
    @DisplayName("★★★ AC1 AC5 三种预设：新规格带上税别、可参加优惠、版本从 1 起，马上能试算；读预设时没开事务")
    void newSkuTakesTheStorePreset() throws Exception {
        String biz = merchant("13700778101", "预设税别店");
        for (var preset : Map.of("TAXABLE", TaxClass.STANDARD, "ZERO_RATED", TaxClass.ZERO_RATED,
                "EXEMPT", TaxClass.EXEMPT).entrySet()) {
            preset(preset.getKey());
            String goodsNo = create(biz, "预设 " + preset.getKey());
            var sku = skus(goodsNo).getFirst();
            assertThat(sku).as(preset.getKey()).containsEntry("tax_class", preset.getValue().name());
            assertThat(((Number) sku.get("promotion_eligible")).intValue()).isEqualTo(1);
            assertThat(((Number) sku.get("version")).longValue()).isEqualTo(1);

            var scope = scope(goodsNo);
            var priced = policies.resolve(scope, List.of(new SkuRef(goodsNo, (String) sku.get("sku_no")))).policies();
            assertThat(priced).singleElement().satisfies(p -> {
                assertThat(p.taxClass()).isEqualTo(preset.getValue());
                assertThat(p.promotionEligible()).isTrue();
            });
            assertThat(readFor.getLast().entityNo()).isEqualTo(scope.entityNo());
            assertThat(readFor.getLast().storeNo()).as("取商品归属的那家店").isEqualTo(scope.storeNo());
        }
        assertThat(readInTransaction).as("握着商品库连接去读发票库").isNotEmpty().containsOnly(false);
    }

    @Test
    @DisplayName("★★★ AC2 门店没设预设、发票设定读不到：商品照样存，税别留空")
    void withoutPresetTheTaxStaysEmpty() throws Exception {
        String biz = merchant("13700778102", "没设预设店");
        preset(null);
        assertUntaxed(skus(create(biz, "没设预设")).getFirst());

        when(invoices.storeSettings(any())).thenThrow(new IllegalStateException("invoice down"));
        assertUntaxed(skus(create(biz, "发票设定读不到")).getFirst());
    }

    @Test
    @DisplayName("★★★ AC3 一次保存里有旧有新：旧规格空的还是空，只有新规格带税别")
    void onlyTheNewSkuIsFilled() throws Exception {
        String biz = merchant("13700778103", "新旧规格店");
        preset(null);
        String goodsNo = create(biz, "加规格");
        String old = (String) skus(goodsNo).getFirst().get("sku_no");

        preset("TAXABLE");
        ok(post(biz, "/biz/goods/save", body(goodsNo, "加规格", old)));

        assertThat(skus(goodsNo)).hasSize(2).allSatisfy(sku -> {
            if (old.equals(sku.get("sku_no"))) {
                assertUntaxed(sku);
            } else {
                assertThat(sku).containsEntry("tax_class", "STANDARD");
            }
        });
    }

    @Test
    @DisplayName("★★ AC3 没有新规格的编辑：设过的税别不变，也不去读发票设定")
    void editingLeavesTheTaxAlone() throws Exception {
        String biz = merchant("13700778104", "只改名店");
        preset("EXEMPT");
        String goodsNo = create(biz, "改名前");
        String skuNo = (String) skus(goodsNo).getFirst().get("sku_no");

        preset("TAXABLE");
        ok(post(biz, "/biz/goods/save", single(goodsNo, skuNo, "改名后")));

        assertThat(skus(goodsNo).getFirst()).containsEntry("tax_class", "EXEMPT");
        verify(invoices, never()).storeSettings(any());
    }

    @Test
    @DisplayName("★★★ AC4 AC5 在售商品的草稿加规格：运营过审换版、免审直接发布，新规格都带税别")
    void publishedDraftFillsTheNewSku() throws Exception {
        String biz = merchant("13700778105", "草稿发布店");
        for (boolean audited : new boolean[]{true, false}) {
            preset(null);
            String goodsNo = create(biz, "草稿 " + audited);
            String old = (String) skus(goodsNo).getFirst().get("sku_no");
            ok(approve(goodsNo));
            ok(post(biz, "/biz/goods/" + goodsNo + "/toggle", "{\"onSale\":true}"));

            preset("TAXABLE");
            ok(post(biz, "/biz/goods/save", body(goodsNo, "草稿新版 " + audited, old)));
            assertThat(skus(goodsNo)).as("在售商品只落草稿").hasSize(1);
            if (audited) {
                ok(post(biz, "/biz/goods/" + goodsNo + "/publish", "{}"));
                ok(approve(goodsNo));
            } else {
                auditOff(() -> ok(post(biz, "/biz/goods/" + goodsNo + "/publish", "{}")));
            }

            assertThat(skus(goodsNo)).hasSize(2).allSatisfy(sku -> {
                if (old.equals(sku.get("sku_no"))) {
                    assertUntaxed(sku);
                } else {
                    assertThat(sku).containsEntry("tax_class", "STANDARD");
                    assertThat(((Number) sku.get("version")).longValue()).isPositive();
                }
            });
        }
        assertThat(readInTransaction).as("握着商品库连接去读发票库").isNotEmpty().containsOnly(false);
    }

    @Test
    @DisplayName("★★ AC6 老板接着改税别：读到版本 1，带 1 就能改")
    void ownerCanStillChangeIt() throws Exception {
        String biz = merchant("13700778106", "老板改税别店");
        preset("TAXABLE");
        String goodsNo = create(biz, "老板改");
        String path = "/biz/goods/" + goodsNo + "/skus/" + skus(goodsNo).getFirst().get("sku_no") + "/pricing-policy";
        JsonNode now = ok(send(biz, get(path)));
        assertThat(now.path("data").path("version").asLong()).isEqualTo(1);

        ok(send(biz, put(path)
                .header("Idempotency-Key", "tax-" + goodsNo).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":1,\"promotionEligible\":true,\"taxClass\":\"EXEMPT\"}")));
        assertThat(skus(goodsNo).getFirst()).containsEntry("tax_class", "EXEMPT");
    }

    private void preset(String taxType) {
        Mockito.reset(invoices);
        when(invoices.storeSettings(any())).thenAnswer(call -> {
            readInTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
            readFor.add(call.getArgument(0));
            return new StoreSettings(taxType, StoreSettings.MANUAL);
        });
    }

    private static void assertUntaxed(Map<String, Object> sku) {
        assertThat(sku.get("tax_class")).isNull();
        assertThat(sku.get("promotion_eligible")).isNull();
    }

    private List<Map<String, Object>> skus(String goodsNo) {
        return jdbc.queryForList("SELECT sku_no, tax_class, promotion_eligible, version FROM prd_sku WHERE goods_no=?"
                + " AND deleted=0 ORDER BY id", goodsNo);
    }

    private Scope scope(String goodsNo) {
        return jdbc.queryForObject("SELECT entity_no, store_no FROM prd_goods WHERE goods_no=?",
                (row, i) -> new Scope("MAIN", row.getString(1), row.getString(2)), goodsNo);
    }

    private String create(String biz, String title) throws Exception {
        return ok(post(biz, "/biz/goods/save", single(null, null, title))).path("data").path("goodsNo").asString();
    }

    private static String single(String goodsNo, String skuNo, String title) {
        return goods(goodsNo, title, "[]", sku(skuNo, ""));
    }

    /** 原来的规格加一个新规格 */
    private static String body(String goodsNo, String title, String old) {
        return goods(goodsNo, title, "[{\"name\":\"份量\",\"options\":[\"小\",\"大\"]}]",
                sku(old, "\"小\"") + "," + sku(null, "\"大\""));
    }

    private static String goods(String goodsNo, String title, String groups, String skus) {
        return "{" + (goodsNo == null ? "" : "\"goodsNo\":\"" + goodsNo + "\",")
                + "\"categoryNo\":\"CAT210\",\"title\":\"" + title + "\",\"subtitle\":\"t\",\"cover\":\"c\",\"images\":[],\"specGroups\":" + groups + ",\"skus\":["
                + skus + "]}";
    }

    private static String sku(String skuNo, String option) {
        return "{" + (skuNo == null ? "" : "\"skuNo\":\"" + skuNo + "\",") + "\"optionValues\":[" + option
                + "],\"price\":1000,\"stock\":10}";
    }

    private JsonNode approve(String goodsNo) throws Exception {
        return post(TestLogin.operator(mvc(), json, "goods", "goods123"), "/ops/goods/" + goodsNo + "/audit",
                "{\"approved\":true}");
    }

    private interface Body {
        void run() throws Exception;
    }

    /** 开关在共享库里，跑完必须还原 */
    private void auditOff(Body body) throws Exception {
        String admin = TestLogin.admin(mvc(), json);
        ok(post(admin, "/ops/feature-flags/goods.audit", "{\"enabled\":false,\"rolloutPercent\":0}"));
        try {
            body.run();
        } finally {
            post(admin, "/ops/feature-flags/goods.audit", "{\"enabled\":true,\"rolloutPercent\":0}");
        }
    }

    private static JsonNode ok(JsonNode reply) {
        assertThat(reply.path("code").asInt(-1)).as(reply.toString()).isZero();
        return reply;
    }

    private JsonNode post(String token, String path, String body) throws Exception {
        return send(token, MockMvcRequestBuilders.post(path)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode send(String token, MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc().perform(request.header("Authorization", "Bearer " + token)).andReturn().getResponse()
                .getContentAsString());
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    private String merchant(String phone, String name) throws Exception {
        String user = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        String applied = MerchantApplications.submit(mvc(), json, user, "{\"name\":\"" + name
                + "\",\"subject\":\"INDIVIDUAL_BIZ\",\"contactName\":\"张三\",\"contactPhone\":\"13900000000\","
                + "\"category\":\"食品\",\"serviceScope\":\"COMMUNITY\",\"communityNos\":[\"CM001\"]}");
        String applyNo = json.readTree(applied).path("data").path("applyNo").asString();
        ok(post(TestLogin.operator(mvc(), json, "bd", "bd123"), "/ops/merchant/apply/" + applyNo + "/audit",
                "{\"approved\":true}"));
        String token = TestLogin.merchantOwner(mvc(), json, otpStore, phone);
        TestStoreCategory.open(mvc(), json, token, "CAT210");
        return token;
    }
}
