package ai.neargo.shop.scenario;

import ai.neargo.secret.api.KeyOwner;
import ai.neargo.secret.api.SecretException;
import ai.neargo.secret.api.SecretNamespace;
import ai.neargo.secret.api.SecretRef;
import ai.neargo.secret.api.SecretVault;
import ai.neargo.shop.auth.TokenStores;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.event.SysOutboxMapper;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintDeviceDtos.*;
import ai.neargo.shop.printbridge.PrintFactReadyConsumer;
import ai.neargo.shop.printbridge.StoreRefundReceiptConsumer;
import ai.neargo.shop.printing.center.dispatch.PrintDispatchService;
import ai.neargo.shop.printing.center.dispatch.PrintReceiptService;
import ai.neargo.shop.printing.center.support.PrintJsonCodec;
import ai.neargo.shop.printing.center.template.PrintSceneRegistry;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.spi.printing.PrintDispatchPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.support.MerchantApplications;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.StoreOrderService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 零售小票并入打印任务（TDD-零售小票并入打印任务 §5）：POS 现金付清只得一张销售小票任务；显式要一张不多出一张；
 * 补打是新任务且挂在原任务名下；门店订单退款落帐后各得一张退款小票；收银端本机兜底打印回报后服务端不再出纸。
 *
 * <p>打印机是本地桩（不出网），建单与现金记账走真实服务；退款落帐的 SQL 只能在 MySQL 上跑，这里用它留下的流水行与事件接着测。
 */
@SpringBootTest(properties = "shop.print.enabled=true")
@ActiveProfiles("test")
class RetailTicketPrintFlowTest {
    private static final String RECEIPT = "CASHIER_RECEIPT";
    private static final String REFUND = "REFUND_RECEIPT";

