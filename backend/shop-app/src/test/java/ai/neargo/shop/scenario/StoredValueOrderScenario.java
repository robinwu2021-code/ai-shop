package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.PersonPort;
import ai.neargo.shop.spi.user.PersonPort.PersonView;
import ai.neargo.shop.storedvalue.dto.StoredValuePaymentVOs.PaymentVO;
import ai.neargo.shop.storedvalue.service.StoredValuePaymentService;
import ai.neargo.shop.storedvalue.service.StoredValuePlanService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.service.OfflineRecordService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 储值付款、退回的公共场景：一家店、一个充了 10000 送 1000 的会员，外加几种门店订单。 */
@SpringBootTest(properties = {"shop.stored-value.recharge-enabled=true", "shop.stored-value.payment-enabled=true",
        "spring.datasource.url=jdbc:h2:mem:stored-value-order;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
abstract class StoredValueOrderScenario {

    static final long BALANCE = 11000;

    @Autowired StoredValuePaymentService payments;
    @Autowired StoredValueRechargeService recharges;
    @Autowired StoredValuePlanService plans;
    @Autowired OfflineRecordService records;
    @Autowired JdbcTemplate db;
    @MockitoBean PersonPort people;
    /** 活动事实查询用 MySQL 的 JSON_VALUE，H2 跑不了；这里没有活动 */
    @MockitoBean PosActivitySaleMapper posFacts;

    final String entity = "M-SVP-" + id();
    final String store = "S-SVP-" + id();
    final String user = "U-SVP-" + id();
    final String person = "P-SVP-" + id();
    final String member = "MB-SVP-" + id();

    @BeforeEach
    void rechargeOnce() {
        // 正式库的订单表没有检查约束，散客单照常能建；H2 的旧结构不收
        db.queryForList("SELECT table_name||' DROP CONSTRAINT \"'||constraint_name||'\"' FROM information_schema.table_constraints"
                + " WHERE constraint_type='CHECK' AND table_name IN ('ord_pay_group','ord_store_order')", String.class)
                .forEach(check -> db.execute("ALTER TABLE " + check));
        StoreOwnerFixture.store(db, entity, store);
        db.update("INSERT INTO mbr_member(tenant_no,member_no,scope_type,scope_no,entity_no,first_store_no,person_no,"
                + "status) VALUES('MAIN',?,'ENTITY',?,?,?,?,'ACTIVE')", member, entity, entity, store, person);
        var view = new PersonView(person, "8000", user, "138****8000");
        when(people.find(person)).thenReturn(Optional.of(view));
        when(people.findByUser(user)).thenReturn(Optional.of(view));
        when(people.matchPhones(any(), any())).thenReturn(List.of(view));
        String plan = plans.create(new StoredValuePlanService.CreateCmd(entity, store, "U1", "充一百送十块", 10000,
                1000, null)).planNo();
        String no = recharges.create(new StoredValueRechargeService.CreateCmd(entity, store, "U1", id(), plan, null,
                member)).rechargeNo();
        recharges.receive(new StoredValueRechargeService.ReceiveCmd(entity, store, "U1", no, "CASH", 10000, null,
                null));
    }

    PaymentVO pay(String storeOrderNo, long amount) {
        return payments.create(command(storeOrderNo, amount, id()));
    }

    StoredValuePaymentService.CreateCmd command(String storeOrderNo, long amount, String requestId) {
        return new StoredValuePaymentService.CreateCmd(entity, store, "U1", "U1", requestId, storeOrderNo, null,
                member, amount);
    }

    void cash(String storeOrderNo, long amount) {
        records.record(new OfflineRecordService.Scope(entity, store, "U1"), new OfflineRecordService.RecordCmd(id(),
                amount, "TWD", "CASH", storeOrderNo, null, null, null));
    }

    /** 零售门店单 */
    String sale(long amount) {
        return order(amount, "RETAIL", "STORE_SALE", null);
    }

    /** 行业先付单：餐饮堂食、美业到店服务 */
    String prepay(String caller, String fulfillment, long amount) {
        return order(amount, caller, "LEGACY_FUNDED", fulfillment);
    }

    private String order(long amount, String caller, String admission, String fulfillment) {
        String id = id();
        db.update("INSERT INTO ord_pay_group (pay_group_no, tenant_no, entity_no, store_no, status, currency,"
                + " pay_amount, goods_amount, admission_kind, customer_kind, caller, client_order_no,"
                + " pay_deadline_at, created_at, updated_at) VALUES (?, 'MAIN', ?, ?, 'WAIT_PAY', 'TWD', ?, ?, ?,"
                + " 'WALK_IN', ?, ?, ?,"
                + " CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", "PG" + id, entity, store, amount, amount, admission, caller,
                "C" + id, System.currentTimeMillis() + 600_000L);
        db.update("INSERT INTO ord_store_order (store_order_no, pay_group_no, tenant_no, entity_no, store_no,"
                + " status, fulfillment, pay_amount, goods_amount, freight_amount, admission_kind, customer_kind,"
                + " caller, order_kind, order_channel, currency, created_at, updated_at)"
                + " VALUES (?, ?, 'MAIN', ?, ?, 'WAIT_PAY',"
                + " ?, ?, ?, 0, ?, 'WALK_IN', ?, 'NORMAL', 'STORE', 'TWD', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                "SO" + id, "PG" + id, entity, store, fulfillment, amount, amount, admission, caller);
        return "SO" + id;
    }

    long balance() {
        return number("SELECT principal_amount+bonus_amount FROM sv_account WHERE store_no=?", store);
    }

    long held() {
        return number("SELECT held_principal_amount+held_bonus_amount FROM sv_account WHERE store_no=?", store);
    }

    Map<String, Object> lot() {
        return db.queryForMap("SELECT l.principal_amount,l.bonus_amount,l.held_principal_amount,l.held_bonus_amount"
                + " FROM sv_lot l JOIN sv_account a ON a.account_no=l.account_no WHERE a.store_no=?", store);
    }

    String orderStatus(String storeOrderNo) {
        return db.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?", String.class,
                storeOrderNo);
    }

    String attemptStatus(String paymentNo) {
        return db.queryForObject("SELECT status FROM ord_terminal_payment WHERE attempt_no=?", String.class, paymentNo);
    }

    String intentStatus(String paymentNo) {
        return db.queryForObject("SELECT status FROM ent_use_intent WHERE operation_no=?", String.class, paymentNo);
    }

    /** 这张单收了多少（退款行是负数） */
    long collected(String storeOrderNo) {
        return number("SELECT COALESCE(SUM(amount_minor),0) FROM ord_payment WHERE store_order_no=?", storeOrderNo);
    }

    long number(String sql, Object... args) {
        return db.queryForObject(sql, Long.class, args);
    }

    /** 没扣也没冻结 */
    void untouched() {
        assertThat(balance()).isEqualTo(BALANCE);
        assertThat(held()).isZero();
    }

    static String id() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 14);
    }

    static void refused(ErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
}
