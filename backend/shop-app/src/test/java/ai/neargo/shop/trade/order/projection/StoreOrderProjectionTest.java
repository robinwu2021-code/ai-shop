package ai.neargo.shop.trade.order.projection;

import ai.neargo.shop.trade.order.mapper.StoreOrderProjectionMapper;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
        // 42 里整段放在 PREPARE 的字符串里，单引号成对
        assertThat(v42).contains(StoreOrderProjectionSql.SET.replace("'", "''"));
        String v757 = Files.readString(root.resolve(
                "backend/shop-app/src/main/resources/db/migration/V757__store_order_projection_columns.sql"),
                StandardCharsets.UTF_8);
        String legacy = StoreOrderProjectionSql.SET.replaceAll(
                " payable_sealed_at = CASE WHEN [^,]*?ELSE s\\.payable_sealed_at END,", "");
        assertThat(legacy).isNotEqualTo(StoreOrderProjectionSql.SET);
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
