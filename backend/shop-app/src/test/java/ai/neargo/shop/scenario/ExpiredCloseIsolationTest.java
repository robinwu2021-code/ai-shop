package ai.neargo.shop.scenario;

import ai.neargo.job.api.JobResult;
import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.job.JobSupport;
import ai.neargo.shop.job.RecoveryBatch.Tally;
import ai.neargo.shop.job.SysJobRun;
import ai.neargo.shop.promotion.dto.ActivityVOs.ActivityDraft;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.service.ActivityService;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.trade.OrderEvents.OrderPaid;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderCancelled;
import ai.neargo.shop.support.FakeNearPay;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.trade.job.OrderAutoCloseJob;
import ai.neargo.shop.trade.order.entity.OrdPaymentResolution;
import ai.neargo.shop.trade.order.points.PointsOrderPlacementCoordinator.Draft;
import ai.neargo.shop.trade.order.points.PointsOrderPlacementCoordinator.Phase;
import ai.neargo.shop.trade.order.points.PointsOrderPlacementCoordinator.Placement;
import ai.neargo.shop.trade.service.OrderService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 超时关单一批里有一张关不掉：别的单照常关、占用照常放回，坏的那张整笔留在原样，修好后下一轮就能关。
 *
 * <p>每单两家店，占着库存、券、活动名额，其中一张另有积分占用。库里的事实都从表里读，不看返回值猜。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:expired-close-isolation;"
        + "MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@DisplayName("超时关单：一张坏单不拖住整批")
class ExpiredCloseIsolationTest {
    private static final AtomicInteger PHONE = new AtomicInteger();

    /** 坏在哪：代码抛出意料外的异常，或库里的行本身坏了 */
    enum Fault { UNEXPECTED_EXCEPTION, CORRUPT_ROW }

    private record Placed(String payNo, String token, String userCouponNo) { }

    /** 一张单此刻的全部占用 */
    private record State(String payment, List<String> orders, List<String> stock, String coupon, long activity,
            List<String> points, long cancelLogs) {
        static State open(boolean points) {
            return new State(points ? "POINTS_PENDING" : "WAIT_PAY", List.of("WAIT_PAY", "WAIT_PAY"),
                    List.of("LOCKED", "LOCKED"), "USED", 1, points ? List.of("RAW") : List.of(), 0);
        }

        static State closed(boolean points) {
            return new State("CLOSED", List.of("CANCELLED", "CANCELLED"), List.of("RELEASED", "RELEASED"), "UNUSED", 0,
                    points ? List.of("CANCELLED") : List.of(), 2);
        }
    }

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otp;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ActivityService activities;
    @Autowired private CouponTemplateService coupons;
    @Autowired private OrderService orders;
    @Autowired private JobSupport jobs;
    @Autowired private JobSupport.JobRunMapper jobRuns;
    @MockitoSpyBean private CouponPort couponPort;
    @MockitoSpyBean private OutboxEventBus events;
    @MockitoSpyBean private FakeNearPay nearPay;

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @ParameterizedTest(name = "{0}，坏单排第 {1}")
    @CsvSource({"UNEXPECTED_EXCEPTION,0", "UNEXPECTED_EXCEPTION,1", "UNEXPECTED_EXCEPTION,2",
            "CORRUPT_ROW,0", "CORRUPT_ROW,1", "CORRUPT_ROW,2"})
    void oneBrokenOrderDoesNotHoldBackTheRest(Fault fault, int brokenAt) throws Exception {
        String activity = activity();
        try {
            var batch = new ArrayList<Placed>();
            for (int i = 0; i < 3; i++) batch.add(place(activity));
            Placed broken = batch.get(brokenAt);
            Placed withPoints = batch.get((brokenAt + 1) % 3);
            holdPoints(withPoints);
            for (int i = 0; i < 3; i++) expire(batch.get(i), i);
            for (Placed p : batch) assertThat(state(p, activity)).isEqualTo(State.open(p == withPoints));
            corrupt(fault, broken);

            var soft = new SoftAssertions();
            for (int round = 1; round <= 2; round++) {
                Object outcome = closeExpired();
                soft.assertThat(outcome).as("第 %d 轮关掉几单、没关掉几单", round).isEqualTo(new Tally(round == 1 ? 2 : 0, 0, 1));
                for (Placed p : batch) {
                    soft.assertThat(state(p, activity))
                            .as("第 %d 轮后，第 %d 张（%s）", round, batch.indexOf(p), p == broken ? "坏单" : "好单")
                            .isEqualTo(p == broken ? State.open(false) : State.closed(p == withPoints));
                }
            }
            if (fault == Fault.UNEXPECTED_EXCEPTION) {
                soft.assertThat(attempted().stream().distinct().toList()).as("处理顺序就是摆放的顺序，坏单确实在这个位置")
                        .isEqualTo(batch.stream().map(Placed::payNo).toList());
            }
            soft.assertAll();

            for (Placed p : batch) {
                if (p == broken) {
                    verify(nearPay, never()).closePayment(any(), eq(p.payNo()), any(), any());
                } else {
                    verify(nearPay).closePayment(any(), eq(p.payNo()), eq("支付超时"), any());
                    verify(events, org.mockito.Mockito.times(2)).publish(argThat((DomainEvent d) ->
                            d instanceof StoreOrderCancelled e && p.payNo().equals(e.payGroupNo())
                                    && "TIMEOUT".equals(e.event()) && "支付超时".equals(e.reason())));
                }
            }

            repair(fault, broken);
            assertThat(closeExpired()).as("修好之后下一轮就关得掉").isEqualTo(new Tally(1, 0, 0));
            assertThat(state(broken, activity)).isEqualTo(State.closed(false));
        } finally {
            reset(couponPort, events, nearPay);
            // 不给下一组留到期单
            jdbc.update("update prd_stock_lock set deleted = 0");
            closeExpired();
            activities.setStatus("M0001", activity, PmtActivity.ENDED);
        }
    }

