package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.service.impl.DiningPostpayCheckout;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 订单改造 V2：后付一桌结帐。真实的批次、绑定、菜行、账单、结帐单行（H2）；核心的批次单读取与门店订单是假的。
 */
class DiningPostpayCheckoutTest extends FoodWriteGuardFixture {
    private record Context(DiningPostpayCheckout service, IndustryStoreOrderPort storeOrders, Fixture f,
            SettlementMapper settlements, Map<String, String> orderStatus, AtomicBoolean failCreate) { }

    private void run(Consumer<Context> test) {
        runner().run(context -> {
            var f = prepare(context);
            String common = "id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                    + "created_at DATETIME(3),created_by VARCHAR(32),updated_at DATETIME(3),updated_by VARCHAR(32),"
                    + "version BIGINT DEFAULT 0,deleted INT DEFAULT 0,";
            f.sql().execute("CREATE TABLE fnb_order_batch (" + common + "batch_no VARCHAR(32),store_no VARCHAR(32),check_no VARCHAR(32),"
                    + "request_key VARCHAR(64),request_hash VARCHAR(64),source VARCHAR(32),buyer_no VARCHAR(32),party_no VARCHAR(32),operator_no VARCHAR(32),"
                    + "status VARCHAR(24),frozen_request TEXT,accepted_at DATETIME(3),cart_no VARCHAR(32),cart_version BIGINT,quote_ref VARCHAR(32),"
                    + "quote_hash VARCHAR(64),business_date DATE,policy_no VARCHAR(32),fulfillment VARCHAR(32),pay_mode VARCHAR(16),"
                    + "scheduled_at DATETIME(3),actor_realm VARCHAR(32),payer_ref VARCHAR(32),quota_claim_refs TEXT,next_recovery_at DATETIME(3))");
            f.sql().execute("CREATE TABLE fnb_core_order_binding (" + common + "binding_no VARCHAR(32),batch_no VARCHAR(32),payment_root_no VARCHAR(32),"
                    + "store_order_no VARCHAR(32) UNIQUE,status VARCHAR(24))");
            f.sql().execute("CREATE TABLE fnb_order_line (" + common + "food_line_no VARCHAR(32),batch_no VARCHAR(32),goods_no VARCHAR(32),"
                    + "sku_no VARCHAR(32),qty DECIMAL(12,3),seat_no VARCHAR(32),course_no VARCHAR(32),selection_version BIGINT,"
                    + "display_snapshot TEXT,source_line_ref VARCHAR(64),config_revision_nos TEXT,unit VARCHAR(16))");
            f.sql().execute("CREATE TABLE fnb_check (" + common + "check_no VARCHAR(32),store_no VARCHAR(32),business_date DATE,"
                    + "policy_no VARCHAR(32),party_size INT,pay_mode VARCHAR(16),status VARCHAR(24),opened_at DATETIME(3),"
                    + "closed_at DATETIME(3),service_employee_no VARCHAR(32),service_state VARCHAR(24))");
            f.sql().execute("CREATE TABLE fnb_settlement (" + common + "settlement_no VARCHAR(32) UNIQUE,store_no VARCHAR(32),currency CHAR(3),"
                    + "status VARCHAR(24),scope_hash CHAR(64) NOT NULL,quote_ref VARCHAR(64) NOT NULL,due_minor BIGINT NOT NULL,"
                    + "core_cashier_ref VARCHAR(64),expires_at DATETIME(3) NOT NULL,request_key VARCHAR(64),request_hash CHAR(64),"
                    + "request_snapshot TEXT,buyer_no VARCHAR(32),next_recovery_at DATETIME(3),UNIQUE(entity_no,store_no,request_key))");
            f.sql().execute("CREATE TABLE fnb_settlement_item (" + common + "scope_no VARCHAR(32) UNIQUE,settlement_no VARCHAR(32),"
                    + "check_no VARCHAR(32),payment_root_no VARCHAR(32) NOT NULL,store_order_no VARCHAR(32) NOT NULL,"
                    + "allocation_ref VARCHAR(64),due_minor BIGINT NOT NULL,core_version VARCHAR(64) NOT NULL,scope_key VARCHAR(128) NOT NULL,"
                    + "UNIQUE(settlement_no,scope_key))");
            f.sql().update("INSERT INTO fnb_check(entity_no,check_no,store_no,status,pay_mode) VALUES('E','C1','A','OPEN','POSTPAY')");
            // B1：两道菜 3000；B2：退后应收 1500（一道 1800、一道全退，差 300 记整单优惠）；B3 已单独付清；C2 是别桌
            batch(f, "B1", "C1", "ACCEPTED", "O1", "S1");
            batch(f, "B2", "C1", "ACCEPTED", "O2", "S2");
            batch(f, "B3", "C1", "ACCEPTED", "O3", "S3");
            batch(f, "B9", "C2", "ACCEPTED", "O9", "S9");
            line(f, "B1", "L1", "SKU1");
            line(f, "B1", "L2", "SKU2");
            line(f, "B2", "L3", "SKU3");
            line(f, "B2", "L4", "SKU4");
            var sql = context.getBean(SqlSessionTemplate.class);
            for (var type : List.of(OrderBatchMapper.class, CoreOrderBindingMapper.class, OrderLineMapper.class,
                    CheckMapper.class, SettlementMapper.class, SettlementItemMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);

            var roots = mock(IndustryOrderPort.class);
            when(roots.getForStore(any(), eq("STAFF"), anyString())).thenAnswer(invocation -> {
                String order = invocation.getArgument(2);
                return switch (order) {
                    case "O1" -> result("O1", "S1", "WAIT_PAY", 3000L, null,
                            List.of(allocation("L1", 2, 2000), allocation("L2", 1, 1000)), null);
                    case "O2" -> result("O2", "S2", "WAIT_PAY", 2600L, 1500L,
                            List.of(allocation("L3", 1, 1800), allocation("L4", 1, 800)),
                            List.of(allocation("L3", 1, 1800), allocation("L4", 0, 0)));
                    default -> result(order, "S" + order.substring(1), "PAID", 900L, null, List.of(), null);
                };
            });
            var orderStatus = new ConcurrentHashMap<String, String>();
            var failCreate = new AtomicBoolean();
            var storeOrders = mock(IndustryStoreOrderPort.class);
            var created = new AtomicReference<IndustryStoreOrderPort.CreateCommand>();
            when(storeOrders.create(any())).thenAnswer(invocation -> {
                if (failCreate.get()) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
                IndustryStoreOrderPort.CreateCommand c = invocation.getArgument(0);
                created.set(c);
                long total = c.lines().stream().mapToLong(IndustryStoreOrderPort.Line::amountMinor).sum() - c.discountMinor();
                String no = "SO-" + c.clientOrderNo();
                orderStatus.putIfAbsent(no, "AWAITING_PAYMENT");
                return new IndustryStoreOrderPort.View(no, c.clientOrderNo(), orderStatus.get(no), c.currency(), total, 0);
            });
            when(storeOrders.get(eq("E"), eq("A"), anyString())).thenAnswer(invocation -> {
                String no = invocation.getArgument(2);
                String status = orderStatus.get(no);
                return new IndustryStoreOrderPort.View(no, no.substring(3), status, "CNY", 4500,
                        "PAID".equals(status) ? 4500 : 0);
            });
            var service = new DiningPostpayCheckout(sql.getMapper(OrderBatchMapper.class), sql.getMapper(OrderLineMapper.class),
                    sql.getMapper(CoreOrderBindingMapper.class), sql.getMapper(CheckMapper.class),
                    sql.getMapper(SettlementMapper.class), sql.getMapper(SettlementItemMapper.class), () -> roots,
                    () -> storeOrders, new ObjectMapper(), Clock.systemUTC(), context.getBean(PlatformTransactionManager.class));
            test.accept(new Context(service, storeOrders, f, sql.getMapper(SettlementMapper.class), orderStatus, failCreate));
        });
    }

    private static void batch(Fixture f, String batch, String check, String status, String root, String sub) {
        f.sql().update("INSERT INTO fnb_order_batch(entity_no,batch_no,store_no,check_no,status,source,fulfillment,pay_mode) "
                + "VALUES('E',?,'A',?,?,'WAITER','DINE_IN','POSTPAY')", batch, check, status);
        f.sql().update("INSERT INTO fnb_core_order_binding(entity_no,binding_no,batch_no,payment_root_no,store_order_no,status) "
                + "VALUES('E',?,?,?,?,'BOUND')", "BIND" + batch, batch, root, sub);
    }

    private static void line(Fixture f, String batch, String ref, String sku) {
        f.sql().update("INSERT INTO fnb_order_line(entity_no,food_line_no,batch_no,sku_no,qty,source_line_ref) "
                + "VALUES('E',?,?,?,1,?)", "F" + ref, batch, sku, ref);
    }

    private static IndustryOrderPort.Allocation allocation(String line, int qty, long amount) {
        return new IndustryOrderPort.Allocation(line, "c", 1L, qty, amount, "CNY", "h", null, null);
    }

    private static IndustryOrderPort.Result result(String order, String sub, String status, long amount, Long effective,
            List<IndustryOrderPort.Allocation> allocations, List<IndustryOrderPort.Allocation> effectiveAllocations) {
        return new IndustryOrderPort.Result(order, sub, "Q", status, "CNY", amount, 1, 3, allocations, "POSTPAY",
                "FULFILLING", true, null, effective, null, effectiveAllocations, null);
    }

    private static ErrorCode code(Runnable action) {
        try { action.run(); } catch (BizException e) { return e.errorCode(); }
        throw new AssertionError("expected BizException");
    }

    private static FnbSettlement row(Context c, String number) {
        return c.settlements().selectOne(Wrappers.<FnbSettlement>lambdaQuery().eq(FnbSettlement::getSettlementNo, number));
    }

    private static String checkStatus(Context c) {
        return c.f().sql().queryForObject("SELECT status FROM fnb_check WHERE check_no='C1'", String.class);
    }

    @Test void checkoutBuildsOneStoreOrderFromEveryUnpaidBatch() {
        run(c -> {
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            assertThat(view.status()).isEqualTo("COLLECTING");
            assertThat(view.batchNo()).isNull();
            assertThat(view.checkNo()).isEqualTo("C1");
            assertThat(view.dueMinor()).isEqualTo(4500);
            assertThat(view.storeOrderNo()).isEqualTo("SO-" + view.settlementNo());
            assertThat(view.orderNo()).isEqualTo(view.storeOrderNo());

            var command = ArgumentCaptor.forClass(IndustryStoreOrderPort.CreateCommand.class);
            verify(c.storeOrders()).create(command.capture());
            var sent = command.getValue();
            assertThat(sent.caller()).isEqualTo("FOOD");
            assertThat(sent.fulfillment()).isEqualTo("DINE_IN");
            assertThat(sent.clientOrderNo()).isEqualTo(view.settlementNo());
            // 全退的 L4 不列；B2 退后差额 300 记整单优惠；已单独付清的 B3 不进单
            assertThat(sent.lines()).extracting(l -> l.sourceBatchNo() + ":" + l.skuNo() + ":" + l.quantity() + ":" + l.amountMinor())
                    .containsExactly("B1:SKU1:2:2000", "B1:SKU2:1:1000", "B2:SKU3:1:1800");
            assertThat(sent.discountMinor()).isEqualTo(300);

            var items = c.f().sql().queryForList("SELECT payment_root_no,store_order_no,due_minor,scope_key FROM fnb_settlement_item "
                    + "WHERE settlement_no=? ORDER BY id", view.settlementNo());
            assertThat(items).extracting(r -> r.get("PAYMENT_ROOT_NO") + ":" + r.get("STORE_ORDER_NO") + ":" + r.get("DUE_MINOR") + ":" + r.get("SCOPE_KEY"))
                    .containsExactly("O1:" + view.storeOrderNo() + ":3000:CHECK:C1:B1", "O2:" + view.storeOrderNo() + ":1500:CHECK:C1:B2");
            assertThat(row(c, view.settlementNo()).getCoreCashierRef()).isEqualTo(view.storeOrderNo());

            // 同键重放、换键再结（换机器、App 重开）都回原单、不再建单；这时加菜被挡住
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k1").settlementNo()).isEqualTo(view.settlementNo());
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k2").storeOrderNo()).isEqualTo(view.storeOrderNo());
            verify(c.storeOrders(), times(1)).create(any());
            assertThat(c.settlements().activeCheckoutCount("E", "C1")).isEqualTo(1);
            assertThat(c.settlements().activeCheckoutCount("E", "C2")).isZero();
        });
    }

    @Test void paidStoreOrderSettlesAndClosesCheck() {
        run(c -> {
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            // 还没付：不动
            assertThat(c.service().recover(row(c, view.settlementNo())).status()).isEqualTo("COLLECTING");
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            c.orderStatus().put(view.storeOrderNo(), "PAID");
            var settled = c.service().recover(row(c, view.settlementNo()));
            assertThat(settled.status()).isEqualTo("SETTLED");
            assertThat(checkStatus(c)).isEqualTo("CLOSED");
            assertThat(c.f().sql().queryForObject("SELECT closed_at FROM fnb_check WHERE check_no='C1'", Object.class)).isNotNull();
            // 再收到一次事件：幂等
            assertThat(c.service().recover(row(c, view.settlementNo())).status()).isEqualTo("SETTLED");
            assertThat(c.settlements().activeCheckoutCount("E", "C1")).isZero();
        });
    }

    @Test void batchAcceptedAfterCheckoutKeepsCheckOpenWhenPaid() {
        run(c -> {
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            batch(c.f(), "B4", "C1", "ACCEPTED", "O4", "S4");
            c.orderStatus().put(view.storeOrderNo(), "PAID");
            assertThat(c.service().recover(row(c, view.settlementNo())).status()).isEqualTo("SETTLED");
            assertThat(checkStatus(c)).isEqualTo("OPEN");
        });
    }

    @Test void cancelledStoreOrderReleasesCheckForAnotherCheckout() {
        run(c -> {
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            c.orderStatus().put(view.storeOrderNo(), "CANCELLED");
            assertThat(c.service().recover(row(c, view.settlementNo())).status()).isEqualTo("CANCELLED");
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            assertThat(c.settlements().activeCheckoutCount("E", "C1")).isZero();
            var again = c.service().checkout("E", "A", "STAFF", "C1", "k2");
            assertThat(again.settlementNo()).isNotEqualTo(view.settlementNo());
            assertThat(again.status()).isEqualTo("COLLECTING");
        });
    }

    /** 门店订单刚取消、取消事件还没处理到：直接再结帐，不会回那张已取消的单 */
    @Test void checkoutRightAfterCancelOpensANewOne() {
        run(c -> {
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            c.orderStatus().put(view.storeOrderNo(), "CANCELLED");
            var again = c.service().checkout("E", "A", "STAFF", "C1", "k2");
            assertThat(again.storeOrderNo()).isNotEqualTo(view.storeOrderNo());
            assertThat(again.status()).isEqualTo("COLLECTING");
            assertThat(row(c, view.settlementNo()).getStatus()).isEqualTo("CANCELLED");
        });
    }

    @Test void interruptedCreateIsCompletedByRecovery() {
        run(c -> {
            c.failCreate().set(true);
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1")))
                    .isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED);
            var frozen = c.settlements().selectOne(Wrappers.<FnbSettlement>lambdaQuery().eq(FnbSettlement::getQuoteRef, "CHECK:C1"));
            assertThat(frozen.getStatus()).isEqualTo("FROZEN");
            // 冻结中同样挡加菜
            assertThat(c.settlements().activeCheckoutCount("E", "C1")).isEqualTo(1);
            c.failCreate().set(false);
            var recovered = c.service().recover(frozen);
            assertThat(recovered.status()).isEqualTo("COLLECTING");
            assertThat(recovered.storeOrderNo()).isEqualTo("SO-" + frozen.getSettlementNo());
        });
    }

    @Test void pendingBatchOrClosedCheckRefusesCheckout() {
        run(c -> {
            batch(c.f(), "B5", "C1", "PLACING", "O5", "S5");
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1"))).isEqualTo(ErrorCode.CONFLICT);
            c.f().sql().update("UPDATE fnb_order_batch SET status='CANCELLED' WHERE batch_no='B5'");
            c.f().sql().update("UPDATE fnb_check SET status='CLOSED' WHERE check_no='C1'");
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1"))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(code(() -> c.service().checkout("E", "Z", "STAFF", "C1", "k1"))).isEqualTo(ErrorCode.NOT_FOUND);
        });
    }
}
