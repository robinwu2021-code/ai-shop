package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus;
import ai.neargo.shop.trade.service.OrderService;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 运营端取消预览与真去取消说的是同一件事（TDD-取消未付单关支付单 §7）：预览说能取消就取消得掉，预览拦下的，取消回同一个错误码、单不动。
 */
@SpringBootTest
@ActiveProfiles("test")
class CancelPreviewParityTest {

    @Autowired private OrderService orders;
    @Autowired private JdbcTemplate jdbc;

    /** 每种单，以及不能取消时该回的错误码（空 = 能取消） */
    enum Case {
        MALL_UNPAID(null),
        MALL_WAITING_COUNTER_PAY(null),
        INDUSTRY_UNPAID(null),
        INDUSTRY_CODE_OPEN(ErrorCode.STORE_ORDER_COLLECTION_PENDING),
        INDUSTRY_COLLECTION_IN_EXCEPTION(ErrorCode.STORE_ORDER_COLLECTION_PENDING),
        INDUSTRY_PARTLY_PAID(ErrorCode.STORE_ORDER_COLLECTION_PENDING),
        PAID(ErrorCode.ORDER_STATE_ILLEGAL),
        CANCELLED(ErrorCode.ORDER_STATE_ILLEGAL),
        CLOSED(ErrorCode.ORDER_STATE_ILLEGAL),
        POINTS_PENDING(ErrorCode.ORDER_STATE_ILLEGAL),
        INDUSTRY_POSTPAY(ErrorCode.ORDER_STATE_ILLEGAL),
        OLD_STORE_SALE_WITH_PAY_GROUP(ErrorCode.ORDER_STATE_ILLEGAL),
        OLD_MANUAL_UNDECLARED(null),
        OLD_MANUAL_DECLARED(ErrorCode.ORDER_STATE_ILLEGAL);

        private final ErrorCode refusal;

        Case(ErrorCode refusal) {
            this.refusal = refusal;
        }
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("★★★ 预览与真取消给同一个答案")
    void previewAndCancelAgree(Case given) {
        String pg = seed(given);
        String before = status("ord_pay_group", pg);

        var preview = orders.cancellationImpact(pg);
        ErrorCode refused = cancel(pg);

        assertThat(preview.canCancel()).isEqualTo(given.refusal == null);
        assertThat(preview.blockedCode()).isEqualTo(given.refusal == null ? null : given.refusal.name());
        assertThat(refused).isEqualTo(given.refusal);
        assertThat(status("ord_pay_group", pg)).isEqualTo(refused == null ? OrdOrder.CANCELLED : before);
        if (refused == null) assertThat(status("ord_store_order", pg)).isEqualTo(OrdSubOrder.CANCELLED);
    }

    private ErrorCode cancel(String pg) {
        try {
            orders.cancelByPlatform(pg, "顾客来电", "OP1");
            return null;
        } catch (BizException e) {
            return e.errorCode();
        }
    }

    private String seed(Case given) {
        return switch (given) {
            case MALL_UNPAID -> mall(OrdOrder.WAIT_PAY, OrdSubOrder.WAIT_PAY);
            case MALL_WAITING_COUNTER_PAY -> mall(OrdOrder.WAIT_OFFLINE_PAY, OrdSubOrder.WAIT_PAY);
            case INDUSTRY_UNPAID -> industry();
            case INDUSTRY_CODE_OPEN -> attempt(industry(), CollectionAttemptStatus.PENDING);
            case INDUSTRY_COLLECTION_IN_EXCEPTION -> attempt(industry(), CollectionAttemptStatus.EXCEPTION);
            case INDUSTRY_PARTLY_PAID -> received(industry());
            case PAID -> mall(OrdOrder.PAID, OrdSubOrder.WAIT_FULFILL);
            case CANCELLED -> mall(OrdOrder.CANCELLED, OrdSubOrder.CANCELLED);
            case CLOSED -> mall(OrdOrder.CLOSED, OrdSubOrder.CANCELLED);
            case POINTS_PENDING -> mall(OrdOrder.POINTS_PENDING, OrdSubOrder.WAIT_PAY);
            case INDUSTRY_POSTPAY -> {
                String pg = industry();
                update("ord_store_order", pg, "order_kind = 'DINE_BATCH', inventory_lifecycle_version = 3");
                yield pg;
            }
            case OLD_STORE_SALE_WITH_PAY_GROUP -> {
                String pg = mall(OrdOrder.WAIT_PAY, OrdSubOrder.WAIT_PAY);
                String walkIn = "admission_kind = 'STORE_SALE', customer_kind = 'WALK_IN', user_no = NULL,"
                        + " identity_revision = NULL, caller = 'RETAIL'";
                update("ord_store_order", pg, walkIn);
                update("ord_pay_group", pg, walkIn + ", operation_no = pay_group_no, client_order_no = pay_group_no");
                yield pg;
            }
            case OLD_MANUAL_UNDECLARED -> manual();
            case OLD_MANUAL_DECLARED -> {
                String pg = manual();
                update("ord_pay_group", pg, "receipt_provenance = 'MANUAL_DECLARATION'");
                yield pg;
            }
        };
    }

