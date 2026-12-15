package ai.neargo.shop.scenario;

import ai.neargo.shop.auth.TokenStores;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.event.SysOutboxMapper;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintDeviceDtos.*;
import ai.neargo.shop.printbridge.PrintFactReadyConsumer;
import ai.neargo.shop.printing.center.dispatch.PrintDispatchService;
import ai.neargo.shop.printing.center.dispatch.PrintReceiptService;
import ai.neargo.shop.printing.center.monitor.PrintReconcileJob;
import ai.neargo.shop.printing.center.support.PrintJsonCodec;
import ai.neargo.shop.printing.center.template.PrintSceneRegistry;
import ai.neargo.shop.spi.printing.PrintDispatchPort;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.trade.service.MerchantOrderService;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.service.StoreOrderService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.time.Duration;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 支付＋发票＋打印端到端（打印 G5，2026-12-08）：真实业务入口写打印事实 → 发件箱事件 → 打印中心生成请求与任务 →
 * 云打印机（本地桩，不出网）受理 → 查询回执 → 任务确认完成；最后丢掉一条事件，看对账能补回来。
 *
 * <p>覆盖：线上单支付（本地桩 near-pay 确认 → {@code markPaid} → 支付小票）、POS 门店零售单现金付清（→ 柜台收银小票）、
 * 商家备货（→ 拣货单）、自配送发货（→ 配送交接单）、发票开立（本地桩供应商 STUB → 证明联、明细）与折让（→ 折让证明单）。
 * 不调真支付、不开真票。发票一段只在 {@code SHOP_TEST_DB=mysql} 时跑（发票域 SQL 是 MySQL 语法）。
 */
