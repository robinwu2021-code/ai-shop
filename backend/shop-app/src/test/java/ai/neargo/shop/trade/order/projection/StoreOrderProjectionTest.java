package ai.neargo.shop.trade.order.projection;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.job.JobSupport;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Batch;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Share;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Status;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderWriter;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderProjectionMapper;
import ai.neargo.shop.trade.service.MerchantOrderService;
import ai.neargo.shop.trade.service.OrderPageQueryService;
import ai.neargo.shop.trade.service.OrderPageQueryService.Query;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 订单改造 D2：门店订单投影列的刷新（TDD-订单改造D2-门店订单加列与双写 §4）。 */
@SpringBootTest
@ActiveProfiles("test")
class StoreOrderProjectionTest {

    @Autowired private StoreOrderMapper orders;
    @Autowired private StoreOrderProjection projection;
    @Autowired private StoreOrderProjectionMapper mapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private OrderPageQueryService pages;
    @Autowired private MerchantOrderService merchantOrders;
    @Autowired private DineBatchPayStates dineBatches;
    @Autowired private JobSupport jobs;
    @Autowired @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) private PlatformTransactionManager trade;
    @MockitoBean private IndustryBatchCollectionPort food;

    /** 批次号 → 餐饮说这批由谁收；没写的批次餐饮不认得 */
    private final Map<String, List<Share>> shares = new HashMap<>();

    @BeforeEach
    void foodAnswers() {
        when(food.collections(any(), any(), any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("不在收款事务里问餐饮").isFalse();
            return call.<List<String>>getArgument(2).stream().filter(shares::containsKey)
                    .map(no -> new Batch(no, shares.get(no))).toList();
        });
    }

    @Test
    void newPostpayProjectionMatchesRefresh() {
        new TransactionTemplate(trade).executeWithoutResult(status -> {
            for (boolean staff : List.of(false, true)) {
                var group = new OrdOrder();
                String no = group("WAIT_PAY");
                jdbc.update("UPDATE ord_pay_group SET pay_deadline_at=NULL WHERE pay_group_no=?", no);
                group.setPayGroupNo(no);
                group.setTenantNo("MAIN");
                group.setStatus(OrdOrder.WAIT_PAY);
                group.setCurrency("JPY");
                group.setClientOrderNo("C-" + no);
                group.setPayScene("H5");
                group.setPointsIntegrated(false);
                var sub = new OrdSubOrder();
                sub.setTenantNo("MAIN");
                sub.setEntityNo("MERCHANT");
                sub.setStoreNo("S" + no);
                sub.setUserNo("USER");
                sub.setIdentityRevision(1L);
                sub.setStoreOrderNo("S" + no);
                sub.setPayGroupNo(no);
                sub.setOrderKind("DINE_BATCH");
                sub.setStatus(OrdSubOrder.WAIT_PAY);
                sub.setFulfillment("STORE_PICKUP");
                sub.setCaller("FOOD");
                sub.setCreatedAt(LocalDateTime.now());
                sub.setUpdatedAt(sub.getCreatedAt());
                StoreOrderWriter.insert(orders, projection, sub, staff, group);
                var original = row(sub.getStoreOrderNo());
                assertThat(original.get("PROGRESS")).isEqualTo(staff ? "NONE" : "NEW");
                assertThat(original.get("PAY_STATE")).isEqualTo("UNPAID");
                assertThat(original.get("CLIENT_ORDER_NO")).isEqualTo("C-" + no);
                projection.storeOrder(sub.getStoreOrderNo());
                assertThat(row(sub.getStoreOrderNo())).isEqualTo(original);
            }
            status.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("★★★ 线上自提单待付款：抄合并支付单的付款字段，未付、新订单")
    void onlineUnpaidCopiesGroup() {
        String g = group("WAIT_PAY");
        String s = store(g, "WAIT_PAY", "ONLINE", "STORE_PICKUP", 0, 1000);
        projection.storeOrder(s);
        Map<String, Object> r = row(s);
        assertThat(r.get("PAY_STATE")).isEqualTo("UNPAID");
        assertThat(r.get("PAY_STAGE")).isEqualTo("NONE");
        assertThat(r.get("PROGRESS")).isEqualTo("NEW");
        assertThat(r.get("CURRENCY")).isEqualTo("JPY");
        assertThat(r.get("PAY_DEADLINE_AT")).isEqualTo(123L);
        assertThat(r.get("CLIENT_ORDER_NO")).isEqualTo("C-" + g);
        assertThat(r.get("PAY_SCENE")).isEqualTo("H5");
    }

    @Test
    @DisplayName("★★ 合并支付单待线下付款 → pay_stage=OFFLINE；按合并支付单刷新")
    void offlineStage() {
        String g = group("WAIT_OFFLINE_PAY");
        String s = store(g, "WAIT_PAY", "STORE", null, 0, 1000);
        projection.payGroup(g);
        Map<String, Object> r = row(s);
        assertThat(r.get("PAY_STAGE")).isEqualTo("OFFLINE");
        assertThat(r.get("PROGRESS")).isEqualTo("NONE");
    }

    @Test
    @DisplayName("★★ 已付、退了一部分 → PARTIAL_REFUNDED；全退 → REFUNDED；没付就取消 → CANCELLED")
    void payStates() {
        String g = group("PAID");
        String partial = store(g, "COMPLETED", "STORE", null, 300, 1000);
        String full = store(g, "COMPLETED", "STORE", null, 1000, 1000);
        String paid = store(g, "COMPLETED", "STORE", null, 0, 1000);
        String cancelled = store(group("CANCELLED"), "CANCELLED", "ONLINE", "EXPRESS", 0, 1000);
        projection.payGroup(g);
        projection.storeOrder(cancelled);
        assertThat(row(partial).get("PAY_STATE")).isEqualTo("PARTIAL_REFUNDED");
        assertThat(row(full).get("PAY_STATE")).isEqualTo("REFUNDED");
        assertThat(row(paid).get("PAY_STATE")).isEqualTo("PAID");
        assertThat(row(cancelled).get("PAY_STATE")).isEqualTo("CANCELLED");
        assertThat(row(cancelled).get("PROGRESS")).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("★★★ 堂食点菜单：接单后没付款 → UNPAID；结帐单付清后跟着变 PAID，再刷新、再退款都不退回")
    void dineBatchFollowsItsBill() {
        String batch = batch("B1-" + UUID.randomUUID().toString().substring(0, 8));
        String other = batch("B2-" + UUID.randomUUID().toString().substring(0, 8));
        projection.storeOrder(batch);
        assertThat(row(batch).get("PAY_STATE")).isEqualTo("UNPAID");

        String bill = bill(batch, "WAIT_PAY");
        jdbc.update("UPDATE ord_store_order SET store_no=? WHERE store_order_no=?", "ST" + batch, other);
        projection.storeOrder(other);
        projection.storeOrder(bill);
        assertThat(row(batch).get("PAY_STATE")).isEqualTo("UNPAID");

        jdbc.update("UPDATE ord_store_order SET status='COMPLETED' WHERE store_order_no=?", bill);
        projection.storeOrder(bill);
        assertThat(row(batch).get("PAY_STATE")).isEqualTo("PAID");
        assertThat(row(other).get("PAY_STATE")).as("不在这张结帐单里的那次点菜不动").isEqualTo("UNPAID");
        jdbc.update("UPDATE ord_store_order SET refunded_minor=1000 WHERE store_order_no=?", bill);
        projection.storeOrder(bill);
        projection.storeOrder(batch);
        assertThat(row(batch).get("PAY_STATE")).isEqualTo("PAID");
    }

    @Test
    @DisplayName("★★★ 一批拆到两桌：第一桌付清仍是未付，两桌都付清才变 PAID；日志写两张结帐单，重复通知不重复写")
    void splitBatchIsPaidOnlyWhenBothTablesPaid() {
        String batch = newBatch();
        String first = bill(batch, "COMPLETED");
        String second = bill(batch, "WAIT_PAY");
        shares.put(batchNo(batch), List.of(share(Status.COLLECTING, first, 400), share(Status.OPEN, null, 0)));
        projection.storeOrder(first);
        assertThat(row(batch).get("PAY_STATE")).as("另一桌还没收").isEqualTo("UNPAID");
        assertThat(labels(batch)).isEmpty();

        shares.put(batchNo(batch), List.of(share(Status.SETTLED, first, 400), share(Status.COLLECTING, second, 600)));
        jdbc.update("UPDATE ord_store_order SET status='COMPLETED' WHERE store_order_no=?", second);
        projection.storeOrder(second);
        projection.storeOrder(second);
        projection.storeOrder(first);
        assertThat(row(batch).get("PAY_STATE")).isEqualTo("PAID");
        assertThat(row(batch).get("STATUS")).as("履约状态不动").isEqualTo("WAIT_FULFILL");
        assertThat(labels(batch)).containsExactly("已并入整桌结帐 " + first + "、" + second);
    }

    @Test
    @DisplayName("★★★ 收款事务提交后才问餐饮；事务回滚就不问、不标")
    void asksFoodAfterTheReceiptCommits() {
        String batch = newBatch();
        String bill = bill(batch, "WAIT_PAY");
        shares.put(batchNo(batch), List.of(share(Status.COLLECTING, bill, 1000)));
        var tx = new TransactionTemplate(trade);
        tx.executeWithoutResult(status -> {
            jdbc.update("UPDATE ord_store_order SET status='COMPLETED' WHERE store_order_no=?", bill);
            projection.storeOrder(bill);
            status.setRollbackOnly();
        });
        verifyNoInteractions(food);
        tx.executeWithoutResult(status -> {
            jdbc.update("UPDATE ord_store_order SET status='COMPLETED' WHERE store_order_no=?", bill);
            projection.storeOrder(bill);
            verifyNoInteractions(food);
        });
        assertThat(row(batch).get("PAY_STATE")).isEqualTo("PAID");
    }

    @Test
    @DisplayName("★★★ 付清那一刻餐饮不通：收款不受影响，补扫标上；没付的不动、重复跑结果不变")
    void sweepFixesWhatWasMissed() {
        long before = maxId();
        String open = newBatch();
        String missed = newBatch();
        shares.put(batchNo(open), List.of(share(Status.OPEN, null, 0)));
        String bill = bill(missed, "COMPLETED");
        doThrow(new IllegalStateException("food down")).when(food).collections(any(), any(), any());
        projection.storeOrder(bill);
        assertThat(row(bill).get("PAY_STATE")).isEqualTo("PAID");
        assertThat(row(missed).get("PAY_STATE")).isEqualTo("UNPAID");
        assertThat(sweep(before, false).failedStores).isEqualTo(2);

        reset(food);
        foodAnswers();
        shares.put(batchNo(missed), List.of(share(Status.SETTLED, bill, 1000)));
        assertThat(sweep(before, false).paid).isEqualTo(1);
        assertThat(sweep(before, false).paid).isZero();
        assertThat(row(missed).get("PAY_STATE")).isEqualTo("PAID");
        assertThat(row(open).get("PAY_STATE")).isEqualTo("UNPAID");
        assertThat(labels(missed)).hasSize(1);
    }

    @Test
    @DisplayName("★★ 补扫记住扫到哪里：前面一整段都是真没付的，下一轮仍轮到后面漏标的")
    void unpaidOnesDoNotBlockLaterOnes() {
        long before = maxId();
        for (int n = 0; n < IndustryBatchCollectionPort.MAX_BATCHES; n++)
            shares.put(batchNo(newBatch()), List.of(share(Status.OPEN, null, 0)));
        String missed = newBatch();
        shares.put(batchNo(missed), List.of(share(Status.SETTLED, bill(missed, "COMPLETED"), 1000)));

        var first = sweep(before, false);
        assertThat(first.paid).isZero();
        assertThat(first.next).isPositive();
        var second = sweep(first.next, false);
        assertThat(second.paid).isEqualTo(1);
        assertThat(second.next).as("扫到底，下一轮从头").isZero();
    }

    @Test
    @DisplayName("★★★ 整桌作废、菜全退光：标 CANCELLED 并写明原因，再刷新不变回 UNPAID；履约状态不动")
    void uncollectedBatchesStayCancelled() {
        long before = maxId();
        String writtenOff = newBatch();
        String returned = newBatch();
        shares.put(batchNo(writtenOff), List.of(share(Status.WRITTEN_OFF, null, 0), share(Status.NOTHING_DUE, null, 0)));
        shares.put(batchNo(returned), List.of(share(Status.NOTHING_DUE, null, 0)));
        assertThat(sweep(before, false).cancelled).isEqualTo(2);
        for (String s : List.of(writtenOff, returned)) {
            projection.storeOrder(s);
            projection.payGroup((String) row(s).get("PAY_GROUP_NO"));
            assertThat(row(s).get("PAY_STATE")).isEqualTo("CANCELLED");
            assertThat(row(s).get("STATUS")).as("放库存跟履约状态走").isEqualTo("WAIT_FULFILL");
        }
        assertThat(labels(writtenOff)).containsExactly("整桌已作废，未收");
        assertThat(labels(returned)).containsExactly("菜已全退，没有应收");
    }

    @Test
    @DisplayName("★★ 7 天前的旧点菜单默认只统计不改，任务结果里说清几张；开了开关才真改")
    void oldOrdersAreOnlyCountedUntilAllowed() {
        String old = newBatch();
        jdbc.update("UPDATE ord_store_order SET created_at=? WHERE store_order_no=?", LocalDateTime.now().minusDays(8), old);
        shares.put(batchNo(old), List.of(share(Status.SETTLED, bill(old, "COMPLETED"), 1000)));

        assertThat(cycle(false)).contains("旧点菜单该标已付 1 张").contains("只统计没有改");
        assertThat(row(old).get("PAY_STATE")).isEqualTo("UNPAID");
        assertThat(cycle(true)).contains("补标已付 1 张");
        assertThat(row(old).get("PAY_STATE")).isEqualTo("PAID");
    }

    /** 从头扫一遍，回最后一轮的结果 */
    private String cycle(boolean fixOld) {
        var job = new StoreOrderProjectionJob(mapper, jobs, dineBatches, fixOld);
        String all = "";
        int rounds = jdbc.queryForObject("SELECT COUNT(*) FROM ord_store_order WHERE order_kind='DINE_BATCH'",
                Integer.class) / IndustryBatchCollectionPort.MAX_BATCHES + 1;
        for (int n = 0; n < rounds; n++) all += job.run(null).detail();
        return all;
    }

    private DineBatchPayStates.Sweep sweep(long after, boolean fixOld) {
        return dineBatches.sweep(after, LocalDateTime.now().minusDays(7), fixOld);
    }

    private long maxId() {
        return jdbc.queryForObject("SELECT COALESCE(MAX(id),0) FROM ord_store_order", Long.class);
    }

    private String newBatch() {
        return batch("B-" + UUID.randomUUID().toString().substring(0, 18));
    }

    private static Share share(Status status, String bill, long amount) {
        return new Share("C" + UUID.randomUUID(), status, bill, amount, "JPY");
    }

    private List<String> labels(String storeOrderNo) {
        return jdbc.queryForList("SELECT label FROM ord_status_log WHERE sub_order_no=? ORDER BY id", String.class,
                storeOrderNo);
    }

    @Test
    @DisplayName("★★ 后付外带：原单是线上渠道的自取单，收款单付清后也跟着变 PAID")
    void takeawayBatchFollowsItsBill() {
        String batch = batch("B9-" + UUID.randomUUID().toString().substring(0, 8));
        jdbc.update("UPDATE ord_store_order SET fulfillment='STORE_PICKUP', order_channel='ONLINE'"
                + " WHERE store_order_no=?", batch);
        String bill = bill(batch, "COMPLETED");
        jdbc.update("UPDATE ord_store_order SET fulfillment='STORE_PICKUP' WHERE store_order_no=?", bill);
        projection.storeOrder(batch);
        assertThat(row(batch).get("PAY_STATE")).isEqualTo("UNPAID");
        projection.storeOrder(bill);
        assertThat(row(batch).get("PAY_STATE")).isEqualTo("PAID");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "SHOP_TEST_DB", matches = "mysql")
    @DisplayName("★★ V771 与脚本 52 是同一条回填：没付的改回 UNPAID，单独收过的、结帐单已付清的不动")
    void backfill() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.exists(root.resolve("deploy/ume/v2-166-release"))) root = root.getParent();
        String v771 = Files.readString(root.resolve(
                "backend/shop-app/src/main/resources/db/migration/V771__dine_batch_pay_state.sql"));
        String update = v771.substring(v771.indexOf("UPDATE"));
        assertThat(Files.readString(root.resolve("deploy/ume/v2-166-release/52-trade-dine-batch-pay-state.sql")))
                .contains(update);

        String unpaid = batch("B4-" + UUID.randomUUID().toString().substring(0, 8));
        String own = batch("B5-" + UUID.randomUUID().toString().substring(0, 8));
        String billed = batch("B6-" + UUID.randomUUID().toString().substring(0, 8));
        jdbc.update("UPDATE ord_pay_group SET paid_at=777 WHERE pay_group_no=?", row(own).get("PAY_GROUP_NO"));
        bill(billed, "COMPLETED");
        jdbc.update("UPDATE ord_store_order SET pay_state='PAID' WHERE order_kind='DINE_BATCH' OR caller='FOOD'");
        jdbc.execute(update);
        assertThat(row(unpaid).get("PAY_STATE")).isEqualTo("UNPAID");
        assertThat(row(own).get("PAY_STATE")).isEqualTo("PAID");
        assertThat(row(billed).get("PAY_STATE")).isEqualTo("PAID");
    }

    @Test
    @DisplayName("★★★ 订单列表与计数默认只列堂食结帐单；单独收过款的点菜单照列；指定类型时照给")
    void listsShowTheBillNotItsBatches() {
        String batch = batch("B7-" + UUID.randomUUID().toString().substring(0, 8));
        String own = batch("B8-" + UUID.randomUUID().toString().substring(0, 8));
        String bill = bill(batch, "WAIT_PAY");
        jdbc.update("UPDATE ord_store_order SET store_no=?, paid_at=777 WHERE store_order_no=?", "ST" + batch, own);
        jdbc.update("UPDATE ord_store_order SET checkout_at=CURRENT_TIMESTAMP WHERE store_no=?", "ST" + batch);
        var stores = List.of("ST" + batch);

        assertThat(pages.page("MERCHANT", stores, storeTab(null)).items()).extracting("storeOrderNo")
                .containsExactlyInAnyOrder(bill, own);
        assertThat(pages.summary("MERCHANT", stores, storeTab(null)).values().stream().mapToLong(n -> n).sum()).isEqualTo(2);
        assertThat(pages.page("MERCHANT", stores, storeTab(List.of("NORMAL", "DINE_BATCH"))).items()).hasSize(3);
        assertThat(merchantOrders.list("MERCHANT", stores, null, null, null, null, null, 1, 10).total()).isEqualTo(2);
    }

    private static Query storeTab(List<String> kinds) {
        return new Query(List.of("STORE"), null, null, null, null, null, null, 20, kinds, null, null);
    }

    @Test
    @DisplayName("★★ 堂食点菜单单独收过款（旧的当面收款）→ 照合并支付单算 PAID")
    void dineBatchPaidOnItsOwn() {
        String batch = batch("B3-" + UUID.randomUUID().toString().substring(0, 8));
        jdbc.update("UPDATE ord_pay_group SET paid_at=777 WHERE pay_group_no=?", row(batch).get("PAY_GROUP_NO"));
        projection.storeOrder(batch);
        assertThat(row(batch).get("PAY_STATE")).isEqualTo("PAID");
    }

    @Test
    @DisplayName("★★ 线上单履约：已备好自提 → READY_PICKUP；快递配送中 → DELIVERING；平台单 → PLATFORM_PAID")
    void progress() {
        String g = group("PAID");
        String ready = store(g, "WAIT_FULFILL", "ONLINE", "STORE_PICKUP", 0, 1000);
        jdbc.update("UPDATE ord_store_order SET ready_at = CURRENT_TIMESTAMP WHERE store_order_no = ?", ready);
        String shipping = store(g, "FULFILLING", "ONLINE", "EXPRESS", 0, 1000);
        String platform = store(g, "WAIT_FULFILL", "PLATFORM", "CHANNEL_DELIVERY", 0, 1000);
        projection.payGroup(g);
        assertThat(row(ready).get("PROGRESS")).isEqualTo("READY_PICKUP");
        assertThat(row(shipping).get("PROGRESS")).isEqualTo("DELIVERING");
        assertThat(row(platform).get("PAY_STATE")).isEqualTo("PLATFORM_PAID");
        assertThat(row(platform).get("PROGRESS")).isEqualTo("PREPARING");
    }

    @Test
    @DisplayName("★★ 兜底扫描：合并支付单改过的，门店订单跟着对上")
    void sweepFollowsGroupChange() {
        String g = group("WAIT_PAY");
        String s = store(g, "WAIT_PAY", "ONLINE", "EXPRESS", 0, 1000);
        projection.storeOrder(s);
        LocalDateTime since = LocalDateTime.now().minusSeconds(1);
        jdbc.update("UPDATE ord_pay_group SET paid_at = 777, updated_at = CURRENT_TIMESTAMP WHERE pay_group_no = ?", g);
        assertThat(mapper.refreshChangedSince(since)).isPositive();
        assertThat(row(s).get("PAID_AT")).isEqualTo(777L);
    }

    @Test
    @DisplayName("★★★ 发布脚本 42 与旧库 V757 用的是代码里同一段刷新语句")
    void scriptsUseSameStatement() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.exists(root.resolve("deploy/ume/v2-166-release"))) root = root.getParent();
        String v42 = Files.readString(root.resolve("deploy/ume/v2-166-release/42-trade-store-order-projection.sql"),
                StandardCharsets.UTF_8);
        // 两份都已执行、不能改：堂食点菜单那一条是之后加的，旧数据由 V771 / 脚本 52 回填
        String original = StoreOrderProjectionSql.SET.replace(StoreOrderProjectionSql.DINE_BATCH, "");
        assertThat(original).isNotEqualTo(StoreOrderProjectionSql.SET);
        // 42 里整段放在 PREPARE 的字符串里，单引号成对
        assertThat(v42).contains(original.replace("'", "''"));
        String v757 = Files.readString(root.resolve(
                "backend/shop-app/src/main/resources/db/migration/V757__store_order_projection_columns.sql"),
                StandardCharsets.UTF_8);
        String legacy = original.replaceAll(
                " payable_sealed_at = CASE WHEN [^,]*?ELSE s\\.payable_sealed_at END,", "");
        assertThat(legacy).isNotEqualTo(original);
        assertThat(v757).contains(legacy);
    }

    @Test
    @DisplayName("★★ 下单渠道：平台导入 PLATFORM；收银、代客、堂食、预约 STORE；其余 ONLINE")
    void channelRule() {
        assertThat(StoreOrderChannel.of("CHANNEL", "CHANNEL_DELIVERY")).isEqualTo("PLATFORM");
        assertThat(StoreOrderChannel.of("STORE_SALE", null)).isEqualTo("STORE");
        assertThat(StoreOrderChannel.of("MANUAL_OFFLINE", "STORE_VERIFY")).isEqualTo("STORE");
        assertThat(StoreOrderChannel.of("LEGACY_FUNDED", "DINE_IN")).isEqualTo("STORE");
        assertThat(StoreOrderChannel.of("LEGACY_FUNDED", "APPOINTMENT")).isEqualTo("STORE");
        assertThat(StoreOrderChannel.of("LEGACY_FUNDED", null)).isEqualTo("STORE");
        assertThat(StoreOrderChannel.of("LEGACY_FUNDED", "EXPRESS")).isEqualTo("ONLINE");
        assertThat(StoreOrderChannel.of("LEGACY_FUNDED", "STORE_VERIFY")).isEqualTo("ONLINE");
        assertThat(StoreOrderChannel.of("LEGACY_FUNDED", "STORE_PICKUP")).isEqualTo("ONLINE");
    }

    @Test
    @DisplayName("★★ 店员代下只改自取：到店服务、配送、平台单照旧（X45）")
    void staffPlacedPickupIsAStoreOrder() {
        assertThat(StoreOrderChannel.of("LEGACY_FUNDED", "STORE_PICKUP", true)).isEqualTo("STORE");
        assertThat(StoreOrderChannel.of("LEGACY_FUNDED", "STORE_VERIFY", true)).isEqualTo("ONLINE");
        assertThat(StoreOrderChannel.of("LEGACY_FUNDED", "MERCHANT_DELIVERY", true)).isEqualTo("ONLINE");
        assertThat(StoreOrderChannel.of("CHANNEL", "STORE_PICKUP", true)).isEqualTo("PLATFORM");
    }

    private Map<String, Object> row(String s) {
        return jdbc.queryForMap("SELECT * FROM ord_store_order WHERE store_order_no = ?", s);
    }

    /** 已接单、没付款的堂食点菜单；餐饮下单时拿批次号当幂等键 */
    private String batch(String batchNo) {
        String g = group("WAIT_PAY");
        String s = store(g, "WAIT_FULFILL", "STORE", "DINE_IN", 0, 1000);
        jdbc.update("UPDATE ord_store_order SET caller='FOOD', order_kind='DINE_BATCH', dine_idem_key=?"
                + " WHERE store_order_no=?", batchNo, s);
        jdbc.update("INSERT INTO ord_create_intent(pay_no,user_no,endpoint,idem_key,request_hash,stock_authority,"
                + "stock_needs_json,status,next_attempt_at,created_at,updated_at) VALUES(?,'USER',?,?,'H','INVENTORY','[]',"
                + "'COMMITTED',0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", g, "INDUSTRY_ORDER:" + g, batchNo);
        return s;
    }

    /** 只收这一次点菜的结帐单 */
    private String bill(String batch, String status) {
        String bill = store(group(status), status, "STORE", "DINE_IN", 0, 1000);
        jdbc.update("UPDATE ord_store_order SET caller='FOOD', store_no=? WHERE store_order_no=?", "ST" + batch, bill);
        jdbc.update("INSERT INTO ord_item(goods_no,sku_no,pay_group_no,store_order_no,source_batch_no,line_no,title,price,qty,amount,created_at,updated_at)"
                + " VALUES('G','K','PG',?,?,1,'牛肉面',1000,1,1000,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", bill, batchNo(batch));
        return bill;
    }

    private String batchNo(String storeOrderNo) {
        return jdbc.queryForObject("SELECT c.idem_key FROM ord_create_intent c JOIN ord_store_order s"
                + " ON s.pay_group_no=c.pay_no WHERE s.store_order_no=?", String.class, storeOrderNo);
    }

    private String group(String status) {
        String g = "PG" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        jdbc.update("INSERT INTO ord_pay_group (pay_group_no,user_no,status,currency,pay_deadline_at,client_order_no,"
                + "pay_scene,created_at,updated_at) VALUES (?,'USER',?,'JPY',123,?,'H5',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                g, status, "C-" + g);
        return g;
    }

    private String store(String g, String status, String channel, String fulfillment, long refunded, long pay) {
        String s = "SO" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        jdbc.update("INSERT INTO ord_store_order(store_order_no,pay_group_no,user_no,entity_no,store_no,status,fulfillment,"
                + "order_channel,pay_amount,refunded_minor,goods_amount,freight_amount,created_at,updated_at)"
                + " VALUES(?,?,'USER','MERCHANT',?,?,?,?,?,?,0,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                // 一张合并支付单下每店一张门店订单（订单改造 K3：本地单号按店唯一，uk_store_client_no）
                s, g, "ST" + s, status, fulfillment, channel, pay, refunded);
        return s;
    }
}