    /**
     * 这一批扫出来之后、轮到它之前，第二张付成了，第三张的到期时间被改到以后：两张都不能关。
     * 逐单处理让「扫到」与「动手」隔得更久，所以动手前要重新看一眼。
     */
    @Test
    @DisplayName("★★★ 扫到之后才付成、或到期时间改到以后的单：轮到它时不关，占用不放")
    @EnabledIfEnvironmentVariable(named = "SHOP_TEST_DB", matches = "(?i)mysql")
    void whatChangedAfterTheScanIsNotClosed() throws Exception {
        inActivity(activity -> {
            var batch = payingBatch(activity, 3);
            Placed first = batch.get(0), paid = batch.get(1), postponed = batch.get(2);
            // 第一张关完、提交之后动手：它的行锁已经放开，付款不会等它
            var betweenOrders = new AtomicReference<CompletableFuture<Void>>();
            doAnswer(call -> {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        betweenOrders.set(CompletableFuture.runAsync(() -> {
                            pay(paid);
                            jdbc.update("update ord_pay_group set pay_deadline_at = ? where pay_group_no = ?",
                                    System.currentTimeMillis() + 600_000L, postponed.payNo());
                        }));
                        betweenOrders.get().orTimeout(30, TimeUnit.SECONDS).join();
                    }
                });
                return call.callRealMethod();
            }).when(couponPort).release(first.payNo());

            assertThat(closeExpired()).as("付成的、改期的只是不该关，不算失败").isEqualTo(new Tally(1, 2, 0));

