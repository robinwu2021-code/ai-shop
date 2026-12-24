package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.service.DiningTenderService;
import ai.neargo.shop.food.service.impl.DiningTenderServiceImpl;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Real batch/binding rows; the core reader is a fake. 收款已改为结帐建门店订单（订单改造 V2，见 DiningPostpayCheckoutTest）。 */
class DiningTenderServiceTest extends FoodWriteGuardFixture {
    private record Context(DiningTenderService service, IndustryOrderPort orders) { }

    private void run(Consumer<Context> test) {
        runner().run(context -> {
            var f = prepare(context);
            String common = "id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                    + "created_at DATETIME(3),created_by VARCHAR(32),updated_at DATETIME(3),updated_by VARCHAR(32),"
                    + "version BIGINT DEFAULT 0,deleted INT DEFAULT 0,";
            f.sql().execute("CREATE TABLE fnb_order_batch (" + common + "batch_no VARCHAR(32),store_no VARCHAR(32),check_no VARCHAR(32),table_no VARCHAR(32),"
                    + "request_key VARCHAR(64),request_hash VARCHAR(64),source VARCHAR(32),buyer_no VARCHAR(32),party_no VARCHAR(32),operator_no VARCHAR(32),"
                    + "status VARCHAR(24),frozen_request TEXT,accepted_at DATETIME(3),cart_no VARCHAR(32),cart_version BIGINT,quote_ref VARCHAR(32),"
                    + "quote_hash VARCHAR(64),business_date DATE,policy_no VARCHAR(32),fulfillment VARCHAR(32),pay_mode VARCHAR(16),"
                    + "scheduled_at DATETIME(3),actor_realm VARCHAR(32),payer_ref VARCHAR(32),quota_claim_refs TEXT,next_recovery_at DATETIME(3),"
                    + "stock_status VARCHAR(16),stock_change_no BIGINT DEFAULT 0,stock_next_at DATETIME(3))");
            f.sql().execute("CREATE TABLE fnb_core_order_binding (" + common + "binding_no VARCHAR(32),batch_no VARCHAR(32),payment_root_no VARCHAR(32),"
                    + "store_order_no VARCHAR(32) UNIQUE,status VARCHAR(24))");
            f.sql().execute("CREATE TABLE fnb_order_line (" + common + "food_line_no VARCHAR(32),batch_no VARCHAR(32),goods_no VARCHAR(32),"
                    + "sku_no VARCHAR(32),qty DECIMAL(12,3),seat_no VARCHAR(32),course_no VARCHAR(32),selection_version BIGINT,"
                    + "unit_amount BIGINT,receivable_amount BIGINT,currency CHAR(3),display_snapshot TEXT,source_line_ref VARCHAR(64),config_revision_nos TEXT,unit VARCHAR(16))");
            f.sql().execute("CREATE TABLE fnb_check_batch_membership (" + common + "check_no VARCHAR(32),batch_no VARCHAR(32),detached_at DATETIME(3))");
            PortionTable.create(f.sql());
            f.sql().execute("CREATE TABLE fnb_check_line_membership (" + common
                    + "store_no VARCHAR(32) DEFAULT 'A',check_no VARCHAR(32),batch_no VARCHAR(32),active_line_no VARCHAR(32))");
            // Check C1 in store A: two accepted postpay batches, one prepay, one cancelled; C2 and store Z are noise.
            batch(f, "B1", "A", "C1", "POSTPAY", "ACCEPTED", "O1", "S1");
            batch(f, "B2", "A", "C1", "POSTPAY", "ACCEPTED", "O2", "S2");
            batch(f, "B3", "A", "C1", "PREPAY", "ACCEPTED", "O3", "S3");
            batch(f, "B4", "A", "C1", "POSTPAY", "CANCELLED", "O4", "S4");
            batch(f, "B5", "A", "C2", "POSTPAY", "ACCEPTED", "O5", "S5");
            batch(f, "B6", "Z", "C1", "POSTPAY", "ACCEPTED", "O6", "S6");
            var sql = context.getBean(SqlSessionTemplate.class);
            for (var type : List.of(OrderBatchMapper.class, CoreOrderBindingMapper.class, OrderLineMapper.class,
                    CheckMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            var orders = mock(IndustryOrderPort.class);
            var status = Map.of("O1", "PAID", "O2", "WAIT_PAY", "O5", "WAIT_PAY", "O6", "WAIT_PAY");
            when(orders.getForStore(any(), eq("STAFF"), anyString())).thenAnswer(invocation -> {
                String order = invocation.getArgument(2);
                Scope scope = invocation.getArgument(0);
                assertThat(scope).isEqualTo(new Scope("MAIN", "E", "A"));
                return result(order, "S" + order.substring(1), status.getOrDefault(order, "WAIT_PAY"),
                        "O1".equals(order) ? 2100L : 5800L);
            });
            var batches = sql.getMapper(OrderBatchMapper.class);
            var bindings = sql.getMapper(CoreOrderBindingMapper.class);
            test.accept(new Context(new DiningTenderServiceImpl(new DiningPostpayCheckout(batches,
                    sql.getMapper(OrderLineMapper.class), bindings, sql.getMapper(CheckMapper.class), null, null, () -> orders,
                    () -> null, new ObjectMapper(), Clock.systemUTC(), context.getBean(PlatformTransactionManager.class))), orders));
        });
    }

    private static void batch(Fixture f, String batch, String store, String check, String mode, String status, String root, String sub) {
        f.sql().update("INSERT INTO fnb_order_batch(entity_no,batch_no,store_no,check_no,status,source,fulfillment,pay_mode) "
                + "VALUES('E',?,?,?,?,'WAITER','DINE_IN',?)", batch, store, check, status, mode);
        f.sql().update("INSERT INTO fnb_core_order_binding(entity_no,binding_no,batch_no,payment_root_no,store_order_no,status) "
                + "VALUES('E',?,?,?,?,'BOUND')", "BIND" + batch, batch, root, sub);
    }

    private static IndustryOrderPort.Result result(String order, String sub, String status, long amount) {
        return new IndustryOrderPort.Result(order, sub, "Q", status, "CNY", amount, 1, 3, List.of(), "POSTPAY",
                "FULFILLING", true, null, null, null);
    }

    @Test void tenderListsAcceptedPostpayOrdersAndSumsUnpaid() {
        run(c -> {
            var tender = c.service.staffTender("E", "A", "STAFF", "C1");
            assertThat(tender.orders()).extracting(o -> o.batchNo() + ":" + o.orderNo() + ":" + o.subOrderNo() + ":" + o.status() + ":" + o.dueMinor())
                    .containsExactly("B1:O1:S1:PAID:2100", "B2:O2:S2:WAIT_PAY:5800");
            assertThat(tender.checkNo()).isEqualTo("C1");
            assertThat(tender.currency()).isEqualTo("CNY");
            assertThat(tender.dueMinor()).isEqualTo(5800);
            assertThat(tender.paidMinor()).isEqualTo(2100);
            assertThat(tender.allPaid()).isFalse();
        });
    }
}
