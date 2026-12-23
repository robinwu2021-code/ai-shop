package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.service.impl.RolePointStore;
import ai.neargo.shop.support.OrderJourneyFixture;
import ai.neargo.shop.support.TestLogin;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * GS-23 线上单商家自己送（TDD-自送配送任务指派）：真实下单、付款，再走店长与配送员各自的接口，
 * 从付清一直到送达完成；改派、取消、越权、不该派的单都在同一套真实权限与状态机上验证。
 *
 * <p>用自己的内存库：下单夹具会动种子商家的帐号与配送员岗位，放在共享库里会带坏后面的测试。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:delivery-task-flow;MODE=MySQL;DATABASE_TO_LOWER=TRUE;"
        + "DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class DeliveryTaskFlowTest {

    private static final String ASSIGN = "/biz/order/delivery-task/assign";
    private static final String CANCEL = "/biz/order/delivery-task/cancel";
    private static final String START = "/biz/order/delivery-task/start";
    private static final String COMPLETE = "/biz/order/delivery-completions";
    private static final String MINE = "/biz/order/delivery-tasks";
    private static final String STORE_TASKS = "/biz/order/store-delivery-task/list";
    private static final String COURIERS = "/biz/order/delivery-task/courier/list";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private OtpStore otp;

    @Autowired
    private RolePointStore rolePoints;

    private OrderJourneyFixture journey;
    private String order;
    private String store;
    private Staff first;
    private Staff second;
    private Staff clerk;

    @BeforeEach
    void paidSelfDeliveryOrder() throws Exception {
        journey = new OrderJourneyFixture(context, phone(), phone());
        order = journey.purchase().subNo();
        jdbc.update("update ord_store_order set fulfillment='MERCHANT_DELIVERY' where store_order_no=?", order);
        store = jdbc.queryForObject("select store_no from ord_store_order where store_order_no=?", String.class, order);
        // 测试库里的配送员还是旧定义（发货、看订单）；换成正式岗位模板（n_base V7）那样只有「本人配送任务」
        rolePoints.replace("*", BizPerms.COURIER, Set.of(BizPerms.DELIVERY_SELF));
        first = staff("COURIER");
        second = staff("COURIER");
        clerk = staff("CS");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from ord_fulfillment where store_order_no=?", order);
        for (Staff s : List.of(first, second, clerk)) {
            jdbc.update("update mch_account set status='DISABLED' where mch_account_no=?", s.no());
        }
        journey.close();
    }

    @Test
    @DisplayName("付清 → 指派 → 开始配送 → 送达：任务与订单一起走到完成")
    void paidOrderIsAssignedStartedAndDelivered() throws Exception {
        assertThat(couriers()).contains(first.no(), second.no()).doesNotContain(clerk.no());
        assertThat(ok(get(MINE), first.token())).isEmpty();

        JsonNode task = ok(post(ASSIGN), owner(), assign(first, null));
        assertThat(task.path("taskNo").asString()).isNotBlank();
        assertThat(task.path("courierNo").asString()).isEqualTo(first.no());
        assertThat(task.path("status").asString()).isEqualTo("PENDING");
        assertThat(task.path("assignedAt").asLong()).isPositive();
        assertThat(orderStatus()).as("指派不动订单").isEqualTo("WAIT_FULFILL");

        JsonNode mine = ok(get(MINE), first.token());
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).path("storeOrderNo").asString()).isEqualTo(order);
        assertThat(mine.get(0).path("status").asString()).as("Pocket 靠它出「确认送达」按钮").isEqualTo("FULFILLING");
        assertThat(mine.get(0).path("taskStatus").asString()).isEqualTo("PENDING");
        assertThat(ok(get(MINE), second.token())).as("别人看不到").isEmpty();

        ok(post(START), first.token(), Map.of("storeOrderNo", order));
        ok(post(START), first.token(), Map.of("storeOrderNo", order));
        assertThat(orderStatus()).isEqualTo("FULFILLING");
        assertThat(ok(get(MINE), first.token()).get(0).path("taskStatus").asString()).isEqualTo("DOING");
        assertThat(events("SUB_ORDER_SHIPPED")).as("重复点开始只通知一次").isEqualTo(1);
        assertThat(printed("DELIVERY_HANDOVER")).as("出配送交接单").isEqualTo(1);
        assertThat(jdbc.queryForObject("select operator_no from ord_status_log where sub_order_no=?"
                + " and event='SHIP_BY_MERCHANT'", String.class, order)).isEqualTo(first.no());

        ok(post(COMPLETE), first.token(), Map.of("storeOrderNo", order));
        assertThat(orderStatus()).isEqualTo("COMPLETED");
        assertThat(events("SUB_ORDER_COMPLETED")).isEqualTo(1);
        assertThat(ok(get(MINE), first.token())).isEmpty();
        assertThat(code(post(COMPLETE), first.token(), Map.of("storeOrderNo", order)))
                .isEqualTo(ErrorCode.FORBIDDEN.code());

        JsonNode done = storeTasks("DELIVERED");
        assertThat(done).hasSize(1);
        assertThat(done.get(0).path("taskNo").asString()).isEqualTo(task.path("taskNo").asString());
        assertThat(done.get(0).path("deliveredAt").asLong()).isPositive();
        assertThat(storeTasks("DOING")).isEmpty();
    }

    @Test
    @DisplayName("第 1 步：有发货权限的店员备货，出拣货单")
    void staffWithShipPermissionPreparesTheOrder() throws Exception {
        Staff shipper = staff("CLERK");
        ok(post("/biz/order/" + order + "/prepare"), shipper.token(), Map.of());
        assertThat(printed("PICKING")).isEqualTo(1);
        jdbc.update("update mch_account set status='DISABLED' where mch_account_no=?", shipper.no());
    }

    @Test
    @DisplayName("没点「开始配送」也能直接回报送达：现在的 Pocket 只有这一个按钮")
    void courierMayCompleteWithoutStarting() throws Exception {
        ok(post(ASSIGN), owner(), assign(first, null));
        ok(post(COMPLETE), first.token(), Map.of("storeOrderNo", order));
        assertThat(orderStatus()).isEqualTo("COMPLETED");
        assertThat(storeTasks("DELIVERED")).hasSize(1);
    }

    @Test
    @DisplayName("改派要说清换掉哪一条；原来的人立刻看不到也做不了；换下来的记录留着")
    void reassignmentReplacesTheNamedTaskAndKeepsHistory() throws Exception {
        String taskNo = ok(post(ASSIGN), owner(), assign(first, null)).path("taskNo").asString();
        assertThat(ok(post(ASSIGN), owner(), assign(first, null)).path("taskNo").asString())
                .as("同一个人重复指派回原任务").isEqualTo(taskNo);
        assertThat(code(post(ASSIGN), owner(), assign(second, null))).isEqualTo(ErrorCode.CONFLICT.code());
        assertThat(code(post(ASSIGN), owner(), assign(second, "NOT-THE-CURRENT")))
                .isEqualTo(ErrorCode.CONFLICT.code());

        ok(post(START), first.token(), Map.of("storeOrderNo", order));
        String next = ok(post(ASSIGN), owner(), assign(second, taskNo)).path("taskNo").asString();
        assertThat(next).isNotEqualTo(taskNo);
        assertThat(ok(get(MINE), first.token())).isEmpty();
        assertThat(code(post(COMPLETE), first.token(), Map.of("storeOrderNo", order)))
                .isEqualTo(ErrorCode.FORBIDDEN.code());
        assertThat(storeTasks("CANCELLED")).extracting(t -> t.path("taskNo").asString()).containsExactly(taskNo);

        // 订单已在配送中，接手的人点开始只改自己的任务，不再通知顾客一次
        ok(post(START), second.token(), Map.of("storeOrderNo", order));
        assertThat(events("SUB_ORDER_SHIPPED")).isEqualTo(1);
        ok(post(COMPLETE), second.token(), Map.of("storeOrderNo", order));
        assertThat(orderStatus()).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("取消指派：任务收掉、订单不退回，之后还能再派")
    void cancelledAssignmentLeavesTheOrderAndAllowsAnother() throws Exception {
        ok(post(ASSIGN), owner(), assign(first, null));
        ok(post(CANCEL), owner(), Map.of("storeOrderNo", order));
        assertThat(ok(get(MINE), first.token())).isEmpty();
        assertThat(orderStatus()).isEqualTo("WAIT_FULFILL");
        assertThat(code(post(CANCEL), owner(), Map.of("storeOrderNo", order))).isEqualTo(ErrorCode.NOT_FOUND.code());
        assertThat(ok(post(ASSIGN), owner(), assign(second, null)).path("courierNo").asString())
                .isEqualTo(second.no());
    }

    @Test
    @DisplayName("老板可以派给自己，用自己的登录看得到也送得了")
    void ownerCanDeliverPersonally() throws Exception {
        String ownerNo = ok(get("/biz/context"), owner()).path("staffNo").asString();
        assertThat(couriers()).contains(ownerNo);
        ok(post(ASSIGN), owner(), Map.of("storeOrderNo", order, "courierNo", ownerNo));
        assertThat(ok(get(MINE), owner())).extracting(t -> t.path("storeOrderNo").asString()).contains(order);
        ok(post(COMPLETE), owner(), Map.of("storeOrderNo", order));
        assertThat(orderStatus()).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("没有配送权限的人不能被指派；配送员以外的人进不了自己的任务；别人的任务动不了")
    void onlyEligibleStaffAndOnlyTheirOwnTasks() throws Exception {
        assertThat(code(post(ASSIGN), owner(), assign(clerk, null))).isEqualTo(ErrorCode.FORBIDDEN.code());
        assertThat(code(post(ASSIGN), owner(), Map.of("storeOrderNo", order, "courierNo", "NO-SUCH-STAFF")))
                .isEqualTo(ErrorCode.FORBIDDEN.code());
        assertThat(code(post(ASSIGN), first.token(), assign(second, null))).as("配送员自己不能派活")
                .isEqualTo(ErrorCode.BIZ_ROLE_FORBIDDEN.code());
        assertThat(code(post(ASSIGN), clerk.token(), assign(first, null)))
                .isEqualTo(ErrorCode.BIZ_ROLE_FORBIDDEN.code());
        assertThat(code(get(STORE_TASKS), clerk.token(), null)).isEqualTo(ErrorCode.BIZ_ROLE_FORBIDDEN.code());

        ok(post(ASSIGN), owner(), assign(first, null));
        assertThat(code(post(START), clerk.token(), Map.of("storeOrderNo", order)))
                .isEqualTo(ErrorCode.BIZ_ROLE_FORBIDDEN.code());
        assertThat(code(post(START), second.token(), Map.of("storeOrderNo", order)))
                .isEqualTo(ErrorCode.FORBIDDEN.code());
        assertThat(orderStatus()).isEqualTo("WAIT_FULFILL");
    }

    @Test
    @DisplayName("不该派的单派不了：非自送、有没结的售后、已完成、不存在")
    void ordersThatCannotBeDeliveredAreRejected() throws Exception {
        assertThat(code(post(ASSIGN), owner(), Map.of("storeOrderNo", "NO-SUCH-ORDER", "courierNo", first.no())))
                .isEqualTo(ErrorCode.NOT_FOUND.code());

        jdbc.update("update ord_store_order set fulfillment='EXPRESS' where store_order_no=?", order);
        assertThat(code(post(ASSIGN), owner(), assign(first, null))).isEqualTo(ErrorCode.ORDER_STATE_ILLEGAL.code());
        jdbc.update("update ord_store_order set fulfillment='MERCHANT_DELIVERY' where store_order_no=?", order);

        journey.applyRefund(new OrderJourneyFixture.Purchase(null, order));
        assertThat(code(post(ASSIGN), owner(), assign(first, null))).isEqualTo(ErrorCode.CONFLICT.code());
        jdbc.update("update ord_after_sale set status='CLOSED' where store_order_no=?", order);
        jdbc.update("update ord_store_order set open_after_sale_no=null where store_order_no=?", order);

        jdbc.update("update ord_store_order set status='COMPLETED' where store_order_no=?", order);
        assertThat(code(post(ASSIGN), owner(), assign(first, null))).isEqualTo(ErrorCode.ORDER_STATE_ILLEGAL.code());
        assertThat(jdbc.queryForObject("select count(*) from ord_fulfillment where store_order_no=?", Integer.class,
                order)).isZero();
    }

    @Test
    @DisplayName("店员在订单页直接点「送达」：任务不再是待办，全店列表里显示已随订单收尾")
    void taskIsClosedWhenTheOrderEndsAnotherWay() throws Exception {
        ok(post(ASSIGN), owner(), assign(first, null));
        ok(post("/biz/order/" + order + "/delivered"), owner(), Map.of());
        assertThat(orderStatus()).isEqualTo("COMPLETED");
        assertThat(ok(get(MINE), first.token())).isEmpty();
        assertThat(storeTasks("PENDING")).isEmpty();
        assertThat(storeTasks("CLOSED")).hasSize(1);
        assertThat(code(post(START), first.token(), Map.of("storeOrderNo", order)))
                .isEqualTo(ErrorCode.FORBIDDEN.code());
    }

    // ---------------------------------------------------------------- 装配

    private record Staff(String no, String token) {}

    private String owner() {
        return journey.merchantToken();
    }

    private Map<String, Object> assign(Staff to, String replaceTaskNo) {
        Map<String, Object> body = new HashMap<>(Map.of("storeOrderNo", order, "courierNo", to.no()));
        if (replaceTaskNo != null) body.put("replaceTaskNo", replaceTaskNo);
        return body;
    }

    private JsonNode storeTasks(String status) throws Exception {
        return ok(get(STORE_TASKS).param("storeOrderNo", order).param("status", status), owner()).path("records");
    }

    private List<String> couriers() throws Exception {
        return ok(get(COURIERS), owner()).valueStream().map(c -> c.path("courierNo").asString()).toList();
    }

    private Staff staff(String role) throws Exception {
        String phone = phone();
        String no = ok(post("/biz/staff"), owner(), Map.of("loginPhone", phone)).path("mchAccountNo").asString();
        ok(post("/biz/staff/store"), owner(),
                Map.of("mchAccountNo", no, "storeNo", store, "role", role, "granted", true));
        return new Staff(no, TestLogin.merchantStaff(journey.mvc(), json, otp, phone));
    }

    private String orderStatus() {
        return jdbc.queryForObject("select status from ord_store_order where store_order_no=?", String.class, order);
    }

    private int printed(String scene) {
        return jdbc.queryForObject("select count(*) from biz_print_fact where store_order_no=? and scene=?",
                Integer.class, order, scene);
    }

    private int events(String type) {
        return jdbc.queryForObject("select count(*) from sys_outbox where event_type=? and payload like ?",
                Integer.class, type, "%" + order + "%");
    }

    private JsonNode ok(MockHttpServletRequestBuilder request, String token) throws Exception {
        return ok(request, token, null);
    }

    private JsonNode ok(MockHttpServletRequestBuilder request, String token, Object body) throws Exception {
        JsonNode envelope = send(request, token, body);
        assertThat(envelope.path("code").asInt(-1)).as(envelope.toString()).isZero();
        return envelope.path("data");
    }

    private int code(MockHttpServletRequestBuilder request, String token, Object body) throws Exception {
        return send(request, token, body).path("code").asInt(-1);
    }

    private JsonNode send(MockHttpServletRequestBuilder request, String token, Object body) throws Exception {
        request.header("Authorization", "Bearer " + token).header("X-Store-No", store)
                .header("Idempotency-Key", UUID.randomUUID().toString());
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return json.readTree(journey.mvc().perform(request).andReturn().getResponse().getContentAsString());
    }

    private static String phone() {
        return "135" + String.format("%08d", Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 100_000_000L));
    }
}