            assertThat(betweenOrders.get()).isCompletedWithValue(null);
            assertThat(state(first, activity)).isEqualTo(State.closed(false));
            assertPaid(paid, activity);
            assertThat(state(postponed, activity)).isEqualTo(State.open(false));
            verify(nearPay, never()).closePayment(any(), eq(paid.payNo()), any(), any());
        });
    }

    @Test
    @DisplayName("★★★ 付款正在落库、还没提交，关单撞上来：等它提交，看到已付就跳过，后面的单照关")
    @EnabledIfEnvironmentVariable(named = "SHOP_TEST_DB", matches = "(?i)mysql")
    void aPaymentInFlightWins() throws Exception {
        inActivity(activity -> {
            var batch = payingBatch(activity, 2);
            Placed paid = batch.get(0), other = batch.get(1);
            var writing = new CountDownLatch(1);
            var commit = new CountDownLatch(1);
            doAnswer(call -> {
                writing.countDown();
                assertThat(commit.await(30, TimeUnit.SECONDS)).isTrue();
                return call.callRealMethod();
            }).when(events).publish(argThat((DomainEvent d) -> d instanceof OrderPaid e && paid.payNo().equals(e.orderNo())));

            var payment = CompletableFuture.runAsync(() -> pay(paid));
            assertThat(writing.await(30, TimeUnit.SECONDS)).isTrue();
            var closing = CompletableFuture.supplyAsync(this::closeExpired);
            try {
                assertThatThrownBy(() -> closing.get(1500, TimeUnit.MILLISECONDS)).as("关单在等付款提交")
                        .isInstanceOf(TimeoutException.class);
            } finally {
                commit.countDown();
            }
            payment.get(30, TimeUnit.SECONDS);

            assertThat(closing.get(30, TimeUnit.SECONDS)).isEqualTo(new Tally(1, 1, 0));
            assertPaid(paid, activity);
            assertThat(state(other, activity)).isEqualTo(State.closed(false));
        });
    }

    @Test
    @DisplayName("★★★ 关单先锁住，付款撞上来：单关掉、占用放回，这笔钱记成晚到付款")
    @EnabledIfEnvironmentVariable(named = "SHOP_TEST_DB", matches = "(?i)mysql")
    void aCloseInFlightWins() throws Exception {
        inActivity(activity -> {
            Placed order = payingBatch(activity, 1).getFirst();
            var late = new AtomicReference<CompletableFuture<Void>>();
            doAnswer(call -> {
                late.set(CompletableFuture.runAsync(() -> pay(order)));
                assertThatThrownBy(() -> late.get().get(1500, TimeUnit.MILLISECONDS)).as("付款在等关单提交")
                        .isInstanceOf(TimeoutException.class);
                return call.callRealMethod();
            }).when(couponPort).release(order.payNo());

            assertThat(closeExpired()).isEqualTo(new Tally(1, 0, 0));

            assertThatThrownBy(() -> late.get().get(30, TimeUnit.SECONDS)).hasCauseInstanceOf(BizException.class);
            assertThat(state(order, activity)).isEqualTo(State.closed(false));
            assertThat(jdbc.queryForList("select reason from ord_payment_resolution where pay_no = ?", String.class,
                    order.payNo())).containsExactly(OrdPaymentResolution.LATE_PAYMENT);
        });
    }

    @Test
    @DisplayName("★★★ 一批单同时在付、在关：每张要么已付、占用都在，要么已关、占用都放回，没有一张两头都占")
    @EnabledIfEnvironmentVariable(named = "SHOP_TEST_DB", matches = "(?i)mysql")
    void payingAndClosingTogether() throws Exception {
        inActivity(activity -> {
            var batch = payingBatch(activity, 8);
            var go = new CountDownLatch(1);
            var payments = new ArrayList<CompletableFuture<Throwable>>();
            try (var pool = Executors.newFixedThreadPool(9)) {
                // 关单从前往后，付款从后往前，中间撞上
                for (Placed p : batch.reversed()) {
                    payments.add(CompletableFuture.supplyAsync(() -> {
                        await(go);
                        try {
                            pay(p);
                            return null;
                        } catch (RuntimeException e) {
                            return e;
                        }
                    }, pool));
                }
                var closing = CompletableFuture.supplyAsync(() -> {
                    await(go);
                    return closeExpired();
                }, pool);
                go.countDown();
                int closed = ((Tally) closing.get(60, TimeUnit.SECONDS)).done();
                for (var payment : payments) {
                    assertThat(payment.get(60, TimeUnit.SECONDS)).as("付款没成只能是因为单已关，不能是死锁或别的异常")
                            .satisfiesAnyOf(e -> assertThat(e).isNull(), e -> assertThat(e).isInstanceOf(BizException.class));
                }
                int paid = 0;
                for (Placed p : batch) {
                    if ("PAID".equals(state(p, activity).payment())) {
                        paid++;
                        assertPaid(p, activity);
                    } else {
                        assertThat(state(p, activity)).isEqualTo(State.closed(false));
                    }
                }
                assertThat(closed + paid).as("关了 %d 张，付了 %d 张", closed, paid).isEqualTo(batch.size());
            }
        });
    }

    /** 任务的两个入口：独立调度器拿返回值，{@code @Scheduled} 只留下运行记录 */
    enum Entry { INVOKED, TIMER }

    /** 一轮任务留下的结果。定时入口失败时说明记在 error 里 */
    private record Report(boolean failed, String text) { }

    private Report runJob(Entry entry) {
        var job = new OrderAutoCloseJob(orders, jobs);
        if (entry == Entry.INVOKED) {
            JobResult r = job.run(null);
            return new Report(r.status() == JobStatus.FAILED, r.detail());
        }
        // 记录表更新时不写 null，上一轮的文字会留着：先清掉，读到的才是这一轮写的
        jdbc.update("update sys_job_run set detail = null, error = null where job_name = 'order-auto-close'");
        job.close();
        SysJobRun row = lastRun();
        boolean failed = SysJobRun.FAILED.equals(row.getStatus());
        return new Report(failed, failed ? row.getError().replace("java.lang.IllegalStateException: ", "") : row.getDetail());
    }

    private SysJobRun lastRun() {
        return jobRuns.selectOne(Wrappers.<SysJobRun>lambdaQuery().eq(SysJobRun::getJobName, "order-auto-close"));
    }

    @ParameterizedTest
    @EnumSource(Entry.class)
    @DisplayName("★★★ 有单关不掉：任务报失败并写明几单，其余照关；修好后恢复成功")
    void jobFailsWhileAnOrderCannotBeClosed(Entry entry) throws Exception {
        inActivity(activity -> {
            var batch = payingBatch(activity, 3);
            Placed broken = batch.get(1);
            corrupt(Fault.UNEXPECTED_EXCEPTION, broken);

            assertThat(runJob(entry)).isEqualTo(new Report(true, "2 笔超时未支付订单已关闭，1 笔没关掉，下一轮再试"));
            assertThat(state(batch.get(0), activity)).isEqualTo(State.closed(false));
            assertThat(state(batch.get(2), activity)).isEqualTo(State.closed(false));
            assertThat(state(broken, activity)).isEqualTo(State.open(false));
            assertThat(runJob(entry)).isEqualTo(new Report(true, "0 笔超时未支付订单已关闭，1 笔没关掉，下一轮再试"));
            if (entry == Entry.TIMER) assertThat(lastRun().getConsecutiveFailures()).isEqualTo(2);

            repair(Fault.UNEXPECTED_EXCEPTION, broken);
            assertThat(runJob(entry)).isEqualTo(new Report(false, "1 笔超时未支付订单已关闭"));
            if (entry == Entry.TIMER) assertThat(lastRun().getConsecutiveFailures()).isZero();
        });
    }

    @ParameterizedTest
    @EnumSource(Entry.class)
    @DisplayName("★★★ 全部关掉、一单都没有：结果与说明照旧")
    void jobReportsAsBeforeWhenNothingFails(Entry entry) throws Exception {
        inActivity(activity -> {
            payingBatch(activity, 2);
            assertThat(runJob(entry)).isEqualTo(new Report(false, "2 笔超时未支付订单已关闭"));
            assertThat(runJob(entry)).isEqualTo(new Report(false, null));
        });
    }

    @ParameterizedTest
    @EnumSource(Entry.class)
    @DisplayName("★★★ 只有历史积分待人工处理的单：不关、不算失败")
    void legacyPointsWaitingForStaffIsNotAFailure(Entry entry) throws Exception {
        inActivity(activity -> {
            Placed manual = payingBatch(activity, 1).getFirst();
            doThrow(BizException.of(ErrorCode.ORDER_POINTS_MANUAL_REQUIRED)).when(couponPort).release(manual.payNo());

            assertThat(runJob(entry)).isEqualTo(new Report(false, null));
            assertThat(state(manual, activity)).as("已做的一半要回滚").isEqualTo(State.open(false));
        });
    }

    @ParameterizedTest
    @EnumSource(Entry.class)
    @DisplayName("★★★ 只有该跳过的单：不关、不算失败")
    void skippedOrdersAreNotFailures(Entry entry) throws Exception {
        inActivity(activity -> {
            Placed offline = payingBatch(activity, 1).getFirst();
            admission(offline, "MANUAL_OFFLINE");
            try {
                assertThat(runJob(entry)).isEqualTo(new Report(false, null));
                assertThat(state(offline, activity)).isEqualTo(State.open(false));
            } finally {
                admission(offline, "LEGACY_FUNDED");
            }
        });
    }

    private void admission(Placed p, String kind) {
        assertThat(jdbc.update("update ord_pay_group set admission_kind = ? where pay_group_no = ?", kind, p.payNo()))
                .isEqualTo(1);
    }

    private interface Scene {
        void run(String activity) throws Exception;
    }

    private void inActivity(Scene scene) throws Exception {
        String activity = activity();
        try {
            scene.run(activity);
        } finally {
            reset(couponPort, events, nearPay);
            closeExpired();
            activities.setStatus("M0001", activity, PmtActivity.ENDED);
        }
    }

    /** 都点过「去支付」、又都到期了的一批 */
    private List<Placed> payingBatch(String activity, int size) throws Exception {
        var batch = new ArrayList<Placed>();
        for (int i = 0; i < size; i++) {
            Placed p = place(activity);
            data(mvc().perform(post("/mp/order/" + p.payNo() + "/pay").header("Authorization", "Bearer " + p.token()))
                    .andReturn().getResponse().getContentAsString());
            expire(p, i);
            batch.add(p);
        }
        return batch;
    }

    /** 渠道收到钱，结果送到订单 */
    private void pay(Placed p) {
        nearPay.markPaid(p.payNo());
        var paid = nearPay.paid(p.payNo());
        orders.markPaid(p.payNo(), paid.payChannel(), paid.tradeNo());
    }

    private void assertPaid(Placed p, String activity) throws Exception {
        State now = state(p, activity);
        assertThat(now.payment()).isEqualTo("PAID");
        assertThat(now.orders()).doesNotContain("WAIT_PAY", "CANCELLED");
        assertThat(now.stock()).hasSize(2).doesNotContain("LOCKED", "RELEASED");
        assertThat(now.coupon()).isEqualTo("USED");
        assertThat(now.activity()).isEqualTo(1);
        assertThat(now.cancelLogs()).isZero();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 这一轮的计数；整轮抛异常时返回那个异常 */
    private Object closeExpired() {
        try {
            return orders.closeExpiredOrders(System.currentTimeMillis());
        } catch (RuntimeException e) {
            return "整轮抛出 " + e;
        }
    }

    private void corrupt(Fault fault, Placed p) {
        if (fault == Fault.UNEXPECTED_EXCEPTION) {
            doThrow(new IllegalStateException("券服务返回了没见过的结果")).when(couponPort).release(p.payNo());
        } else {
            // 占用行被误删：放回库存时整笔拒绝，这张单自己不会好
            assertThat(jdbc.update("update prd_stock_lock set deleted = 1 where lock_no = ?", p.payNo())).isEqualTo(2);
        }
    }

    private void repair(Fault fault, Placed p) {
        if (fault == Fault.UNEXPECTED_EXCEPTION) reset(couponPort);
        else jdbc.update("update prd_stock_lock set deleted = 0 where lock_no = ?", p.payNo());
    }

    private List<String> attempted() {
        return mockingDetails(couponPort).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("release")).map(i -> (String) i.getArgument(0)).toList();
    }

    private State state(Placed p, String activity) throws Exception {
        return new State(
                jdbc.queryForObject("select status from ord_pay_group where pay_group_no = ?", String.class, p.payNo()),
                jdbc.queryForList("select status from ord_store_order where pay_group_no = ?", String.class, p.payNo()),
                jdbc.queryForList("select status from prd_stock_lock where lock_no = ?", String.class, p.payNo()),
                couponStatus(p),
                jdbc.queryForObject("select count(*) from ent_usage where source_order_no = ? and usage_type = 'USE'"
                        + " and status = 'COMMITTED' and activity_no = ?", Long.class, p.payNo(), activity),
                jdbc.queryForList("select phase from ord_points_placement where order_no = ?", String.class, p.payNo()),
                jdbc.queryForObject("select count(*) from ord_status_log l join ord_store_order s"
                        + " on s.store_order_no = l.sub_order_no where s.pay_group_no = ? and l.event = 'CANCEL'",
                        Long.class, p.payNo()));
    }

    private String couponStatus(Placed p) throws Exception {
        for (JsonNode c : json.readTree(mvc().perform(get("/mp/coupon/mine").header("Authorization", "Bearer " + p.token()))
                .andReturn().getResponse().getContentAsString()).get("data")) {
            if (p.userCouponNo().equals(c.get("userCouponNo").asString())) return c.get("status").asString();
        }
        throw new AssertionError("找不到券 " + p.userCouponNo());
    }

    /** 到期时间按摆放顺序递增，与主键同序：不论数据库走哪条索引，处理顺序都是摆放的顺序 */
    private void expire(Placed p, int index) {
        assertThat(jdbc.update("update ord_pay_group set pay_deadline_at = ? where pay_group_no = ?",
                System.currentTimeMillis() - 600_000L + index * 1000L, p.payNo())).isEqualTo(1);
    }

    /** 走积分的单：积分占用还没定下来，关单时要在同一笔里作废 */
    private void holdPoints(Placed p) {
        jdbc.update("update ord_pay_group set points_integrated = 1, status = 'POINTS_PENDING' where pay_group_no = ?",
                p.payNo());
        var draft = new Draft(p.payNo(), "U", "CN", "CNY", "ONLINE", "H5", 10, 100, "HASH", List.of(), List.of());
        jdbc.update("insert into ord_points_placement (order_no, phase, payload_json) values (?, 'RAW', ?)", p.payNo(),
                json.writeValueAsString(new Placement(draft, Phase.RAW, 0, null, null, null)));
    }

    private Placed place(String activity) throws Exception {
        String token = TestLogin.consumer(mvc(), json, otp, "134001%05d".formatted(60000 + PHONE.incrementAndGet()));
        String coupon = new CouponFixture(coupons).cash(CouponFixture.PLATFORM, "满50减5", 500L, 5000L, 100, 1);
        String userCoupon = data(mvc().perform(post("/mp/coupon/" + coupon + "/receive")
                .header("Authorization", "Bearer " + token)).andReturn().getResponse().getContentAsString())
                .get("userCouponNo").asString();
        String payNo = data(mvc().perform(post("/mp/order").header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\":[{\"goodsNo\":\"G0002\",\"skuNo\":\"SK0003\",\"qty\":1},"
                        + "{\"goodsNo\":\"G0003\",\"skuNo\":\"SK0004\",\"qty\":1}],"
                        + "\"fulfillment\":\"STORE_PICKUP\",\"pickupNo\":\"PP0001\",\"usePoints\":0,"
                        + "\"couponNo\":\"" + userCoupon + "\","
                        + "\"activityChoices\":[{\"merchantNo\":\"M0001\",\"activityNo\":\"" + activity + "\"}]}"))
                .andReturn().getResponse().getContentAsString()).get("payOrderNo").asString();
        return new Placed(payNo, token, userCoupon);
    }

    private JsonNode data(String body) {
        JsonNode r = json.readTree(body);
        assertThat(r.path("code").asInt()).as(body).isZero();
        return r.get("data");
    }

    private String activity() {
        long now = System.currentTimeMillis();
        return activities.save("M0001", new ActivityDraft(null, "close-isolation-" + UUID.randomUUID(), "BASKET", null,
                PmtActivity.TRIGGER_NONE, null, null, PmtActivity.BENEFIT_CUT, 123L, null, null, PmtActivity.ONE_OFF,
                now - 1000, now + 86400_000L, null, 10, 1230L, List.of(), List.of()), "OPS").activityNo();
    }
}