    @TempDir static Path artifacts;
    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper json;
    @Autowired OtpStore otp;
    @Autowired TokenStores tokens;
    @Autowired JdbcTemplate jdbc;
    @Autowired SysOutboxMapper outbox;
    @Autowired PrintFactReadyConsumer factConsumer;
    @Autowired StoreRefundReceiptConsumer refundConsumer;
    @Autowired PrintDeviceService devices;
    @Autowired PrintRouteService routes;
    @Autowired PrintScenePolicyService policies;
    @Autowired PrintSceneRegistry scenes;
    @Autowired PrintDispatchService dispatch;
    @Autowired PrintReceiptService receipts;
    @Autowired PrintJsonCodec codec;
    @Autowired MarketPort markets;
    @Autowired MerchantQueryPort merchantPort;
    @Autowired StoreOrderService storeOrders;
    @Autowired OfflinePaymentMapper ledger;
    @Autowired OutboxEventBus events;
    @Autowired OfflineRecordService cash;
    @Autowired TicketCloud cloud;
    MockMvc mvc;

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry properties) {
        properties.add("shop.print.artifacts.root", () -> artifacts.toString());
        properties.add("shop.print.artifacts.signing-key", () -> "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
    }

    @TestConfiguration
    static class Cloud {
        @Bean
        TicketCloud ticketCloud() {
            return new TicketCloud();
        }

        /** 打印机凭据封进保险库；测试环境没有主密钥，换成按归属核对的内存保险库。 */
        @Bean
        @Primary
        SecretVault memoryVault() {
            return new SecretVault() {
                final Map<Long, byte[]> blobs = new ConcurrentHashMap<>();
                final Map<Long, KeyOwner> owners = new ConcurrentHashMap<>();
                final AtomicLong ids = new AtomicLong();

                public SecretRef seal(KeyOwner owner, byte[] plaintext) {
                    long id = ids.incrementAndGet();
                    blobs.put(id, plaintext.clone());
                    owners.put(id, owner);
                    return new SecretRef(id);
                }

                public byte[] open(SecretNamespace namespace, SecretRef ref) {
                    throw new AssertionError("must open by owner");
                }

                public byte[] open(KeyOwner expected, SecretRef ref) {
                    if (!expected.equals(owners.get(ref.blobId())))
                        throw new SecretException(SecretException.Reason.OWNER_MISMATCH, "blob " + ref.blobId());
                    return blobs.get(ref.blobId()).clone();
                }
            };
        }
    }

    @BeforeEach
    void client() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        jdbc.execute("CREATE ALIAS IF NOT EXISTS JSON_VALUE FOR '" + getClass().getName() + ".jsonValue'");
    }

    /** H2 用的 JSON_VALUE(doc, '$.field')：只支持顶层字段，取不到回 null。 */
    public static String jsonValue(String doc, String path) {
        if (doc == null || path == null || !path.startsWith("$.")) return null;
        var node = JsonMapper.builder().build().readTree(doc).path(path.substring(2));
        return node.isMissingNode() || node.isNull() ? null : node.asText();
    }

    // ------------------------------------------------------------------ AC1：付清只一张

    @Test
    void paidSaleGetsExactlyOneReceiptJob() throws Exception {
        var owner = merchant("19600827101", "小票一张店");
        setUpPrinter(owner, RECEIPT);
        String order = paidSale(owner, "T1", 1200);

        drainFactEvents();
        // 事件重投：同一份事实再来一遍，不能多出请求或任务
        for (var row : factEvents()) factConsumer.consume(row);

        assertEquals(1L, count("select count(*) from biz_print_fact where store_order_no=? and scene=?", order, RECEIPT));
        assertEquals(1L, requests(order, RECEIPT));
        assertEquals(1L, jobs(order, RECEIPT));

        var ticket = single(tickets(owner, order, RECEIPT));
        assertEquals(RECEIPT, ticket.path("scene").asText());
        assertEquals(1, ticket.path("jobs").size(), ticket.toString());
        assertEquals("INITIAL", ticket.path("jobs").path(0).path("jobKind").asText());
        assertEquals("PENDING", ticket.path("jobs").path(0).path("status").asText());

        long before = outputs(owner);
        runPrinter();
        runPrinter();
        assertEquals(1, outputs(owner) - before, "同一张小票只送打印机一次");
        assertEquals("COMPLETED", single(tickets(owner, order, RECEIPT)).path("jobs").path(0).path("status").asText());
    }

    // ------------------------------------------------------------------ AC4：显式要一张不重复

    @Test
    void explicitPrintNeverAddsASecondInitial() throws Exception {
        var owner = merchant("19600827102", "小票显式店");
        setUpPrinter(owner, RECEIPT);
        String order = paidSale(owner, "T2", 800);
        drainFactEvents();

        var body = Map.of("sourceNo", order, "scene", RECEIPT);
        var first = data(post("/biz/print/ticket/print").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)), owner);
        var second = data(post("/biz/print/ticket/print").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)), owner);

        assertEquals(1, first.path("jobs").size(), first.toString());
        assertEquals(first.path("jobs").path(0).path("jobNo").asText(), second.path("jobs").path(0).path("jobNo").asText());
        assertEquals(1L, requests(order, RECEIPT));
        assertEquals(1L, jobs(order, RECEIPT));

        // 这张单没有的票：回 404 而不是凭空建一张
        mvc.perform(post("/biz/print/ticket/print").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("sourceNo", order, "scene", REFUND)))
                        .header("Authorization", "Bearer " + owner.token()).header("X-Store-No", owner.store()))
                .andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.not(0)));
    }

    // ------------------------------------------------------------------ AC2：补打可追溯

    @Test
    void reprintCreatesATraceableJob() throws Exception {
        var owner = merchant("19600827103", "小票补打店");
        setUpPrinter(owner, RECEIPT);
        String order = paidSale(owner, "T3", 600);
        drainFactEvents();
        runPrinter();
        String original = single(tickets(owner, order, RECEIPT)).path("jobs").path(0).path("jobNo").asText();

        var request = post("/biz/print/ticket/reprint").contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", "T3-REPRINT-1")
                .content(json.writeValueAsString(Map.of("sourceNo", order, "scene", RECEIPT, "reason", "客人要求")));
        var ticket = data(request, owner);
        assertEquals(2, ticket.path("jobs").size(), ticket.toString());
        var reprint = ticket.path("jobs").path(1);
        assertEquals("REPRINT", reprint.path("jobKind").asText());
        assertEquals(original, reprint.path("rootJobNo").asText());
        assertEquals(original, reprint.path("parentJobNo").asText());
        assertEquals("客人要求", reprint.path("reprintReason").asText());
        assertFalse(reprint.path("requestedBy").asText().isBlank(), reprint.toString());
        assertNotEquals(original, reprint.path("jobNo").asText());

        // 同一幂等键重放：还是这两张
        assertEquals(2, data(post("/biz/print/ticket/reprint").contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", "T3-REPRINT-1")
                .content(json.writeValueAsString(Map.of("sourceNo", order, "scene", RECEIPT, "reason", "客人要求"))),
                owner).path("jobs").size());

        long before = outputs(owner);
        runPrinter();
        assertEquals(1, outputs(owner) - before, "补打出一张");
        var after = single(tickets(owner, order, RECEIPT));
        assertEquals("COMPLETED", after.path("jobs").path(1).path("status").asText());
        assertEquals(1L, count("select count(*) from prn_job where store_no=? and job_kind='INITIAL'", owner.store()));
    }

    // ------------------------------------------------------------------ AC3：退款小票

    @Test
    void refundGetsItsOwnReceiptJobOnce() throws Exception {
        var owner = merchant("19600827104", "小票退款店");
        setUpPrinter(owner, RECEIPT, REFUND);
        String order = paidSale(owner, "T4", 1200);
        drainFactEvents();
        runPrinter();

        refundRecorded(owner, order, "T4-REFUND-1", 500, 500, false);
        drainRefundEvents();
        // 退款事件重投：同一个退款单号只有一条事实
        for (var row : refundEvents()) refundConsumer.consume(row);
        drainFactEvents();

        assertEquals(1L, count("select count(*) from biz_print_fact where store_order_no=? and scene=?", order, REFUND));
        assertEquals(1L, jobs(order, REFUND));
        assertEquals(1L, jobs(order, RECEIPT), "退款不动销售小票");
        var snapshot = json.readTree(jdbc.queryForObject(
                "select snapshot from biz_print_fact where store_order_no=? and scene=?", String.class, order, REFUND));
        assertEquals("500", snapshot.path("fields").path("refundedAmount").path("minor").asText(), snapshot.toString());
        assertEquals("CASH", snapshot.path("fields").path("refundChannel").asText(), snapshot.toString());
        assertEquals("部分退款", snapshot.path("lines").path(0).path("title").asText());
        assertEquals("READY", jdbc.queryForObject(
                "select printability from biz_print_fact where store_order_no=? and scene=?", String.class, order, REFUND));

        // 再退剩下的：第二个退款单号、第二张退款小票
        refundRecorded(owner, order, "T4-REFUND-2", 700, 1200, true);
        drainRefundEvents();
        drainFactEvents();
        assertEquals(2L, jobs(order, REFUND));
        assertEquals(1L, count("select count(*) from biz_print_fact where store_order_no=? and scene=? and snapshot like ?",
                order, REFUND, "%整单退款%"));

        long before = outputs(owner);
        runPrinter();
        runPrinter();
        assertEquals(2, outputs(owner) - before, "两笔退款各出一张");

        var all = tickets(owner, order, null);
        assertEquals(3, all.size(), all.toString());
        var refundTickets = tickets(owner, order, REFUND);
        assertEquals(2, refundTickets.size());
        for (var t : refundTickets) assertEquals("COMPLETED", t.path("jobs").path(0).path("status").asText());
    }

    // ------------------------------------------------------------------ AC5：本机兜底回报

    @Test
    void localFallbackReportClosesThePendingJob() throws Exception {
        var owner = merchant("19600827105", "小票兜底店");
        setUpPrinter(owner, RECEIPT);
        String order = paidSale(owner, "T5", 900);
        drainFactEvents();

        var report = localReport(order, "receipt:" + order, "INITIAL", "CLAIM_TIMEOUT", null);
        var done = data(post("/biz/print/ticket/local/report").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(report)), owner);
        assertEquals("RECORDED", done.path("outcome").asText(), done.toString());

        var job = single(tickets(owner, order, RECEIPT)).path("jobs").path(0);
        assertEquals(done.path("jobNo").asText(), job.path("jobNo").asText());
        assertEquals("COMPLETED", job.path("status").asText());
        assertEquals("LOCAL_FALLBACK", job.path("resultEvidence").asText());

        long before = outputs(owner);
        runPrinter();
        assertEquals(0, outputs(owner) - before, "本机已打，服务端不再出纸");

        // 同一台机同一个本机键重放：只认第一次
        var replay = data(post("/biz/print/ticket/local/report").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(report)), owner);
        assertEquals("REPLAYED", replay.path("outcome").asText());
        assertEquals(1L, count("select count(*) from prn_attempt where store_no=? and source_type='LOCAL'", owner.store()));

        // 这张单服务端没有任务（单号不存在）：不留痕，回 NO_JOB
        var none = data(post("/biz/print/ticket/local/report").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(localReport("NO-SUCH-ORDER", "receipt:none", "INITIAL", "OFFLINE", null))),
                owner);
        assertEquals("NO_JOB", none.path("outcome").asText());
    }

    // ------------------------------------------------------------------ AC6：服务端已打后只留痕

    @Test
    void localReportAfterServerPrintOnlyLeavesATrace() throws Exception {
        var owner = merchant("19600827106", "小票留痕店");
        setUpPrinter(owner, RECEIPT);
        String order = paidSale(owner, "T6", 700);
        drainFactEvents();
        runPrinter();

        var traced = data(post("/biz/print/ticket/local/report").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(localReport(order, "receipt:" + order, "INITIAL", "CLAIM_TIMEOUT", null))),
                owner);
        assertEquals("TRACE_ONLY", traced.path("outcome").asText(), traced.toString());
        var job = single(tickets(owner, order, RECEIPT)).path("jobs").path(0);
        assertEquals("COMPLETED", job.path("status").asText());
        assertEquals("PROVIDER_CONFIRMED", job.path("resultEvidence").asText(), "服务端的结果不被本机回报改写");
        String summary = jdbc.queryForObject(
                "select result_summary from prn_attempt where store_no=? and source_type='LOCAL'", String.class, owner.store());
        assertEquals("COMPLETED", json.readTree(summary).path("jobStageBefore").asText(), summary);

        // 断网期间的本机补打：联网后回报，服务端补出一张补打任务并直接记为已打
        long before = outputs(owner);
        var reprint = data(post("/biz/print/ticket/local/report").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(localReport(order, "reprint:" + order + ":1", "REPRINT", "OFFLINE", "客人要求"))),
                owner);
        assertEquals("RECORDED", reprint.path("outcome").asText(), reprint.toString());
        var after = single(tickets(owner, order, RECEIPT));
        assertEquals(2, after.path("jobs").size(), after.toString());
        assertEquals("REPRINT", after.path("jobs").path(1).path("jobKind").asText());
        assertEquals("LOCAL_FALLBACK", after.path("jobs").path(1).path("resultEvidence").asText());
        assertEquals("客人要求", after.path("jobs").path(1).path("reprintReason").asText());
        runPrinter();
        assertEquals(0, outputs(owner) - before, "本机补打已记，服务端不重复出纸");
    }

    // ------------------------------------------------------------------ 业务数据

    /** POS 建一张零售单并现金付清，回门店订单号。 */
    private String paidSale(Owner owner, String tag, long amountMinor) {
        var sale = storeOrders.create(new StoreOrderService.Scope(owner.entity(), owner.store(), tag + "-CLERK", false, false),
                new StoreOrderService.CreateCmd(tag + "-KEY", tag + "-CLIENT", "POS", currency(owner), List.of(
                        new StoreOrderService.LineCmd("CUSTOM", null, 1, amountMinor, "清潔用品", "TAXABLE", null)),
                        List.of(), null, null));
        cash.record(new OfflineRecordService.Scope(owner.entity(), owner.store(), tag + "-CLERK"),
                new OfflineRecordService.RecordCmd(tag + "-CASH", amountMinor, currency(owner), "CASH", sale.storeOrderNo(),
                        null, null, null));
        return sale.storeOrderNo();
    }

    /**
     * 一笔现金退款落帐后留下的两样东西：流水上的退款行（用落帐那条写入语句）和 {@code STORE_ORDER_REFUNDED} 事件。
     * 落帐服务本身的 SQL 是 MySQL 写法（UPDATE … JOIN），H2 测试库跑不了，它由 {@code StoreOrderMysqlTest} 另测；
     * 这里验证的是事件之后的那一段。
     */
    private void refundRecorded(Owner owner, String order, String refundNo, long amountMinor, long refundedTotal,
                                boolean full) {
        String cashRecord = jdbc.queryForObject(
                "select record_no from ord_payment where store_order_no=? and purpose='PAY'", String.class, order);
        ledger.insertOrderRefund(owner.entity(), owner.store(), "RF-" + refundNo, -amountMinor, currency(owner), "CASH",
                order, "OFFLINE", null, null, refundNo, cashRecord, "REFUND", LocalDateTime.now(java.time.ZoneOffset.UTC), "T4-CLERK");
        events.publish(new OrderEvents.StoreOrderRefunded(order, null, "POS", owner.entity(), owner.store(), refundNo,
                amountMinor, refundedTotal, full, null, "CNY", 0L, null));
    }

    private Map<String, Object> localReport(String order, String localKey, String kind, String reason, String reprintReason) {
        var body = new LinkedHashMap<String, Object>();
        body.put("sourceNo", order);
        body.put("scene", RECEIPT);
        body.put("localKey", localKey);
        body.put("deviceId", "POS-DEVICE-1");
        body.put("kind", kind);
        body.put("reason", reason);
        body.put("printedAt", Instant.now().toString());
        body.put("printerName", "內建印表機");
        if (reprintReason != null) body.put("reprintReason", reprintReason);
        return body;
    }

    private String currency(Owner owner) {
        return markets.find(merchantPort.marketOf(owner.entity())).orElseThrow().currency();
    }

    // ------------------------------------------------------------------ 查询

    private JsonNode tickets(Owner owner, String order, String scene) throws Exception {
        var request = get("/biz/print/ticket/list").param("sourceNo", order);
        return data(scene == null ? request : request.param("scene", scene), owner);
    }

    private static JsonNode single(JsonNode list) {
        assertEquals(1, list.size(), list.toString());
        return list.path(0);
    }

    private long requests(String order, String scene) {
        return count("select count(*) from prn_request r join biz_print_fact f on f.print_fact_no=r.biz_no"
                + " where f.store_order_no=? and r.scene=?", order, scene);
    }

    private long jobs(String order, String scene) {
        return count("select count(*) from prn_job j join prn_request r on r.request_no=j.request_no"
                + " join biz_print_fact f on f.print_fact_no=r.biz_no where f.store_order_no=? and r.scene=?", order, scene);
    }

    /** 这家门店的任务送到打印机的次数。几条测试共用一个库，打印轮次会顺带送出别家的任务，所以按门店数。 */
    private long outputs(Owner owner) {
        var mine = new HashSet<>(jdbc.queryForList("select job_no from prn_job where store_no=?", String.class, owner.store()));
        return cloud.submitted.stream().filter(mine::contains).count();
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private JsonNode data(MockHttpServletRequestBuilder request, Owner owner) throws Exception {
        String body = mvc.perform(request.header("Authorization", "Bearer " + owner.token())
                        .header("X-Store-No", owner.store()))
                .andReturn().getResponse().getContentAsString();
        var root = json.readTree(body);
        assertEquals(0, root.path("code").asInt(), body);
        return root.path("data");
    }

    // ------------------------------------------------------------------ 事件与打印执行

    final Set<Long> consumed = new HashSet<>();

    private List<SysOutbox> factEvents() {
        return outbox.selectList(null).stream()
                .filter(row -> Set.of("ORDER_PRINT_FACT_READY", "BUSINESS_PRINT_FACT_READY").contains(row.getEventType()))
                .toList();
    }

    private List<SysOutbox> refundEvents() {
        return outbox.selectList(null).stream().filter(row -> refundConsumer.supports(row.getEventType())).toList();
    }

    /** 把发件箱里还没投过的「事实已就绪」交给打印中心（生产上由投递泵做）。 */
    private void drainFactEvents() {
        for (var row : factEvents()) if (consumed.add(row.getId())) factConsumer.consume(row);
    }

    private void drainRefundEvents() {
        for (var row : refundEvents()) if (consumed.add(row.getId())) refundConsumer.consume(row);
    }

    private void runPrinter() {
        var budget = new PrintWorkerBudget(50, Duration.ofSeconds(30), "ticket-flow");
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

    // ------------------------------------------------------------------ 打印配置与商户

    private void setUpPrinter(Owner owner, String... sceneCodes) {
        var actor = actor(owner, "ticket-printer");
        String printer = devices.createPrinter(new CreatePrinterReq(owner.store(), "收银台", 80, new Connection(
                "CLOUD", TicketCloud.CODE, "ticketuser", "TICKET-SN-" + owner.store(), null, Map.of(), null,
                Map.of("user", "ticketuser", "ukey", "ticket-test-key"))), actor).targetNo();
        devices.changeStatus(printer, new ChangeStatusReq(devices.getPrinter(printer, actor).printer().revision(),
                "ACTIVE", "ticket"), actor(owner, "ticket-active"));
        for (String scene : sceneCodes) {
            String route = routes.createRoute(new CreateRouteReq(owner.store(), scene), actor(owner, "route-" + scene))
                    .targetNo();
            routes.createRouteVersion(route, new CreateRouteVersionReq(0L, List.of(new RouteRule("default", 0,
                    new RoutePredicate(List.of()), List.of(new RouteTarget("main", printer, 1, true,
                    new TemplateSelection(TemplateSelectionMode.SCENE_DEFAULT, "STANDARD_80", null, null)))))),
                    actor(owner, "route-version-" + scene));
            routes.publishRoute(route, 1, new PublishRouteReq(1L, 0L), actor(owner, "route-publish-" + scene));
            var triggers = new HashSet<String>();
            scenes.require(scene).definition().path("triggers").forEach(t -> triggers.add(t.asText()));
            policies.saveScenePolicy(scene, new SaveScenePolicyReq(owner.store(), 0L, new Policy(true, false,
                    triggers, null, 15, 120, 3, 60, 600, Map.of("onIncident", false, "onBatchResolved", false,
                    "channels", List.of("IN_APP"), "recipientRoleKeys", List.of("MANAGER")),
                    new PrintOutputOptions(false, PdfOutputProfile.ORIGINAL_ROLL))), actor(owner, "policy-" + scene));
        }
    }

    private PrintActor actor(Owner owner, String key) {
        return new PrintActor("MAIN", owner.entity(), owner.store(), "MERCHANT", "TICKET-OWNER", owner.store() + ":" + key,
                Set.of("SOURCE_ORDER_READ", "SOURCE_REFUND_READ", "biz:print:read", "biz:print:submit",
                        "biz:print:device", "biz:print:config", "biz:print:resolve"));
    }

    private Owner merchant(String phone, String name) throws Exception {
        String user = TestLogin.merchantOwner(mvc, json, otp, phone);
        String application = MerchantApplications.submit(mvc, json, user, json.writeValueAsString(Map.of(
                "name", name, "subject", "INDIVIDUAL_BIZ", "contactName", "小票联调",
                "contactPhone", phone, "category", "食品", "serviceScope", "COMMUNITY",
                "communityNos", List.of("CM001"))));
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

    /** 云打印机桩：受理即回厂商单号，查询即回「已打印」。 */
    static class TicketCloud implements PrintDispatchPort {
        static final String CODE = "TICKET_CLOUD";
        final List<String> submitted = new CopyOnWriteArrayList<>();

        public String adapterCode() {
            return CODE;
        }

        public PrintAdapterCapabilities capabilities() {
            return new PrintAdapterCapabilities(CODE, false, false, true, false, Set.of(58, 80),
                    Set.of(PrintEvidenceLevel.PROVIDER_CONFIRMED));
        }

        public DispatchResult submit(PrintDispatch d) {
            submitted.add(d.jobNo());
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