    private String mall(String groupStatus, String orderStatus) {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String pg = "PG" + id;
        jdbc.update("INSERT INTO ord_pay_group (pay_group_no, tenant_no, entity_no, store_no, user_no, status, currency,"
                + " pay_amount, goods_amount, pay_deadline_at, created_at, updated_at) VALUES (?, 'MAIN', 'CPE', 'CPS',"
                + " 'U-CP', ?, 'CNY', 1000, 1000, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                pg, groupStatus, System.currentTimeMillis() + 600_000L);
        jdbc.update("INSERT INTO ord_store_order (store_order_no, pay_group_no, tenant_no, entity_no, store_no, user_no,"
                + " status, fulfillment, pay_amount, goods_amount, currency, order_channel, created_at, updated_at) VALUES"
                + " (?, ?, 'MAIN', 'CPE', 'CPS', 'U-CP', ?, 'STORE_PICKUP', 1000, 1000, 'CNY', 'ONLINE',"
                + " CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", "SO" + id, pg, orderStatus);
        return pg;
    }

    /** 行业先付单（餐饮） */
    private String industry() {
        String pg = mall(OrdOrder.WAIT_PAY, OrdSubOrder.WAIT_PAY);
        update("ord_store_order", pg, "caller = 'FOOD', order_kind = 'NORMAL', inventory_lifecycle_version = 2,"
                + " fulfillment = 'DINE_IN'");
        return pg;
    }

    /** 旧人工收款单，等当面收款 */
    private String manual() {
        String pg = mall(OrdOrder.WAIT_OFFLINE_PAY, OrdSubOrder.WAIT_PAY);
        update("ord_pay_group", pg, "admission_kind = 'MANUAL_OFFLINE', caller = 'BEAUTY'");
        update("ord_store_order", pg, "admission_kind = 'MANUAL_OFFLINE', caller = 'BEAUTY', fulfillment = 'STORE_VERIFY',"
                + " fulfillment_authority = 'SERVICE_EXECUTION', source_operation_no = store_order_no");
        return pg;
    }

    private String attempt(String pg, String status) {
        jdbc.update("INSERT INTO ord_terminal_payment (tenant_no, attempt_no, entity_no, store_no, pay_group_no,"
                + " store_order_no, entry, present_as, amount_minor, currency, status, idem_key, request_sha256, expire_at)"
                + " SELECT 'MAIN', ?, entity_no, store_no, pay_group_no, store_order_no, 'QR', 'QR', 1000, 'CNY', ?, ?, ?, ?"
                + " FROM ord_store_order WHERE pay_group_no = ?", "TPA" + pg, status, "K" + pg, "0".repeat(64),
                Timestamp.from(Instant.now().plusSeconds(600)), pg);
        return pg;
    }

    private String received(String pg) {
        jdbc.update("INSERT INTO ord_payment (tenant_no, entity_no, store_no, record_no, amount_minor, currency,"
                + " pay_group_no, store_order_no, biz_type, biz_no, source, purpose, status, pay_order_no, pay_channel,"
                + " received_at) SELECT 'MAIN', entity_no, store_no, ?, 400, currency, pay_group_no, store_order_no,"
                + " 'SUB_ORDER', store_order_no, 'STORE_COLLECT', 'PAY', 'CONFIRMED', ?, 'LINEPAY', CURRENT_TIMESTAMP"
                + " FROM ord_store_order WHERE pay_group_no = ?", "R" + pg, "P" + pg, pg);
        return pg;
    }

    private void update(String table, String pg, String set) {
        jdbc.update("UPDATE " + table + " SET " + set + " WHERE pay_group_no = ?", pg);
    }

    private String status(String table, String pg) {
        return jdbc.queryForObject("SELECT status FROM " + table + " WHERE pay_group_no = ?", String.class, pg);
    }
}
