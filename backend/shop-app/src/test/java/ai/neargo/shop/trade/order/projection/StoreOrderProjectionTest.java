package ai.neargo.shop.trade.order.projection;

import ai.neargo.shop.trade.order.mapper.StoreOrderProjectionMapper;
import ai.neargo.shop.trade.service.MerchantOrderService;
import ai.neargo.shop.trade.service.OrderPageQueryService;
import ai.neargo.shop.trade.service.OrderPageQueryService.Query;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 订单改造 D2：门店订单投影列的刷新（TDD-订单改造D2-门店订单加列与双写 §4）。 */
@SpringBootTest
@ActiveProfiles("test")
class StoreOrderProjectionTest {

    @Autowired private StoreOrderProjection projection;
    @Autowired private StoreOrderProjectionMapper mapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private OrderPageQueryService pages;
    @Autowired private MerchantOrderService merchantOrders;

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
    }

    private Map<String, Object> row(String s) {
        return jdbc.queryForMap("SELECT * FROM ord_store_order WHERE store_order_no = ?", s);
    }

    /** 已接单、没付款的堂食点菜单；餐饮下单时拿批次号当幂等键 */
    private String batch(String batchNo) {
        String g = group("WAIT_PAY");
        String s = store(g, "WAIT_FULFILL", "STORE", "DINE_IN", 0, 1000);
        jdbc.update("UPDATE ord_store_order SET caller='FOOD', order_kind='DINE_BATCH' WHERE store_order_no=?", s);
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