@SpringBootTest(properties = {"shop.print.enabled=true", "shop.invoice.stub.enabled=true"})
@ActiveProfiles("test")
class PaymentInvoicePrintEndToEndTest {
    @TempDir static Path artifacts;
    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper json;
    @Autowired OtpStore otp;
    @Autowired TokenStores tokens;
    @Autowired JdbcTemplate jdbc;
    @Autowired SysOutboxMapper outbox;
    @Autowired PrintFactReadyConsumer factConsumer;
    @Autowired PrintDeviceService devices;
    @Autowired PrintRouteService routes;
    @Autowired PrintScenePolicyService policies;
    @Autowired PrintSceneRegistry scenes;
    @Autowired PrintDispatchService dispatch;
    @Autowired PrintReceiptService receipts;
    @Autowired PrintReconcileJob reconcile;
    @Autowired ai.neargo.shop.spi.pay.MarketPort markets;
    @Autowired ai.neargo.shop.spi.user.MerchantQueryPort merchantPort;
    @Autowired PrintJsonCodec codec;
    @Autowired OrderService orderService;
    @Autowired MerchantOrderService merchantOrders;
    @Autowired StoreOrderService storeOrders;
    @Autowired OfflineRecordService cash;
    @Autowired E2eCloud cloud;
    @Autowired ai.neargo.shop.common.StoreMarkets storeMarkets;
    @Autowired ai.neargo.shop.support.FakeNearPay nearPay;
    MockMvc mvc;
    final Set<Long> consumed = new HashSet<>();

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry properties) {
        properties.add("shop.print.artifacts.root", () -> artifacts.toString());
        properties.add("shop.print.artifacts.signing-key", () -> "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
    }

    @TestConfiguration
    static class Cloud {
        @Bean
        E2eCloud e2eCloud() {
            return new E2eCloud();
        }

        /** 打印机凭据封进保险库（D4 E6）；测试环境没有主密钥，换成按归属核对的内存保险库。 */
        @Bean
        @org.springframework.context.annotation.Primary
        ai.neargo.secret.api.SecretVault memoryVault() {
            return new ai.neargo.secret.api.SecretVault() {
                final java.util.Map<Long, byte[]> blobs = new java.util.concurrent.ConcurrentHashMap<>();
                final java.util.Map<Long, ai.neargo.secret.api.KeyOwner> owners =
                        new java.util.concurrent.ConcurrentHashMap<>();
                final java.util.concurrent.atomic.AtomicLong ids = new java.util.concurrent.atomic.AtomicLong();

                public ai.neargo.secret.api.SecretRef seal(ai.neargo.secret.api.KeyOwner owner, byte[] plaintext) {
                    long id = ids.incrementAndGet();
                    blobs.put(id, plaintext.clone());
                    owners.put(id, owner);
                    return new ai.neargo.secret.api.SecretRef(id);
                }

                public byte[] open(ai.neargo.secret.api.SecretNamespace namespace, ai.neargo.secret.api.SecretRef ref) {
                    throw new AssertionError("must open by owner");
                }

                public byte[] open(ai.neargo.secret.api.KeyOwner expected, ai.neargo.secret.api.SecretRef ref) {
                    if (!expected.equals(owners.get(ref.blobId())))
                        throw new ai.neargo.secret.api.SecretException(
                                ai.neargo.secret.api.SecretException.Reason.OWNER_MISMATCH, "blob " + ref.blobId());
                    return blobs.get(ref.blobId()).clone();
                }
            };
        }
    }

    int submissionsBefore;

    @BeforeEach
    void client() {
        submissionsBefore = cloud.submissions;
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        // POS 活动事实查询用 MySQL 的 JSON_VALUE（只取顶层 $.字段）；H2 没有，测试里补一个同义函数
        jdbc.execute("CREATE ALIAS IF NOT EXISTS JSON_VALUE FOR '" + getClass().getName() + ".jsonValue'");
    }

    /** H2 用的 JSON_VALUE(doc, '$.field')：只支持顶层字段，取不到回 null。 */
    public static String jsonValue(String doc, String path) {
        if (doc == null || path == null || !path.startsWith("$.")) return null;
        var node = tools.jackson.databind.json.JsonMapper.builder().build().readTree(doc).path(path.substring(2));
        return node.isMissingNode() || node.isNull() ? null : node.asText();
    }

    @Test
    void paymentAndRetailFactsPrintThroughTheCenterAndReconcileRecoversALostEvent() throws Exception {
        var owner = merchant("19600826101", "支付打印联调店");
        String printer = setUpPrinter(owner, "ORDER_PAID", "CASHIER_RECEIPT", "PICKING", "DELIVERY_HANDOVER");

        // 1. 线上单：真实 markPaid → 支付小票
        String online = "E2E-ONLINE-1";
        seedUnpaidOrder(online, owner, "MERCHANT_DELIVERY");
        pay(online);
        assertPrinted(owner, online + "-SUB", "ORDER_PAID", printer);

        // 2. 商家开始备货 → 拣货单；自配送发货 → 配送交接单
        merchantOrders.prepare(owner.entity(), owner.store(), online + "-SUB");
        assertPrinted(owner, online + "-SUB", "PICKING", printer);
        merchantOrders.ship(owner.entity(), owner.store(), online + "-SUB", "RIDER-001",
                ai.neargo.shop.common.ExpressCompanies.forMarket(storeMarkets.of(owner.store())).getFirst().code(), "E2E-OP");
        assertPrinted(owner, online + "-SUB", "DELIVERY_HANDOVER", printer);
        String handover = jdbc.queryForObject("select snapshot from biz_print_fact where store_order_no=? and scene=?",
                String.class, online + "-SUB", "DELIVERY_HANDOVER");
        assertTrue(handover.contains("\"maskedPhone\":\"138****5678\""), handover);
        assertFalse(handover.contains("13812345678"), handover);

        // 3. POS 门店零售单：现金付清 → 柜台收银小票
        var sale = storeOrders.create(new StoreOrderService.Scope(owner.entity(), owner.store(), "E2E-CLERK", false, false),
                new StoreOrderService.CreateCmd("E2E-POS-KEY", "E2E-POS-1", "POS", currency(owner), List.of(
                        new StoreOrderService.LineCmd("CUSTOM", null, 2, 600, "清潔用品", "TAXABLE", null)),
                        List.of(), null, null));
        cash.record(new OfflineRecordService.Scope(owner.entity(), owner.store(), "E2E-CLERK"),
                new OfflineRecordService.RecordCmd("E2E-CASH-1", 1200, currency(owner), "CASH", sale.subOrderNo(),
                        null, null, null));
        assertPrinted(owner, sale.subOrderNo(), "CASHIER_RECEIPT", printer);
        String receipt = jdbc.queryForObject("select snapshot from biz_print_fact where store_order_no=? and scene=?",
                String.class, sale.subOrderNo(), "CASHIER_RECEIPT");
        assertTrue(receipt.contains("\"method\":\"CASH\""), receipt);

        // 4. 丢一条事件：直接删掉发件箱里的「事实已就绪」，对账任务按来源补出任务
        String lost = "E2E-ONLINE-2";
        seedUnpaidOrder(lost, owner, "STORE_PICKUP");
        pay(lost);
        jdbc.update("delete from sys_outbox where event_type='ORDER_PRINT_FACT_READY' and aggregate_id=?", lost);
        assertEquals(0L, jobs(lost + "-SUB"));
        var now = java.time.Instant.now();
        reconcile.reconcile(new PrintMaintenanceCommand(new PrintScope("MAIN", owner.entity(), owner.store()),
                "SUB_ORDER", now.minusSeconds(3600), now.plusSeconds(5), 100, false));
        runPrinter();
        assertEquals("COMPLETED", jobStatus(lost + "-SUB", "ORDER_PAID"));
        assertEquals(5, cloud.submissions - submissionsBefore, "每张单据只送打印机一次");
    }

    /**
     * 发票：台湾店 POS 现金付清（收银小票）→ 开立（本地桩供应商，不出网）→ 证明联与明细自动打印 →
     * 折让 → 折让证明单自动打印。
     */
    @Test
    void invoiceIssueAndAllowancePrintTheirProofs() throws Exception {
        var owner = merchant("19600826201", "發票列印聯調店");
        // 台湾主体，统编用发票模块测试里的示例号（校验码合法），只在本地测试库
        jdbc.update("UPDATE mch_entity SET market='TW', pay_registration_no='12345675' WHERE entity_no=?", owner.entity());
        String printer = setUpPrinter(owner, "CASHIER_RECEIPT", "INVOICE_PROOF", "INVOICE_DETAIL", "INVOICE_ALLOWANCE");
        int rocYear = java.time.LocalDate.now().getYear() - 1911;
        int month = java.time.LocalDate.now().getMonthValue();
        String period = String.format("%03d%02d", rocYear, month % 2 == 0 ? month : month + 1);
        data(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/biz/invoice-setup/profile")
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "regimeCode", "TW_EGUI", "gatewayCode", "STUB"))), owner);
        data(post("/biz/invoice-setup/ranges").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
                Map.of("regimeCode", "TW_EGUI", "periodCode", period, "track", "AB", "startNo", 22000000,
                        "endNo", 22000049, "storeNo", owner.store()))), owner);

        var sale = storeOrders.create(new StoreOrderService.Scope(owner.entity(), owner.store(), "E2E-CLERK", false, false),
                new StoreOrderService.CreateCmd("E2E-IVC-KEY", "E2E-IVC-1", "POS", "TWD", List.of(
                        new StoreOrderService.LineCmd("CUSTOM", null, 1, 1000, "清潔用品", "TAXABLE", null)),
                        List.of(), null, null));
        cash.record(new OfflineRecordService.Scope(owner.entity(), owner.store(), "E2E-CLERK"),
                new OfflineRecordService.RecordCmd("E2E-IVC-CASH", 1000, "TWD", "CASH", sale.subOrderNo(),
                        null, null, null));
        assertPrinted(owner, sale.subOrderNo(), "CASHIER_RECEIPT", printer);

        // 发票域的 SQL 用 MySQL 语法（FOR SHARE 等），H2 跑不了：开立与折让只在 SHOP_TEST_DB=mysql
        //（backend/scripts/test-mysql.sh up）时跑，H2 下到这里记为跳过
        org.junit.jupiter.api.Assumptions.assumeTrue("mysql".equalsIgnoreCase(System.getenv("SHOP_TEST_DB")),
                "发票开立、折让只在 SHOP_TEST_DB=mysql 时跑");
        var invoice = data(post("/biz/invoices").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
                Map.of("sourceType", "SUB_ORDER", "sourceNo", sale.subOrderNo()))), owner);
        String invoiceNo = invoice.path("invoiceNo").asText();
        assertFalse(invoiceNo.isBlank(), invoice.toString());
        drainFactEvents();
        runPrinter();
        assertEquals("COMPLETED", businessJob(invoiceNo, "INVOICE_PROOF"));
        assertEquals("COMPLETED", businessJob(invoiceNo, "INVOICE_DETAIL"));

        var allowed = data(post("/biz/invoices/" + invoiceNo + "/allowances").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("amountMinor", 300, "reason", "部分退貨"))), owner);
        String allowanceNo = jdbc.queryForObject("select allowance_no from ivc_allowance where invoice_no=?",
                String.class, invoiceNo);
        assertNotNull(allowanceNo, allowed.toString());
        drainFactEvents();
        runPrinter();
        assertEquals("COMPLETED", businessJob(allowanceNo, "INVOICE_ALLOWANCE"));
        assertEquals(4, cloud.submissions - submissionsBefore, "收银小票、证明联、明细、折让证明单各一次");
    }

    // ------------------------------------------------------------------ 打印配置

    private String setUpPrinter(Owner owner, String... sceneCodes) {
        var actor = actor(owner, "e2e-printer");
        String printer = devices.createPrinter(new CreatePrinterReq(owner.store(), "收银台", 80, new Connection(
                "CLOUD", E2eCloud.CODE, "e2euser", "E2E-SN-" + owner.store(), null, Map.of(), null,
                Map.of("user", "e2euser", "ukey", "e2e-test-key"))), actor).targetNo();
        devices.changeStatus(printer, new ChangeStatusReq(devices.getPrinter(printer, actor).printer().revision(),
                "ACTIVE", "e2e"), actor(owner, "e2e-active"));
        for (String scene : sceneCodes) {
            String route = routes.createRoute(new CreateRouteReq(owner.store(), scene), actor(owner, "route-" + scene))
                    .targetNo();
            routes.createRouteVersion(route, new CreateRouteVersionReq(0L, List.of(new RouteRule("default", 0,
                    new RoutePredicate(List.of()), List.of(new RouteTarget("main", printer, 1, true,
                    new TemplateSelection(TemplateSelectionMode.SCENE_DEFAULT, "STANDARD_80", null, null)))))),
                    actor(owner, "route-version-" + scene));
            routes.publishRoute(route, 1, new PublishRouteReq(1L, 0L), actor(owner, "route-publish-" + scene));
            // 门店为该场景开自动打印：触发点取场景目录里登记的
            var triggers = new HashSet<String>();
            scenes.require(scene).definition().path("triggers").forEach(t -> triggers.add(t.asText()));
            policies.saveScenePolicy(scene, new SaveScenePolicyReq(owner.store(), 0L, new Policy(true, false,
                    triggers, null, 15, 120, 3, 60, 600, Map.of("onIncident", false, "onBatchResolved", false,
                    "channels", List.of("IN_APP"), "recipientRoleKeys", List.of("MANAGER")),
                    new PrintOutputOptions(false, PdfOutputProfile.ORIGINAL_ROLL))), actor(owner, "policy-" + scene));
        }
        return printer;
    }

    private PrintActor actor(Owner owner, String key) {
        return new PrintActor("MAIN", owner.entity(), owner.store(), "MERCHANT", "E2E-OWNER", owner.store() + ":" + key, Set.of(
                "SOURCE_ORDER_READ", "SOURCE_INVOICE_READ", "SOURCE_INVOICE_ALLOWANCE_READ", "biz:print:read",
                "biz:print:submit", "biz:print:device", "biz:print:config", "biz:print:resolve"));
    }

    // ------------------------------------------------------------------ 打印执行

    /** 把发件箱里还没投过的「事实已就绪」交给打印中心（生产上由投递泵做），再跑一轮投递与回执。 */
    private void assertPrinted(Owner owner, String subOrderNo, String scene, String printer) {
        drainFactEvents();
        runPrinter();
        assertEquals("COMPLETED", jobStatus(subOrderNo, scene), scene);
        assertEquals(printer, jdbc.queryForObject("select j.printer_no from prn_job j join prn_request r on"
                + " r.request_no=j.request_no where r.biz_no=? and r.scene=?", String.class, factNo(subOrderNo, scene),
                scene));
    }

    private void drainFactEvents() {
        for (var row : outbox.selectList(null)) {
            if (!Set.of("ORDER_PRINT_FACT_READY", "BUSINESS_PRINT_FACT_READY").contains(row.getEventType())) continue;
            if (!consumed.add(row.getId())) continue;
            factConsumer.consume(row);
        }
    }

    private void runPrinter() {
        var budget = new PrintWorkerBudget(50, Duration.ofSeconds(30), "e2e");
        dispatch.dispatchCloud(budget);
        receipts.applyPending(budget);
        for (var a : jdbc.queryForList("select attempt_no,provider_scope,provider_job_id,credential_ref,"
                + "connection_snapshot,tenant_no,entity_no,store_no from prn_attempt where attempt_kind='SEND'"
                + " and status in ('ACCEPTED','SUBMITTING')")) {
            dispatch.reconcileAttempt(new PrintAttemptRef(new PrintScope((String) a.get("tenant_no"),
                    (String) a.get("entity_no"), (String) a.get("store_no")), (String) a.get("attempt_no"),
                    (String) a.get("provider_scope"), (String) a.get("provider_job_id"),
                    (String) a.get("credential_ref"), codec.freeze((String) a.get("connection_snapshot"))));
        }
        receipts.applyPending(budget);
    }

    private String jobStatus(String subOrderNo, String scene) {
        var rows = jdbc.queryForList("select j.delivery_stage from prn_job j join prn_request r on r.request_no=j.request_no"
                + " where r.biz_no=? and r.scene=?", String.class, factNo(subOrderNo, scene), scene);
        assertEquals(1, rows.size(), () -> scene + " jobs " + rows + " requests "
                + jdbc.queryForList("select request_no,status,block_code,scene,biz_no from prn_request where scene=?", scene)
                + " fact " + jdbc.queryForList("select print_fact_no,printability,block_code,diagnostics,tenant_no,entity_no,store_no"
                + " from biz_print_fact where store_order_no=? and scene=?", subOrderNo, scene)
                + " events " + jdbc.queryForList("select id,event_type,aggregate_id from sys_outbox where event_type like '%PRINT%'"));
        return rows.getFirst();
    }

    private long jobs(String subOrderNo) {
        return jdbc.queryForObject("select count(*) from prn_job j join prn_request r on r.request_no=j.request_no"
                + " join biz_print_fact f on f.print_fact_no=r.biz_no where f.store_order_no=?", Long.class, subOrderNo);
    }

    /** 业务来源（发票、折让）的任务状态：请求的 biz_no 是事实号，事实号带在事件载荷里，按来源号在请求上找 */
    private String businessJob(String sourceNo, String scene) {
        var rows = jdbc.queryForList("select j.delivery_stage from prn_job j join prn_request r on"
                + " r.request_no=j.request_no where r.scene=? and r.source_ref like ?", String.class, scene,
                "%" + sourceNo + "%");
        assertEquals(1, rows.size(), () -> scene + " " + sourceNo + " jobs " + rows + " requests "
                + jdbc.queryForList("select request_no,status,block_code,scene,biz_no,source_ref from prn_request where scene=?", scene));
        return rows.getFirst();
    }

    private tools.jackson.databind.JsonNode data(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, Owner owner)
            throws Exception {
        String body = mvc.perform(request.header("Authorization", "Bearer " + owner.token())
                        .header("X-Store-No", owner.store()))
                .andReturn().getResponse().getContentAsString();
        var root = json.readTree(body);
        assertEquals(0, root.path("code").asInt(), body);
        return root.path("data");
    }

    private String factNo(String subOrderNo, String scene) {
        return jdbc.queryForObject("select print_fact_no from biz_print_fact where store_order_no=? and scene=?",
                String.class, subOrderNo, scene);
    }

    // ------------------------------------------------------------------ 业务数据

    private String currency(Owner owner) {
        return markets.find(merchantPort.marketOf(owner.entity())).orElseThrow().currency();
    }

    /** 支付侧（本地桩 near-pay）确认收款，再走真实的 markPaid 回写订单（与支付回调、对账补单同一入口）。 */
    private void pay(String order) {
        var paid = ai.neargo.shop.support.RefundScenarioPayments.receivedForOrder(jdbc, nearPay, order);
        orderService.markPaid(order, paid.payChannel(), paid.tradeNo());
    }

    private void seedUnpaidOrder(String order, Owner owner, String fulfillment) {
        jdbc.update("insert into ord_pay_group(pay_group_no,user_no,pay_amount,goods_amount,status,currency,created_at,"
                + "updated_at) values(?,'E2E-BUYER',8800,10000,'WAIT_PAY','CNY',now(),now())", order);
        jdbc.update("insert into ord_store_order(store_order_no,pay_group_no,user_no,entity_no,entity_name,store_no,"
                + "goods_amount,discount_amount,freight_amount,pay_amount,fulfillment,status,receiver_name,"
                + "receiver_phone,receiver_address,created_at,updated_at) values(?,?,'E2E-BUYER',?,'支付打印联调店',?,"
                + "10000,1200,0,8800,?,'WAIT_PAY','王小明','13812345678','台北市信義區市府路1號',now(),now())",
                order + "-SUB", order, owner.entity(), owner.store(), fulfillment);
        jdbc.update("insert into ord_item(store_order_no,pay_group_no,goods_no,sku_no,title,qty,amount,price,"
                + "created_at,updated_at) values(?,?,'E2E-GOODS','E2E-SKU','联调商品',2,10000,5000,now(),now())",
                order + "-SUB", order);
    }

    private Owner merchant(String phone, String name) throws Exception {
        String user = TestLogin.consumer(mvc, json, otp, phone);
        String application = mvc.perform(post("/mp/merchant/apply").header("Authorization", "Bearer " + user)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                                "name", name, "subject", "INDIVIDUAL_BIZ", "contactName", "打印联调",
                                "contactPhone", phone, "category", "食品", "serviceScope", "COMMUNITY",
                                "communityNos", List.of("CM001")))))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString();
        String applyNo = json.readTree(application).path("data").path("applyNo").asText();
        mvc.perform(post("/ops/merchant/apply/" + applyNo + "/audit")
                        .header("Authorization", "Bearer " + TestLogin.operator(mvc, json, "bd", "bd123"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"))
                .andExpect(jsonPath("$.code").value(0));
        String entity = jdbc.queryForObject("select entity_no from mch_entity where name=?", String.class, name);
        String store = jdbc.queryForObject("select store_no from mch_store where entity_no=?", String.class, entity);
        return new Owner(TestLogin.merchantOwner(mvc, json, otp, phone), entity, store);
    }

    private record Owner(String token, String entity, String store) {}

    /** 云打印机桩：受理即回厂商单号，查询即回「已打印」（厂商确认级证据）。 */
    static class E2eCloud implements PrintDispatchPort {
        static final String CODE = "E2E_CLOUD";
        int submissions;

        public String adapterCode() {
            return CODE;
        }

        public PrintAdapterCapabilities capabilities() {
            return new PrintAdapterCapabilities(CODE, false, false, true, false, Set.of(58, 80),
                    Set.of(PrintEvidenceLevel.PROVIDER_CONFIRMED));
        }

        public DispatchResult submit(PrintDispatch d) {
            submissions++;
            return new DispatchResult(DispatchOutcome.ACCEPTED, "VENDOR-" + d.jobNo(),
                    new PrintJsonCodec().freeze(Map.of("queueTerminated", false, "partialOutput", false)), null);
        }

        public QueryResult query(PrintAttemptRef r) {
            return new QueryResult(ObservedPrintStatus.CONFIRMED, PrintEvidenceLevel.PROVIDER_CONFIRMED, true, false,
                    new PrintJsonCodec().freeze(Map.of()));
        }

        public CancelResult cancel(PrintAttemptRef r) {
            throw new AssertionError("NO_QUEUE_WIDE_CANCEL");
        }
    }
}
